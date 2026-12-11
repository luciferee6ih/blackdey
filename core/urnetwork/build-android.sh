#!/usr/bin/env bash
# Builds URnetwork's SOCKS5 proxy (urnetwork/proxy ./socks, MPL-2.0) for the URnetwork engine.
# Built from upstream source pinned below, unmodified, as liburnetwork.so, an executable the app
# runs from the add-on's nativeLibraryDir. The proxy module builds against sibling checkouts
# (go.mod replace ../connect, ../glog, ../quic-go, ../userwireguard, ../gvisor), so each one is
# fetched at a pinned commit next to it. Needs git and Go (GOTOOLCHAIN fetches the go1.27.x the
# module asks for); falls back to the Android NDK if a pure-Go build fails.
# Output: app/src/main/jniLibs/<abi>/liburnetwork.so. The binary is never committed.
#
#   core/urnetwork/build-android.sh               # arm64-v8a and armeabi-v7a
#   core/urnetwork/build-android.sh arm64-v8a     # one ABI
set -euo pipefail

# repo:commit (all github.com/urnetwork/*; proxy, connect: MPL-2.0; glog: Apache-2.0;
# quic-go: MIT; userwireguard: wireguard-go fork, MIT; gvisor: Apache-2.0)
PINS="proxy:dbfda8ee2dae7f32779b82d8a755c4e81a025461
connect:7d4215d06c89d17c8fcf5391dc1df028753e10bd
glog:e4773a4579a56a710f4a90b68580d2e82263b114
quic-go:14f3d607d66fce12b2506ba61fa3d97d30012b70
userwireguard:342f0aa665469b97e4e3373ff80b167920c015ce
gvisor:0e19706f06fbe57278ddc24a88f07a7c3169a7a4"
PKG=./socks
LDFLAGS="-s -w -buildid= -checklinkname=0"

here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
ndk="${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/ndk/26.3.11579264}}"
host_tag="$(uname -s | tr '[:upper:]' '[:lower:]')-x86_64"
base="${SRC_DIR:-${TMPDIR:-/tmp}/urnetwork-src}"
export GOTOOLCHAIN="${GOTOOLCHAIN:-auto}"
mkdir -p "$base"

for pin in $PINS; do
  repo="${pin%%:*}"; commit="${pin##*:}"; dir="$base/$repo"
  if [[ ! -d "$dir/.git" ]]; then
    git init -q "$dir"
    git -C "$dir" fetch -q --depth 1 "https://github.com/urnetwork/$repo" "$commit"
    git -C "$dir" checkout -q FETCH_HEAD
  fi
  test "$(git -C "$dir" rev-parse HEAD)" = "$commit" || { echo "urnetwork/$repo is not $commit" >&2; exit 1; }
done

build_one() { # <abi> <goarch> <goarm> <ndk clang>
  local out="$root/app/src/main/jniLibs/$1/liburnetwork.so"
  mkdir -p "$(dirname "$out")"
  (
    cd "$base/proxy"
    if ! GOOS=android GOARCH="$2" GOARM="$3" CGO_ENABLED=0 go build -trimpath -buildvcs=false \
        -ldflags "$LDFLAGS" -o "$out" "$PKG"; then
      local cc="$ndk/toolchains/llvm/prebuilt/$host_tag/bin/$4"
      [[ -x "$cc" ]] || { echo "NDK clang not found: $cc" >&2; exit 1; }
      GOOS=android GOARCH="$2" GOARM="$3" CGO_ENABLED=1 CC="$cc" go build -trimpath -buildvcs=false \
        -ldflags "$LDFLAGS" -o "$out" "$PKG"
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
