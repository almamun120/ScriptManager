#!/usr/bin/env bash
# Cross-compiles aria2c (with OpenSSL for https) for Android with the NDK and zips it as
#   aria2c-<version>-<abi>.zip  containing  bin/aria2c  bin/aria2c.bin  share/cacert.pem
# bin/aria2c is a small wrapper that passes the bundled CA bundle to the real program (aria2c.bin),
# because Android has no usable OpenSSL default certificate directory.
#
# Usage: native/build_aria2c.sh <aria2-version> <abi> <output-dir>
#        e.g. native/build_aria2c.sh 1.37.0 arm64-v8a ./dist
#
# EXPERIMENTAL, NOT RUN BY THE AUTHOR. The first CI run may need adjustments.
# Metalink (libxml2/expat), c-ares, SQLite and SSH are disabled on purpose to keep the build small.
set -euo pipefail

VERSION="${1:?aria2 version, e.g. 1.37.0}"
ABI="${2:?arm64-v8a | armeabi-v7a | x86_64}"
OUT_DIR="$(mkdir -p "${3:?output directory}" && cd "$3" && pwd)"
API=24
OPENSSL_VERSION="3.0.15"

NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  echo "Android NDK not found (set ANDROID_NDK_LATEST_HOME or ANDROID_NDK_HOME)." >&2
  exit 1
fi
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64"

case "$ABI" in
  arm64-v8a)   HOST=aarch64-linux-android;    CLANG_TRIPLE=aarch64-linux-android;    OPENSSL_TARGET=android-arm64 ;;
  armeabi-v7a) HOST=arm-linux-androideabi;    CLANG_TRIPLE=armv7a-linux-androideabi; OPENSSL_TARGET=android-arm ;;
  x86_64)      HOST=x86_64-linux-android;     CLANG_TRIPLE=x86_64-linux-android;     OPENSSL_TARGET=android-x86_64 ;;
  *) echo "Unsupported ABI: $ABI" >&2; exit 1 ;;
esac

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
export ANDROID_NDK_ROOT="$NDK"
export PATH="$TOOLCHAIN/bin:$PATH"

echo "== OpenSSL $OPENSSL_VERSION"
curl -fsSL "https://github.com/openssl/openssl/releases/download/openssl-${OPENSSL_VERSION}/openssl-${OPENSSL_VERSION}.tar.gz" -o "$WORK/openssl.tar.gz"
mkdir "$WORK/openssl" && tar -xzf "$WORK/openssl.tar.gz" -C "$WORK/openssl" --strip-components=1
(
  cd "$WORK/openssl"
  ./Configure "$OPENSSL_TARGET" -D__ANDROID_API__="$API" no-shared no-tests no-ssl3 no-comp \
    --prefix="$WORK/ssl" --openssldir=/etc/ssl
  make -j"$(nproc)" build_libs
  make install_dev
)
SSL_LIBDIR="$WORK/ssl/lib"
[ -d "$SSL_LIBDIR" ] || SSL_LIBDIR="$WORK/ssl/lib64"

echo "== aria2 $VERSION"
curl -fsSL "https://github.com/aria2/aria2/releases/download/release-${VERSION}/aria2-${VERSION}.tar.xz" -o "$WORK/aria2.tar.xz"
mkdir "$WORK/aria2" && tar -xJf "$WORK/aria2.tar.xz" -C "$WORK/aria2" --strip-components=1
(
  cd "$WORK/aria2"
  ./configure --host="$HOST" \
    CC="$TOOLCHAIN/bin/${CLANG_TRIPLE}${API}-clang" \
    CXX="$TOOLCHAIN/bin/${CLANG_TRIPLE}${API}-clang++" \
    AR="$TOOLCHAIN/bin/llvm-ar" RANLIB="$TOOLCHAIN/bin/llvm-ranlib" STRIP="$TOOLCHAIN/bin/llvm-strip" \
    CFLAGS="-O2 -fPIE" CXXFLAGS="-O2 -fPIE" LDFLAGS="-pie" \
    OPENSSL_CFLAGS="-I$WORK/ssl/include" OPENSSL_LIBS="-L$SSL_LIBDIR -lssl -lcrypto" \
    ac_cv_func_malloc_0_nonnull=yes ac_cv_func_realloc_0_nonnull=yes \
    --enable-static --disable-shared --disable-nls \
    --with-openssl --without-gnutls --without-appletls --without-wintls \
    --without-libxml2 --without-libexpat --without-sqlite3 --without-libcares \
    --without-libssh2 --without-libgcrypt --without-libnettle --without-libgmp
  make -j"$(nproc)"
)

PKG="$WORK/pkg"
mkdir -p "$PKG/bin" "$PKG/share"
cp "$WORK/aria2/src/aria2c" "$PKG/bin/aria2c.bin"
"$TOOLCHAIN/bin/llvm-strip" "$PKG/bin/aria2c.bin"
curl -fsSL https://curl.se/ca/cacert.pem -o "$PKG/share/cacert.pem"
cat > "$PKG/bin/aria2c" <<'WRAPPER'
#!/system/bin/sh
dir=$(cd "$(dirname "$0")" && pwd)
exec "$dir/aria2c.bin" --ca-certificate="$dir/../share/cacert.pem" "$@"
WRAPPER
chmod 755 "$PKG/bin/aria2c" "$PKG/bin/aria2c.bin"
(cd "$PKG" && zip -qr "$OUT_DIR/aria2c-${VERSION}-${ABI}.zip" bin share)
echo "Built $OUT_DIR/aria2c-${VERSION}-${ABI}.zip"
