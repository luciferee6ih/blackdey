#!/usr/bin/env bash
# In-app engine libraries: the separate engines rebuilt as shared libraries that the app downloads
# into noBackupFilesDir/engines/<abi>/ and loads in an engine host process (no install screen, no
# exec of downloaded files). See docs/engine-download.md.
#
#   ci/build-engine-libs.sh build <out-dir>
#       Builds every Go engine with -buildmode=c-shared through ci/engine-libs/go, which adds the
#       blackdey_start / blackdey_stop C ABI (ci/engine-libs/blackdey_export.go) without touching
#       the engine's source. Uses the same pinned sources as the add-on binaries: core/*/build-android.sh
#       and the pins in .github/workflows/*-binary.yml. Needs go, git, python3 and the Android NDK
#       (ANDROID_NDK_ROOT). Writes <out-dir>/blackdey-engine-<id>-<abi>-<version>.so.
#   ci/build-engine-libs.sh manifest <out-dir>
#       (Re)writes <out-dir>/engines.json: id, version, abi, lib, file, size, SHA-256 of every
#       library in <out-dir>, and a growing serial (UTC build time). Optional
#       ENGINE_URL_BASES="https://a/ https://b/" adds absolute per-file URLs; unset, the app uses its
#       own mirror list (AddonHosting.BASES, the user's mirror and the Worker proxy).
#   ci/build-engine-libs.sh sign <out-dir>
#       Signs engines.json with the Ed25519 private key in ENGINES_SIGNING_KEY (PEM text, kept as a
#       CI secret, never in the repository) into engines.json.sig (base64 of the 64-byte signature),
#       then checks the signature with the public key it derives and prints that key.
#   ci/build-engine-libs.sh geph <out-dir>
#       Builds only the Geph library (both ABIs) into <out-dir>/blackdey-engine-geph-<abi>-<version>.so.
#   ci/build-engine-libs.sh add <out-dir>
#       Adds every blackdey-engine-*.so in <out-dir> that engines.json (already in <out-dir>) does
#       not list, keeping the listed entries as they are and raising the serial. Sign afterwards.
#   ci/build-engine-libs.sh verify <out-dir> <public-key-base64>
#       Checks engines.json.sig and every file's size and SHA-256 against engines.json.
#
# Geph is built from the same pinned geph5-client source as the bundled binary, as the crate's own
# cdylib with ci/engine-libs/geph/blackdey_export.rs added (needs Rust and cargo-ndk; set
# GEPH_LIB_DIR to a folder holding <abi>/libgeph.so to reuse an earlier build). Not built here:
# arman (no pinned source in CI, stops by closing stdin). Snowflake and Opera Proxy are built here.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SHIM_DIR="$ROOT/ci/engine-libs"
ABIS="${ENGINE_LIB_ABIS:-arm64-v8a armeabi-v7a}"
JNI="$ROOT/app/src/main/jniLibs"
APP_VERSION=$(grep -m1 'versionName = ' "$ROOT/app/build.gradle.kts" | sed 's/.*"\(.*\)".*/\1/')

# id:library:version shown in the app (upstream release of the pinned source).
ENGINES="lantern:liblantern.so:0.0.254
foxybox:libfoxybox.so:1.0.0-masque
openrung:libopenrung_proxy.so:b165a27
unbounded:libunbounded.so:09069cd
openvpn:libopenvpn.so:minivpn-0.0.7
sstp:libsstp_proxy.so:45e75a9
fluxcore:libfluxcore.so:9b2e1cf
dnstt:libdnstt.so:1.20260501.0
nulldpi:libnulldpi.so:019f403
outline:liboutline.so:sdk-0.1.0
amnezia:libamnezia.so:3.1.20261116
proxyharvest:libproxyharvest.so:5d0cb86
v2box:libv2box.so:1.14.8
v2meta:libv2meta.so:1.19.34
v2juicity:libv2juicity.so:0.5.0
urnetwork:liburnetwork.so:$APP_VERSION
snowflake:libsnowflake.so:v2.15.4
opera:libopera_proxy.so:v1.32.0
geph:libgeph.so:0.5.5"

