# Third-party notices

## Xray-core

- Version: `v26.7.28`
- Commit: `5ca6f4b7d4dc20a881d4330e498892697627ec0c`
- Purpose: SOCKS inbound and Trojan/WebSocket/TLS/finalmask outbound
- License: MPL-2.0
- Bundled license: `third_party/xray-LICENSE.txt`
- Upstream: https://github.com/XTLS/Xray-core

Bundled Android executable hashes:

```text
arm64-v8a   BA33E8A5518353DB9F5DEC80B3A4133063C3F5F71EB8E64D99DED4FA9DC0F458
armeabi-v7a FB910409903B4AF3A3A673489C27C99398C7D7A3C02C496ECD87698FF50EA735
x86_64      494154A10429A43494D14AC1A78F44870206121D6E8AFBEE6ED94CF3CF68999A
```

## flag-icons / FlagCDN

- Purpose: bundled ISO country flags (`res/drawable-nodpi/flag_*.webp`, rasterised from the flag-icons 4x3 SVGs) shown on the home card, location picker, servers, configs and SNI builder
- License: MIT, Copyright (c) 2013 Panayiotis Lipiridis
- Bundled license: `third_party/flag-icons-LICENSE.txt`
- Upstream: https://github.com/lipis/flag-icons
- Distribution endpoint: https://flagcdn.com/

## Vazirmatn UI FD

- Purpose: Persian Home interface typography with Farsi digits
- License: SIL Open Font License 1.1
- Bundled license: `third_party/vazirmatn-OFL.txt`
- Upstream: https://github.com/rastikerdar/vazirmatn

## hev-socks5-tunnel

- Purpose: lightweight TUN-to-SOCKS pipe for Tor and the PoW engine device tunnels
- License: MIT
- Bundled license: `third_party/hev-socks5-tunnel-LICENSE.txt`
- Upstream: https://github.com/heiher/hev-socks5-tunnel

## Zeptun

- Version: `1.1.3` at `32f5dde141b125ec0aea732b1c55937e7993b189`
- Purpose: optional native TUN-to-SOCKS processing for Android VPN sessions
- License: MIT
- Bundled license: `third_party/zeptun-LICENSE.txt`
- Build instructions: [Zeptun on Android](core/zeptun/README.md)
- Upstream: https://github.com/Noisemux/zeptun

## Blackdey PoW · WARP core (vendored)

- Purpose: outer WARP / MASQUE / WireGuard hop for the the PoW engine engine
- License: GNU Affero GPL v3
- Bundled license and trademark notice: `core/aether/LICENSE` and `core/aether/TRADEMARK.md`
- Location: `core/aether/` (plus `core/quiche/` for QUIC)

## Blackdey Direct Core

- Artifact: `libDirect.so` for Engine 4, with a separate Android JNI bridge
- Source attribution: includes transport primitives adapted from the Aether project
- Modifications: separated the Engine 4 route and Android entry point on 2026-11-21
- License: AGPL-3.0-only, full text in `core/direct/LICENSE`
- Corresponding source: `core/direct/`, shared transport sources in `core/aether/`,
  and the Android build scripts `core/build-android.ps1` and `core/build-android.sh`

## Cloudflare quiche

- Purpose: QUIC / HTTP/3 used by the WARP MASQUE path
- License: BSD-2-Clause
- Location: `core/quiche/`
- Upstream: https://github.com/cloudflare/quiche

## Psiphon tunnel-core

- Purpose: inner circumvention hop for WARP UAC (engine 3) and the inner core of the chain engines WARP -> Psiphon (11) and DIRECT -> Psiphon (13), which set its `UpstreamProxyURL` to the outer leg's loopback SOCKS5 (`psiphontunnel-2.0.39.aar`)
- License: GNU GPL v3
- Bundled AAR: `app/libs/psiphontunnel-2.0.39.aar`
- Upstream: https://github.com/Psiphon-Labs/psiphon-tunnel-core

## Tor

- Purpose: the Tor engine (engine 2) and the inner core of the chain engine DIRECT -> Tor (12), which sets `Socks5Proxy` to the outer leg's loopback SOCKS5
- Binary: `libtor.so` from Guardian Project tor-android (see `scripts/tor-runtime-origin.txt` for the artifact and checksum)
- License: 3-clause BSD (tor)
- Upstream: https://gitlab.torproject.org/tpo/core/tor , https://github.com/guardianproject/tor-android

