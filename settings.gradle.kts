pluginManagement { repositories { google(); gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement {
    repositories {
        maven(url = uri("engine-android/m2")) { content { includeGroup("com.lagradost.api") } }
        google(); mavenCentral()
        maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\..*") } }
    }
}
rootProject.name = "cinexdr"
include(":engine-android", ":engine-manga", ":engine-manga-jvm", ":shared", ":androidApp", ":desktopApp", ":engine-compose")