lib_of() { echo "$ENGINES" | awk -F: -v id="$1" '$1==id {print $2}'; }
version_of() { echo "$ENGINES" | awk -F: -v id="$1" '$1==id {print $3}'; }
id_of_lib() { echo "$ENGINES" | awk -F: -v lib="$1" '$2==lib {print $1}'; }

goarch_of() { case "$1" in arm64-v8a) echo arm64 ;; armeabi-v7a) echo arm ;; x86_64) echo amd64 ;; x86) echo 386 ;; esac; }
goarm_of() { [ "$1" = armeabi-v7a ] && echo 7 || echo ""; }

# Pin from a reusable workflow's env block: yml_env <workflow-file> <KEY>
yml_env() { grep -m1 -E "^\s+$2:" "$ROOT/.github/workflows/$1" | sed -E "s/^\s+$2:\s*//; s/^\"//; s/\"$//"; }
yml_go() { grep -m1 -E 'go-version:' "$ROOT/.github/workflows/$1" | sed -E 's/.*go-version:\s*"?([0-9.]+)"?.*/\1/'; }

use_shim() {
  REAL_GO="$(command -v go)"
  case "$REAL_GO" in "$SHIM_DIR"/*) ;; *) export REAL_GO ;; esac
  export PATH="$SHIM_DIR:$PATH"
  chmod +x "$SHIM_DIR/go"
  : "${ANDROID_NDK_ROOT:=${ANDROID_NDK_HOME:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/ndk/26.3.11579264}}"
  export ANDROID_NDK_ROOT
  test -d "$ANDROID_NDK_ROOT" || { echo "Android NDK not found (ANDROID_NDK_ROOT)" >&2; exit 1; }
}

# Clone a pinned commit: fetch_pinned <repo-url> <sha> <dir>
fetch_pinned() {
  if [ ! -d "$3/.git" ]; then
    git init -q "$3"
    git -C "$3" remote add origin "$1"
    git -C "$3" fetch -q --depth 1 origin "$2"
    git -C "$3" checkout -q FETCH_HEAD
  fi
  test "$(git -C "$3" rev-parse HEAD)" = "$2" || { echo "$1 is not at $2" >&2; exit 1; }
}

# Build one package of a checked-out source for every ABI: build_pkg <id> <src-dir> <pkg> [tags] [GOTOOLCHAIN]
build_pkg() {
  local id="$1" src="$2" pkg="$3" tags="${4:-}" toolchain="${5:-auto}" lib abi
  lib="$(lib_of "$id")"
  for abi in $ABIS; do
    mkdir -p "$JNI/$abi"
    (cd "$src" && GOTOOLCHAIN="$toolchain" GOARCH="$(goarch_of "$abi")" GOARM="$(goarm_of "$abi")" \
      go build -trimpath -buildvcs=false ${tags:+-tags "$tags"} -ldflags "-s -w -buildid=" -o "$JNI/$abi/$lib" "$pkg")
    ls -l "$JNI/$abi/$lib"
  done
}

# Engines built from the reusable *-binary.yml workflows' pins: from_workflow <id> <workflow> <subdir> [pkg]
from_workflow() {
  local id="$1" wf="$2" sub="$3" pkg="${4:-.}" url sha tags gov dir
  url="$(yml_env "$wf" REPO_URL)"; sha="$(yml_env "$wf" PINNED_SHA)"; tags="$(yml_env "$wf" BUILD_TAGS || true)"
  gov="$(yml_go "$wf")"
  dir="${TMPDIR:-/tmp}/engine-src-$id-$sha"
  fetch_pinned "$url" "$sha" "$dir"
  local tc=auto
  [[ "$gov" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] && tc="go$gov"
  build_pkg "$id" "$dir/$sub" "$pkg" "$tags" "$tc"
}

# Geph: geph5-client v0.5.5 (commit pinned, MPL-2.0) as a shared library with the engine C ABI.
GEPH_REPO=https://github.com/geph-official/geph5.git
GEPH_TAG=geph5-client-v0.5.5
GEPH_SHA=cf2d90fbbd933b145c6fe1e426b4c908cdb9ca35
build_geph() {
  local abi cache="${GEPH_LIB_DIR:-}" src triple strip
  if [ -n "$cache" ] && [ -f "$cache/arm64-v8a/libgeph.so" ] && [ -f "$cache/armeabi-v7a/libgeph.so" ]; then
    for abi in $ABIS; do mkdir -p "$JNI/$abi"; cp "$cache/$abi/libgeph.so" "$JNI/$abi/libgeph.so"; ls -l "$JNI/$abi/libgeph.so"; done
    return 0
  fi
  src="${TMPDIR:-/tmp}/engine-src-geph-$GEPH_SHA"
  [ -d "$src/.git" ] || git clone -q --depth 1 --branch "$GEPH_TAG" "$GEPH_REPO" "$src"
  test "$(git -C "$src" rev-parse HEAD)" = "$GEPH_SHA" || { echo "geph5 is not at $GEPH_SHA" >&2; exit 1; }
  local crate="$src/binaries/geph5-client"
  cp "$SHIM_DIR/geph/blackdey_export.rs" "$crate/src/blackdey_export.rs"
  grep -q '^mod blackdey_export;' "$crate/src/lib.rs" || printf '\nmod blackdey_export;\n' >> "$crate/src/lib.rs"
  export ANDROID_NDK_HOME="$ANDROID_NDK_ROOT"
  "${REAL_GO:-go}" clean -cache >/dev/null 2>&1 || true   # room for the Rust build
  local targets=""
  for abi in $ABIS; do targets="$targets -t $abi"; done
  (cd "$src" && cargo ndk $targets --platform 24 build --release --locked -p geph5-client --lib)
  strip="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
  for abi in $ABIS; do
    case "$abi" in arm64-v8a) triple=aarch64-linux-android ;; armeabi-v7a) triple=armv7-linux-androideabi ;;
      x86_64) triple=x86_64-linux-android ;; x86) triple=i686-linux-android ;; esac
    mkdir -p "$JNI/$abi"
    cp "$src/target/$triple/release/libgeph5_client.so" "$JNI/$abi/libgeph.so"
    "$strip" --strip-unneeded "$JNI/$abi/libgeph.so"
    ls -l "$JNI/$abi/libgeph.so"
    if [ -n "$cache" ]; then mkdir -p "$cache/$abi"; cp "$JNI/$abi/libgeph.so" "$cache/$abi/libgeph.so"; fi
  done
  rm -rf "$src/target"
}

collect() { # <out-dir>: jniLibs/<abi>/<lib> -> <out>/blackdey-engine-<id>-<abi>-<version>.so
  local out="$1" abi entry id lib ver
  mkdir -p "$out"
  for abi in $ABIS; do
    for entry in $ENGINES; do
      id="${entry%%:*}"; lib="$(lib_of "$id")"; ver="$(version_of "$id")"
      [ -f "$JNI/$abi/$lib" ] || { echo "missing $abi/$lib (not built)"; continue; }
      # Only real engine libraries: they must export the Blackdey engine C ABI.
      if command -v nm >/dev/null 2>&1 || [ -x "$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm" ]; then
        nmbin="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm"; [ -x "$nmbin" ] || nmbin=nm
        "$nmbin" -D --defined-only "$JNI/$abi/$lib" | grep -q ' blackdey_start$' \
          || { echo "$abi/$lib does not export blackdey_start" >&2; exit 1; }
      fi
      cp "$JNI/$abi/$lib" "$out/blackdey-engine-$id-$abi-$ver.so"
    done
  done
  ls -l "$out"
}

write_manifest() {
  local out="$1" first=1 f file rest id abi ver lib size sha urls b
  local serial; serial="${ENGINES_SERIAL:-$(date -u +%s)}"
  local tmp="$out/engines.json.tmp"
  {
    printf '{\n  "schema": 1,\n  "serial": %s,\n  "version": "%s",\n  "engines": [' "$serial" "$APP_VERSION"
    for f in "$out"/blackdey-engine-*.so; do
      [ -f "$f" ] || continue
      file=$(basename "$f")
      rest="${file#blackdey-engine-}"; rest="${rest%.so}"
      id="${rest%%-*}"; rest="${rest#*-}"
      case "$rest" in
        arm64-v8a-*) abi=arm64-v8a ;; armeabi-v7a-*) abi=armeabi-v7a ;; x86_64-*) abi=x86_64 ;; x86-*) abi=x86 ;;
        *) echo "cannot read ABI from $file" >&2; exit 1 ;;
      esac
      ver="${rest#"$abi"-}"
      lib="$(lib_of "$id")"; [ -n "$lib" ] || { echo "unknown engine $id" >&2; exit 1; }
      size=$(stat -c %s "$f")
      sha=$(sha256sum "$f" | cut -d' ' -f1)
      urls=""
      for b in ${ENGINE_URL_BASES:-}; do
        case "$b" in https://*) ;; *) continue ;; esac
        urls="$urls${urls:+, }\"${b%/}/$file\""
      done
      [ $first -eq 1 ] || printf ','
      first=0
      printf '\n    {"id": "%s", "version": "%s", "abi": "%s", "lib": "%s", "file": "%s", "size": %s, "sha256": "%s", "urls": [%s]}' \
        "$id" "$ver" "$abi" "$lib" "$file" "$size" "$sha" "$urls"
    done
    printf '\n  ]\n}\n'
  } > "$tmp"
  mv "$tmp" "$out/engines.json"
  echo "wrote $out/engines.json"; cat "$out/engines.json"
}

pubkey_of_pem() { # <pem-file> -> base64 of the raw 32-byte Ed25519 public key
  openssl pkey -in "$1" -pubout -outform DER | tail -c 32 | base64 -w0
}

sign_manifest() {
  local out="$1"
  : "${ENGINES_SIGNING_KEY:?set ENGINES_SIGNING_KEY to the Ed25519 private key (PEM)}"
  local key; key="$(mktemp)"; chmod 600 "$key"
  trap 'rm -f "$key" "$key.sig"' RETURN
  printf '%s\n' "$ENGINES_SIGNING_KEY" > "$key"
  openssl pkey -in "$key" -noout 2>/dev/null || { echo "ENGINES_SIGNING_KEY is not a PEM private key" >&2; return 1; }
  openssl pkeyutl -sign -inkey "$key" -rawin -in "$out/engines.json" -out "$key.sig"
  test "$(stat -c %s "$key.sig")" = 64 || { echo "unexpected signature size" >&2; return 1; }
  base64 -w0 "$key.sig" > "$out/engines.json.sig"
  echo >> "$out/engines.json.sig"
  local pub; pub="$(pubkey_of_pem "$key")"
  verify_sig "$out" "$pub"
  echo "signed $out/engines.json; public key (ENGINES_PUBKEY): $pub"
}

verify_sig() { # <out-dir> <pubkey-b64>
  local out="$1" pub="$2" tmp; tmp="$(mktemp -d)"
  # SubjectPublicKeyInfo DER for Ed25519 = fixed 12-byte prefix + the 32-byte key.
  { printf '\x30\x2a\x30\x05\x06\x03\x2b\x65\x70\x03\x21\x00'; printf '%s' "$pub" | base64 -d; } > "$tmp/pub.der"
  openssl pkey -pubin -inform DER -in "$tmp/pub.der" -out "$tmp/pub.pem"
  base64 -d "$out/engines.json.sig" > "$tmp/sig.bin"
  openssl pkeyutl -verify -pubin -inkey "$tmp/pub.pem" -rawin -in "$out/engines.json" -sigfile "$tmp/sig.bin"
  rm -rf "$tmp"
}

verify_files() { # <out-dir>
  local out="$1"
  python3 - "$out" <<'PY'
import hashlib, json, os, sys
out = sys.argv[1]
m = json.load(open(os.path.join(out, "engines.json")))
assert m["schema"] == 1 and m["serial"] >= 0
for e in m["engines"]:
    p = os.path.join(out, e["file"])
    data = open(p, "rb").read()
    assert len(data) == e["size"], f"{e['file']}: size"
    assert hashlib.sha256(data).hexdigest() == e["sha256"], f"{e['file']}: sha256"
print(f"{len(m['engines'])} engine files match engines.json")
PY
}

cmd="${1:-}"; shift || true
case "$cmd" in
  build)
    out="$1"
    use_shim
    # Engines whose own build scripts already pin their source (core/*/build-android.sh): the shim
    # turns their go build into the library build.
    for core in amnezia openvpn outline dnstt lantern unbounded urnetwork v2; do
      echo "== $core"
      bash "$ROOT/core/$core/build-android.sh" $ABIS
    done
    # Foxy sing-box: same pin as the add-on build in .github/workflows/build.yml.
    echo "== foxybox"
    fx="${TMPDIR:-/tmp}/engine-src-foxybox"
    if [ ! -d "$fx/.git" ]; then git clone -q --depth 1 --branch v1.0.0-masque https://github.com/Vauth/sing-box.git "$fx"; fi
    test "$(git -C "$fx" rev-parse HEAD)" = 9be46c8d5c37b5832a879ec78b2c8d75f3286c20
    build_pkg foxybox "$fx" ./cmd/sing-box with_quic,with_utls
    # Engines pinned in reusable workflows.
    echo "== fluxcore";     from_workflow fluxcore     fluxcore-binary.yml       .
    echo "== openrung";     from_workflow openrung     openrung-proxy-binary.yml .
    echo "== sstp";         from_workflow sstp         sstp-proxy-binary.yml     client
    echo "== proxyharvest"; from_workflow proxyharvest proxyharvest-binary.yml   .
    echo "== nulldpi";      from_workflow nulldpi      nulldpi-binary.yml        cli
    # Snowflake: same pin as the bundled/add-on build (core/snowflake/build-android.sh). In-app it
    # runs in an engine host as a managed transport and tor reaches it over SOCKS5.
    echo "== snowflake";    bash "$ROOT/core/snowflake/build-android.sh" $ABIS
    # Opera Proxy: the add-on uses the fork's prebuilt release (opera-proxy-binary.yml, v1.32.0);
    # the in-app library is built from that same tag's source (commit pinned here).
    echo "== opera"
    op="${TMPDIR:-/tmp}/engine-src-opera-41ae319812170ca1bcbc7e4e35ada2aad46509ea"
    fetch_pinned https://github.com/Alexey71/opera-proxy.git 41ae319812170ca1bcbc7e4e35ada2aad46509ea "$op"
    build_pkg opera "$op" . "" auto
    echo "== geph";         build_geph
    collect "$out"
    write_manifest "$out"
    ;;
  geph)
    out="$1"
    : "${ANDROID_NDK_ROOT:=${ANDROID_NDK_HOME:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/ndk/26.3.11579264}}"
    export ANDROID_NDK_ROOT
    test -d "$ANDROID_NDK_ROOT" || { echo "Android NDK not found (ANDROID_NDK_ROOT)" >&2; exit 1; }
    build_geph
    ENGINES="$(echo "$ENGINES" | grep '^geph:')"
    collect "$out"
    ;;
  add)
    python3 - "$1" "${ENGINES_SERIAL:-$(date -u +%s)}" "$ENGINES" <<'PY'
