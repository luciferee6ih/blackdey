// SPDX-License-Identifier: AGPL-3.0-only

package main

import (
	"context"
	"encoding/binary"
	"io"
	"net"
	"sync"
	"time"
)

// netConn is what a dial through the tunnel returns.
type netConn = net.Conn

// socksServer is a minimal SOCKS5 server (RFC 1928): no authentication, CONNECT only. It
// listens on loopback for the app's TUN relay and the Iran split; UDP ASSOCIATE is refused
// with "command not supported", so the relay runs with UDP off and QUIC apps fall back to TCP.
type socksServer struct {
	dial func(ctx context.Context, host string, port int) (netConn, error)
}

const (
	socksVersion       = 5
	cmdConnect         = 1
	atypIPv4           = 1
	atypDomain         = 3
	atypIPv6           = 4
	repSucceeded       = 0
	repGeneralFailure  = 1
	repHostUnreachable = 4
	repCmdUnsupported  = 7
	repAtypUnsupported = 8
	handshakeTimeout   = 10 * time.Second
	dialTimeout        = 20 * time.Second
)

func (s *socksServer) listen(addr string) (net.Listener, error) {
	return net.Listen("tcp", addr)
}

func (s *socksServer) serve(ctx context.Context, ln net.Listener) {
	for {
		c, err := ln.Accept()
		if err != nil {
			if ctx.Err() != nil {
				return
			}
			if ne, ok := err.(net.Error); ok && ne.Timeout() {
				continue
			}
			return
		}
		go s.handle(ctx, c)
	}
}

func (s *socksServer) handle(ctx context.Context, c net.Conn) {
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(handshakeTimeout))

	// Greeting: VER NMETHODS METHODS...
	head := make([]byte, 2)
	if _, err := io.ReadFull(c, head); err != nil || head[0] != socksVersion {
		return
	}
	methods := make([]byte, int(head[1]))
	if _, err := io.ReadFull(c, methods); err != nil {
		return
	}
	noAuth := false
	for _, m := range methods {
		if m == 0 {
			noAuth = true
		}
	}
	if !noAuth {
		_, _ = c.Write([]byte{socksVersion, 0xFF})
		return
	}
	if _, err := c.Write([]byte{socksVersion, 0}); err != nil {
		return
	}

	// Request: VER CMD RSV ATYP DST.ADDR DST.PORT
	req := make([]byte, 4)
	if _, err := io.ReadFull(c, req); err != nil || req[0] != socksVersion {
		return
	}
	var host string
	switch req[3] {
	case atypIPv4:
		b := make([]byte, 4)
		if _, err := io.ReadFull(c, b); err != nil {
			return
		}
		host = net.IP(b).String()
	case atypIPv6:
		b := make([]byte, 16)
		if _, err := io.ReadFull(c, b); err != nil {
			return
		}
		host = net.IP(b).String()
	case atypDomain:
		n := make([]byte, 1)
		if _, err := io.ReadFull(c, n); err != nil {
			return
		}
		b := make([]byte, int(n[0]))
		if _, err := io.ReadFull(c, b); err != nil {
			return
		}
		host = string(b)
	default:
		reply(c, repAtypUnsupported)
		return
	}
	pb := make([]byte, 2)
	if _, err := io.ReadFull(c, pb); err != nil {
		return
	}
	port := int(binary.BigEndian.Uint16(pb))
	if req[1] != cmdConnect {
		reply(c, repCmdUnsupported)
		return
	}

	dctx, cancel := context.WithTimeout(ctx, dialTimeout)
	upstream, err := s.dial(dctx, host, port)
	cancel()
	if err != nil {
		reply(c, repHostUnreachable)
		return
	}
	defer upstream.Close()
	if !reply(c, repSucceeded) {
		return
	}
	_ = c.SetDeadline(time.Time{})
	pipe(c, upstream)
}

// reply sends a SOCKS5 reply with a zero IPv4 bind address.
func reply(c net.Conn, code byte) bool {
	_, err := c.Write([]byte{socksVersion, code, 0, atypIPv4, 0, 0, 0, 0, 0, 0})
	return err == nil
}

// pipe copies both ways until either side ends, then closes both.
func pipe(a, b net.Conn) {
	var wg sync.WaitGroup
	wg.Add(2)
	cp := func(dst, src net.Conn) {
		defer wg.Done()
		buf := make([]byte, 32*1024)
		_, _ = io.CopyBuffer(dst, src, buf)
		if cw, ok := dst.(interface{ CloseWrite() error }); ok {
			_ = cw.CloseWrite()
		} else {
			_ = dst.Close()
		}
	}
	go cp(a, b)
	go cp(b, a)
	wg.Wait()
}
