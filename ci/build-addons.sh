#!/usr/bin/env bash
# Engine add-ons: tiny code-free APKs that each carry one exec'd engine binary, so the base APK
# stays small. The app runs the binary from the add-on's nativeLibraryDir after checking that the
# add-on is signed with the app's own key (app/src/main/java/.../engine/addon/EngineAddons.kt).
#
#   ci/build-addons.sh stash <stash-dir>
#       Moves every add-on .so out of app/src/main/jniLibs/<abi>/ into <stash-dir>/<abi>/
#       (run before :app:assembleRelease so the base APK does not carry them).
#   ci/build-addons.sh build <stash-dir> <out-dir>
#       Builds blackdey-addon-<id>-<abi>.apk for every stashed binary, signed with the release key.
#       Needs ANDROID_HOME (build-tools 35.0.0, platforms;android-35), KEYSTORE (path),
#       KEY_ALIAS and KEY_PASSWORD in the environment. Writes <out-dir>/addons.json at the end.
#   ci/build-addons.sh manifest <out-dir>
#       (Re)writes <out-dir>/addons.json: id, abi, file, size and SHA-256 of every
#       blackdey-addon-<id>-<abi>.apk in <out-dir>. The app reads it from each mirror
#       (engine/addon/AddonHosting.kt holds the mirror list) and checks size + SHA-256 before
#       installing. Optional ADDON_URL_BASES="https://a/ https://b/" adds absolute per-file URLs;
#       leave it unset and the app uses its own mirror list. Publish addons.json next to the APKs.
#
# The ids and library names must match EngineAddons.all in the app.
set -euo pipefail

ADDONS="lantern:liblantern.so foxybox:libfoxybox.so openrung:libopenrung_proxy.so geph:libgeph.so
snowflake:libsnowflake.so unbounded:libunbounded.so openvpn:libopenvpn.so sstp:libsstp_proxy.so
fluxcore:libfluxcore.so dnstt:libdnstt.so opera:libopera_proxy.so nulldpi:libnulldpi.so
outline:liboutline.so amnezia:libamnezia.so proxyharvest:libproxyharvest.so arman:libarman.so
v2box:libv2box.so v2meta:libv2meta.so v2juicity:libv2juicity.so urnetwork:liburnetwork.so"
ABIS="arm64-v8a armeabi-v7a"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JNI="$ROOT/app/src/main/jniLibs"


write_manifest() {
  out="$1"
  version=$(grep -m1 'versionName = ' "$ROOT/app/build.gradle.kts" | sed 's/.*"\(.*\)".*/\1/')
  tmp="$out/addons.json.tmp"
  {
    printf '{\n  "schema": 1,\n  "version": "%s",\n  "addons": [' "$version"
    first=1
    for apk in "$out"/blackdey-addon-*-*.apk; do
      [ -f "$apk" ] || continue
      file=$(basename "$apk")
      rest="${file#blackdey-addon-}"; rest="${rest%.apk}"
      id="${rest%%-*}"; abi="${rest#*-}"
      size=$(stat -c %s "$apk")
      sha=$(sha256sum "$apk" | cut -d' ' -f1)
      urls=""
      for b in ${ADDON_URL_BASES:-}; do
        case "$b" in https://*) ;; *) continue ;; esac
        b="${b%/}/"
        urls="$urls${urls:+, }\"$b$file\""
      done
      [ $first -eq 1 ] || printf ','
      first=0
      printf '\n    {"id": "%s", "abi": "%s", "file": "%s", "size": %s, "sha256": "%s", "urls": [%s]}' \
        "$id" "$abi" "$file" "$size" "$sha" "$urls"
    done
    printf '\n  ]\n}\n'
  } > "$tmp"
  mv "$tmp" "$out/addons.json"
  echo "wrote $out/addons.json"; cat "$out/addons.json"
}

