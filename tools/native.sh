#!/bin/sh
# The player's library (mpv, with FFmpeg), which git leaves out.
set -e
cd "$(dirname "$0")/../desktopApp/native" 2>/dev/null || { mkdir -p "$(dirname "$0")/../desktopApp/native"; cd "$(dirname "$0")/../desktopApp/native"; }
# Windows: media-kit's build (LGPL).
[ -f windows/libmpv-2.dll ] || { mkdir -p windows; curl -sL -o /tmp/mpv-win.7z https://github.com/media-kit/libmpv-win32-video-build/releases/download/2023-09-24/mpv-dev-x86_64-20230924-git-652a1dd.7z; 7z e -y -owindows /tmp/mpv-win.7z libmpv-2.dll >/dev/null; }
# Mac: the pages of the web, in a process of their own.
[ "$(uname)" = Darwin ] && { mkdir -p macos; swiftc -O -target arm64-apple-macos12.0 -o macos/streamlah-web ../web/mac/main.swift; }
# Mac: media-kit's universal build: the .dylib files of libmpv-xcframeworks, side by side in macos/.
[ -f macos/libmpv.dylib ] || echo "Put the Mac's libmpv.dylib and what it needs in desktopApp/native/macos"
# Windows' pages of the web: WebView2, built here with zig (ZIG) and Microsoft's headers (WV2, the Microsoft.Web.WebView2 package unpacked).
if [ -n "$ZIG" ] && [ -n "$WV2" ]; then
  S=$(mktemp -d); printf '#pragma once\ntypedef struct EventRegistrationToken { __int64 value; } EventRegistrationToken;\n' > "$S/EventToken.h"
  "$ZIG" c++ -target x86_64-windows-gnu -O2 -s -std=c++17 -municode -mwindows -Wno-everything -I "$WV2/build/native/include" -isystem "$S" ../web/windows/main.cpp -o windows/streamlah-web.exe -lole32 -lshlwapi -luser32 -lshell32
  cp "$WV2/build/native/x64/WebView2Loader.dll" windows/
fi
[ -f windows/streamlah-web.exe ] || echo "No streamlah-web.exe: set ZIG and WV2"
# Torrents with peers: TorrServer (torrserver/, tools/torrserver.sh).
[ -f macos/torrserver ] || sh ../../tools/torrserver.sh || echo "No TorrServer: torrents play only through a debrid service"