import hashlib, json, os, re, sys
out, serial, table = sys.argv[1], int(sys.argv[2]), sys.argv[3]
libs = {l.split(":")[0]: l.split(":")[1] for l in table.split() if l}
path = os.path.join(out, "engines.json")
m = json.load(open(path))
listed = {e["file"] for e in m["engines"]}
for f in sorted(os.listdir(out)):
    g = re.fullmatch(r"blackdey-engine-([a-z0-9]+)-(arm64-v8a|armeabi-v7a|x86_64|x86)-(.+)\.so", f)
    if not g or f in listed:
        continue
    data = open(os.path.join(out, f), "rb").read()
    m["engines"].append({"id": g[1], "version": g[3], "abi": g[2], "lib": libs[g[1]], "file": f,
                         "size": len(data), "sha256": hashlib.sha256(data).hexdigest(), "urls": []})
    print("added", f)
m["serial"] = max(serial, m["serial"] + 1)
with open(path, "w") as fh:
    fh.write("{\n  \"schema\": %d,\n  \"serial\": %d,\n  \"version\": %s,\n  \"engines\": [" % (m["schema"], m["serial"], json.dumps(m["version"])))
    fh.write(",".join("\n    " + json.dumps(e) for e in m["engines"]))
    fh.write("\n  ]\n}\n")
print(open(path).read())
PY
    ;;
  manifest) write_manifest "$1" ;;
  sign) sign_manifest "$1" ;;
  verify) verify_sig "$1" "$2"; verify_files "$1" ;;
  *)
    echo "usage: $0 build <out-dir> | geph <out-dir> | add <out-dir> | manifest <out-dir> | sign <out-dir> | verify <out-dir> <pubkey-b64>" >&2
    exit 2 ;;
esac
