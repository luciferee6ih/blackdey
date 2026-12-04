// SPDX-License-Identifier: AGPL-3.0-only

package main

import (
	"bufio"
	"bytes"
	"encoding/base64"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/shadowsocks/go-shadowsocks2/socks"
	"golang.getoutline.org/sdk/transport/shadowsocks"
)

const (
	testCipher = "chacha20-ietf-poly1305"
	testSecret = "test-only-secret"
)

// testServer is a minimal Shadowsocks server on loopback (the SDK's own reader and writer), so
// the test proves the access key, the salt prefix and the SOCKS path without a real network.
type testServer struct {
	ln       net.Listener
	mu       sync.Mutex
	salts    [][]byte
	accepted int
}

func newTestServer(t *testing.T, secret string) *testServer {
	t.Helper()
	key, err := shadowsocks.NewEncryptionKey(testCipher, secret)
	if err != nil {
		t.Fatal(err)
	}
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	s := &testServer{ln: ln}
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go s.handle(c, key)
		}
	}()
	t.Cleanup(func() { ln.Close() })
	return s
}

func (s *testServer) handle(c net.Conn, key *shadowsocks.EncryptionKey) {
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(10 * time.Second))
	salt := make([]byte, key.SaltSize())
	if _, err := io.ReadFull(c, salt); err != nil {
		return
	}
	s.mu.Lock()
	s.accepted++
	s.salts = append(s.salts, append([]byte(nil), salt...))
	s.mu.Unlock()
	r := shadowsocks.NewReader(io.MultiReader(bytes.NewReader(salt), c), key)
	tgt, err := socks.ReadAddr(r)
	if err != nil {
		return // wrong key: the first chunk does not decrypt
	}
	up, err := net.Dial("tcp", tgt.String())
	if err != nil {
		return
	}
	defer up.Close()
	_ = c.SetDeadline(time.Time{})
	w := shadowsocks.NewWriter(c, key)
	done := make(chan struct{})
	go func() { _, _ = io.Copy(up, r); close(done) }()
	_, _ = io.Copy(w, up)
	<-done
}

func httpTarget(t *testing.T) string {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	go http.Serve(ln, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { io.WriteString(w, "through-the-tunnel") }))
	t.Cleanup(func() { ln.Close() })
	return ln.Addr().String()
}

func startCore(t *testing.T, cfg runConfig) (*session, chan string) {
	t.Helper()
	lines := make(chan string, 32)
	cfg.Socks = "127.0.0.1:0"
	s, err := start(cfg, func(f string, a ...any) {
		select {
		case lines <- strings.TrimSpace(sprintf(f, a...)):
		default:
		}
	})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(s.close)
	return s, lines
}

func fetch(socksAddr, target string) (string, error) {
	proxy, _ := url.Parse("socks5://" + socksAddr)
	client := &http.Client{Transport: &http.Transport{Proxy: http.ProxyURL(proxy)}, Timeout: 10 * time.Second}
	resp, err := client.Get("http://" + target + "/")
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	b, err := io.ReadAll(resp.Body)
	return string(b), err
}

// TestTunnelThroughSocks fetches a page through the core's SOCKS5 and a Shadowsocks server.
func TestTunnelThroughSocks(t *testing.T) {
	srv := newTestServer(t, testSecret)
	target := httpTarget(t)
	s, lines := startCore(t, runConfig{Server: srv.ln.Addr().String(), Cipher: testCipher, Secret: testSecret})
	go reach(s.ctx, srv.ln.Addr().String(), func(f string, a ...any) { lines <- sprintf(f, a...) })
	body, err := fetch(s.ln.Addr().String(), target)
	if err != nil || body != "through-the-tunnel" {
		t.Fatalf("fetch through the core: %q %v", body, err)
	}
	if !waitLine(lines, "reach ok") {
		t.Fatal("no reach line")
	}
}

