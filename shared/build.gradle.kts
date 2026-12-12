plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    kotlin("plugin.compose"); kotlin("plugin.serialization")
    id("org.jetbrains.compose")
}
// The trackers' public client ids (and Discord's application id), from a file of one's own that git leaves out. Without it, trackers are off.
val trackerIds = tasks.register("trackerIds") {
    val from = rootProject.file("trackers.local.json"); val to = layout.buildDirectory.dir("generated/trackers")
    inputs.files(from).optional(); outputs.dir(to)
    doLast {
        val text = if (from.exists()) from.readText() else "{}"
        fun of(k: String) = Regex("\"$k\"\\s*:\\s*\"([A-Za-z0-9_-]*)\"").find(text)?.groupValues?.get(1).orEmpty()
        to.get().asFile.apply { mkdirs() }.resolve("TrackerIds.kt").writeText("package com.cinexdr\n\ninternal object TrackerIds {\n" + listOf("trakt", "simkl", "anilist", "mal", "tmdb", "discord").joinToString("") { "    const val $it = \"${of(it)}\"\n" } + "}\n")
    }
}
kotlin {
    androidLibrary {
        namespace = "com.cinexdr.shared"; compileSdk = 37; minSdk = 23
        androidResources { enable = true }
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    listOf(iosArm64(), iosSimulatorArm64()).forEach { t ->
        t.compilations.getByName("main").cinterops.create("engine") { definitionFile.set(rootProject.file("iosApp/engine.def")); includeDirs(rootProject.file("iosApp")) }
        t.compilations.getByName("main").cinterops.create("mpv") { definitionFile.set(rootProject.file("iosApp/mpv.def")); includeDirs(rootProject.file("iosApp/native/mpv/Libmpv.xcframework/ios-arm64/Libmpv.framework/Headers")) }
        t.binaries.framework { baseName = "Shared"; isStatic = true; binaryOption("bundleId", "com.cinexdr.shared") }
    }
    sourceSets {
        // What Android and the desktop share: both run on Java.
        val javaMain by creating { dependsOn(commonMain.get()) }
        // What draws with Skia: the desktop and the iPhone.
        val skikoMain by creating { dependsOn(commonMain.get()) }
        jvmMain.get().dependsOn(skikoMain)
        androidMain.get().dependsOn(javaMain); jvmMain.get().dependsOn(javaMain)
        val iosMain by creating { dependsOn(skikoMain) }
        val iosArm64Main by getting { dependsOn(iosMain) }; val iosSimulatorArm64Main by getting { dependsOn(iosMain) }
        val iosTest by creating { dependsOn(commonTest.get()) }; val iosSimulatorArm64Test by getting { dependsOn(iosTest) }
        javaMain.dependencies {
            implementation("com.squareup.okhttp3:okhttp:5.3.2")
            implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
            implementation("org.jsoup:jsoup:1.21.2")
            // Shared folders (SMB) on a NAS: Apache-2.0, with Bouncy Castle (MIT) for its sign-in.
            implementation("com.hierynomus:smbj:0.14.0")
            // YouTube videos and YouTube Music's sound.
            implementation("com.github.teamnewpipe:NewPipeExtractor:v0.26.5")
        }
        commonMain.get().kotlin.srcDir(trackerIds)
        commonMain.dependencies {
            api(compose.runtime); api(compose.foundation); api(compose.ui); api(compose.components.resources)
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
            api("io.coil-kt.coil3:coil-compose:3.6.3")
            implementation("io.github.dokar3:quickjs-kt:1.1.0")
            implementation("io.coil-kt.coil3:coil-network-core:3.6.3")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmTest.dependencies { implementation("com.google.zxing:core:3.5.3"); implementation(compose.desktop.currentOs); implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0"); @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class) implementation(compose.uiTest) }
        androidMain.dependencies {
            implementation(project(":engine-android")); implementation(project(":engine-manga"))
            implementation("androidx.activity:activity-compose:1.13.0")
            // The proxy set in the app, for its browser too (Apache-2.0).
            implementation("androidx.webkit:webkit:1.14.0")
            implementation("androidx.media3:media3-exoplayer:1.11.1")
            // YouTube's streams as BitChord gets them (InnerTubeX, GPL-3.0) and the HTTP client it asks with.
            implementation("com.github.MetrolistGroup.innertubex:innertubex-android:v0.7.0")
            implementation("io.ktor:ktor-client-core:3.5.2"); implementation("io.ktor:ktor-client-okhttp:3.5.2")
            implementation("io.ktor:ktor-client-content-negotiation:3.5.2"); implementation("io.ktor:ktor-serialization-kotlinx-json:3.5.2")
            implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
            implementation("androidx.media3:media3-exoplayer-dash:1.11.1")
            implementation("androidx.media3:media3-datasource-okhttp:1.11.1")
            implementation("androidx.media3:media3-ui:1.11.1")
            // Music's media session: notification, lock screen, headphones (Apache-2.0).
            implementation("androidx.media3:media3-session:1.11.1")
            implementation("androidx.media3:media3-extractor:1.11.1")
            // FFmpeg decoders (GPL-3.0), for what the video chip refuses.
            implementation("io.github.anilbeesetti:nextlib-media3ext:1.11.1-0.19.0")
            implementation("com.squareup.okhttp3:okhttp:5.3.2")
        }
        iosMain.dependencies { implementation("com.squareup.okio:okio:3.16.4"); implementation("org.jetbrains.compose.ui:ui-backhandler:1.12.2"); implementation("com.fleeksoft.ksoup:ksoup:0.2.6") }
        jvmMain.dependencies { implementation("com.squareup.okhttp3:okhttp:5.3.2"); implementation("net.java.dev.jna:jna:5.19.1"); implementation("org.jmdns:jmdns:3.6.5") }
    }
}
compose.resources { packageOfResClass = "com.cinexdr.res"; publicResClass = true }

// Tests build the real desktop platform: they must not tell this computer's Discord what they "play".
tasks.withType<Test>().configureEach { systemProperty("cinexdr.discord", "off") }
