#!/usr/bin/env bash
# Builds the official Snowflake client (Tor's WebRTC pluggable transport, BSD-3-Clause) as
# libsnowflake.so, an executable tor runs from nativeLibraryDir (ClientTransportPlugin exec), for
# the APK ABIs. Source: the Tor Project's own repository, pinned below; nothing is patched.
# Needs git and the Go toolchain the source asks for (GOTOOLCHAIN fetches it when the installed Go
# is older); armeabi-v7a falls back to the Android NDK if a pure-Go build fails.
# Output: app/src/main/jniLibs/<abi>/libsnowflake.so
#
#   core/snowflake/build-android.sh               # arm64-v8a and armeabi-v7a
#   core/snowflake/build-android.sh arm64-v8a     # one ABI
set -euo pipefail

TAG=v2.15.4
COMMIT=1c644981fb5628880eb7d66baa8099a02aad4052
REPO=https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/snowflake.git

here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
ndk="${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/ndk/26.3.11579264}}"
host_tag="$(uname -s | tr '[:upper:]' '[:lower:]')-x86_64"
src="${SNOWFLAKE_SRC:-${TMPDIR:-/tmp}/snowflake-$TAG}"
export GOTOOLCHAIN="${GOTOOLCHAIN:-auto}"

if [[ ! -d "$src/.git" ]]; then
  git clone --depth 1 --branch "$TAG" "$REPO" "$src"
fi
test "$(git -C "$src" rev-parse HEAD)" = "$COMMIT" || { echo "snowflake $TAG is not $COMMIT" >&2; exit 1; }

# -checklinkname=0: the client lists network interfaces through wlynxg/anet on Android (the
# plain net package cannot there), which links to a net internal that newer Go only allows with it.
LDFLAGS="-s -w -buildid= -checklinkname=0"

build_one() { # <abi> <goarch> <goarm> <ndk clang>
  local out="$root/app/src/main/jniLibs/$1/libsnowflake.so"
  mkdir -p "$(dirname "$out")"
  (
    cd "$src"
    if ! GOOS=android GOARCH="$2" GOARM="$3" CGO_ENABLED=0 go build -trimpath -buildvcs=false \
        -ldflags "$LDFLAGS" -o "$out" ./client; then
      local cc="$ndk/toolchains/llvm/prebuilt/$host_tag/bin/$4"
      [[ -x "$cc" ]] || { echo "NDK clang not found: $cc" >&2; exit 1; }
      GOOS=android GOARCH="$2" GOARM="$3" CGO_ENABLED=1 CC="$cc" go build -trimpath -buildvcs=false \
        -ldflags "$LDFLAGS" -o "$out" ./client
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
