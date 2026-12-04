// SPDX-License-Identifier: AGPL-3.0-only

package main

import (
	"strings"
	"testing"

	"github.com/ooni/minivpn/pkg/config"
)

const pem = "-----BEGIN CERTIFICATE-----\nAA==\n-----END CERTIFICATE-----\n"

func base() runConfig {
	return runConfig{Remote: "203.0.113.5", Port: 443, Proto: "tcp", CA: pem, Cert: pem, Key: pem}
}

func TestOptionsDefaultsAndMapping(t *testing.T) {
	o, err := options(base())
	if err != nil {
		t.Fatal(err)
	}
	if o.Proto != config.ProtoTCP || o.Cipher != "AES-128-CBC" || o.Auth != "SHA1" || o.Port != "443" {
		t.Fatalf("unexpected options %+v", o)
	}
	// No compression line means no compression framing and nothing in the options string.
	if o.Compress != "" || strings.Contains(o.ServerOptionsString(), "compress") {
		t.Fatalf("compression should be off: %q", o.ServerOptionsString())
	}
	c := base()
	c.Compress = "lzo-no"
	c.Proto = "udp"
	c.Cipher = "aes-256-gcm"
	o, err = options(c)
	if err != nil || o.Compress != config.CompressionLZONo || o.Proto != config.ProtoUDP || o.Cipher != "AES-256-GCM" {
		t.Fatalf("mapping failed: %+v %v", o, err)
	}
}

func TestOptionsRefusals(t *testing.T) {
	cases := map[string]func(*runConfig){
		"hostname":    func(c *runConfig) { c.Remote = "vpn.example.org" },
		"port":        func(c *runConfig) { c.Port = 0 },
		"proto":       func(c *runConfig) { c.Proto = "sctp" },
		"cipher":      func(c *runConfig) { c.Cipher = "BF-CBC" },
		"auth":        func(c *runConfig) { c.Auth = "MD5" },
		"compression": func(c *runConfig) { c.Compress = "lz4-v2" },
		"no ca":       func(c *runConfig) { c.CA = "" },
		"no auth":     func(c *runConfig) { c.Cert, c.Key = "", "" },
	}
	for name, mutate := range cases {
		c := base()
		mutate(&c)
		if _, err := options(c); err == nil {
			t.Errorf("%s: accepted", name)
		}
	}
	c := base()
	c.Cert, c.Key, c.User, c.Pass = "", "", "u", "p"
	if _, err := options(c); err != nil {
		t.Errorf("user/pass refused: %v", err)
	}
}

func TestDNSQueryShape(t *testing.T) {
	q := dnsQuery("one.one.one.one")
	if len(q) != 12+17+4 || q[0] != 0x42 || q[1] != 0x4b || q[12] != 3 {
		t.Fatalf("bad query % x", q)
	}
}