// TestSaltPrefix checks every salt the server sees starts with the key's prefix.
func TestSaltPrefix(t *testing.T) {
	srv := newTestServer(t, testSecret)
	target := httpTarget(t)
	prefix := []byte{0x16, 0x03, 0x01, 0x00, 0xa8, 0x01, 0x01}
	s, _ := startCore(t, runConfig{
		Server: srv.ln.Addr().String(), Cipher: testCipher, Secret: testSecret,
		Prefix: base64.StdEncoding.EncodeToString(prefix),
	})
	for i := 0; i < 3; i++ {
		if body, err := fetch(s.ln.Addr().String(), target); err != nil || body != "through-the-tunnel" {
			t.Fatalf("fetch %d: %q %v", i, body, err)
		}
	}
	srv.mu.Lock()
	defer srv.mu.Unlock()
	if len(srv.salts) == 0 {
		t.Fatal("server saw no connection")
	}
	for _, salt := range srv.salts {
		if !bytes.HasPrefix(salt, prefix) {
			t.Fatalf("salt %x does not start with the prefix", salt)
		}
	}
}

// TestWrongSecretCarriesNothing: a key the server does not know gives no answer.
func TestWrongSecretCarriesNothing(t *testing.T) {
	srv := newTestServer(t, "the-server-secret")
	target := httpTarget(t)
	s, _ := startCore(t, runConfig{Server: srv.ln.Addr().String(), Cipher: testCipher, Secret: "another-secret"})
	if body, err := fetch(s.ln.Addr().String(), target); err == nil && body == "through-the-tunnel" {
		t.Fatal("a wrong secret must not carry traffic")
	}
}

func TestUdpAssociateRefused(t *testing.T) {
	srv := newTestServer(t, testSecret)
	s, _ := startCore(t, runConfig{Server: srv.ln.Addr().String(), Cipher: testCipher, Secret: testSecret})
	c, err := net.Dial("tcp", s.ln.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	_, _ = c.Write([]byte{5, 1, 0})
	r := bufio.NewReader(c)
	greet := make([]byte, 2)
	if _, err := io.ReadFull(r, greet); err != nil || greet[1] != 0 {
		t.Fatalf("greeting: %v %v", greet, err)
	}
	_, _ = c.Write([]byte{5, 3, 0, 1, 0, 0, 0, 0, 0, 0})
	rep := make([]byte, 10)
	if _, err := io.ReadFull(r, rep); err != nil || rep[1] != repCmdUnsupported {
		t.Fatalf("UDP ASSOCIATE must be refused: %v %v", rep, err)
	}
}

func TestConfigRefused(t *testing.T) {
	cases := []runConfig{
		{Server: "vpn.example.com:443", Cipher: testCipher, Secret: "x"},                                                              // not an IP
		{Server: "203.0.113.7:8388", Cipher: "rc4-md5", Secret: "x"},                                                                  // not AEAD
		{Server: "203.0.113.7:8388", Cipher: "aes-128-gcm", Secret: "x", Prefix: base64.StdEncoding.EncodeToString(make([]byte, 17))}, // prefix > salt
		{Server: "203.0.113.7:8388", Cipher: testCipher, Secret: "x", Prefix: "%%%"},                                                  // not base64
	}
	for i, c := range cases {
		c.Socks = "127.0.0.1:0"
		if s, err := start(c, func(string, ...any) {}); err == nil {
			s.close()
			t.Fatalf("case %d must be refused", i)
		}
	}
}

func TestReachFailed(t *testing.T) {
	ln, _ := net.Listen("tcp", "127.0.0.1:0")
	addr := ln.Addr().String()
	ln.Close()
	lines := make(chan string, 4)
	reach(t.Context(), addr, func(f string, a ...any) { lines <- sprintf(f, a...) })
	if l := <-lines; !strings.HasPrefix(l, "reach failed") || strings.Contains(l, "127.0.0.1") {
		t.Fatalf("reach line %q must fail without the address", l)
	}
}

func waitLine(lines chan string, prefix string) bool {
	deadline := time.After(5 * time.Second)
	for {
		select {
		case l := <-lines:
			if strings.HasPrefix(l, prefix) {
				return true
			}
		case <-deadline:
			return false
		}
	}
}
func sprintf(f string, a ...any) string { return fmt.Sprintf(f, a...) }
