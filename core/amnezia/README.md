# Amnezia core

`libamnezia.so` is the native core of the Amnezia engine (engine 8). It is a small Go program,
not a JNI library: the app runs it from `nativeLibraryDir` as a child process, the same way it
runs the Geph and Firefox VPN cores.

- Tunnel: upstream [amneziawg-go](https://github.com/amnezia-vpn/amneziawg-go) (MIT), unmodified,
  pinned in `go.mod` / `go.sum` to `v3.1.20261116`. Its `device` package runs AmneziaWG (junk
  packets Jc/Jmin/Jmax, padding S1..S4, header ranges H1..H4, signature packets I1..I5) and its
  `tun/netstack` package (gVisor) gives it a userspace TCP/IP stack, so no TUN device or root is
  needed.
- Front: `socks.go`, a loopback SOCKS5 server (no auth, CONNECT only). The app's TUN relay
  (hev-socks5-tunnel / zeptun) and the Iran split dial it. UDP ASSOCIATE is refused, so the relay
  runs with UDP off and QUIC apps fall back to TCP.
- Input: `-config <file>`, JSON written by the app (`AmneziaConfig.runtimeJson`): SOCKS address,
  interface addresses, DNS, MTU and the device in UAPI form with hex keys. The core deletes the
  file once read (it holds the private key) and never prints it.
- Output: one line per event on stdout (`listening`, `handshake ok <ms>`, `handshake stale <s>`,
  `error <text>`), read by `AmneziaCore` into the live log under `[AMNEZIA]`.
- It exits on SIGTERM, when the tunnel device closes, or when its parent process is gone.

## Build

```sh
core/amnezia/build-android.sh                 # arm64-v8a and armeabi-v7a into app/src/main/jniLibs
core/amnezia/build-android.sh arm64-v8a       # one ABI
```

Needs Go 1.25+. arm64 links without the NDK; armeabi-v7a needs NDK 26.3.11579264 (Go links
android/arm externally). CI builds it in `.github/workflows/build.yml` before assembling the APK.
The binary is not committed.

## Test

```sh
cd core/amnezia && go test ./...
```

`TestTunnelThroughSocks` brings up a second amneziawg-go peer with the same obfuscation and an
HTTP server inside its own userspace stack, then fetches a page through the core's SOCKS5 over
loopback UDP. It proves the obfuscated handshake and the SOCKS path, not a real network.
