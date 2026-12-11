The iPhone's Java runtime (`iosApp/native/OpenJDKRuntime.xcframework`, git-ignored), on which CloudStream extensions
and manga run on iPhone: OpenJDK's Zero VM (an interpreter: an iPhone runs no code made while it runs), built as static
libraries and packaged as one framework.

    tools/openjdk-ios/build.sh sim       # the simulator's (Apple Silicon)
    tools/openjdk-ios/build.sh device    # an iPhone's
    tools/openjdk-ios/package.sh         # both, as iosApp/native/OpenJDKRuntime.xcframework

Needs Xcode, GNU make (`brew install make`) and a JDK 25 to 27 to build with (`brew install openjdk`, or BOOT_JDK).
It works in `.deps/openjdk-ios` (a few GB). It came this way from SkyStream Dev (`packages/cs3_engine/tool/ios`) and is
kept here.

What goes in, each pinned:
- [openjdk/mobile](https://github.com/openjdk/mobile) at `fc10224` (GPL-2.0 with the Classpath Exception), fetched.
- `patches/8378080-zero-jni-env-lifetime.patch`, `ios-libjava-global-symbols.patch`, `ios-zero-runtime.patch`: from
  [Mangatan](https://github.com/1Selxo/Mangatan/tree/8b516608909295b9f9fddc667a88a96c2ebf146c/tool/openjdk) at `8b51660`
  (as OpenJDK's), checked against their sums there.
- `patches/cs3-ios-zero-rw-code-cache.patch`: SkyStream's, the code cache read and write only (Apple Silicon refuses
  pages both writable and executable).
- `symbol_keeper.cpp` (**AGPL-3.0**): from
  [openjdk-mobile/ios-tools](https://github.com/openjdk-mobile/ios-tools/blob/f8524c91c012040e40e7f8af34e7a0f11af0da83/openjdk-ext/src/hotspot/symbol_keeper.cpp)
  at `f8524c9`, as it is there: it keeps the class libraries' native functions linked in. Combined with CineXDR under
  GPL-3.0 section 13 (SOURCES.md).
- libffi (MIT): ios-tools' release `libffi-build`, fetched and checked.
- Java's own classes (`lib/modules` and the rest of the Java home): Mangatan's release `embedded-openjdk-ios13-v16`
  (`java_bundle-device.zip`), fetched and checked, made from the same OpenJDK commit, which the VM needs.
