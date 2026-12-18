#!/usr/bin/env bash
# Builds CPython for Android with CPython's own Android/android.py (CPython 3.13 or newer) and zips it as
#   python3-<version>-<abi>.zip  containing  bin/python3  bin/python3.bin  lib/...  share/cacert.pem
# bin/python3 is a wrapper that sets PYTHONHOME, LD_LIBRARY_PATH and SSL_CERT_FILE and starts python3.bin.
#
# Usage: native/build_python.sh <python-version> <abi> <output-dir>
#        e.g. native/build_python.sh 3.13.5 arm64-v8a ./dist
# Supported ABIs: arm64-v8a and x86_64 only (CPython does not support 32-bit Android).
#
# EXPERIMENTAL, NOT RUN BY THE AUTHOR. CPython's Android build is designed to be embedded in an app; running
# its python executable from a shell on the device is an assumption that has to be proven by the app's
# "python3 --version" install test. The first CI run may need adjustments.
set -euo pipefail

VERSION="${1:?python version, e.g. 3.13.5}"
ABI="${2:?arm64-v8a | x86_64}"
OUT_DIR="$(mkdir -p "${3:?output directory}" && cd "$3" && pwd)"

case "$ABI" in
  arm64-v8a) HOST=aarch64-linux-android ;;
  x86_64)    HOST=x86_64-linux-android ;;
  *) echo "CPython supports only arm64-v8a and x86_64 on Android (got $ABI)." >&2; exit 1 ;;
esac

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
git clone --depth 1 --branch "v${VERSION}" https://github.com/python/cpython.git "$WORK/src"
cd "$WORK/src"

# android-env.sh wants this exact NDK inside ANDROID_HOME (see Android/android-env.sh in the CPython tree).
NDK_WANTED="$(grep -oE 'ndk_version=[0-9.]+' Android/android-env.sh | head -n 1 | cut -d= -f2 || true)"
if [ -n "$NDK_WANTED" ] && [ ! -d "${ANDROID_HOME:?ANDROID_HOME is not set}/ndk/$NDK_WANTED" ]; then
  yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "ndk;$NDK_WANTED" > /dev/null
fi

python3 Android/android.py build "$HOST"

PREFIX="$WORK/src/cross-build/$HOST/prefix"
echo "== prefix contents"
ls -la "$PREFIX" "$PREFIX/bin" "$PREFIX/lib" || true
PYBIN="$(ls "$PREFIX"/bin/python3.[0-9]* 2>/dev/null | head -n 1 || true)"
if [ -z "$PYBIN" ]; then
  echo "CPython's Android build did not install a python3.x executable in $PREFIX/bin." >&2
  exit 1
fi

PKG="$WORK/pkg"
mkdir -p "$PKG/bin" "$PKG/share"
cp "$PYBIN" "$PKG/bin/python3.bin"
cp -r "$PREFIX/lib" "$PKG/lib"
# Not needed to run scripts such as yt-dlp: tests, GUI and docs.
find "$PKG/lib" -type d \( -name test -o -name tests -o -name idlelib -o -name tkinter -o -name turtledemo -o -name __pycache__ \) -prune -exec rm -rf {} + 2>/dev/null || true
find "$PKG/lib" -name '*.a' -delete
curl -fsSL https://curl.se/ca/cacert.pem -o "$PKG/share/cacert.pem"
cat > "$PKG/bin/python3" <<'WRAPPER'
#!/system/bin/sh
dir=$(cd "$(dirname "$0")" && pwd)
root=$(dirname "$dir")
export PYTHONHOME="$root"
export PYTHONDONTWRITEBYTECODE=1
export SSL_CERT_FILE="$root/share/cacert.pem"
export LD_LIBRARY_PATH="$root/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
exec "$dir/python3.bin" "$@"
WRAPPER
chmod 755 "$PKG/bin/python3" "$PKG/bin/python3.bin"
(cd "$PKG" && zip -qr "$OUT_DIR/python3-${VERSION}-${ABI}.zip" bin lib share)
echo "Built $OUT_DIR/python3-${VERSION}-${ABI}.zip"
