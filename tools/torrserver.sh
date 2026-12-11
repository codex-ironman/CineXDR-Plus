#!/bin/sh
# TorrServer (GPL-3.0, on anacrolix/torrent), which plays torrents with peers, built from ../torrserver (CineXDR's copy
# of SkyStream Dev's: loopback only, its calls asked with a key made at each start). Git leaves the builds out, as it does
# the player:
#   Mac, Windows, Linux: desktopApp/native/<system>/torrserver    Android: .deps/torrserver/torrserver.aar
# Go comes into .deps/go (once, checked); it fetches the Go that torrserver/go.mod names and the libraries go.sum pins.
# Android needs the NDK (ANDROID_NDK_HOME, or ~/Library/Android/sdk/ndk/27.0.12077973). ANDROID=0 leaves Android out.
set -e
cd "$(dirname "$0")/.."
ROOT=$PWD
GO_VERSION=1.27.4
GO_SHA=91a44a2b8a716600ad94a4f143e156116620db8828086a6e3602291be9bd0bb4 # darwin-arm64
GOMOBILE=v0.0.0-20261202152028-1141fba19917

if [ -x .deps/go/bin/go ]; then GO=$ROOT/.deps/go/bin/go
elif command -v go >/dev/null; then GO=$(command -v go)
else
  [ "$(uname -s)-$(uname -m)" = Darwin-arm64 ] || { echo "Needs Go: put it on PATH" >&2; exit 1; }
  mkdir -p .deps; curl -sfL -o .deps/go.tgz "https://go.dev/dl/go$GO_VERSION.darwin-arm64.tar.gz"
  echo "$GO_SHA  .deps/go.tgz" | shasum -a 256 -c - >/dev/null
  tar -xzf .deps/go.tgz -C .deps && rm .deps/go.tgz; GO=$ROOT/.deps/go/bin/go
fi
export PATH="$(dirname "$GO"):$ROOT/.deps/gobin:$PATH" GOBIN=$ROOT/.deps/gobin GOTOOLCHAIN=go$GO_VERSION GOFLAGS=-mod=mod

# -trimpath: nothing of the machine it was built on goes in.
desk() { echo "  $3"; ( cd torrserver && CGO_ENABLED=0 GOOS=$1 GOARCH=$2 go build -trimpath -ldflags="-s -w" -o "$ROOT/desktopApp/native/$3" ./cmd/torrserver ); }
mkdir -p desktopApp/native/macos desktopApp/native/windows desktopApp/native/linux-x64 desktopApp/native/linux-arm64 .deps/torrserver
desk darwin arm64 macos/torrserver
desk windows amd64 windows/torrserver.exe
desk linux amd64 linux-x64/torrserver
desk linux arm64 linux-arm64/torrserver

if [ "${ANDROID:-1}" != 0 ]; then
  echo "  android"
  export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
  export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/27.0.12077973}"
  [ -x .deps/gobin/gomobile ] && [ -x .deps/gobin/gobind ] || go install golang.org/x/mobile/cmd/gomobile@$GOMOBILE golang.org/x/mobile/cmd/gobind@$GOMOBILE
  # gomobile needs golang.org/x/mobile/bind among the module's own: in a copy, so torrserver/go.mod stays as it is.
  WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
  (cd torrserver && tar cf - --exclude='*_test.go' .) | (cd "$WORK" && tar xf -)
  ( cd "$WORK" && go get golang.org/x/mobile/bind@$GOMOBILE >/dev/null 2>&1 && gomobile init )
  # max-page-size=16384: libgojni.so loads on 16 KB page devices (Android 15 and later) without the whole app put in a compatibility mode.
  ( cd "$WORK" && gomobile bind -target=android -androidapi 21 -trimpath -ldflags="-s -w -extldflags=-Wl,-z,max-page-size=16384" -o "$ROOT/.deps/torrserver/torrserver.aar" ./bindings )
fi
echo "TorrServer is in desktopApp/native and .deps/torrserver"
