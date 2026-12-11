#!/bin/sh
# The Windows setup .exe, from the folder tools/windows.sh made:  sh tools/windows-setup.sh <out.exe>
set -eu
case "$1" in /*) OUT="$1" ;; *) OUT="$PWD/$1" ;; esac
cd "$(dirname "$0")/.."
V=$(sed -n 's/.*APP_VERSION = "\([^"]*\)".*/\1/p' shared/src/commonMain/kotlin/AppVersion.kt)
N=$(echo "$V" | sed 's/-.*//')
APP=desktopApp/build/windows/CineXDR
[ -f "$APP/CineXDR.exe" ] || { echo "run tools/windows.sh first" >&2; exit 1; }
LC_ALL=en_US.UTF-8 LANG=en_US.UTF-8 makensis -V2 -DVERSION="$V" -DNUMERIC="$N" -DAPPDIR="$PWD/$APP" -DICON="$PWD/desktopApp/icons/icon.ico" -DOUT="$OUT" tools/windows/setup.nsi
ls -la "$OUT"
