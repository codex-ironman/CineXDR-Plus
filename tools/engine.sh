#!/bin/sh
# The CloudStream engine of Mac, Windows, Linux and iPhone (engine-desktop/engine, a Gradle build of its own) into
# engine-desktop/lib: its jar, the filled Android stand-ins and every library it runs with. EngineLoader.kt starts them
# on computers, tools/iphone.sh copies them for iPhone. lib/compose (engine-compose's intoEngine), lib/manga and
# manga-entry.jar (engine-manga-jvm's intoEngine) are left as they are.
# Needs JDK 17 or later, and Android's android.jar for API 36 (ANDROID_HOME, or ~/Library/Android/sdk): framework-gen reads it.
set -e
cd "$(dirname "$0")/.."
./gradlew ${GRADLE:-} -q -p engine-desktop/engine :engine-jvm:dist
DIST=engine-desktop/engine/engine-jvm/build/dist/lib
LIB=engine-desktop/lib
# What the engine no longer runs with goes; what is CineXDR's own stays.
for j in "$LIB"/*.jar; do
  n=$(basename "$j")
  [ "$n" = manga-entry.jar ] || [ -f "$DIST/$n" ] || { rm "$j"; echo "removed $n"; }
done
for j in "$DIST"/*.jar; do
  n=$(basename "$j")
  cmp -s "$j" "$LIB/$n" || { cp "$j" "$LIB/$n"; echo "changed $n"; }
done
