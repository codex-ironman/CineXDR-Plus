#!/bin/sh
# Inside the container (tools/linux/Dockerfile): the app from its jars, with Java, the engine and mpv, as one AppImage.
#   pack.sh <jars dir> <version> <out file>       run from the repo, which is mounted at /src
set -eu
JARS=$1 V=$2 OUT=$3
W=$(mktemp -d); APP=$W/CineXDR.AppDir
"$JAVA_HOME/bin/jlink" --add-modules java.se,jdk.unsupported,jdk.httpserver,jdk.zipfs,jdk.localedata,jdk.charsets,jdk.crypto.ec,jdk.naming.dns,jdk.management,jdk.net \
  --output "$W/runtime" --strip-debug --no-header-files --no-man-pages --compress zip-6
"$JAVA_HOME/bin/jpackage" --type app-image --dest "$W" --name CineXDR --input "$JARS" --main-jar "$(cd "$JARS" && echo desktopApp*.jar)" \
  --main-class com.cinexdr.MainKt --runtime-image "$W/runtime" --app-version "${V%%-*}" --icon desktopApp/src/main/resources/icon.png \
  --java-options '-Dcompose.application.resources.dir=$APPDIR/resources' --java-options -Dcompose.application.configure.swing.globals=true \
  --java-options -Xmx700m --java-options -Dfile.encoding=UTF-8 --java-options --add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED
mv "$W/CineXDR" "$APP"
mkdir -p "$APP/lib/app/resources/engine" "$APP/lib/app/resources/native"
for j in engine-desktop/lib/*.jar; do cp "$j" "$APP/lib/app/resources/engine/$(basename "$j" .jar).part"; done
mkdir -p "$APP/lib/app/resources/engine/compose"; for j in engine-desktop/lib/compose/*.jar; do cp "$j" "$APP/lib/app/resources/engine/compose/$(basename "$j" .jar).part"; done
# Manga: the host and its own libraries (engine-manga-jvm, :engine-manga-jvm:intoEngine).
mkdir -p "$APP/lib/app/resources/engine/manga"; for j in engine-desktop/lib/manga/*.jar; do cp "$j" "$APP/lib/app/resources/engine/manga/$(basename "$j" .jar).part"; done
# mpv and the libraries it needs that a desktop may not have; the ones every desktop has (graphics drivers, glibc, the sound
# client, which brings systemd, D-Bus and GLib) stay the system's.
L=$W/libs; linuxdeploy --appdir "$L" --library /opt/mpv/lib/libmpv.so.2 --exclude-library 'libpulse*' >/dev/null
# Only what mpv reaches, library by library (the tool also brings what the left-out ones need).
keep=" libmpv.so.2 "; todo=libmpv.so.2
while [ -n "$todo" ]; do
  next=""; for f in $todo; do for n in $(objdump -p "$L/usr/lib/$f" | awk '/NEEDED/{print $2}'); do
    [ -e "$L/usr/lib/$n" ] && case "$keep" in *" $n "*) ;; *) keep="$keep$n "; next="$next $n" ;; esac
  done; done; todo=$next
done
for f in $keep; do cp -L "$L/usr/lib/$f" "$APP/lib/app/resources/native/"; done
# TorrServer, where tools/torrserver.sh put it: torrents with peers.
T=desktopApp/native/linux-$(uname -m | sed 's/x86_64/x64/;s/aarch64/arm64/')/torrserver; [ -f "$T" ] && cp "$T" "$APP/lib/app/resources/native/torrserver"
cat > "$APP/AppRun" <<'R'
#!/bin/sh
HERE=$(dirname "$(readlink -f "$0")")
exec "$HERE/bin/CineXDR" "$@"
R
chmod +x "$APP/AppRun"
cp desktopApp/src/main/resources/icon.png "$APP/streamlah.png"
printf '[Desktop Entry]\nType=Application\nName=CineXDR\nComment=Films, series and anime from the sources you add\nExec=CineXDR %%u\nIcon=streamlah\nTerminal=false\nCategories=AudioVideo;Video;Player;\nMimeType=x-scheme-handler/streamlah;\nStartupWMClass=CineXDR\n' > "$APP/streamlah.desktop"
ARCH=$(uname -m) appimagetool --no-appstream --runtime-file /opt/tools/runtime "$APP" "$OUT" >/dev/null
rm -rf "$W"
ls -la "$OUT"
