// SPDX-License-Identifier: AGPL-3.0-only

package main

import (
	"bufio"
	"crypto/rand"
	"encoding/hex"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"strings"
	"testing"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun/netstack"
	"golang.org/x/crypto/curve25519"
)

func keyPair(t *testing.T) (priv, pub string) {
	t.Helper()
	var k [32]byte
	if _, err := rand.Read(k[:]); err != nil {
		t.Fatal(err)
	}
	k[0] &= 248
	k[31] = (k[31] & 127) | 64
	p, err := curve25519.X25519(k[:], curve25519.Basepoint)
	if err != nil {
		t.Fatal(err)
	}
	return hex.EncodeToString(k[:]), hex.EncodeToString(p)
}

func freeUDPPort(t *testing.T) int {
	t.Helper()
	c, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	return c.LocalAddr().(*net.UDPAddr).Port
}

// The same obfuscation on both ends, as an AmneziaWG server hands out.
const obfuscation = "jc=4\njmin=40\njmax=70\ns1=37\ns2=91\nh1=1234567891\nh2=1234567892\nh3=1234567893\nh4=1234567894\n"

// TestTunnelThroughSocks brings up an AmneziaWG peer with an HTTP server inside its own
// userspace stack, then the client core with its SOCKS5 listener, and fetches a page through it.
func TestTunnelThroughSocks(t *testing.T) {
	serverPriv, serverPub := keyPair(t)
	clientPriv, clientPub := keyPair(t)
	port := freeUDPPort(t)

	// Peer side.
	stun, snet, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr("10.77.0.1")}, nil, 1280)
	if err != nil {
		t.Fatal(err)
	}
	sdev := device.NewDevice(stun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, "peer "))
	defer sdev.Close()
	if err := sdev.IpcSet(fmt.Sprintf("private_key=%s\nlisten_port=%d\n%spublic_key=%s\nallowed_ip=10.77.0.2/32\n",
		serverPriv, port, obfuscation, clientPub)); err != nil {
		t.Fatal(err)
	}
	if err := sdev.Up(); err != nil {
		t.Fatal(err)
	}
	hl, err := snet.ListenTCP(&net.TCPAddr{Port: 80})
	if err != nil {
		t.Fatal(err)
	}
	go http.Serve(hl, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { io.WriteString(w, "through-the-tunnel") }))

	// Client side: what the app hands the core.
	lines := make(chan string, 16)
	s, err := start(runConfig{
		Socks:     "127.0.0.1:0",
		Addresses: []string{"10.77.0.2/32"},
		DNS:       []string{"10.77.0.1"},
		MTU:       1280,
		Uapi: fmt.Sprintf("private_key=%s\n%spublic_key=%s\nendpoint=127.0.0.1:%d\nallowed_ip=0.0.0.0/0\npersistent_keepalive_interval=25\n",
			clientPriv, obfuscation, serverPub, port),
	}, func(f string, a ...any) { lines <- fmt.Sprintf(f, a...) })
	if err != nil {
		t.Fatal(err)
	}
	defer s.close()

	c, err := net.DialTimeout("tcp", s.ln.Addr().String(), 5*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(20 * time.Second))
	// Greeting, then CONNECT 10.77.0.1:80.
	if _, err := c.Write([]byte{5, 1, 0}); err != nil {
		t.Fatal(err)
	}
	g := make([]byte, 2)
	if _, err := io.ReadFull(c, g); err != nil || g[1] != 0 {
		t.Fatalf("greeting: %v %v", g, err)
	}
	if _, err := c.Write([]byte{5, 1, 0, 1, 10, 77, 0, 1, 0, 80}); err != nil {
		t.Fatal(err)
	}
	r := make([]byte, 10)
	if _, err := io.ReadFull(c, r); err != nil || r[1] != 0 {
		t.Fatalf("connect reply: %v %v", r, err)
	}
	io.WriteString(c, "GET / HTTP/1.0\r\nHost: 10.77.0.1\r\n\r\n")
	body, _ := io.ReadAll(bufio.NewReader(c))
	if !strings.Contains(string(body), "through-the-tunnel") {
		t.Fatalf("unexpected response: %q", body)
	}

	deadline := time.After(5 * time.Second)
	for {
		select {
		case l := <-lines:
			if strings.HasPrefix(l, "handshake ok") {
				return
			}
		case <-deadline:
			t.Fatal("no handshake line")
		}
	}
}

// A UDP ASSOCIATE is refused, so the relay must run with UDP off.
func TestUdpAssociateRefused(t *testing.T) {
	srv := &socksServer{dial: nil}
	ln, err := srv.listen("127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go func() {
		c, _ := ln.Accept()
		srv.handle(t.Context(), c)
	}()
	c, err := net.Dial("tcp", ln.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	c.Write([]byte{5, 1, 0})
	g := make([]byte, 2)
	io.ReadFull(c, g)
	c.Write([]byte{5, 3, 0, 1, 0, 0, 0, 0, 0, 0})
	r := make([]byte, 10)
	if _, err := io.ReadFull(c, r); err != nil || r[1] != repCmdUnsupported {
		t.Fatalf("reply: %v %v", r, err)
	}
}
