#!/bin/sh
# CineXDR's Flatpak for Linux, made on a Mac from its AppImage (tools/linux.sh) through Docker, then installed and
# tried in a container of its own. ARCH=x64 (default) or arm64.
#   sh tools/linux-flatpak.sh [AppImage] [out file]
set -eu
cd "$(dirname "$0")/.."
ARCH=${ARCH:-x64}; P=$([ "$ARCH" = arm64 ] && echo linux/arm64 || echo linux/amd64); RT=${RUNTIME:-25.08}
V=$(sed -n 's/.*APP_VERSION = "\([^"]*\)".*/\1/p' shared/src/commonMain/kotlin/AppVersion.kt)
IMG=${1:-desktopApp/build/linux-$ARCH/streamlah-linux-$ARCH-v$V.AppImage}
OUT=${2:-desktopApp/build/linux-$ARCH/streamlah-linux-$ARCH-v$V.flatpak}
[ -f "$IMG" ] || NOCHECK=1 sh tools/linux.sh "$IMG"
docker info >/dev/null 2>&1 || { open -g -a Docker; i=0; until docker info >/dev/null 2>&1; do i=$((i+1)); [ $i -gt 60 ] && { echo "Docker didn't start" >&2; exit 1; }; sleep 3; done; }
docker build -q --platform "$P" --build-arg RUNTIME="$RT" -t "streamlah-flatpak-$ARCH" tools/linux/flatpak >/dev/null
mkdir -p "$(dirname "$OUT")"; O=$(cd "$(dirname "$OUT")" && pwd); I=$(cd "$(dirname "$IMG")" && pwd)/$(basename "$IMG")
# Flatpak builds and runs in sandboxes of its own, which a container lets it make only when privileged.
docker run --rm --privileged --platform "$P" -v "$PWD:/src:ro" -v "$I:/app.AppImage:ro" -v "$O:/out" -w /src "streamlah-flatpak-$ARCH" \
  sh tools/linux/flatpak/build.sh /app.AppImage "$V" "/out/$(basename "$OUT")" "$RT"
[ "${NOCHECK:-}" = 1 ] && exit 0
EMU=$([ "$ARCH" = x64 ] && [ "$(uname -m)" = arm64 ] && echo 1 || echo 0)
docker run --rm --privileged --platform "$P" -e ONLY_INSTALL=$EMU -v "$PWD/tools/linux/flatpak/check.sh:/check.sh:ro" -v "$O/$(basename "$OUT"):/app.flatpak:ro" "streamlah-flatpak-$ARCH" sh /check.sh /app.flatpak \
  || { echo "The Linux $ARCH Flatpak failed its check" >&2; exit 1; }
