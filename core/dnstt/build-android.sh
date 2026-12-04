#!/usr/bin/env bash
# Builds dnstt-client (David Fifield, public domain CC0) for the DNS Tunnel engine.
# Built from upstream source pinned below, unmodified, as libdnstt.so, an executable the app runs from
# nativeLibraryDir. Needs git and the Go toolchain the source asks for (GOTOOLCHAIN fetches it
# when the installed Go is older); falls back to the Android NDK if a pure-Go build fails.
# Output: app/src/main/jniLibs/<abi>/libdnstt.so. The binary is never committed.
#
#   core/dnstt/build-android.sh               # arm64-v8a and armeabi-v7a
#   core/dnstt/build-android.sh arm64-v8a     # one ABI
set -euo pipefail

REPO=https://www.bamsoftware.com/git/dnstt.git
REF=refs/tags/v1.20260501.0
COMMIT=0c5c52a57d899c05428c116898941761a2ed83c2
PKG=./dnstt-client
TAGS=""
LDFLAGS="-s -w -buildid="

here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
ndk="${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/ndk/26.3.11579264}}"
host_tag="$(uname -s | tr '[:upper:]' '[:lower:]')-x86_64"
src="${SRC_DIR:-${TMPDIR:-/tmp}/dnstt-$COMMIT}"
export GOTOOLCHAIN="${GOTOOLCHAIN:-auto}"

if [[ ! -d "$src/.git" ]]; then
  git init -q "$src"
  git -C "$src" fetch -q --depth 1 "$REPO" "$REF"
  git -C "$src" checkout -q FETCH_HEAD
fi
test "$(git -C "$src" rev-parse HEAD)" = "$COMMIT" || { echo "dnstt: $REF is not $COMMIT" >&2; exit 1; }

build_one() { # <abi> <goarch> <goarm> <ndk clang>
  local out="$root/app/src/main/jniLibs/$1/libdnstt.so"
  mkdir -p "$(dirname "$out")"
  (
    cd "$src"
    if ! GOOS=android GOARCH="$2" GOARM="$3" CGO_ENABLED=0 go build -trimpath -buildvcs=false \
        -tags "$TAGS" -ldflags "$LDFLAGS" -o "$out" "$PKG"; then
      local cc="$ndk/toolchains/llvm/prebuilt/$host_tag/bin/$4"
      [[ -x "$cc" ]] || { echo "NDK clang not found: $cc" >&2; exit 1; }
      GOOS=android GOARCH="$2" GOARM="$3" CGO_ENABLED=1 CC="$cc" go build -trimpath -buildvcs=false \
        -tags "$TAGS" -ldflags "$LDFLAGS" -o "$out" "$PKG"
    fi
  )
  ls -l "$out"
  sha256sum "$out" 2>/dev/null || shasum -a 256 "$out"
}

abis=("${@:-arm64-v8a armeabi-v7a}")
for abi in ${abis[@]}; do
  case "$abi" in
    arm64-v8a)   build_one arm64-v8a arm64 "" aarch64-linux-android24-clang ;;
    armeabi-v7a) build_one armeabi-v7a arm 7 armv7a-linux-androideabi24-clang ;;
    x86_64)      build_one x86_64 amd64 "" x86_64-linux-android24-clang ;;
    *) echo "Unsupported ABI: $abi" >&2; exit 2 ;;
  esac
done
