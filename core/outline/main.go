// SPDX-License-Identifier: AGPL-3.0-only
//
// Blackdey Outline core: one Outline (Shadowsocks) access key, served to the app as a loopback
// SOCKS5 proxy. The app's TUN relay (hev / zeptun) carries the device traffic to that proxy,
// exactly like the other exec'd engines; no second VpnService.
//
// The Shadowsocks client itself is the upstream Outline SDK (Apache-2.0, see
// THIRD_PARTY_NOTICES.md), including its salt-prefix disguise; this file only wires its stream
// dialer to a SOCKS5 listener and reports progress on stdout, one line per event, for the app's
// live log:
//
//	listening <addr>          SOCKS5 is up
//	reach ok <ms>             a TCP connection to the server opened, in <ms>
//	reach failed <text>       the server did not accept a TCP connection
//	dial failed <text>        a connection through the server could not be opened (rate-limited)
//	error <text>              a fatal problem; the process exits non-zero after it
//
// The config file is JSON written by the app (never logged): see runConfig.
package main

import (
	"bufio"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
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

	"golang.getoutline.org/sdk/transport"
	"golang.getoutline.org/sdk/transport/shadowsocks"
)

// runConfig is what the app hands over. The server is already an IP: the app resolves it.
type runConfig struct {
	// Socks is the loopback address to listen on, e.g. "127.0.0.1:41234".
	Socks string `json:"socks"`
	// Server is the Shadowsocks server as ip:port or [ipv6]:port.
	Server string `json:"server"`
	// Cipher is the Shadowsocks AEAD method, e.g. "chacha20-ietf-poly1305".
	Cipher string `json:"cipher"`
	// Secret is the access key's password.
	Secret string `json:"secret"`
	// Prefix is the optional salt prefix of an Outline key (raw bytes, standard base64).
	Prefix string `json:"prefix"`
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
	// The file holds the access key's password: it is not needed after this point.
	_ = os.Remove(*path)

	s, err := start(cfg, emit)
	if err != nil {
		fail("%v", err)
	}
	emit("listening %s", s.ln.Addr().String())
	go reach(s.ctx, cfg.Server, emit)

	go watchParent(s.cancel)

	sig := make(chan os.Signal, 1)
	signal.Notify(sig, syscall.SIGTERM, syscall.SIGINT)
	select {
	case <-sig:
	case <-s.ctx.Done():
	}
	s.close()
}

// session is one running dialer and its SOCKS5 listener.
type session struct {
	ln     net.Listener
	ctx    context.Context
	cancel context.CancelFunc
}

func (s *session) close() {
	s.cancel()
	_ = s.ln.Close()
}

// newDialer builds the Outline SDK's Shadowsocks stream dialer for cfg.
func newDialer(cfg runConfig) (*shadowsocks.StreamDialer, error) {
	server, err := checkServer(cfg.Server)
	if err != nil {
		return nil, err
	}
	key, err := shadowsocks.NewEncryptionKey(cfg.Cipher, cfg.Secret)
	if err != nil {
		return nil, fmt.Errorf("access key refused by the Outline core: %w", err)
	}
	endpoint := &transport.TCPEndpoint{
		Address: server,
		Dialer:  net.Dialer{Timeout: 15 * time.Second, KeepAlive: 30 * time.Second},
	}
	d, err := shadowsocks.NewStreamDialer(endpoint, key)
	if err != nil {
		return nil, err
	}
	if cfg.Prefix != "" {
		prefix, err := base64.StdEncoding.DecodeString(cfg.Prefix)
		if err != nil {
			return nil, fmt.Errorf("prefix is not base64: %w", err)
		}
		if len(prefix) > key.SaltSize() {
			return nil, fmt.Errorf("prefix is %d bytes, longer than the %d-byte salt of %s", len(prefix), key.SaltSize(), cfg.Cipher)
		}
		d.SaltGenerator = shadowsocks.NewPrefixSaltGenerator(prefix)
	}
	return d, nil
}

// checkServer accepts ip:port only: the core has no system resolver on Android.
func checkServer(server string) (string, error) {
	ap, err := netip.ParseAddrPort(strings.TrimSpace(server))
	if err != nil {
		return "", fmt.Errorf("server is not ip:port: %w", err)
	}
	if ap.Port() == 0 {
		return "", errors.New("server port is 0")
	}
	return ap.String(), nil
}

// start brings the dialer and its SOCKS5 listener up. [log] gets the progress lines.
func start(cfg runConfig, log func(string, ...any)) (*session, error) {
	d, err := newDialer(cfg)
	if err != nil {
		return nil, err
	}
	var lastFail struct {
		sync.Mutex
		at time.Time
	}
	srv := &socksServer{dial: func(ctx context.Context, host string, port int) (netConn, error) {
		c, err := d.DialStream(ctx, joinHostPort(host, port))
		if err != nil {
			lastFail.Lock()
			if time.Since(lastFail.at) > 30*time.Second {
				lastFail.at = time.Now()
				log("dial failed %s", cleanErr(err))
			}
			lastFail.Unlock()
			return nil, err
		}
		if cfg.Verbose {
			log("debug dial %s", joinHostPort(host, port))
		}
		return c, nil
	}}
	ln, err := srv.listen(cfg.Socks)
	if err != nil {
		return nil, fmt.Errorf("socks listen %s: %w", cfg.Socks, err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	go srv.serve(ctx, ln)
	return &session{ln: ln, ctx: ctx, cancel: cancel}, nil
}

// reach opens one plain TCP connection to the server so the app can log whether the server
// accepts connections at all, before the first real request through it.
func reach(ctx context.Context, server string, emit func(string, ...any)) {
	started := time.Now()
	dctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	var d net.Dialer
	c, err := d.DialContext(dctx, "tcp", server)
	if err != nil {
		emit("reach failed %s", cleanErr(err))
		return
	}
	_ = c.Close()
	emit("reach ok %d", time.Since(started).Milliseconds())
}

// cleanErr keeps the reason and drops the address (server addresses stay out of the log).
func cleanErr(err error) string {
	var op *net.OpError
	if errors.As(err, &op) && op.Err != nil {
		return op.Op + ": " + op.Err.Error()
	}
	return err.Error()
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
	return net.JoinHostPort(strings.Trim(host, "[]"), strconv.Itoa(port))
}
