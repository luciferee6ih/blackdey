# Content gateway Worker (obfuscated)

A Cloudflare Worker that fetches add-on files from an allow-listed set of public
hosts and streams them back (Range supported). It is written to be
**indistinguishable from an ordinary static-asset edge** so the deployed script
cannot be fingerprinted as a proxy for any app:

- `/` serves a tiny generic page; `/favicon.ico` and `/robots.txt` look normal.
- Any unknown or disallowed request returns a plain `404 Not Found`.
- No custom `User-Agent`, no app name, no telltale header or path.
- Only `https://` targets on the allow-list are fetched; everything else 404s.

## Files

- `src/worker.js` — readable source (edit this).
- `build-worker.mjs` — dependency-free build: injects the allow-list + activation
  prefix as a **rotated, base64 string array read without `eval`** (Cloudflare
  blocks `eval`/`new Function`), strips comments/indentation, and writes
  `dist/worker.min.js`. The deployed artifact contains no readable host names,
  prefix, brand, or decoy strings.
- `dist/worker.min.js` — the generated, deployable artifact.

## Build

```sh
node ci/worker/build-worker.mjs
# custom activation prefix / hosts:
PREFIX=static HOSTS=github.com,cdn.jsdelivr.net node ci/worker/build-worker.mjs
```

For a stronger pass, optionally run `dist/worker.min.js` through a full tool
(`npx terser` or `npx javascript-obfuscator`) in CI — the string array already
removes the fingerprint-sensitive literals on its own.

## Deploy (owner, needs the Cloudflare account — NOT done here)

Paste `dist/worker.min.js` into the dashboard (or `wrangler deploy`), on a plain
custom domain. Then set the app's add-ons "Worker proxy" field to:

```
https://<your-worker-domain>/<prefix>/
```

(default prefix `assets`). The app appends the target URL; the Worker also
accepts `/<prefix>/<base64url(targetUrl)>` for an opaque path in a future build.

## Request shapes accepted

```
GET /<prefix>/<base64url(targetUrl)>     # opaque, preferred
GET /<prefix>/<targetUrl>[?query]        # raw, percent-decoded (current app format)
```
