#!/usr/bin/env bash
# Cross-compiles FFmpeg and FFprobe for Android with the NDK and zips them as
#   ffmpeg-<version>-<abi>.zip  containing  bin/ffmpeg  bin/ffprobe
#
# Usage: native/build_ffmpeg.sh <ffmpeg-version> <abi> <output-dir>
#        e.g. native/build_ffmpeg.sh 7.1.1 arm64-v8a ./dist
#
# NOT RUN BY THE AUTHOR. It follows FFmpeg's documented Android cross-compile flow; the first
# CI run may need small adjustments. The build is minimal on purpose: no external libraries
# (--disable-autodetect), only zlib. Without a TLS library FFmpeg cannot open https URLs;
# yt-dlp downloads the media itself and only hands local files to FFmpeg.
set -euo pipefail

VERSION="${1:?ffmpeg version, e.g. 7.1.1}"
ABI="${2:?arm64-v8a | armeabi-v7a | x86_64}"
OUT_DIR="$(mkdir -p "${3:?output directory}" && cd "$3" && pwd)"
API=24

NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  echo "Android NDK not found (set ANDROID_NDK_LATEST_HOME or ANDROID_NDK_HOME)." >&2
  exit 1
fi
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64"

case "$ABI" in
  arm64-v8a)   ARCH=aarch64; CLANG_TRIPLE=aarch64-linux-android;      EXTRA_ARGS=(--cpu=armv8-a) ;;
  armeabi-v7a) ARCH=arm;     CLANG_TRIPLE=armv7a-linux-androideabi;   EXTRA_ARGS=(--cpu=armv7-a) ;;
  x86_64)      ARCH=x86_64;  CLANG_TRIPLE=x86_64-linux-android;       EXTRA_ARGS=(--disable-x86asm) ;;
  *) echo "Unsupported ABI: $ABI" >&2; exit 1 ;;
esac

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

git clone --depth 1 --branch "n${VERSION}" https://github.com/FFmpeg/FFmpeg.git "$WORK/src"
cd "$WORK/src"

./configure \
  --prefix="$WORK/install" \
  --enable-cross-compile --target-os=android --arch="$ARCH" "${EXTRA_ARGS[@]}" \
  --sysroot="$TOOLCHAIN/sysroot" \
  --cc="$TOOLCHAIN/bin/${CLANG_TRIPLE}${API}-clang" \
  --cxx="$TOOLCHAIN/bin/${CLANG_TRIPLE}${API}-clang++" \
  --ar="$TOOLCHAIN/bin/llvm-ar" \
  --nm="$TOOLCHAIN/bin/llvm-nm" \
  --ranlib="$TOOLCHAIN/bin/llvm-ranlib" \
  --strip="$TOOLCHAIN/bin/llvm-strip" \
  --disable-autodetect --enable-zlib \
  --disable-doc --disable-debug --disable-ffplay \
  --disable-shared --enable-static --enable-pic \
  --extra-cflags="-fPIE -O2" --extra-ldflags="-pie"

make -j"$(nproc)"
make install

PKG="$WORK/pkg"
mkdir -p "$PKG/bin"
cp "$WORK/install/bin/ffmpeg" "$WORK/install/bin/ffprobe" "$PKG/bin/"
"$TOOLCHAIN/bin/llvm-strip" "$PKG/bin/ffmpeg" "$PKG/bin/ffprobe"
(cd "$PKG" && zip -qr "$OUT_DIR/ffmpeg-${VERSION}-${ABI}.zip" bin)
echo "Built $OUT_DIR/ffmpeg-${VERSION}-${ABI}.zip"
