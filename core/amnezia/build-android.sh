#!/usr/bin/env bash
# Builds the Amnezia core (libamnezia.so, an executable the app runs from nativeLibraryDir)
# for the APK ABIs. Needs Go 1.25+; armeabi-v7a also needs the Android NDK (Go links android/arm
# externally). Output: app/src/main/jniLibs/<abi>/libamnezia.so
#
#   core/amnezia/build-android.sh               # arm64-v8a and armeabi-v7a
#   core/amnezia/build-android.sh arm64-v8a     # one ABI
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
ndk="${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/ndk/26.3.11579264}}"
host_tag="$(uname -s | tr '[:upper:]' '[:lower:]')-x86_64"

build_one() { # <abi> <goarch> <goarm> <ndk clang>
  local out="$root/app/src/main/jniLibs/$1/libamnezia.so"
  mkdir -p "$(dirname "$out")"
  (
    cd "$here"
    if ! GOOS=android GOARCH="$2" GOARM="$3" CGO_ENABLED=0 go build -trimpath -buildvcs=false \
        -ldflags "-s -w -buildid=" -o "$out" . 2>/dev/null; then
      local cc="$ndk/toolchains/llvm/prebuilt/$host_tag/bin/$4"
      [[ -x "$cc" ]] || { echo "NDK clang not found: $cc" >&2; exit 1; }
      GOOS=android GOARCH="$2" GOARM="$3" CGO_ENABLED=1 CC="$cc" go build -trimpath -buildvcs=false \
        -ldflags "-s -w -buildid=" -o "$out" .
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
