#!/bin/sh
# Inside tools/linux/test's container: the AppImage's own check. The engine must answer and the player show pictures.
#   check.sh <AppImage>
set -u
cd /tmp && cp "$1" a && chmod +x a
# Emulated (x64 on a Mac), an AppImage's marker stops it from starting: it is unpacked instead.
printf '\0\0\0' | dd of=a bs=1 seek=8 count=3 conv=notrunc 2>/dev/null
./a --appimage-extract >/dev/null
# A desktop's language settings, not plain C: mpv minds them.
export HOME=/tmp/home LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8; mkdir -p "$HOME"
R=$(timeout 240 xvfb-run -a ./squashfs-root/AppRun --check 2>/dev/null | grep -E '^(engine|player):')
echo "$R" | cut -c1-160
echo "$R" | grep -q '"result"' && echo "$R" | grep -Eq 'player: showing true, first picture after [0-9]+ ms, [1-9][0-9]+ pictures'
