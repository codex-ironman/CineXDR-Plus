plugins { kotlin("jvm"); kotlin("plugin.compose"); id("org.jetbrains.compose") }
dependencies { implementation(project(":shared")); implementation(compose.desktop.currentOs); implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0"); implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3") }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
// The engine and the player go into the packaged app as files. The engine is not called .jar there: the packager would put it on
// the app.s own classpath, where its classes clash. tools/native.sh fetches the player.
val resourcesFor = tasks.register<Copy>("appFiles") {
    into(layout.buildDirectory.dir("appFiles"))
    from(rootProject.file("engine-desktop/lib")) { into("common/engine"); rename { it.removeSuffix(".jar") + ".part" } }
    from("native/macos") { into("macos/native") }
    from("native/windows") { into("windows/native") }
}
// Always copied anew: it didn't see the engine's folder change (lib/manga's new jars), and a Mac app went out with old ones.
afterEvaluate { tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(resourcesFor); outputs.upToDateWhen { false } } }
// And the app made anew from them: it too was up to date with an engine changed alone (a stand-in's jar), and kept the old one.
afterEvaluate { tasks.matching { it.name == "createDistributable" || it.name == "createReleaseDistributable" }.configureEach { outputs.upToDateWhen { false } } }
compose.desktop { application {
    mainClass = "com.cinexdr.MainKt"
    jvmArgs("-Xmx700m", "-Dfile.encoding=UTF-8")
    nativeDistributions {
        packageName = "CineXDR"; packageVersion = "1.0.0"
        // The engine needs more of Java than the app does: old text encodings, a server for the relay.
        modules("java.se", "jdk.unsupported", "jdk.httpserver", "jdk.zipfs", "jdk.localedata", "jdk.charsets", "jdk.crypto.ec", "jdk.naming.dns", "jdk.management", "jdk.net")
        appResourcesRootDir.set(layout.buildDirectory.dir("appFiles"))
        macOS {
            iconFile.set(project.file("icons/icon.icns")); bundleID = "com.cinexdr.desktop"
            infoPlist { extraKeysRawXml = "<key>CFBundleURLTypes</key><array><dict><key>CFBundleURLName</key><string>CineXDR</string><key>CFBundleURLSchemes</key><array><string>cinexdr</string><string>magnet</string></array></dict></array><key>CFBundleDocumentTypes</key><array><dict><key>CFBundleTypeName</key><string>Video</string><key>CFBundleTypeRole</key><string>Viewer</string><key>LSHandlerRank</key><string>Alternate</string><key>LSItemContentTypes</key><array><string>public.movie</string><string>public.video</string><string>org.matroska.mkv</string></array></dict><dict><key>CFBundleTypeName</key><string>Torrent</string><key>CFBundleTypeRole</key><string>Viewer</string><key>LSHandlerRank</key><string>Alternate</string><key>CFBundleTypeExtensions</key><array><string>torrent</string></array></dict></array><key>NSAppTransportSecurity</key><dict><key>NSAllowsArbitraryLoads</key><true/></dict>" }
        }
        windows { iconFile.set(project.file("icons/icon.ico")) }
    }
} }

// Windows, put together on a Mac: tools/windows.sh takes these.
val windowsOnly by configurations.creating
dependencies { windowsOnly("org.jetbrains.compose.desktop:desktop-jvm-windows-x64:${org.jetbrains.compose.ComposeBuildConfig.composeVersion}") }
tasks.register<Sync>("windowsJars") {
    into(layout.buildDirectory.dir("windows/jars"))
    from(tasks.named("jar"))
    from(configurations.runtimeClasspath.map { c -> c.filter { "macos" !in it.name } })
    from(windowsOnly)
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    var n = 0
    // Two jars may share a name.
    eachFile { if (!name.startsWith("desktopApp")) name = name.removeSuffix(".jar") + "-" + (n++) + ".jar" }
}

// Linux, put together on a Mac too: tools/linux.sh takes these (-Parch=x64 or arm64).
val linuxArch = (findProperty("arch") as String?) ?: "x64"
val linuxOnly by configurations.creating
dependencies { linuxOnly("org.jetbrains.compose.desktop:desktop-jvm-linux-$linuxArch:${org.jetbrains.compose.ComposeBuildConfig.composeVersion}") }
tasks.register<Sync>("linuxJars") {
    into(layout.buildDirectory.dir("linux-$linuxArch/jars"))
    from(tasks.named("jar"))
    from(configurations.runtimeClasspath.map { c -> c.filter { "macos" !in it.name } })
    from(linuxOnly)
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    var n = 0
    eachFile { if (!name.startsWith("desktopApp")) name = name.removeSuffix(".jar") + "-" + (n++) + ".jar" }
}
