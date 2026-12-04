// SPDX-License-Identifier: AGPL-3.0-only
//
// Blackdey Amnezia core: one AmneziaWG tunnel on a userspace network stack, served to the app
// as a loopback SOCKS5 proxy. The app's TUN relay (hev / zeptun) carries the device traffic to
// that proxy, exactly like the other exec'd engines; no second VpnService and no kernel module.
//
// The tunnel itself is upstream amneziawg-go (MIT, see THIRD_PARTY_NOTICES.md); this file only
// wires its device and netstack packages to a SOCKS5 listener and reports progress on stdout,
// one line per event, for the app's live log:
//
//	listening <addr>          SOCKS5 is up
//	handshake ok <ms>         first completed handshake, ms after start
//	handshake stale <s>       no fresh handshake for <s> seconds while running
//	error <text>              a fatal problem; the process exits non-zero after it
//
// The config file is JSON written by the app (never logged): see runConfig.
package main

import (
	"bufio"
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"net"
	"net/netip"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun/netstack"
)

// runConfig is what the app hands over. Keys in Uapi are already hex, endpoint already an IP.
type runConfig struct {
	// Socks is the loopback address to listen on, e.g. "127.0.0.1:41234".
	Socks string `json:"socks"`
	// Addresses are the interface addresses, with or without a prefix.
	Addresses []string `json:"addresses"`
	// DNS servers used inside the tunnel for host names the SOCKS clients send.
	DNS []string `json:"dns"`
	MTU int      `json:"mtu"`
	// Uapi is the device configuration in the WireGuard cross-platform UAPI text form,
	// including the AmneziaWG keys (jc, jmin, jmax, s1..s4, h1..h4, i1..i5).
	Uapi string `json:"uapi"`
	// Verbose turns on the core's debug lines.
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
	// The file holds the private key: it is not needed after this point.
	_ = os.Remove(*path)

	s, err := start(cfg, emit)
	if err != nil {
		fail("%v", err)
	}
	emit("listening %s", s.ln.Addr().String())

	go watchParent(s.cancel)

	sig := make(chan os.Signal, 1)
	signal.Notify(sig, syscall.SIGTERM, syscall.SIGINT)
	select {
	case <-sig:
	case <-s.ctx.Done():
	case <-s.dev.Wait():
	}
	s.close()
}

// session is one running tunnel and its SOCKS5 listener.
type session struct {
	dev    *device.Device
	ln     net.Listener
	ctx    context.Context
	cancel context.CancelFunc
}

func (s *session) close() {
	s.cancel()
	_ = s.ln.Close()
	s.dev.Close()
}

// start brings the tunnel and its SOCKS5 listener up. [log] gets the progress lines.
func start(cfg runConfig, log func(string, ...any)) (*session, error) {
	locals, err := parseAddrs(cfg.Addresses, true)
	if err != nil || len(locals) == 0 {
		return nil, fmt.Errorf("no usable interface address")
	}
	dns, _ := parseAddrs(cfg.DNS, false)
	if len(dns) == 0 {
		dns = []netip.Addr{netip.MustParseAddr("1.1.1.1"), netip.MustParseAddr("8.8.8.8")}
	}
	mtu := cfg.MTU
	if mtu < 576 || mtu > 1500 {
		mtu = 1280
	}

	tunDev, tnet, err := netstack.CreateNetTUN(locals, dns, mtu)
	if err != nil {
		return nil, fmt.Errorf("netstack: %w", err)
	}
	logger := &device.Logger{
		Verbosef: device.DiscardLogf,
		Errorf:   func(f string, a ...any) { log("core "+f, a...) },
	}
	if cfg.Verbose {
		logger.Verbosef = func(f string, a ...any) { log("debug "+f, a...) }
	}
	dev := device.NewDevice(tunDev, conn.NewDefaultBind(), logger)
	if err := dev.IpcSet(cfg.Uapi); err != nil {
		dev.Close()
		return nil, fmt.Errorf("config refused by the AmneziaWG core: %w", err)
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		return nil, fmt.Errorf("device up: %w", err)
	}

	hasV6 := false
	for _, a := range locals {
		if a.Is6() {
			hasV6 = true
		}
	}
	srv := &socksServer{dial: func(ctx context.Context, host string, port int) (netConn, error) {
		network := "tcp4"
		if hasV6 {
			network = "tcp"
		}
		return tnet.DialContext(ctx, network, joinHostPort(host, port))
	}}
	ln, err := srv.listen(cfg.Socks)
	if err != nil {
		dev.Close()
		return nil, fmt.Errorf("socks listen %s: %w", cfg.Socks, err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	go srv.serve(ctx, ln)
	go watchHandshake(ctx, dev, time.Now(), log)
	return &session{dev: dev, ln: ln, ctx: ctx, cancel: cancel}, nil
}

// parseAddrs reads "10.8.0.2/32", "fd00::2", "1.1.1.1"; prefixes are dropped.
func parseAddrs(list []string, keepV6 bool) ([]netip.Addr, error) {
	var outList []netip.Addr
	var firstErr error
	for _, s := range list {
		s = strings.TrimSpace(s)
		if s == "" {
			continue
		}
		if i := strings.IndexByte(s, '/'); i >= 0 {
			s = s[:i]
		}
		a, err := netip.ParseAddr(s)
		if err != nil {
			if firstErr == nil {
				firstErr = err
			}
			continue
		}
		if a.Is6() && !keepV6 && !a.Is4In6() {
			// DNS over IPv6 inside the tunnel is skipped; the v4 resolvers answer AAAA too.
			continue
		}
		outList = append(outList, a.Unmap())
	}
	if len(outList) == 0 && firstErr != nil {
		return nil, firstErr
	}
	return outList, nil
}

// watchHandshake reports the first handshake and, later, a handshake that went stale.
func watchHandshake(ctx context.Context, dev *device.Device, started time.Time, emit func(string, ...any)) {
	seen := false
	stale := false
	tick := time.NewTicker(250 * time.Millisecond)
	defer tick.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
		last := lastHandshake(dev)
		if last.IsZero() {
			continue
		}
		if !seen {
			seen = true
			emit("handshake ok %d", time.Since(started).Milliseconds())
			tick.Reset(10 * time.Second)
			continue
		}
		age := time.Since(last)
		// WireGuard rekeys every 2 minutes while traffic flows; 3 minutes means it stopped.
		if age > 180*time.Second && !stale {
			stale = true
			emit("handshake stale %d", int(age.Seconds()))
		} else if age <= 180*time.Second && stale {
			stale = false
			emit("handshake ok %d", time.Since(started).Milliseconds())
		}
	}
}

func lastHandshake(dev *device.Device) time.Time {
	state, err := dev.IpcGet()
	if err != nil {
		return time.Time{}
	}
	var sec, nsec int64
	for _, line := range strings.Split(state, "\n") {
		k, v, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		switch k {
		case "last_handshake_time_sec":
			sec, _ = strconv.ParseInt(v, 10, 64)
		case "last_handshake_time_nsec":
			nsec, _ = strconv.ParseInt(v, 10, 64)
		}
	}
	if sec == 0 && nsec == 0 {
		return time.Time{}
	}
	return time.Unix(sec, nsec)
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
