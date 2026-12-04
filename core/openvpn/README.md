# OpenVPN core

`libopenvpn.so` is the native core of the OpenVPN engine (engine 10). It is a small Go program,
not a JNI library: the app runs it from `nativeLibraryDir` as a child process, the same way it
runs the Amnezia and Outline cores.

- Client: [minivpn](https://github.com/ooni/minivpn) (GPL-3.0), an OpenVPN client in Go: TLS
  control channel (uTLS), key-method 2, data channel AES-128/192/256-CBC with HMAC
  SHA1/SHA256/SHA512 or AES-GCM, TCP and UDP. A pared-down copy of tag `v0.0.7` with three small
  fixes lives in `minivpn/` (see `minivpn/PATCHES.md`); it is what makes VPN Gate servers
  (SoftEther's OpenVPN mode) carry traffic.
- Stack: wireguard-go's `tun/netstack` (gVisor), a userspace TCP/IP stack on the address the
  server pushes, so no TUN device or root is needed. IP packets are pumped between it and the
  OpenVPN data channel.
- Front: `socks.go`, a loopback SOCKS5 server (no auth, CONNECT only), the same as the Amnezia
  core's. The app's TUN relay (hev-socks5-tunnel / zeptun) and the Iran split dial it. UDP
  ASSOCIATE is refused, so the relay runs with UDP off and QUIC apps fall back to TCP.
- Input: `-config <file>`, JSON written by the app (`OpenVpnProfile.runtimeJson`): SOCKS address,
  server IP, port, proto, cipher, auth, compression framing and the inline PEM blocks (and
  username/password when the profile has them). The core deletes the file once read and never
  prints it; library lines that could carry key material are dropped.
- Output: one line per event on stdout (`connecting`, `handshake ok <ms>`, `tunnel <ip> mtu <n>`,
  `listening <addr>`, `keepalive failed <n>`, `keepalive ok`, `closed`, `error <text>`), read by
  `OpenVpnCore` into the live log under `[OPENVPN]`. SOCKS5 is only served after the handshake.
- Keepalive: a small DNS query through the tunnel every 20 s, besides the answered server pings.
- It exits on SIGTERM, when the tunnel ends, or when its parent process is gone.

Not supported (the app's profile parser refuses them with the reason): `tls-auth`, `tls-crypt`,
`tls-crypt-v2`, real compression (only the no-compression framings), `pkcs12`, files referenced
by path. No renegotiation: when the server renegotiates keys (`reneg-sec`, usually one hour) the
tunnel ends and the app's watchdog reconnects.

## Build

```sh
core/openvpn/build-android.sh                 # arm64-v8a and armeabi-v7a into app/src/main/jniLibs
core/openvpn/build-android.sh arm64-v8a       # one ABI
```

Needs Go 1.25+. arm64 links without the NDK; armeabi-v7a needs NDK 26.3.11579264 (Go links
android/arm externally). CI builds it in `.github/workflows/build.yml` before assembling the APK.
The binary is not committed.

## Test

```sh
cd core/openvpn && go test ./...
```

Unit tests cover the run-config checks and the keepalive query. A live run against VPN Gate
relays (`go build`, then a run config made from a row of `app/src/main/assets/vpngate/servers.csv`)
completed the handshake and fetched `https://www.cloudflare.com/cdn-cgi/trace` through the SOCKS5
with a JP exit; that is a desktop run, not a phone.
