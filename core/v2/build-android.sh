#!/usr/bin/env bash
# Builds the cores of the V2 engine (the user's own configs: VLESS, VMess, Trojan, Shadowsocks,
# Hysteria/Hysteria2, TUIC, WireGuard, AnyTLS, ShadowTLS, NaiveProxy, Mieru, SSR, Snell, SSH,
# SOCKS, HTTP, Juicity). Each is built from upstream source pinned below, unmodified, as an
# executable the app runs from an add-on's nativeLibraryDir (engine/addon/EngineAddons.kt):
#
#   libv2box.so    sing-box v1.14.8   (GPL-3.0-or-later)  add-on "v2box"   front core, always used
#   libv2meta.so   mihomo  v1.19.34   (GPL-3.0)           add-on "v2meta"  Mieru, SSR, Snell, VLESS XHTTP
#   libv2juicity.so juicity v0.5.0 client (AGPL-3.0)      add-on "v2juicity" Juicity
#
# sing-box gets NaiveProxy (with_naive_outbound, cronet) only in a cgo build with the Android NDK;
# without the NDK, or if that link fails, it is built without it and the app hides Naive links
# (it reads the core's "Tags:" line from `libv2box.so version`).
# Output: app/src/main/jniLibs/<abi>/<lib>. The binaries are never committed.
#
#   core/v2/build-android.sh                         # every core, arm64-v8a and armeabi-v7a
#   core/v2/build-android.sh arm64-v8a               # one ABI
#   CORES="box meta" core/v2/build-android.sh        # a subset (box, meta, juicity)
set -euo pipefail

SB_REPO=https://github.com/SagerNet/sing-box
SB_REF=refs/tags/v1.14.8
SB_COMMIT=b5576563db0e9cd475f2140d40c269e99dab0085
SB_TAGS="with_gvisor,with_quic,with_wireguard,with_utls,badlinkname,tfogo_checklinkname0"
SB_NAIVE_TAG="with_naive_outbound"

MH_REPO=https://github.com/MetaCubeX/mihomo
MH_REF=refs/tags/v1.19.34
MH_COMMIT=0455d0d28c4526937380505153e65a843d8612e8
MH_TAGS=""  # no TUN or Tailscale here, so no gVisor (-10 MB)

JC_REPO=https://github.com/juicity/juicity
JC_REF=refs/tags/v0.5.0
JC_COMMIT=88dbf4f8efc54d70caf319ec79d0b7f12d70faf1

LDFLAGS="-s -w -buildid= -checklinkname=0"

here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
ndk="${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/ndk/26.3.11579264}}"
host_tag="$(uname -s | tr '[:upper:]' '[:lower:]')-x86_64"
tmp="${TMPDIR:-/tmp}"
export GOTOOLCHAIN="${GOTOOLCHAIN:-auto}"
cores="${CORES:-box meta juicity}"

fetch() { # <repo> <ref> <commit> <dir>
  if [[ ! -d "$4/.git" ]]; then
    git init -q "$4"
    git -C "$4" fetch -q --depth 1 "$1" "$2"
    git -C "$4" checkout -q FETCH_HEAD
  fi
  test "$(git -C "$4" rev-parse HEAD)" = "$3" || { echo "v2: $1 $2 is not $3" >&2; exit 1; }
}

out_for() { echo "$root/app/src/main/jniLibs/$1/$2"; }

report() { ls -l "$1"; sha256sum "$1" 2>/dev/null || shasum -a 256 "$1"; }

ndk_cc() { echo "$ndk/toolchains/llvm/prebuilt/$host_tag/bin/$1"; }

# Go links android/arm (32-bit) only externally, so that target needs cgo and the NDK clang;
# the other ABIs stay pure Go (CGO_ENABLED=0).
cgo_env() { # <goarch> <clang>
  local cc; cc="$(ndk_cc "$2")"
  if [[ "$1" == arm && -x "$cc" ]]; then echo "CGO_ENABLED=1 CC=$cc"; else echo "CGO_ENABLED=0"; fi
}

build_box() { # <abi> <goarch> <goarm> <clang>
  local src="${SB_SRC_DIR:-$tmp/v2box-$SB_COMMIT}" out; out="$(out_for "$1" libv2box.so)"
  fetch "$SB_REPO" "$SB_REF" "$SB_COMMIT" "$src"
  mkdir -p "$(dirname "$out")"
  local cc; cc="$(ndk_cc "$4")"
  (
    cd "$src"
    # 1) cgo with the NDK and NaiveProxy (cronet-go ships static Android libraries).
    if [[ -x "$cc" ]] && GOOS=android GOARCH="$2" GOARM="$3" CGO_ENABLED=1 CC="$cc" CXX="${cc}++" \
        go build -trimpath -buildvcs=false -tags "$SB_TAGS,$SB_NAIVE_TAG" -ldflags "$LDFLAGS" -o "$out" ./cmd/sing-box; then
      echo "v2box $1: built with NaiveProxy"
    else
      # 2) pure Go, no NaiveProxy.
      echo "v2box $1: building without NaiveProxy (no NDK clang at $cc, or the cronet link failed)"
      env GOOS=android GOARCH="$2" GOARM="$3" $(cgo_env "$2" "$4") \
        go build -trimpath -buildvcs=false -tags "$SB_TAGS" -ldflags "$LDFLAGS" -o "$out" ./cmd/sing-box
    fi
  )
  report "$out"
}

build_meta() { # <abi> <goarch> <goarm> <clang>
  local src="${MH_SRC_DIR:-$tmp/v2meta-$MH_COMMIT}" out; out="$(out_for "$1" libv2meta.so)"
  fetch "$MH_REPO" "$MH_REF" "$MH_COMMIT" "$src"
  mkdir -p "$(dirname "$out")"
  (
    cd "$src"
    env GOOS=android GOARCH="$2" GOARM="$3" $(cgo_env "$2" "$4") go build -trimpath -buildvcs=false -tags "$MH_TAGS" \
      -ldflags "$LDFLAGS -X github.com/metacubex/mihomo/constant.Version=v1.19.34" -o "$out" .
  )
  report "$out"
}

build_juicity() { # <abi> <goarch> <goarm> <clang>
  local src="${JC_SRC_DIR:-$tmp/v2juicity-$JC_COMMIT}" out; out="$(out_for "$1" libv2juicity.so)"
  fetch "$JC_REPO" "$JC_REF" "$JC_COMMIT" "$src"
  mkdir -p "$(dirname "$out")"
  (
    cd "$src"
    env GOOS=android GOARCH="$2" GOARM="$3" $(cgo_env "$2" "$4") go build -trimpath -buildvcs=false \
      -ldflags "-s -w -buildid=" -o "$out" ./cmd/client
  )
  report "$out"
}

abis=("${@:-arm64-v8a armeabi-v7a}")
for abi in ${abis[@]}; do
  case "$abi" in
    arm64-v8a)   args=(arm64-v8a arm64 "" aarch64-linux-android24-clang) ;;
    armeabi-v7a) args=(armeabi-v7a arm 7 armv7a-linux-androideabi24-clang) ;;
    x86_64)      args=(x86_64 amd64 "" x86_64-linux-android24-clang) ;;
    *) echo "Unsupported ABI: $abi" >&2; exit 2 ;;
  esac
  for core in $cores; do
    case "$core" in
      box) build_box "${args[@]}" ;;
      meta) build_meta "${args[@]}" ;;
      juicity) build_juicity "${args[@]}" ;;
      *) echo "unknown core $core" >&2; exit 2 ;;
    esac
  done
done
