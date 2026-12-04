package main

import (
	"bytes"
	"io"
	"net"
	"net/url"
	"strconv"
	"testing"
	"time"
)

// A one-shot SOCKS5 server on loopback that records the CONNECT target and then echoes.
func fakeSocks(t *testing.T, wantAuth bool) (string, chan string) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	got := make(chan string, 1)
	go func() {
		defer ln.Close()
		c, err := ln.Accept()
		if err != nil {
			return
		}
		defer c.Close()
		h := make([]byte, 2)
		io.ReadFull(c, h)
		m := make([]byte, h[1])
		io.ReadFull(c, m)
		if wantAuth {
			c.Write([]byte{5, 2})
			v := make([]byte, 2)
			io.ReadFull(c, v)
			u := make([]byte, v[1])
			io.ReadFull(c, u)
			pl := make([]byte, 1)
			io.ReadFull(c, pl)
			p := make([]byte, pl[0])
			io.ReadFull(c, p)
			c.Write([]byte{1, 0})
		} else {
			c.Write([]byte{5, 0})
		}
		r := make([]byte, 4)
		io.ReadFull(c, r)
		var host string
		switch r[3] {
		case 3:
			l := make([]byte, 1)
			io.ReadFull(c, l)
			b := make([]byte, l[0])
			io.ReadFull(c, b)
			host = string(b)
		case 1:
			b := make([]byte, 4)
			io.ReadFull(c, b)
			host = net.IP(b).String()
		}
		pb := make([]byte, 2)
		io.ReadFull(c, pb)
		got <- net.JoinHostPort(host, strconv.Itoa(int(pb[0])<<8|int(pb[1])))
		c.Write([]byte{5, 0, 0, 1, 127, 0, 0, 1, 0, 80})
		io.Copy(c, c)
	}()
	return ln.Addr().String(), got
}

func TestSocks5DialSendsHostName(t *testing.T) {
	addr, got := fakeSocks(t, false)
	u, _ := url.Parse("socks5://" + addr)
	conn, err := socks5Dial(u, "bridge.example.com:443", 5*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	if g := <-got; g != "bridge.example.com:443" {
		t.Fatalf("target = %q", g)
	}
	conn.Write([]byte("ping"))
	buf := make([]byte, 4)
	io.ReadFull(conn, buf)
	if !bytes.Equal(buf, []byte("ping")) {
		t.Fatalf("echo = %q", buf)
	}
}

func TestSocks5DialWithAuthAndIp(t *testing.T) {
	addr, got := fakeSocks(t, true)
	u, _ := url.Parse("socks5://user:secret@" + addr)
	conn, err := socks5Dial(u, "192.0.2.7:8443", 5*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	conn.Close()
	if g := <-got; g != "192.0.2.7:8443" {
		t.Fatalf("target = %q", g)
	}
}

func TestOnlySocks5IsAccepted(t *testing.T) {
	u, _ := url.Parse("http://127.0.0.1:8080")
	if setUpstreamProxy(u) == nil {
		t.Fatal("http proxy accepted")
	}
	upstreamProxy = nil
}
