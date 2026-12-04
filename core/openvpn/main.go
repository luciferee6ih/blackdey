// SPDX-License-Identifier: AGPL-3.0-only
//
// Blackdey OpenVPN core: one OpenVPN client tunnel on a userspace network stack, served to the
// app as a loopback SOCKS5 proxy. The app's TUN relay (hev / zeptun) carries the device traffic
// to that proxy, exactly like the Amnezia and Outline cores; no second VpnService and no root.
//
// The OpenVPN client is upstream minivpn (GPL-3.0, see THIRD_PARTY_NOTICES.md): its tunnel
// package does the control channel (TLS on uTLS), the key exchange and the data channel
// (AES-CBC + HMAC or AES-GCM), and hands back the tunnel's IP packets. The userspace TCP/IP
// stack is wireguard-go's tun/netstack (gVisor). This file only wires the two together, puts a
// SOCKS5 listener in front and reports progress on stdout, one line per event:
//
//	connecting <proto> <ms>   control channel dial started
//	handshake ok <ms>         TLS + key exchange done, data channel up, ms after start
//	tunnel <ip> mtu <n>       the address and MTU the server pushed
//	listening <addr>          SOCKS5 is up
//	keepalive failed <n>      <n> keepalive probes in a row got no answer through the tunnel
//	keepalive ok              a probe got through again
//	closed                    the server or the network ended the tunnel
//	error <text>              a fatal problem; the process exits non-zero after it
//
// The config file is JSON written by the app (never logged, deleted once read): see runConfig.
package main

