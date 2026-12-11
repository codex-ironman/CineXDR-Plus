#!/bin/sh
# CineXDR for iPhone, without an Xcode project: "sim" for the simulator, "device" for an unsigned .ipa,
# "phone" for an unsigned debug .app (quicker to link) that tools/iphone-live.sh signs and puts on a phone; "phonefast" the same,
# optimised as a release is (slower to link): a debug build scrolls and animates visibly less smoothly, so judge smoothness on this one.
# Needs Xcode, iosApp/native/OpenJDKRuntime.xcframework (tools/openjdk-ios), and the player (tools/iphone-player.py).
set -e
cd "$(dirname "$0")/.."
case "${1:-sim}" in
  sim) KT=iosSimulatorArm64; TASK=linkDebugFrameworkIosSimulatorArm64; KIND=debugFramework; SDK=iphonesimulator; TARGET=arm64-apple-ios16.0-simulator; SLICE=ios-arm64-simulator; MSLICE=ios-arm64_x86_64-simulator; OPT=-Onone ;;
  simfast) KT=iosSimulatorArm64; TASK=linkReleaseFrameworkIosSimulatorArm64; KIND=releaseFramework; SDK=iphonesimulator; TARGET=arm64-apple-ios16.0-simulator; SLICE=ios-arm64-simulator; MSLICE=ios-arm64_x86_64-simulator; OPT=-O ;;
  phone) KT=iosArm64; TASK=linkDebugFrameworkIosArm64; KIND=debugFramework; SDK=iphoneos; TARGET=arm64-apple-ios16.0; SLICE=ios-arm64; MSLICE=ios-arm64; OPT=-Onone ;;
  phonefast) KT=iosArm64; TASK=linkReleaseFrameworkIosArm64; KIND=releaseFramework; SDK=iphoneos; TARGET=arm64-apple-ios16.0; SLICE=ios-arm64; MSLICE=ios-arm64; OPT=-O; NAME=phone ;;
  device) KT=iosArm64; TASK=linkReleaseFrameworkIosArm64; KIND=releaseFramework; SDK=iphoneos; TARGET=arm64-apple-ios16.0; SLICE=ios-arm64; MSLICE=ios-arm64; OPT=-O ;;
esac
./gradlew ${GRADLE:---offline} -q -Pkotlin.incremental=false :shared:$TASK :shared:prepareComposeResourcesTaskForCommonMain
OUT=iosApp/build/${NAME:-$1}; APP=$OUT/CineXDR.app; FW=shared/build/bin/$KT/$KIND; JDK=iosApp/native/OpenJDKRuntime.xcframework/$SLICE
SYS=$(xcrun --sdk $SDK --show-sdk-path)
MPV=""; for f in iosApp/native/mpv/*.xcframework; do n=$(basename $f .xcframework); if [ -f $f/$MSLICE/lib$n.a ]; then MPV="$MPV $f/$MSLICE/lib$n.a"; else MPV="$MPV -F $f/$MSLICE -framework $n"; fi; done
rm -rf "$OUT"; mkdir -p "$APP/Frameworks" "$APP/engine" "$APP/compose-resources/composeResources"
xcrun --sdk $SDK clang -c -fobjc-arc -O2 -target $TARGET -isysroot "$SYS" -F "$JDK" -I iosApp iosApp/Engine.m -o $OUT/Engine.o
xcrun --sdk $SDK swiftc $OPT -target $TARGET -sdk "$SYS" -F "$FW" -F "$JDK" iosApp/main.swift $OUT/Engine.o -framework Shared -framework OpenJDKRuntime \
  $MPV -framework AVFoundation -framework AVKit -framework MediaPlayer -framework WebKit -framework JavaScriptCore -framework AudioToolbox -framework CoreAudio -framework CoreVideo -framework CoreMedia -framework VideoToolbox -framework Metal -framework OpenGLES -framework IOSurface -framework QuartzCore -framework Security \
  -lc++ -lz -lsqlite3 -lbz2 -lexpat -liconv -lresolv -lxml2 -Xlinker -rpath -Xlinker @executable_path/Frameworks -o "$APP/CineXDR"
cp iosApp/Info.plist "$APP/"
# The version, as AppVersion.kt says it: "0.9.0" for the store-style number, the whole of it for the build.
V=$(sed -n 's/.*APP_VERSION = "\([^"]*\)".*/\1/p' shared/src/commonMain/kotlin/AppVersion.kt)
/usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString ${V%%-*}" -c "Set :CFBundleVersion $V" "$APP/Info.plist" 2>/dev/null || /usr/libexec/PlistBuddy -c "Add :CFBundleVersion string $V" "$APP/Info.plist"
xcrun actool iosApp/Assets.xcassets --compile "$APP" --platform $SDK --minimum-deployment-target 16.0 --app-icon AppIcon --target-device iphone --target-device ipad --output-partial-info-plist $OUT/icons.plist >/dev/null
/usr/libexec/PlistBuddy -c "Merge $OUT/icons.plist" "$APP/Info.plist" >/dev/null
/usr/libexec/PlistBuddy -c "Add :DTPlatformName string $SDK" "$APP/Info.plist"
cp engine-desktop/lib/*.jar "$APP/engine/"
# Manga: its host and libraries, loaded by manga-entry.jar (beside the engine) on their own.
mkdir -p "$APP/engine/manga"; cp engine-desktop/lib/manga/*.jar "$APP/engine/manga/"
cp -R shared/build/generated/compose/resourceGenerator/preparedResources/commonMain/composeResources "$APP/compose-resources/composeResources/com.cinexdr.res"
ditto "$JDK/OpenJDKRuntime.framework" "$APP/Frameworks/OpenJDKRuntime.framework"
if [ "$1" = device ]; then
  strip -x "$APP/CineXDR" 2>/dev/null || true
  (cd $OUT && mkdir Payload && mv CineXDR.app Payload/ && zip -qry CineXDR-ios-unsigned.ipa Payload); ls -la $OUT/*.ipa
elif [ "${NAME:-$1}" = phone ]; then :
else codesign --force --deep -s - "$APP" 2>/dev/null; du -sh "$APP"; fi
