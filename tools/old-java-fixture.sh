#!/bin/sh
# Builds engine-android/src/androidTest/assets/old-java.jar from engine-android/old-java/Old.java: code with Java 8's
# calls left as an extension's are (D8 at API 24, no desugaring), which OldJavaTest rewrites for Android 6 and runs.
set -eu
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
d8="$(ls -d "$sdk"/build-tools/* | sort -V | tail -1)/d8"
jar="$(ls -d "$sdk"/platforms/android-* | sort -V | tail -1)/android.jar"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
javac --release 8 -nowarn -d "$work/classes" engine-android/old-java/Old.java
"$d8" --min-api 24 --lib "$jar" --output "$work" $(find "$work/classes" -name '*.class')
mkdir -p engine-android/src/androidTest/assets
(cd "$work" && rm -f out.jar && zip -q -X out.jar classes.dex)
cp "$work/out.jar" engine-android/src/androidTest/assets/old-java.jar
echo "engine-android/src/androidTest/assets/old-java.jar"
