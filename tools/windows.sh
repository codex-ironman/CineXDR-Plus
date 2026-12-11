#!/bin/sh
# CineXDR for Windows, put together on a Mac: a runtime from Windows' own Java, Java's launcher for Windows, the app's jars,
# the engine and the player. Needs the Windows JDK of the same version as JAVA_HOME (WINJDK) and python with lief (PY).
set -e
cd "$(dirname "$0")/.."
OUT=desktopApp/build/windows; APP=$OUT/CineXDR
./gradlew --offline -q -Pkotlin.incremental=false :desktopApp:windowsJars
rm -rf "$APP"; mkdir -p "$APP/app/resources/engine" "$APP/app/resources/native"
"$JAVA_HOME/bin/jlink" --module-path "$WINJDK/jmods" --add-modules java.se,jdk.unsupported,jdk.httpserver,jdk.zipfs,jdk.localedata,jdk.charsets,jdk.crypto.ec,jdk.crypto.mscapi,jdk.naming.dns,jdk.management,jdk.net --output "$APP/runtime" --strip-debug --no-header-files --no-man-pages --compress zip-6 --strip-native-commands
cp $OUT/jars/*.jar "$APP/app/"
for j in engine-desktop/lib/*.jar; do cp "$j" "$APP/app/resources/engine/$(basename "$j" .jar).part"; done
mkdir -p "$APP/app/resources/engine/compose"; for j in engine-desktop/lib/compose/*.jar; do cp "$j" "$APP/app/resources/engine/compose/$(basename "$j" .jar).part"; done
# Manga: the host and its own libraries (engine-manga-jvm, :engine-manga-jvm:intoEngine).
mkdir -p "$APP/app/resources/engine/manga"; for j in engine-desktop/lib/manga/*.jar; do cp "$j" "$APP/app/resources/engine/manga/$(basename "$j" .jar).part"; done
cp desktopApp/native/windows/* "$APP/app/resources/native/"
T=$(mktemp -d); "$JAVA_HOME/bin/jmod" extract --dir "$T" "$WINJDK/jmods/jdk.jpackage.jmod"
"$PY" tools/winicon.py "$T/classes/jdk/jpackage/internal/resources/jpackageapplauncherw.exe" desktopApp/icons/icon.ico "$APP/CineXDR.exe"
{
  echo "[Application]"
  for j in "$APP"/app/*.jar; do printf '%s\n' "app.classpath=\$APPDIR\\$(basename "$j")"; done
  echo "app.mainclass=com.cinexdr.MainKt"
  echo
  echo "[JavaOptions]"
  echo "java-options=-Djpackage.app-version=1.0.0"
  printf '%s\n' "java-options=-Dcompose.application.resources.dir=\$APPDIR\\resources"
  echo "java-options=-Dcompose.application.configure.swing.globals=true"
  echo "java-options=-Xmx700m"
  echo "java-options=-Dfile.encoding=UTF-8"
} > "$APP/app/CineXDR.cfg"
rm -rf "$T"; (cd $OUT && rm -f CineXDR-windows-x64.zip && zip -qr CineXDR-windows-x64.zip CineXDR)
ls -la $OUT/CineXDR-windows-x64.zip
