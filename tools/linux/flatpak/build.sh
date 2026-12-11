#!/bin/sh
# Inside tools/linux/flatpak's container: CineXDR's AppImage, as it is, made a Flatpak (one file to install).
#   build.sh <AppImage> <version> <out .flatpak> <runtime branch>      run from the repo, mounted at /src
set -eu
IMG=$1 V=$2 OUT=$3 RT=$4 ID=com.cinexdr.app
W=$(mktemp -d); cp "$IMG" "$W/a"; chmod +x "$W/a"
# Emulated (x64 on a Mac), an AppImage's marker stops it from starting: it is unpacked instead.
printf '\0\0\0' | dd of="$W/a" bs=1 seek=8 count=3 conv=notrunc 2>/dev/null
(cd "$W" && ./a --appimage-extract >/dev/null)
B=$W/build
flatpak build-init "$B" "$ID" org.freedesktop.Platform org.freedesktop.Platform "$RT" >/dev/null
# The app as the AppImage has it (bin/CineXDR, its Java and lib/app), under /app.
cp -a "$W/squashfs-root/bin" "$W/squashfs-root/lib" "$B/files/"
printf '#!/bin/sh\nexec /app/bin/CineXDR "$@"\n' > "$B/files/bin/streamlah"; chmod +x "$B/files/bin/streamlah"
mkdir -p "$B/files/share/applications" "$B/files/share/icons/hicolor/256x256/apps" "$B/files/share/metainfo"
printf '[Desktop Entry]\nType=Application\nName=CineXDR\nComment=Films, series and anime from the sources you add\nExec=streamlah %%u\nIcon=%s\nTerminal=false\nCategories=AudioVideo;Video;Player;\nMimeType=x-scheme-handler/streamlah;\nStartupWMClass=CineXDR\n' "$ID" > "$B/files/share/applications/$ID.desktop"
cp desktopApp/src/main/resources/icon.png "$B/files/share/icons/hicolor/256x256/apps/$ID.png"
sed "s/@VERSION@/$V/; s/@DATE@/$(date +%Y-%m-%d)/" tools/linux/flatpak/$ID.metainfo.xml > "$B/files/share/metainfo/$ID.metainfo.xml"
# What it may reach: the network, a screen (X11, which Java draws on), sound, the graphics card, and Downloads.
flatpak build-finish "$B" --command=streamlah --share=network --share=ipc --socket=x11 --socket=pulseaudio --device=dri \
  --filesystem=xdg-download --talk-name=org.freedesktop.ScreenSaver >/dev/null
flatpak build-export "$W/repo" "$B" stable >/dev/null
flatpak build-bundle "$W/repo" "$OUT" "$ID" stable --runtime-repo=https://dl.flathub.org/repo/flathub.flatpakrepo
rm -rf "$W"
ls -la "$OUT"
