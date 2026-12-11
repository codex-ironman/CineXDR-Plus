#!/bin/sh
# CineXDR for Linux, put together on a Mac: the jars from Gradle here, then an Ubuntu 22.04 container
# (tools/linux/Dockerfile, through Docker) makes the AppImage. ARCH=x64 (default) or arm64.
#   sh tools/linux.sh [out file]
set -eu
cd "$(dirname "$0")/.."
ARCH=${ARCH:-x64}; P=$([ "$ARCH" = arm64 ] && echo linux/arm64 || echo linux/amd64)
V=$(sed -n 's/.*APP_VERSION = "\([^"]*\)".*/\1/p' shared/src/commonMain/kotlin/AppVersion.kt)
OUT=${1:-desktopApp/build/linux-$ARCH/streamlah-linux-$ARCH-v$V.AppImage}
docker info >/dev/null 2>&1 || { open -g -a Docker; i=0; until docker info >/dev/null 2>&1; do i=$((i+1)); [ $i -gt 60 ] && { echo "Docker didn't start" >&2; exit 1; }; sleep 3; done; }
./gradlew -q -Pkotlin.incremental=false -Parch="$ARCH" :desktopApp:linuxJars
docker build -q --platform "$P" -t "streamlah-linux-$ARCH" tools/linux >/dev/null
mkdir -p "$(dirname "$OUT")"
docker run --rm --platform "$P" -v "$PWD:/src:ro" -v "$(cd "$(dirname "$OUT")" && pwd):/out" -w /src "streamlah-linux-$ARCH" \
  sh tools/linux/pack.sh "desktopApp/build/linux-$ARCH/jars" "$V" "/out/$(basename "$OUT")"
# Tried on a plain Ubuntu 24.04 desktop (NOCHECK=1 skips it).
[ "${NOCHECK:-}" = 1 ] && exit 0
docker build -q --platform "$P" -t "streamlah-linux-test-$ARCH" tools/linux/test >/dev/null
docker run --rm --platform "$P" -v "$PWD/tools/linux/check.sh:/check.sh:ro" -v "$(cd "$(dirname "$OUT")" && pwd)/$(basename "$OUT"):/app.AppImage:ro" "streamlah-linux-test-$ARCH" sh /check.sh /app.AppImage \
  || { echo "The Linux $ARCH app failed its check" >&2; exit 1; }