cmd="${1:-}"; shift || true
case "$cmd" in
  stash)
    stash="$1"
    for abi in arm64-v8a armeabi-v7a x86 x86_64; do
      for entry in $ADDONS; do
        lib="${entry#*:}"
        if [ -f "$JNI/$abi/$lib" ]; then
          mkdir -p "$stash/$abi"
          mv "$JNI/$abi/$lib" "$stash/$abi/$lib"
          echo "stashed $abi/$lib"
        fi
      done
    done
    echo "left in the base APK:"; ls -l "$JNI"/*/ || true
    ;;
  build)
    stash="$1"; out="$2"
    : "${ANDROID_HOME:?}" "${KEYSTORE:?}" "${KEY_PASSWORD:?}"
    alias="${KEY_ALIAS:-simorgh}"
    bt="$ANDROID_HOME/build-tools/35.0.0"
    jar="$ANDROID_HOME/platforms/android-35/android.jar"
    app_id=$(grep -m1 'applicationId = ' "$ROOT/app/build.gradle.kts" | sed 's/.*"\(.*\)".*/\1/')
    base_code=$(grep -m1 'versionCode = ' "$ROOT/app/build.gradle.kts" | sed 's/[^0-9]//g')
    version=$(grep -m1 'versionName = ' "$ROOT/app/build.gradle.kts" | sed 's/.*"\(.*\)".*/\1/')
    test -n "$app_id" && test -n "$base_code" && test -n "$version"
    mkdir -p "$out"
    work="$(mktemp -d)"
    built=0
    for abi in $ABIS; do
      case "$abi" in armeabi-v7a) suffix=1 ;; arm64-v8a) suffix=2 ;; *) suffix=0 ;; esac
      code=$((base_code * 10 + suffix))
      for entry in $ADDONS; do
        id="${entry%%:*}"; lib="${entry#*:}"
        src="$stash/$abi/$lib"
        [ -f "$src" ] || { echo "skip $id/$abi (no $lib)"; continue; }
        d="$work/$id-$abi"; mkdir -p "$d/stage/lib/$abi"
        cat > "$d/AndroidManifest.xml" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="$app_id.addon.$id">
    <application
        android:hasCode="false"
        android:extractNativeLibs="true"
        android:allowBackup="false"
        android:label="Blackdey add-on: $id" />
</manifest>
EOF
        "$bt/aapt2" link -o "$d/unaligned.apk" --manifest "$d/AndroidManifest.xml" -I "$jar" \
          --min-sdk-version 24 --target-sdk-version 35 --version-code "$code" --version-name "$version"
        cp "$src" "$d/stage/lib/$abi/$lib"
        # extractNativeLibs=true: Android unpacks the library at install time, so it may be
        # deflated in the APK (much smaller download). ADDON_STORE_UNCOMPRESSED=1 stores it instead.
        if [ "${ADDON_STORE_UNCOMPRESSED:-0}" = "1" ]; then zflag="-0"; else zflag="-9"; fi
        (cd "$d/stage" && zip -q -X $zflag "$d/unaligned.apk" "lib/$abi/$lib")
        "$bt/zipalign" -p -f 4 "$d/unaligned.apk" "$d/aligned.apk"
        apk="$out/blackdey-addon-$id-$abi.apk"
        "$bt/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$alias" \
          --ks-pass env:KEY_PASSWORD --key-pass env:KEY_PASSWORD \
          --min-sdk-version 24 --v4-signing-enabled false --out "$apk" "$d/aligned.apk"
        "$bt/apksigner" verify "$apk"
        "$bt/aapt2" dump badging "$apk" > "$d/badging.txt"; head -n 2 "$d/badging.txt"
        ls -l "$apk"
        built=$((built + 1))
      done
    done
    rm -rf "$work"
    test "$built" -gt 0 || { echo "no add-on APK was built"; exit 1; }
    echo "built $built add-on APKs"; ls -l "$out"
    write_manifest "$out"
    ;;
  manifest)
    write_manifest "$1"
    ;;
  *)
    echo "usage: $0 stash <stash-dir> | build <stash-dir> <out-dir> | manifest <out-dir>" >&2; exit 2 ;;
esac
