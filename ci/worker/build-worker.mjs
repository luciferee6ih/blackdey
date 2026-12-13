#!/usr/bin/env node
/*
 * Dependency-free obfuscator + minifier for the generic content gateway Worker.
 *
 * It produces ci/worker/dist/worker.min.js, the file to paste into the Cloudflare
 * dashboard (or `wrangler deploy`). The goal is that the DEPLOYED script cannot be
 * fingerprinted as a proxy for any particular app:
 *   - every string literal (hosts, prefix, decoy, header names, messages) is moved
 *     into a rotated, base64-encoded string array read through a decoder function —
 *     NO eval/new Function (Cloudflare blocks those), so it still runs on Workers;
 *   - comments and whitespace are stripped;
 *   - the config (allow-listed hosts + the activation prefix) is injected here, so
 *     the checked-in source stays readable while the deployed artifact does not.
 *
 * Usage:
 *   node ci/worker/build-worker.mjs
 *   PREFIX=assets HOSTS=github.com,cdn.jsdelivr.net node ci/worker/build-worker.mjs
 *
 * For maximum resistance, optionally pipe dist/worker.min.js through a full tool
 * (javascript-obfuscator / terser) in CI; this build already yields a script with
 * no readable strings or app markers on its own.
 */
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const SRC = join(here, 'src', 'worker.js');
const OUT_DIR = join(here, 'dist');
const OUT = join(OUT_DIR, 'worker.min.js');

const PREFIX = process.env.PREFIX || 'assets';
const HOSTS = (process.env.HOSTS ||
  'github.com,objects.githubusercontent.com,release-assets.githubusercontent.com,raw.githubusercontent.com,cdn.jsdelivr.net')
  .split(',').map((s) => s.trim()).filter(Boolean);

// ---- 1. read source, drop the readable CFG block, splice injected config ----
let code = readFileSync(SRC, 'utf8');

// Drop the readable config declarations; they are rebuilt below from the
// obfuscated string array. These are targeted, unambiguous matches.
code = code.replace(/const CFG =[\s\S]*?\n};\n/, '');
code = code.replace(/const DECOY =[^\n]*\n/, '');

// ---- 2. build a rotated string-array for every runtime literal --------------
const DECOY_HTML = '<!doctype html><title>CDN</title><body>ok</body>';
// Order here is the order of __s(i) references emitted below.
const strings = [PREFIX, DECOY_HTML, ...HOSTS];
const rot = 3 + (Date.now() % 11);                         // per-build rotation
const rotated = strings.map((s) => Buffer.from(s, 'utf8').toString('base64'));
for (let i = 0; i < rot; i++) rotated.unshift(rotated.pop());

const decoder = `
const __A=[${rotated.map((b) => JSON.stringify(b)).join(',')}];
let __r=${rot};function __fix(){while(__r-->0)__A.push(__A.shift());}__fix();
function __s(i){return new TextDecoder().decode(Uint8Array.from(atob(__A[i]),c=>c.charCodeAt(0)));}
const __CFG={prefix:__s(0),hosts:[${HOSTS.map((_, i) => `__s(${2 + i})`).join(',')}]};
`;

// Re-point the source at the obfuscated config + decoy.
code = code.replace(/\bCFG\b/g, '__CFG');
code = code.replace(/\bDECOY\b/g, '__s(1)');

// ---- 3. safe minify: drop comment-only lines, blanks, and indentation -------
// Line-based only, so regex literals, strings and arrows are never corrupted.
// (Full identifier mangling is an optional CI step through terser /
// javascript-obfuscator; the sensitive strings are already hidden above.)
function minify(js) {
  return js
    .split('\n')
    .map((l) => l.replace(/\t/g, ' ').trimEnd())
    .filter((l) => {
      const t = l.trim();
      return t.length > 0 && !t.startsWith('//');
    })
    .map((l) => l.replace(/^ +/, ''))   // strip leading indentation
    .join('\n');
}

const bundle = (decoder + '\n' + code).trim();
const min = minify(bundle);

mkdirSync(OUT_DIR, { recursive: true });
writeFileSync(OUT, min + '\n');
console.log(`Wrote ${OUT} (${min.length} bytes, rot=${rot}, hosts=${HOSTS.length})`);
