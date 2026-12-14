# In-app engine download

The separate engines (Lantern, sing-box for Firefox VPN / Hysteria2 / TUIC, OpenRung, Unbounded, Geph,
OpenVPN, SSTP, Fluxcore, DNS Tunnel, NullDPI, Outline, Amnezia, ProxyHarvest, V2 cores, URnetwork)
can now be downloaded inside the app: the user picks the engine, a progress card shows the download,
and the app connects when it is done. No install screen, no "install unknown apps" permission.
The add-on APKs (docs/engine-addons.md) keep working as a fallback for one version.

## How an engine is found

`NativeBins.resolve(context, lib)` looks in this order:

1. the base APK's own native library folder (exec'd, as before);
2. a downloaded library in `noBackupFilesDir/engines/<abi>/`, recorded from a verified manifest
   entry (loaded in an engine host process, see below);
3. the signed add-on APK (exec'd, as before).

Every coordinator starts its engine through `EngineRunner.start(...)`, which picks exec or the
engine host for whatever `resolve` returned and hands back a `java.lang.Process` either way
(stdout + stderr merged, or stderr apart when the caller asks), registered in `ChildProcesses`.

## Engine hosts (why not exec)

Android 10+ does not allow exec() of files an app downloaded into its data folder, so a downloaded
engine is a shared library. Two Go runtimes cannot live in one process, so each engine runs in its
own host process: services `EngineHost0` … `EngineHost5` (`android:process=":engine0"` …
`":engine5"`), bound by `EngineHostPool`. One engine per process for the process's whole life:

* the app binds a free slot (BIND_AUTO_CREATE | BIND_IMPORTANT) and pings it; a process that
  already ran an engine is ended and the slot is bound again;
* START sends the library path, its size and SHA-256 (from the installed manifest entry), argv,
  environment, working directory, the write end of the output pipe(s) and a callback binder;
* the host checks the library is inside `noBackupFilesDir/engines/`, **hashes it again** (streaming,
  16 KB buffer), sets the environment, points fd 1/2 at the pipe, then `dlopen`s it through
  `libblackdey_engine_bridge.so` (app/src/main/cpp/engine_host) and calls `blackdey_start` on a thread;
* stop = `blackdey_stop()`, then KILL after 1.5 s, then `Process.killProcess(pid)` (same UID);
* when `blackdey_start` returns the host reports the exit code and ends itself; when the app process
  dies the host ends itself (death link); the app unbinds a dead slot at once so Android does not
  restart it.

A library whose hash no longer matches is never loaded: the host refuses it, the app deletes it and
falls back to the add-on APK if one is installed, else asks the user to download it again.

### Engine C ABI

```c
int  blackdey_start(int argc, char** argv);  /* blocks while the engine runs; argv[0] = library path */
void blackdey_stop(void);                    /* asks it to exit; any thread */
```

Engine libraries need no JNI. For Go engines CI adds the ABI without touching their source:
`ci/engine-libs/go` is a `go` stand-in put first on PATH that turns every `go build` into
`-buildmode=c-shared` and adds `ci/engine-libs/blackdey_export.go` to the main package through
`-overlay`. That file sets `os.Args`, copies the current environment into Go (a shared library's Go
runtime only sees the environment the process started with), applies GOGC / GOMAXPROCS /
GOMEMLIMIT, runs `main()` on a goroutine and returns when it returns; `blackdey_stop` sends SIGTERM to
the host process (engines that handle SIGTERM exit cleanly, the rest end with the process).

Geph (Rust) gets the same ABI from `ci/engine-libs/geph/blackdey_export.rs`, added to the pinned
geph5-client crate (which already builds a `cdylib`): it parses `--config`, starts the client and
blocks until it ends, like the binary's `main()`.

Known limits of the wrapper: code in an engine's `init()` that reads `os.Args` sees an empty list;
an engine that exits on stdin EOF does not fit (stdin is /dev/null in a host). Arman closes stdin to
stop and is therefore marked `inApp = false`.

### Engines that stay on the add-on APK path

| engine | why | what it would need |
|---|---|---|
| opera | upstream ships a prebuilt binary, not built from pinned source here | build opera-proxy from a pinned commit with the Go wrapper |
| snowflake | tor starts it by path as its pluggable transport (`ClientTransportPlugin … exec`) | run it in a host as a managed PT (TOR_PT_* environment) and point tor at its SOCKS port instead of exec |
| arman | no pinned source in CI; stops by closing stdin | a pin, and a stop that does not depend on stdin |

`EngineAddon.inApp` marks these; their downloaded copies are never used even if a manifest listed them.

## Signed manifest

`engines.json` next to the files on every mirror, with a detached signature `engines.json.sig`:

```json
{"schema":1,"serial":1765600000,"version":"1.0.5","engines":[
  {"id":"lantern","version":"0.0.254","abi":"arm64-v8a","lib":"liblantern.so",
   "file":"blackdey-engine-lantern-arm64-v8a-0.0.254.so","size":26214400,
   "sha256":"<64 hex>","urls":["https://…"]}]}
```

* Signature: Ed25519 over the exact bytes of `engines.json`, base64 text (raw 64 bytes also
  accepted). Checked with BouncyCastle `Ed25519Signer` against `BuildConfig.ENGINES_PUBKEY`
  (base64 of the raw 32-byte public key, from `-PenginesPubkey=` or the `ENGINES_PUBKEY`
  environment variable). **No key in the build = in-app downloads off** (clear message on the
  add-ons page; add-on APKs still work).
* `serial` only grows; a manifest older than one already accepted is refused (no rollback by
  replaying an old, validly signed list).
* Entries with an unsafe file name, a bad hash or a non-positive size are dropped; only https URLs
  are kept.
* Every downloaded file must match size + SHA-256 before it is recorded; it is stored read-only.

## Hosting and download

Same mirror list as the add-ons (`AddonHosting.bases`: built-in bases, the user's mirror, then each
through the Worker proxy). Per file: the entry's own URLs, every base, the entry's URLs through the
Worker. `ResumableDownloader` keeps a `.part` file bound to the file's size + hash, resumes with
HTTP Range, restarts when a server ignores Range, refuses a mismatched Content-Range, retries drops
with backoff (only drops that brought nothing count), skips 404/403/HTML block pages, walks the
whole list twice, and deletes wrong bytes instead of resuming them.

One download at a time on one background worker; progress is published only when the percentage
changes; no polling. On a metered network the app asks first (this time / always / cancel) and shows
the size; "always" can be turned off in Settings.

## Settings and Auto

Settings › Engine add-ons › In-app engines: every engine with version, size and status (not
downloaded / ready / update available / damaged / from the installed add-on), Download, Update,
Delete, Stop. Updates are detected when the manifest's SHA-256 for an engine differs from the
installed one. Switches: "Auto-download in Auto mode" (off by default: Auto skips engines that are
not on the phone; on: Auto fetches them in the background for the next attempts, never blocking the
current one) and "Download on mobile data without asking".

## CI

* `ci/build-engine-libs.sh build <out>` builds the Go engines as libraries from the same pins as the
  add-on binaries; `manifest`, `sign` (Ed25519 key from the `ENGINES_SIGNING_KEY` secret, PEM) and
  `verify <out> <pubkey>`.
* `.github/workflows/engine-libs.yml` (manual, and from build.yml on tags / manual runs) uploads the
  `Blackdey-engines` artifact. Publishing it to the mirrors is manual.
* `ci/engines-keygen.sh [file]` makes the key pair: private key to a file (mode 600), public key
  printed. Store the private key as the `ENGINES_SIGNING_KEY` secret and the public key as the
  `ENGINES_PUBKEY` repository variable (build.yml passes it to the app build).