import (
	"bufio"
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	stdlog "log"
	"net"
	"net/netip"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"

	apexlog "github.com/apex/log"
	"github.com/ooni/minivpn/pkg/config"
	"github.com/ooni/minivpn/pkg/tunnel"
	"golang.zx2c4.com/wireguard/tun"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

// runConfig is what the app hands over. Remote is already an IP (the app resolves names; the
// core has no system resolver on Android). PEM blocks come from the profile's inline <ca>,
// <cert> and <key>.
type runConfig struct {
	// Socks is the loopback address to listen on, e.g. "127.0.0.1:41234".
	Socks    string `json:"socks"`
	Remote   string `json:"remote"`
	Port     int    `json:"port"`
	Proto    string `json:"proto"`
	CA       string `json:"ca"`
	Cert     string `json:"cert"`
	Key      string `json:"key"`
	User     string `json:"user"`
	Pass     string `json:"pass"`
	Cipher   string `json:"cipher"`
	Auth     string `json:"auth"`
	Compress string `json:"compress"`
	// DNS servers used inside the tunnel for host names the SOCKS clients send.
	DNS []string `json:"dns"`
	// MTU caps the userspace stack's MTU; 0 takes the server's tun-mtu (capped at 1500).
	MTU int `json:"mtu"`
	// HandshakeSeconds bounds the dial + TLS + key exchange.
	HandshakeSeconds int `json:"handshakeSeconds"`
	// KeepaliveSeconds is the interval of the in-tunnel keepalive probe (0 = 20 s).
	KeepaliveSeconds int `json:"keepaliveSeconds"`
	// Verbose turns on the client library's debug lines.
	Verbose bool `json:"verbose"`
}

var out = struct {
	sync.Mutex
	w *bufio.Writer
}{w: bufio.NewWriter(os.Stdout)}

func emit(format string, args ...any) {
	out.Lock()
	defer out.Unlock()
	fmt.Fprintf(out.w, format+"\n", args...)
	out.w.Flush()
}

func fail(format string, args ...any) {
	emit("error "+format, args...)
	os.Exit(1)
}

func main() {
	path := flag.String("config", "", "run config (JSON)")
	flag.Parse()
	if *path == "" {
		fail("no -config given")
	}
	raw, err := os.ReadFile(*path)
	if err != nil {
		fail("config unreadable: %v", err)
	}
	var cfg runConfig
	if err := json.Unmarshal(raw, &cfg); err != nil {
		fail("config is not valid JSON: %v", err)
	}
	// The file holds the client key and any password: it is not needed after this point.
	_ = os.Remove(*path)
	// The client library also logs through apex/log's global logger; only fatal lines there.
	apexlog.SetLevel(apexlog.FatalLevel)
	// A few library paths print through the standard logger; stdout carries only event lines.
	stdlog.SetOutput(io.Discard)

	ctx, cancel := context.WithCancel(context.Background())
	go watchParent(cancel)
	sig := make(chan os.Signal, 1)
	signal.Notify(sig, syscall.SIGTERM, syscall.SIGINT)
	go func() {
		<-sig
		cancel()
	}()

	s, err := start(ctx, cfg, emit)
	if err != nil {
		fail("%s", oneLine(err.Error()))
	}
	emit("listening %s", s.ln.Addr().String())

	select {
	case <-ctx.Done():
	case <-s.done:
		emit("closed")
	}
	s.close()
}

// session is one running tunnel, its userspace stack and its SOCKS5 listener.
type session struct {
	vpn    *tunnel.TUN
	dev    tun.Device
	ln     net.Listener
	cancel context.CancelFunc
	done   chan struct{}
	once   sync.Once
}

func (s *session) close() {
	s.once.Do(func() {
		s.cancel()
		if s.ln != nil {
			_ = s.ln.Close()
		}
		_ = s.vpn.Close()
		if s.dev != nil {
			_ = s.dev.Close()
		}
	})
}

// options turns the run config into the client library's options, refusing what it cannot run.
func options(cfg runConfig) (*config.OpenVPNOptions, error) {
	proto := config.ProtoUDP
	switch strings.ToLower(strings.TrimSpace(cfg.Proto)) {
	case "tcp", "tcp-client", "tcp4", "tcp4-client":
		proto = config.ProtoTCP
	case "udp", "udp4", "":
		proto = config.ProtoUDP
	default:
		return nil, fmt.Errorf("unsupported proto %q", cfg.Proto)
	}
	if net.ParseIP(cfg.Remote) == nil {
		return nil, fmt.Errorf("remote is not an IP address")
	}
	if cfg.Port <= 0 || cfg.Port > 65535 {
		return nil, fmt.Errorf("bad port %d", cfg.Port)
	}
	cipher := strings.ToUpper(strings.TrimSpace(cfg.Cipher))
	if cipher == "" {
		cipher = "AES-128-CBC"
	}
	if !contains(config.SupportedCiphers, cipher) {
		return nil, fmt.Errorf("unsupported cipher %s", cipher)
	}
	auth := strings.ToUpper(strings.TrimSpace(cfg.Auth))
	if auth == "" {
		auth = "SHA1"
	}
	if !contains(config.SupportedAuth, auth) {
		return nil, fmt.Errorf("unsupported auth %s", auth)
	}
	// No compression line in the profile means no compression framing at all and nothing about
	// compression in the options string, as the reference client sends it.
	compress := config.Compression("")
	switch strings.TrimSpace(cfg.Compress) {
	case "":
	case "empty":
		compress = config.CompressionEmpty
	case "stub":
		compress = config.CompressionStub
	case "lzo-no":
		compress = config.CompressionLZONo
	default:
		return nil, fmt.Errorf("unsupported compression %q", cfg.Compress)
	}
	o := &config.OpenVPNOptions{
		Remote:   cfg.Remote,
		Port:     strconv.Itoa(cfg.Port),
		Proto:    proto,
		Username: cfg.User,
		Password: cfg.Pass,
		CA:       []byte(cfg.CA),
		Cert:     []byte(cfg.Cert),
		Key:      []byte(cfg.Key),
		Cipher:   cipher,
		Auth:     auth,
		Compress: compress,
	}
	if len(o.CA) == 0 {
		return nil, fmt.Errorf("the profile has no <ca>")
	}
	if !o.HasAuthInfo() {
		return nil, fmt.Errorf("the profile has neither a client certificate and key nor a username and password")
	}
	return o, nil
}

// start dials the server, completes the OpenVPN handshake, brings the userspace stack up on the
// pushed address and starts the SOCKS5 listener. [log] gets the progress lines.
func start(parent context.Context, cfg runConfig, log func(string, ...any)) (*session, error) {
	opts, err := options(cfg)
	if err != nil {
		return nil, err
	}
	started := time.Now()
	budget := time.Duration(cfg.HandshakeSeconds) * time.Second
	if budget <= 0 || budget > 2*time.Minute {
		budget = 30 * time.Second
	}
	hctx, hcancel := context.WithTimeout(parent, budget)
	defer hcancel()

	lib := config.NewConfig(
		config.WithOpenVPNOptions(opts),
		config.WithLogger(&coreLogger{emit: log, verbose: cfg.Verbose}),
	)
	log("connecting %s %d", opts.Proto, time.Since(started).Milliseconds())
	vpn, err := tunnel.Start(hctx, &net.Dialer{Timeout: budget}, lib)
	if err != nil {
		if hctx.Err() != nil && parent.Err() == nil {
			return nil, fmt.Errorf("handshake did not complete in %ds", int(budget.Seconds()))
		}
		return nil, fmt.Errorf("handshake: %w", err)
	}
	log("handshake ok %d", time.Since(started).Milliseconds())

	local, err := netip.ParseAddr(vpn.LocalAddr().String())
	if err != nil || !local.Is4() {
		_ = vpn.Close()
		return nil, fmt.Errorf("the server pushed no usable IPv4 address (%q)", vpn.LocalAddr().String())
	}
	mtu := tunnelMTU(cfg.MTU)
	log("tunnel %s mtu %d", local.String(), mtu)

	dns := parseDNS(cfg.DNS)
	dev, tnet, err := netstack.CreateNetTUN([]netip.Addr{local}, dns, mtu)
	if err != nil {
		_ = vpn.Close()
		return nil, fmt.Errorf("netstack: %w", err)
	}
	ctx, cancel := context.WithCancel(parent)
	s := &session{vpn: vpn, dev: dev, cancel: cancel, done: make(chan struct{})}
	go s.pump(ctx)

	srv := &socksServer{dial: func(ctx context.Context, host string, port int) (netConn, error) {
		return tnet.DialContext(ctx, "tcp4", joinHostPort(host, port))
	}}
	ln, err := srv.listen(cfg.Socks)
	if err != nil {
		s.close()
		return nil, fmt.Errorf("socks listen %s: %w", cfg.Socks, err)
	}
	s.ln = ln
	go srv.serve(ctx, ln)

	interval := time.Duration(cfg.KeepaliveSeconds) * time.Second
	if interval <= 0 {
		interval = 20 * time.Second
	}
	go keepalive(ctx, tnet, dns, interval, log)
	return s, nil
}

// pump moves IP packets between the OpenVPN data channel and the userspace stack until either
// side ends, then marks the session done.
func (s *session) pump(ctx context.Context) {
	var finish sync.Once
	end := func() { finish.Do(func() { close(s.done) }) }

	// tunnel -> stack
	go func() {
		defer end()
		buf := make([]byte, 65535)
		for {
			n, err := s.vpn.Read(buf)
			if err != nil {
				return
			}
			if n == 0 {
				continue
			}
			pkt := make([]byte, n)
			copy(pkt, buf[:n])
			if _, err := s.dev.Write([][]byte{pkt}, 0); err != nil && ctx.Err() != nil {
				return
			}
		}
	}()

	// stack -> tunnel
	go func() {
		defer end()
		bufs := [][]byte{make([]byte, 65535)}
		sizes := []int{0}
		for {
			n, err := s.dev.Read(bufs, sizes, 0)
			if err != nil {
				return
			}
			for i := 0; i < n; i++ {
				pkt := make([]byte, sizes[i])
				copy(pkt, bufs[i][:sizes[i]])
				if _, err := s.vpn.Write(pkt); err != nil {
					return
				}
			}
		}
	}()
	<-ctx.Done()
}

// keepalive sends a small DNS query through the tunnel at [interval]. The client library does not
// answer the server's OpenVPN pings, so a quiet tunnel would otherwise be dropped by the server's
// ping-restart; real traffic through the data channel keeps it alive and doubles as a liveness
// check for the app's log.
func keepalive(ctx context.Context, tnet *netstack.Net, dns []netip.Addr, interval time.Duration, log func(string, ...any)) {
	tick := time.NewTicker(interval)
	defer tick.Stop()
	failed := 0
	for {
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
		if probe(tnet, dns[0]) {
			if failed >= 2 {
				log("keepalive ok")
			}
			failed = 0
			continue
		}
		failed++
		if failed == 2 || failed%6 == 0 {
			log("keepalive failed %d", failed)
		}
	}
}

// probe asks [server] for the A record of a fixed name over UDP through the tunnel.
func probe(tnet *netstack.Net, server netip.Addr) bool {
	c, err := tnet.DialUDPAddrPort(netip.AddrPort{}, netip.AddrPortFrom(server, 53))
	if err != nil {
		return false
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(6 * time.Second))
	if _, err := c.Write(dnsQuery("one.one.one.one")); err != nil {
		return false
	}
	buf := make([]byte, 512)
	n, err := c.Read(buf)
	return err == nil && n >= 12 && buf[0] == 0x42 && buf[1] == 0x4b
}

// dnsQuery is a minimal recursive A query with the fixed id 0x424b.
func dnsQuery(name string) []byte {
	q := []byte{0x42, 0x4b, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00}
	for _, label := range strings.Split(strings.TrimSuffix(name, "."), ".") {
		q = append(q, byte(len(label)))
		q = append(q, label...)
	}
	return append(q, 0x00, 0x00, 0x01, 0x00, 0x01)
}

// tunnelMTU keeps the stack's MTU inside what both OpenVPN framings carry without fragments.
func tunnelMTU(requested int) int {
	if requested >= 576 && requested <= 1500 {
		return requested
	}
	return 1400
}

func parseDNS(list []string) []netip.Addr {
	var outList []netip.Addr
	for _, s := range list {
		a, err := netip.ParseAddr(strings.TrimSpace(s))
		if err == nil && a.Is4() {
			outList = append(outList, a)
		}
	}
	if len(outList) == 0 {
		outList = []netip.Addr{netip.MustParseAddr("1.1.1.1"), netip.MustParseAddr("8.8.8.8")}
	}
	return outList
}

// coreLogger forwards the client library's warnings (and, when verbose, its info and debug
// lines) to stdout. Lines that could carry key material are dropped whole.
type coreLogger struct {
	emit    func(string, ...any)
	verbose bool
}

func (l *coreLogger) Debug(msg string) {
	if l.verbose {
		l.line("debug", msg)
	}
}
func (l *coreLogger) Debugf(f string, v ...any) {
	if l.verbose {
		l.line("debug", fmt.Sprintf(f, v...))
	}
}
func (l *coreLogger) Info(msg string) {
	if l.verbose {
		l.line("info", msg)
	}
}
func (l *coreLogger) Infof(f string, v ...any) {
	if l.verbose {
		l.line("info", fmt.Sprintf(f, v...))
	}
}
func (l *coreLogger) Warn(msg string)          { l.line("warn", msg) }
func (l *coreLogger) Warnf(f string, v ...any) { l.line("warn", fmt.Sprintf(f, v...)) }

func (l *coreLogger) line(level, msg string) {
	msg = oneLine(msg)
	if msg == "" || len(msg) > 300 {
		return
	}
	lower := strings.ToLower(msg)
	for _, secret := range []string{"password", "-----", "private", "username", "key=", "key local", "key remote", "hmac key", "cipher key"} {
		if strings.Contains(lower, secret) {
			return
		}
	}
	l.emit("%s %s", level, msg)
}

func oneLine(s string) string {
	return strings.TrimSpace(strings.NewReplacer("\r", " ", "\n", " ").Replace(s))
}

func contains(list []string, v string) bool {
	for _, s := range list {
		if s == v {
			return true
		}
	}
	return false
}

// watchParent ends the core when the app process that started it is gone, so a killed app
// never leaves a tunnel running on its own.
func watchParent(cancel context.CancelFunc) {
	parent := os.Getppid()
	for {
		time.Sleep(2 * time.Second)
		if os.Getppid() != parent {
			cancel()
			return
		}
	}
}

func joinHostPort(host string, port int) string {
	if strings.IndexByte(host, ':') >= 0 && !strings.HasPrefix(host, "[") {
		return "[" + host + "]:" + strconv.Itoa(port)
	}
	return host + ":" + strconv.Itoa(port)
}
