# Wiring `ArmanFoxyBackend` into `FoxyConnectionCoordinator`

`FoxyConnectionCoordinator.kt` is untouched in this stage. When ready to switch Engine 5 (Rubah) to the `arman-vpn-core` sidecar:

1. Replace (or complement) `private val box = FoxyBox(app)` with:
   ```kotlin
   private val arman = ArmanFoxyBackend(app)
   ```
2. In `connect(settings, backend, establishTun)`, instead of running `FoxyBox` + `MozillaReach` + `FoxyPing`:
   ```kotlin
   val port = if (proxyMode) settings.socksPort else prefs.socksPort
   arman.start(socksPort = port, countryCode = prefs.countryCode)
   ```
   Then pass `port` to `tunRelay.start(...)` (tun2socks / hev-socks5-tunnel) as usual.
3. Delegate `isRunning()` -> `arman.isRunning()`, `stopInternal()` -> `arman.stop()` (before/after `tunRelay.stop()`), and `healthy()` -> `arman.status().running`.

## Notes on CLI flags and loopback binding
- `cmd/arman-vpn-core/main.go` explicitly returns an error if `-plain` and `-app` are passed together (`"-plain applies to the terminal; -app logs to the log file only"`). `ArmanCore` therefore starts the unmodified binary with `-data-dir <filesDir>/arman -app`, which writes logs to `<filesDir>/arman/logs` and exits cleanly when stdin closes.
- Both `dashboard.listen` and `proxy.listen` are pinned strictly to `127.0.0.1` in `<filesDir>/arman/config.json`.
