package main

import (
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"net/url"
	"strconv"
	"time"
)

// upstreamProxy is the SOCKS5 proxy Tor handed over in TOR_PT_PROXY, or nil to dial directly.
var upstreamProxy *url.URL

const upstreamDialTimeout = 20 * time.Second

func setUpstreamProxy(u *url.URL) error {
	if u.Scheme != "socks5" {
		return fmt.Errorf("proxy scheme %q is not supported (socks5 only)", u.Scheme)
	}
	if u.Host == "" {
		return errors.New("proxy address is empty")
	}
	upstreamProxy = u
	return nil
}

func dialTCP(addr string) (net.Conn, error) {
	if upstreamProxy == nil {
		return net.Dial("tcp", addr)
	}
	return socks5Dial(upstreamProxy, addr, upstreamDialTimeout)
}

// socks5Dial opens a CONNECT through a SOCKS5 proxy (RFC 1928), with username/password
// authentication (RFC 1929) when the proxy URL carries a user. Host names are sent as names.
func socks5Dial(proxy *url.URL, target string, timeout time.Duration) (net.Conn, error) {
	host, portText, err := net.SplitHostPort(target)
	if err != nil {
		return nil, err
	}
	port, err := strconv.Atoi(portText)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("bad port in %q", target)
	}
	conn, err := net.DialTimeout("tcp", proxy.Host, timeout)
	if err != nil {
		return nil, fmt.Errorf("proxy %s: %v", proxy.Host, err)
	}
	conn.SetDeadline(time.Now().Add(timeout))
	if err := socks5Handshake(conn, proxy, host, port); err != nil {
		conn.Close()
		return nil, err
	}
	conn.SetDeadline(time.Time{})
	return conn, nil
}

func socks5Handshake(conn net.Conn, proxy *url.URL, host string, port int) error {
	user := ""
	pass := ""
	if proxy.User != nil {
		user = proxy.User.Username()
		pass, _ = proxy.User.Password()
	}
	methods := []byte{0x00}
	if user != "" {
		methods = []byte{0x00, 0x02}
	}
	if _, err := conn.Write(append([]byte{0x05, byte(len(methods))}, methods...)); err != nil {
		return err
	}
	reply := make([]byte, 2)
	if _, err := io.ReadFull(conn, reply); err != nil {
		return fmt.Errorf("proxy greeting: %v", err)
	}
	if reply[0] != 0x05 {
		return errors.New("proxy is not SOCKS5")
	}
	switch reply[1] {
	case 0x00:
	case 0x02:
		if user == "" || len(user) > 255 || len(pass) > 255 {
			return errors.New("proxy wants a username")
		}
		auth := []byte{0x01, byte(len(user))}
		auth = append(auth, user...)
		auth = append(auth, byte(len(pass)))
		auth = append(auth, pass...)
		if _, err := conn.Write(auth); err != nil {
			return err
		}
		if _, err := io.ReadFull(conn, reply); err != nil {
			return fmt.Errorf("proxy auth: %v", err)
		}
		if reply[1] != 0x00 {
			return errors.New("proxy refused the username")
		}
	default:
		return errors.New("proxy offered no usable auth method")
	}
	req := []byte{0x05, 0x01, 0x00}
	if ip := net.ParseIP(host); ip != nil {
		if v4 := ip.To4(); v4 != nil {
			req = append(req, 0x01)
			req = append(req, v4...)
		} else {
			req = append(req, 0x04)
			req = append(req, ip.To16()...)
		}
	} else {
		if len(host) > 255 {
			return errors.New("host name too long")
		}
		req = append(req, 0x03, byte(len(host)))
		req = append(req, host...)
	}
	req = binary.BigEndian.AppendUint16(req, uint16(port))
	if _, err := conn.Write(req); err != nil {
		return err
	}
	head := make([]byte, 4)
	if _, err := io.ReadFull(conn, head); err != nil {
		return fmt.Errorf("proxy connect: %v", err)
	}
	if head[1] != 0x00 {
		return fmt.Errorf("proxy connect failed (code %d)", head[1])
	}
	var skip int
	switch head[3] {
	case 0x01:
		skip = 4
	case 0x04:
		skip = 16
	case 0x03:
		l := make([]byte, 1)
		if _, err := io.ReadFull(conn, l); err != nil {
			return err
		}
		skip = int(l[0])
	default:
		return errors.New("proxy sent a bad address type")
	}
	if _, err := io.ReadFull(conn, make([]byte, skip+2)); err != nil {
		return err
	}
	return nil
}
