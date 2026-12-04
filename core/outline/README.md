# Outline core

`liboutline.so` is the native core of the Outline engine (engine 9). It is a small Go program,
not a JNI library: the app runs it from `nativeLibraryDir` as a child process, the same way it
runs the Amnezia, Geph and Firefox VPN cores.

- Client: the upstream [Outline SDK](https://github.com/OutlineFoundation/outline-sdk)
  (Apache-2.0, module `golang.getoutline.org/sdk`, formerly `github.com/Jigsaw-Code/outline-sdk`),
  unmodified, pinned in `go.mod` / `go.sum` to `v0.1.0`. Its `transport/shadowsocks` package is
  the Shadowsocks AEAD client the Outline apps use (chacha20-ietf-poly1305, aes-128/192/256-gcm),
  including the salt prefix of Outline keys (`prefix=`).
- Front: `socks.go`, a loopback SOCKS5 server (no auth, CONNECT only). The app's TUN relay
  (hev-socks5-tunnel / zeptun) and the Iran split dial it. UDP ASSOCIATE is refused, so the relay
  runs with UDP off and QUIC apps fall back to TCP. Host names go to the server unresolved
  (remote DNS).
- Input: `-config <file>`, JSON written by the app (`OutlineKey.runtimeJson`): SOCKS address,
  server as `ip:port` (resolved by the app; the core has no system resolver on Android), cipher,
  secret and the optional prefix (base64). The core deletes the file once read (it holds the
  secret) and never prints it.
- Output: one line per event on stdout (`listening`, `reach ok <ms>`, `reach failed <text>`,
  `dial failed <text>`, `error <text>`), read by `OutlineCore` into the live log under `[OUTLINE]`.
  Server addresses are not printed.
- It exits on SIGTERM or when its parent process is gone.

## Build

```sh
core/outline/build-android.sh                 # arm64-v8a and armeabi-v7a into app/src/main/jniLibs
core/outline/build-android.sh arm64-v8a       # one ABI
```

Needs Go 1.25+. arm64 links without the NDK; armeabi-v7a needs NDK 26.3.11579264 (Go links
android/arm externally). CI builds it in `.github/workflows/build.yml` before assembling the APK.
The binary is not committed.

## Test

```sh
cd core/outline && go test ./...
```

The tests run a minimal Shadowsocks server on loopback (the SDK's own reader and writer) and
fetch a page through the core's SOCKS5: a working key, a key with a salt prefix (every salt the
server sees must start with it), a wrong secret (must carry nothing), UDP ASSOCIATE refused, bad
configs refused. They prove the client and the SOCKS path, not a real network.
