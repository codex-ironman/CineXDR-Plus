// Extensions' own screens made with Compose, for the engine on Mac, Windows and Linux: Android's Compose classes they name
// (ComposeView and the like) stand in here, run on desktop Compose off-screen, and are read as the engine's stand-in views.
// The engine has the app's own Compose jars, in a loader of their own (EngineLoader.kt); this jar and material3 go into its lib/compose.
plugins { kotlin("jvm"); kotlin("plugin.compose"); id("org.jetbrains.compose") }

/** What extensions are built against, as far as desktop has it: material3 1.9 (Android's 1.4) goes with the app's Compose 1.12. */
val material3 by configurations.creating { isTransitive = false }
dependencies {
    compileOnly(files("../engine-desktop/lib/android-stubs.jar"))
    compileOnly(compose.runtime); compileOnly(compose.ui); compileOnly(compose.foundation)
    material3("org.jetbrains.compose.material3:material3-desktop:1.9.0")
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
tasks.jar { archiveFileName.set("engine-compose.jar") }

/** Into the engine's folder: `./gradlew :engine-compose:intoEngine`. */
tasks.register<Copy>("intoEngine") {
    from(tasks.jar); from(material3)
    into(rootProject.file("engine-desktop/lib/compose"))
}
