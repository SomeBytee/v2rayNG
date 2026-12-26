#!/usr/bin/env bash
# Builds the mod plugin sidecars (SSH, AmneziaWG, DNSTT, Slipstream)
# from mod-plugins/ source and copies them into V2rayNG/app/libs/<abi>/
# as lib<name>.so, following the libhysteria2.sh pattern. Existing
# contents of app/libs (libv2ray.aar, libhysteria2.so, ...) are kept.
set -euo pipefail

cd "$(dirname "$0")/../.."
ROOT="$(pwd)"
NDK="${ANDROID_NDK_HOME:-${NDK_HOME:-}}"
if [ -z "$NDK" ]; then
  echo "ANDROID_NDK_HOME / NDK_HOME not set" >&2
  exit 1
fi
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"

cd "$ROOT/mod-plugins"
go version
go mod download

# abi:goarch:clang-target
TARGETS=(
  "arm64-v8a:arm64:aarch64-linux-android21"
  "armeabi-v7a:arm:armv7a-linux-androideabi21"
  "x86_64:amd64:x86_64-linux-android21"
  "x86:386:i686-linux-android21"
)
PLUGINS=(libssh libawg libdnstt libslipstream)

for entry in "${TARGETS[@]}"; do
  IFS=: read -r abi goarch clang_target <<<"$entry"
  out_dir="$ROOT/V2rayNG/app/libs/$abi"
  mkdir -p "$out_dir"
  for plugin in "${PLUGINS[@]}"; do
    echo "== $plugin $abi =="
    CGO_ENABLED=1 \
    CC="$TOOLCHAIN/${clang_target}-clang" \
    CGO_LDFLAGS="-Wl,-z,max-page-size=16384" \
    GOOS=android GOARCH="$goarch" \
      go build -trimpath -ldflags "-s -w -buildid=" -buildvcs=false \
      -o "$out_dir/${plugin}.so" "./cmd/${plugin}"
  done
done

echo "Plugin sidecars built:"
find "$ROOT/V2rayNG/app/libs" -name 'lib*.so' -exec ls -la {} \;
