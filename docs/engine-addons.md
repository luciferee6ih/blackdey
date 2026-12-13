# Engine add-ons

> Since the in-app engine download (docs/engine-download.md) these engines can also be downloaded
> inside the app, with no install screen. The add-on APKs below stay as the fallback for one
> version; `NativeBins` uses base APK → downloaded verified library → signed add-on, in that order.

The base APK carries only the core engines (Xray, WARP/Psiphon, DIRECT, Tor + WebTunnel,
SoftEther JNI and every library loaded with `System.loadLibrary`). Engines that run as a separate
process ship as **add-ons**: small APKs with no code (`android:hasCode="false"`,
`android:extractNativeLibs="true"`) that only hold `lib/<abi>/lib<engine>.so`.

| id | library | engines |
|---|---|---|
| lantern | liblantern.so | Lantern |
| foxybox | libfoxybox.so | Firefox VPN, Hysteria2 / TUIC |
| openrung | libopenrung_proxy.so | OpenRung |
| geph | libgeph.so | Geph |
| snowflake | libsnowflake.so | Tor Snowflake (Tor + WebTunnel works without it) |
| unbounded | libunbounded.so | Lantern Unbounded |
| openvpn | libopenvpn.so | OpenVPN |
| sstp | libsstp_proxy.so | SSTP Proxy |
| fluxcore | libfluxcore.so | Fluxcore |
| dnstt | libdnstt.so | DNS Tunnel |
| opera | libopera_proxy.so | Opera Proxy |
| nulldpi | libnulldpi.so | NullDPI helper of DIRECT UAC |
| outline | liboutline.so | Outline |
| amnezia | libamnezia.so | Amnezia |
| proxyharvest | libproxyharvest.so | proxy collection tool |
| arman | libarman.so | (not built by CI yet; hidden in the list) |

* Package name: `<applicationId>.addon.<id>` (`app.simorgh.vpn.addon.<id>`), version code
  `versionCode * 10 + 1` (armeabi-v7a) / `+ 2` (arm64-v8a), like the base APK splits.
* File name: `blackdey-addon-<id>-<abi>.apk`, downloaded from the base URL set in
  Settings › Engine add-ons (default `https://github.com/luciferee6ih/blackdey/releases/download/addons/`).
* The app finds a binary with `NativeBins.find(context, libName)`: its own `nativeLibraryDir`
  first, then the add-on's `nativeLibraryDir`, **only** when `PackageManager.checkSignatures`
  says the add-on is signed with the app's own key. A missing add-on gives a clear
  "add-on not installed" message and Auto skips that engine.
* CI (`ci/build-addons.sh`) moves the add-on libraries out of `app/src/main/jniLibs` before
  `assembleRelease`, then links a minimal manifest with aapt2, adds the library, runs
  `zipalign -p` and signs with the release keystore. Artifacts: `Blackdey-apk` and `Blackdey-addons`.
* Each add-on binary keeps its upstream licence (see THIRD_PARTY_NOTICES.md, also shown in the
  app's licences screen); source and build steps are in this repository.
