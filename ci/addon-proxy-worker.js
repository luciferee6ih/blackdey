// Cloudflare Worker: download proxy for Blackdey engine add-ons.
//
// Deploy it on your own Cloudflare account, then put its address on the app's add-ons page
// («پراکسی ورکر کلودفلر») or in AddonHosting.DEFAULT_WORKER_PROXY. The app asks for
//   https://<worker>/<full https URL of a mirror file>
// and this Worker fetches that URL and streams it back, Range requests included, so a download
// can resume. It only proxies the hosts listed below (no open proxy).
//
// SPDX-License-Identifier: GPL-3.0-or-later

const ALLOWED_HOSTS = new Set([
  'github.com',
  'objects.githubusercontent.com',
  'release-assets.githubusercontent.com',
  'raw.githubusercontent.com',
  'cdn.jsdelivr.net',
]);

// Only add-on files and their manifest.
const ALLOWED_FILE = /\/(addons\.json|blackdey-addon-[a-z0-9]+-[a-z0-9_-]+\.apk)$/;

export default {
  async fetch(request) {
    if (request.method !== 'GET' && request.method !== 'HEAD') {
      return new Response('method not allowed', { status: 405 });
    }
    const self = new URL(request.url);
    let raw = self.pathname.slice(1) + self.search;
    if (raw.startsWith('https:/') && !raw.startsWith('https://')) raw = raw.replace('https:/', 'https://');
    let target;
    try {
      target = new URL(decodeURIComponent(raw));
    } catch {
      return new Response('bad url', { status: 400 });
    }
    if (target.protocol !== 'https:' || !ALLOWED_HOSTS.has(target.hostname) || !ALLOWED_FILE.test(target.pathname)) {
      return new Response('not allowed', { status: 403 });
    }
    const headers = new Headers();
    const range = request.headers.get('Range');
    if (range) headers.set('Range', range);
    headers.set('User-Agent', 'Blackdey-Addon-Proxy');
    // GitHub release downloads redirect to a storage host; follow it here, on Cloudflare's side.
    const upstream = await fetch(target.toString(), { method: request.method, headers, redirect: 'follow' });
    const out = new Headers();
    for (const h of ['Content-Type', 'Content-Length', 'Content-Range', 'Accept-Ranges', 'ETag', 'Last-Modified']) {
      const v = upstream.headers.get(h);
      if (v) out.set(h, v);
    }
    if (!out.has('Accept-Ranges')) out.set('Accept-Ranges', 'bytes');
    return new Response(upstream.body, { status: upstream.status, headers: out });
  },
};
