# Battery / CPU / RAM audit (branch w-perf)

Goal: disconnected = nothing runs; connected + screen off = only the tunnel; no UI polling
while the app is not visible; no native core outlives its session.

## Rules now enforced (runtime/RuntimePolicy.kt, unit tested)
- Live notification speed: every 2 s (3 s with "slow notification"), never 1 s; identical
  text is not re-posted; nothing is posted with the screen off or, with
  "tunnel only when closed" (default on), while the app is closed. The loop sleeps until the
  screen turns on or the app opens (60 s safety timeout), instead of polling every 15 s.
- Session counters: 1 s only while the app is open; 2-3 s when only the notification reads
  them; 15 s hidden (30 s with "slow background stats", which was a dead setting before).
- Widget: no glow frames, ping or meter updates unless a widget is actually placed; meters at
  most every 2 s and only with the screen on; glow ~10 fps instead of ~15; widget ping every
  15 s only with the app closed (the open app pings already) and never in "tunnel only".

## Native cores (runtime/ChildProcesses.kt, NativeSpawn.kt, OrphanReaper.kt)
- Every exec'd core (xray, tor, sing-box style cores, add-on engines, probes) starts through
  `ProcessBuilder.startTracked(name)`: it is registered and gets the Go knobs below.
- User disconnect (normal and forced) and service destroy reap any tracked core started
  before the teardown began (destroy, 800 ms grace, then force kill).
- Cores orphaned by a killed earlier app process (parent = init, our UID, not an app
  process) are killed at app start, service start, disconnect and service destroy.

## Go runtime (runtime/GoRuntimeEnv.kt)
- Exec'd cores and in-process gomobile libs (set in Application.attachBaseContext before any
  library loads): GOMAXPROCS=2 (1 on low-RAM / <=2 GB / <=2-core devices), GOGC=50,
  GOMEMLIMIT soft cap 160/256/384 MiB by device RAM, GODEBUG=madvdontneed=1.
- Values a site already sets win (e.g. GOGC); GODEBUG is merged.

## Other fixes
- Widget collectors bound in the main process only (were in all 5 processes).
- Live log page: full DEBUG capture and the 500 ms flush stop when the app is backgrounded
  with the page open (was tied to composition, not lifecycle).
- Connecting-step 1 s counter and the diagnostics /proc sampler stop in the background.
- QR import decodes photos at a power-of-two sample (was full camera resolution, ~48 MB).
- hev configs shared by many engines (TorTunRelayConfig): max-session-count 4096 (was 0 =
  unlimited).

## Verify on a device (debug build)
- Settings > Runtime diagnostics: "Background work (debug)" card shows `jobs=N [...] procs=M [...]`.
  Expected: disconnected `jobs=0 procs=0`; connected, screen on, app open:
  `stats, notif, health, netwatch` + the engine's cores.
- Live log: `[RES] after disconnect: jobs=0 [] procs=0 []` about 1.5 s after each disconnect;
  `[RES] cores still alive after engine stop: [...]` flags an engine whose stop leaks.
- Measure: `adb shell dumpsys batterystats --charged <pkg>`, `dumpsys meminfo <pkg>`,
  `top -H -p <pid>` with the screen off for 10 minutes on each engine.
