// CineXDR's CloudStream engine for Mac, Windows, Linux and iPhone, a build of its own (tools/engine.sh runs it with
// the repo's Gradle: ./gradlew -p engine-desktop/engine). It came from SkyStream Dev's packages/cs3_engine/engine (GPL-3.0)
// at 7f22fcc, and is kept here: see ../README.md.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        // CloudStream's `library` (GPL-3.0), the one engine-android uses (SOURCES.md says where it is from).
        maven(url = uri("../../engine-android/m2")) {
            content { includeGroup("com.lagradost.api") }
        }
        google()
        mavenCentral()
        maven("https://jitpack.io") // NiceHttp, NewPipeExtractor
    }
}

rootProject.name = "cs3-engine"

include(":android-stubs", ":app-shims", ":engine-core", ":engine-jvm", ":framework-gen", ":ui-core")
