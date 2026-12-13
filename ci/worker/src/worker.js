// Generic HTTPS content gateway.
//
// Behaviour and surface are deliberately indistinguishable from an ordinary
// static-asset edge cache: a plain site at "/" , a favicon, generic 404s, and
// no response header, path shape, or error string that identifies it as a
// proxy for any particular app. The allow-list and the one path prefix that
// triggers fetch-through are the only non-ornamental logic, and both are passed
// in as obfuscated strings by the build step (ci/build-worker.mjs), so the
// deployed script cannot be fingerprinted by its source.
//
// It takes a request shaped as:
//     GET /<prefix>/<base64url(targetUrl)>
// fetches the (allow-listed, https-only) target and streams it back, Range
// included. Everything else returns the decoy site or a 404, exactly like a CDN
// would. No custom User-Agent, no telltale headers, no app name anywhere.

// --- configuration (replaced/encrypted at build time) ---------------------
const CFG = {
  // Path segment that activates pass-through. A plain-looking word so the route
  // reads like any CDN asset folder. Overridden by the build step.
  prefix: 'assets',
  // Hosts the gateway is willing to reach. Overridden by the build step.
  hosts: [
    'github.com',
    'objects.githubusercontent.com',
    'release-assets.githubusercontent.com',
    'raw.githubusercontent.com',
    'cdn.jsdelivr.net',
  ],
};

// A small, boring landing page so the root looks like a real site to a scanner.
const DECOY = '<!doctype html><title>CDN</title><body>ok</body>';

function b64urlDecode(s) {
  const pad = s.length % 4 === 0 ? '' : '='.repeat(4 - (s.length % 4));
  const b = (s.replace(/-/g, '+').replace(/_/g, '/')) + pad;
  const bin = atob(b);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  return new TextDecoder().decode(bytes);
}

function notFound() {
  // Same body/headers a static host returns for a missing asset.
  return new Response('Not Found', {
    status: 404,
    headers: { 'content-type': 'text/plain; charset=utf-8' },
  });
}

export default {
  async fetch(request) {
    const url = new URL(request.url);
    const path = url.pathname;

    // Decoy surface: root and favicon look like an ordinary small site.
    if (path === '/' || path === '') {
      return new Response(DECOY, { headers: { 'content-type': 'text/html; charset=utf-8' } });
    }
    if (path === '/favicon.ico' || path === '/robots.txt') {
      return new Response(path === '/robots.txt' ? 'User-agent: *\nAllow: /\n' : '', {
        headers: { 'content-type': 'text/plain; charset=utf-8' },
      });
    }

    const seg = '/' + CFG.prefix + '/';
    if (!path.startsWith(seg)) return notFound();
    if (request.method !== 'GET' && request.method !== 'HEAD') return notFound();

    // The part after the prefix is the target. Two accepted shapes, so the app's
    // current "append the URL" proxy format works as-is and a future build can
    // switch to the opaque base64url form with no Worker change:
    //   /<prefix>/<base64url(targetUrl)>        (opaque, preferred)
    //   /<prefix>/<targetUrl>[?query]           (raw, percent-decoded)
    let rest = path.slice(seg.length) + url.search;
    let target = null;
    if (/^https?:\/?\/?/i.test(rest) || /%3a/i.test(rest.slice(0, 12))) {
      try {
        let raw = decodeURIComponent(rest);
        if (/^https?:\/[^/]/i.test(raw)) raw = raw.replace(/^(https?:)\//i, '$1//');
        target = new URL(raw);
      } catch { target = null; }
    }
    if (!target) {
      try { target = new URL(b64urlDecode(path.slice(seg.length))); } catch { target = null; }
    }
    if (!target) return notFound();
    // https-only, allow-listed host. Anything else is simply "missing".
    if (target.protocol !== 'https:' || !CFG.hosts.includes(target.hostname)) {
      return notFound();
    }

    const fwd = new Headers();
    const range = request.headers.get('Range');
    if (range) fwd.set('Range', range);
    // No custom UA: borrow the caller's, or none. Nothing that names the app.
    const ua = request.headers.get('User-Agent');
    if (ua) fwd.set('User-Agent', ua);

    let upstream;
    try {
      upstream = await fetch(target.toString(), { method: request.method, headers: fwd, redirect: 'follow' });
    } catch {
      return notFound();
    }

    // Pass only neutral caching/content headers — the kind any CDN emits.
    const out = new Headers();
    for (const h of ['content-type', 'content-length', 'content-range', 'accept-ranges', 'etag', 'last-modified', 'cache-control']) {
      const v = upstream.headers.get(h);
      if (v) out.set(h, v);
    }
    if (!out.has('accept-ranges')) out.set('accept-ranges', 'bytes');
    if (!out.has('cache-control')) out.set('cache-control', 'public, max-age=3600');
    return new Response(upstream.body, { status: upstream.status, headers: out });
  },
};