## WebTunnel client and goptlib

- Purpose: the WebTunnel pluggable transport for the Tor engine and DIRECT -> Tor, built as `libwebtunnel.so` from `third_party/webtunnel-client` (module `gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/webtunnel` v0.0.6 with goptlib v1.6.0)
- Modified in this repository: `third_party/webtunnel-client/upstream.go` and the proxy handling in `main.go`/`transport.go` let the transport dial bridges through the SOCKS5 proxy tor hands over (TOR_PT_PROXY)
- License: MIT (webtunnel, `third_party/webtunnel-LICENSE.txt`); CC0 1.0 (goptlib, `third_party/goptlib-COPYING.txt`)
- Upstream: https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/webtunnel , https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/goptlib


## Engine 4 (Direct) method

The manual ClientHello fragmentation presets are adapted from [patterniha/Serverless-for-Iran](https://github.com/patterniha/Serverless-for-Iran). The app generates the Xray config in Kotlin.

## ByeDPI

- Version: `v0.17.3` at `7efde1b1296eaaa187b70e951894dde17527489c`
- Purpose: optional loopback SOCKS outbounds for OOB and SNI-aware TLS record fragmentation in Direct
- License: MIT
- Bundled license: `app/src/main/assets/byedpi-LICENSE.txt`
- Build script: `scripts/vendor-byedpi.ps1`
- Upstream: https://github.com/hufrea/byedpi

## sing-box (Vauth MASQUE fork)

- Version: `v1.0.0-masque`
- Commit: `9be46c8d5c37b5832a879ec78b2c8d75f3286c20`
- Purpose: MASQUE / HTTP CONNECT client for the Rubah engine, run as the separate executable `libfoxybox.so` (arm64-v8a), built in CI with tags `with_quic,with_utls`
- License: GPL-3.0-or-later
- Upstream: https://github.com/Vauth/sing-box (fork of https://github.com/SagerNet/sing-box)
- Source: the exact tag above; it is invoked as a separate process and is not linked into the app

## FoxyVPN

- Purpose: Firefox account sign-in, server directory and proxy pass flow used by the Rubah engine (adapted Kotlin code under `engine/foxy`)
- License: MIT
- Upstream: https://github.com/Vauth/FoxyVPN

## Geph 5 client (geph5-client)

- Version: tag `geph5-client-v0.5.5`
- Commit: `cf2d90fbbd933b145c6fe1e426b4c908cdb9ca35`
- Purpose: the Geph engine (engine 7), run as the separate executable `libgeph.so` (arm64-v8a, armeabi-v7a) with a loopback SOCKS5 and a unix-socket control channel; it is not linked into the app
- License: MPL-2.0 for `binaries/geph5-client` (its Cargo.toml), ISC for the workspace libraries it uses (sillad, picomux, mizaru2, geph5-misc-rpc, geph5-broker-protocol, nanorpc-sillad and the other `libraries/*` crates). The upstream repository ships no LICENSE file; the licences are the ones declared in its Cargo manifests. MPL-2.0 is file-level copyleft and compatible with this app's AGPL-3.0 (MPL-2.0 section 3.3).
- Bundled license: `third_party/geph5-LICENSE.txt` (MPL-2.0 text)
- Upstream: https://github.com/geph-official/geph5
- Source: built unmodified in CI (`.github/workflows/build.yml`, Rust + cargo-ndk, Android API 24) from the exact tag above; the source of every file is that tag. Its Rust dependencies keep their own licences (Cargo.lock at that tag), including OpenSSL (Apache-2.0, vendored by `native-tls`) and SQLite (public domain, bundled by `libsqlite3-sys`).
- Kotlin side (`engine/geph`): written for this app; the broker addresses and keys in `GephConfig.kt` are copied from upstream `binaries/geph5-app/default-config.yaml` at the same tag.
- Geph is a trademark of its owners; this app is not affiliated with or endorsed by Geph.

## amneziawg-go (Amnezia engine core)

- Version: tag `v3.1.20261116` at `08fe3d33bbb116be09a6183d02609311b8b0c9e8` (module `github.com/amnezia-vpn/amneziawg-go/v3`)
- Purpose: the AmneziaWG tunnel (WireGuard with junk packets, padding and header obfuscation) of the Amnezia engine (engine 8). Its `device` and `tun/netstack` packages are linked into the separate executable `libamnezia.so` (arm64-v8a, armeabi-v7a), built from `core/amnezia/` in CI; it is exec'd by the app and is not linked into the app process
- License: MIT, Copyright (C) 2017-2025 WireGuard LLC (the upstream repository's LICENSE file at that tag)
- Bundled license: `third_party/amneziawg-go-LICENSE.txt`
- Upstream: https://github.com/amnezia-vpn/amneziawg-go (fork of https://git.zx2c4.com/wireguard-go)
- Source: unmodified upstream module, pinned by `core/amnezia/go.mod` and `core/amnezia/go.sum`; build script `core/amnezia/build-android.sh`, CI step in `.github/workflows/build.yml`
- Go dependencies linked into `libamnezia.so` (each keeps its own licence; versions in `core/amnezia/go.sum`):
  - gVisor `gvisor.dev/gvisor` v0.0.0-20231202080848-1f7806d17489 (userspace TCP/IP stack): Apache-2.0, Copyright The gVisor Authors (`third_party/gvisor-LICENSE.txt`)
  - `golang.org/x/crypto` v0.42.0, `golang.org/x/net` v0.44.0, `golang.org/x/sys` v0.36.0, `golang.org/x/time` v0.9.0: BSD-3-Clause, Copyright The Go Authors (`third_party/golang-x-LICENSE.txt`)
  - `github.com/google/btree` v1.1.3: Apache-2.0 (`third_party/google-btree-LICENSE.txt`)
  - The Go runtime and standard library: BSD-3-Clause, Copyright The Go Authors
- Blackdey side: `core/amnezia/*.go` (SOCKS5 front and process wrapper, AGPL-3.0-only like the app) and `engine/amnezia` (Kotlin). Bundled data: `app/src/main/assets/amnezia_pool.json`, a list of public WireGuard configs (mostly Cloudflare WARP accounts, a few with AmneziaWG junk settings) collected from publicly shared lists, so the engine connects with nothing imported; the configs the user imports are tried before it. Cloudflare and WARP are names of their owner; this app is not affiliated with or endorsed by Cloudflare.
- AmneziaWG and Amnezia are names of their owners; this app is not affiliated with or endorsed by the Amnezia project.

## Outline SDK (Outline engine core)

- Version: tag `v0.1.0` at `7d80dc7257aaff864bc208bbbfba1ba27c4003fd` (module `golang.getoutline.org/sdk`; the same project was published as `github.com/Jigsaw-Code/outline-sdk` up to v0.0.23)
- Purpose: the Shadowsocks AEAD client of the Outline engine (engine 9), including the salt prefix of Outline access keys. Its `transport` and `transport/shadowsocks` packages are linked into the separate executable `liboutline.so` (arm64-v8a, armeabi-v7a), built from `core/outline/` in CI; it is exec'd by the app and is not linked into the app process
- License: Apache-2.0, Copyright The Outline Authors (the upstream repository's LICENSE file at that tag)
- Bundled license: `third_party/outline-sdk-LICENSE.txt`
- Upstream: https://github.com/OutlineFoundation/outline-sdk (formerly https://github.com/Jigsaw-Code/outline-sdk)
- Source: unmodified upstream module, pinned by `core/outline/go.mod` and `core/outline/go.sum`; build script `core/outline/build-android.sh`, CI step in `.github/workflows/build.yml`
- Go dependencies linked into `liboutline.so` (each keeps its own licence; versions in `core/outline/go.sum`):
  - `github.com/shadowsocks/go-shadowsocks2` v0.1.5 (its `socks` address package): Apache-2.0, Copyright the go-shadowsocks2 authors (`third_party/go-shadowsocks2-LICENSE.txt`)
  - `golang.org/x/crypto` v0.41.0 (chacha20poly1305, hkdf): BSD-3-Clause, Copyright The Go Authors (`third_party/golang-x-LICENSE.txt`); `golang.org/x/sys` v0.35.0 is in `go.sum` but not linked on Android
  - The Go runtime and standard library: BSD-3-Clause, Copyright The Go Authors
- Blackdey side: `core/outline/*.go` (SOCKS5 front and process wrapper, AGPL-3.0-only like the app) and `engine/outline` (Kotlin). Bundled data: `app/src/main/assets/outline_pool.json`, the public Shadowsocks keys listed by Shadowmere (https://shadowmere.xyz) when the app was built, so the engine connects with nothing imported; while a tunnel is up the app takes Shadowmere's current list through it (its public API, at most every 30 minutes) and keeps it on the phone. The keys the user imports are tried before the pool. Shadowmere is a name of its owners; this app is not affiliated with or endorsed by Shadowmere or the operators of the listed servers.
- Outline is a name of its owners; this app is not affiliated with or endorsed by the Outline project or Jigsaw.

## minivpn (OpenVPN engine core)

- Version: tag `v0.0.7` at `5254d6892315db9d6c9b325d2575f1d7700828ee` (module `github.com/ooni/minivpn`)
- Purpose: the OpenVPN client (TLS control channel, key exchange, CBC/GCM data channel) of the OpenVPN engine (engine 10). Linked into the separate executable `libopenvpn.so` (arm64-v8a, armeabi-v7a), built from `core/openvpn/` in CI; it is exec'd by the app and is not linked into the app process
- License: GPL-3.0, Copyright the minivpn authors (Ain Ghazal, Simone Basso and others, see `core/openvpn/minivpn/AUTHORS`). GPL-3.0 code may be combined with the app's AGPL-3.0 code (GPL-3.0 section 13 / AGPL-3.0 section 13); the combined `libopenvpn.so` is distributed under the AGPL-3.0 with the minivpn parts remaining under the GPL-3.0
- Bundled license: `third_party/minivpn-LICENSE.txt` (also `core/openvpn/minivpn/LICENSE`)
- Upstream: https://github.com/ooni/minivpn
- Source: modified. `core/openvpn/minivpn/` is a copy of the packages the core links, from that tag, with three changes listed in `core/openvpn/minivpn/PATCHES.md` (intermediate certificates in chain verification, P_DATA_V1 without a pushed peer-id, keepalive ping answered); wired by a `replace` line in `core/openvpn/go.mod`. Build script `core/openvpn/build-android.sh`, CI step in `.github/workflows/build.yml`
- Go dependencies linked into `libopenvpn.so` (each keeps its own licence; versions in `core/openvpn/go.sum`):
  - wireguard-go `golang.zx2c4.com/wireguard` v0.0.0-20261024220952-b3bc704ef0ee (its `tun/netstack` userspace stack): MIT, Copyright (C) 2017-2025 WireGuard LLC (`third_party/wireguard-go-LICENSE.txt`)
  - gVisor `gvisor.dev/gvisor` v0.0.0-20250503011706-39ed1f5ac29c: Apache-2.0, Copyright The gVisor Authors (`third_party/gvisor-LICENSE.txt`)
  - `github.com/refraction-networking/utls` v1.8.2: BSD-3-Clause (`third_party/utls-LICENSE.txt`)
  - `github.com/apex/log` v1.9.0: MIT, Copyright (c) 2015 TJ Holowaychuk (`third_party/apex-log-LICENSE.txt`)
  - `github.com/andybalholm/brotli` v1.0.6: MIT, Copyright the Brotli Authors (`third_party/brotli-go-LICENSE.txt`)
  - `github.com/klauspost/compress` v1.17.4: BSD-3-Clause and the licences in its LICENSE file (`third_party/klauspost-compress-LICENSE.txt`)
  - `github.com/pkg/errors` v0.9.1: BSD-2-Clause, Copyright Dave Cheney (`third_party/pkg-errors-LICENSE.txt`)
  - `github.com/google/btree` v1.1.2: Apache-2.0 (`third_party/google-btree-LICENSE.txt`)
  - `golang.org/x/crypto` v0.37.0, `golang.org/x/net` v0.39.0, `golang.org/x/sys` v0.32.0, `golang.org/x/time` v0.7.0: BSD-3-Clause, Copyright The Go Authors (`third_party/golang-x-LICENSE.txt`)
  - The Go runtime and standard library: BSD-3-Clause, Copyright The Go Authors
- Blackdey side: `core/openvpn/main.go`, `core/openvpn/socks.go` (stack pump, SOCKS5 front and process wrapper, AGPL-3.0-only like the app) and `engine/openvpn` (Kotlin).
- Bundled data: `app/src/main/assets/vpngate/servers.csv`, a copy of the public server list of the VPN Gate Academic Experiment Project (University of Tsukuba, https://www.vpngate.net/), served by its public API `http://www.vpngate.net/api/iphone/`: volunteer-run relays, each row with the OpenVPN profile VPN Gate publishes for it. The app refreshes it from the same API at run time. VPN Gate is a name of its owners; this app is not affiliated with or endorsed by the VPN Gate project. The profiles the user imports are tried before it.
- OpenVPN is a registered trademark of OpenVPN Inc.; this app is not affiliated with or endorsed by OpenVPN Inc. and uses no OpenVPN Inc. code.

## Snowflake client (Tor Snowflake engine)

- Version: tag `v2.15.4` at `1c644981fb5628880eb7d66baa8099a02aad4052` (module `gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/snowflake/v2`, directory `client`)
- Purpose: the WebRTC pluggable transport of the Tor Snowflake engine (engine 14). Built unmodified into the separate executable `libsnowflake.so` (arm64-v8a, armeabi-v7a) by `core/snowflake/build-android.sh` in CI; tor starts it as its transport, it is not linked into the app process
- License: BSD-3-Clause, Copyright (c) 2016, Serene Han, Arlo Breault and the Tor Project (`third_party/snowflake-LICENSE.txt`). Its Go dependencies (pion WebRTC, uTLS, xtaci kcp/smux and others, versions in the upstream `go.sum` at that tag) keep their own licences (MIT, BSD-3-Clause, Apache-2.0)
- Upstream: https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/snowflake
- Bridge lines: the two official Snowflake bridge lines from that tag's `client/torrc` (`engine/snowflake/SnowflakeTorrc.kt`); a second STUN server set for networks that block port 3478. Volunteer proxies are handed out by the Snowflake broker at run time; none are bundled.
- Snowflake and Tor are names of the Tor Project; this app is not affiliated with or endorsed by the Tor Project.

## lantern-box (Lantern engine core)

- Version: tag `v0.0.254` at `edbc37b9b88a5c507cb44dcf5f93193cc857c44a` (https://github.com/getlantern/lantern-box), built unmodified from `./cmd` by `core/lantern/build-android.sh` in CI as the separate executable `liblantern.so`; exec'd by the app, not linked into it
- License: GPL-3.0, Copyright Brave New Software Project, Inc. and contributors (`third_party/lantern-box-LICENSE.txt`); it builds on sing-box (GPL-3.0 or later) and other Go modules listed in its `go.sum`, each under its own licence. Combined with the app's AGPL-3.0 code under GPL-3.0 section 13
- Use: runs lantern-box/sing-box JSON configs the user imports. No servers ship with the app; Lantern's own network (accounts and configs from Lantern's API) is not used. Lantern is a name of its owners; this app is not affiliated with or endorsed by Lantern.

## sing-box (V2 engine front core)

- Version: tag `v1.14.8` at `b5576563db0e9cd475f2140d40c269e99dab0085` (https://github.com/SagerNet/sing-box), built unmodified from `./cmd/sing-box` by `core/v2/build-android.sh` in CI (tags `with_gvisor,with_quic,with_wireguard,with_utls,badlinkname,tfogo_checklinkname0`, plus `with_naive_outbound` when the cgo/NDK build with cronet succeeds) as the separate executable `libv2box.so`, shipped in the add-on APK `v2box`; exec'd by the app, not linked into it
- License: GPL-3.0-or-later, Copyright (C) 2022 by nekohasekai and contributors (`assets/licenses/v2-sing-box-GPL-3.0.txt`); the Go modules it builds on (listed in its `go.sum`, including cronet-go / Chromium's network stack in the NaiveProxy build) each keep their own licence. Combined with the app's AGPL-3.0 code under GPL-3.0 section 13
- Use: runs the configs and subscriptions the user imports into the V2 engine. No servers ship with the app.

## mihomo (V2 engine helper core)

- Version: tag `v1.19.34` at `0455d0d28c4526937380505153e65a843d8612e8` (https://github.com/MetaCubeX/mihomo), built unmodified from `.` by `core/v2/build-android.sh` in CI as the separate executable `libv2meta.so`, shipped in the optional add-on APK `v2meta`; exec'd, not linked
- License: GPL-3.0, Copyright MetaCubeX and contributors, based on Clash by Dreamacro (`assets/licenses/v2-mihomo-GPL-3.0.txt`); Go modules in its `go.sum` keep their own licences
- Use: carries the V2 configs sing-box has no form of (Mieru, ShadowsocksR, Snell, VLESS over XHTTP or with VLESS encryption, AmneziaWG options), each on a loopback SOCKS5 that sing-box dials.

## juicity (V2 engine Juicity client)

- Version: tag `v0.5.0` at `88dbf4f8efc54d70caf319ec79d0b7f12d70faf1` (https://github.com/juicity/juicity), `./cmd/client` built unmodified by `core/v2/build-android.sh` in CI as the separate executable `libv2juicity.so`, shipped in the optional add-on APK `v2juicity`; exec'd, not linked
- License: AGPL-3.0, Copyright juicity contributors (`assets/licenses/v2-juicity-AGPL-3.0.txt`)
- Use: runs the user's juicity:// links behind a loopback SOCKS5 for the V2 engine.

## Unbounded (Lantern Unbounded engine core)

- Version: commit `09069cd520c15b0b49085af9ed8fa16bef2116a3` (https://github.com/getlantern/unbounded, module `github.com/getlantern/broflake`), built unmodified from `./cmd` (standalone consumer, SOCKS5 mode) by `core/unbounded/build-android.sh` in CI as `libunbounded.so`; exec'd, not linked
- License: GPL-3.0 (`third_party/unbounded-LICENSE.txt`); its Go dependencies (pion WebRTC, quic-go and others in its `go.sum`) keep their own licences
- Use: signaling and egress addresses are set by the user; none ship with the app.

## URnetwork (URnetwork engine core)

- Version: `urnetwork/proxy` commit `dbfda8ee2dae7f32779b82d8a755c4e81a025461`, built unmodified from `./socks` (SOCKS5 proxy) with `urnetwork/connect` `7d4215d06c89d17c8fcf5391dc1df028753e10bd`, `urnetwork/glog` `e4773a4579a56a710f4a90b68580d2e82263b114`, `urnetwork/quic-go` `14f3d607d66fce12b2506ba61fa3d97d30012b70`, `urnetwork/userwireguard` `342f0aa665469b97e4e3373ff80b167920c015ce` and `urnetwork/gvisor` `0e19706f06fbe57278ddc24a88f07a7c3169a7a4` (https://github.com/urnetwork), by `core/urnetwork/build-android.sh` in CI as `liburnetwork.so`; exec'd, not linked
- License: MPL-2.0 (proxy, connect); glog and gvisor Apache-2.0; quic-go MIT; userwireguard (wireguard-go fork) MIT. Other Go dependencies keep their own licences
- Use: signs in with the user's own URnetwork account (or an auth code / JWT the user gives); no account ships with the app.

## Hysteria2 / TUIC engine (no new code)

- Runs on the bundled sing-box (the Vauth MASQUE fork listed above, built with QUIC) as a separate process. Servers: only the user's own links and owner-approved sources; the approved list ships empty.

## dnstt (DNS Tunnel engine core)

- Version: tag `v1.20260501.0` at `0c5c52a57d899c05428c116898941761a2ed83c2` (https://www.bamsoftware.com/git/dnstt.git), `dnstt-client` built unmodified by `core/dnstt/build-android.sh` in CI as `libdnstt.so`; exec'd, not linked
- License: public domain, CC0 1.0 (`third_party/dnstt-COPYING.txt`); its Go dependencies (Noise, kcp-go, smux, uTLS and others in its `go.sum`) keep their own licences
- Use: server domain, public key and resolver are set by the user; none ship with the app.

## Natural Earth

- Data: Admin 0 – Countries, 1:50m (`ne_50m_admin_0_countries`)
- Purpose: country shapes of the home-screen map, simplified and packed into `app/src/main/assets/map/world50.bin` by `scripts/gen_world_map.py`
- License: public domain ("Made with Natural Earth. Free vector and raster map data @ naturalearthdata.com")
- Upstream: https://www.naturalearthdata.com/

## Speed test and IP services (network endpoints, no code)

- Ookla Speedtest.net public server list and server endpoints (`/hello`, `/download`, `/upload`) for the international speed test
- Shatel LibreSpeed backend (`speed-interior.shatel.ir`) for the domestic speed test
- DB-IP free API (`api.db-ip.com/v2/free/self`) and Cloudflare `cdn-cgi/trace` for the exit IP and country check
- Proton VPN account API (`account.protonvpn.com/api`, only with the user's own signed-in session) and Windscribe's config generator page (opened in the browser) for the WireGuard engine
- Public DNS resolvers raced by Game DNS (listed in `engine/gamedns/GameDns.kt`) and Cloudflare's published IP ranges for the clean-IP scanner
