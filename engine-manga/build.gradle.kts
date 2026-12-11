// Runs Tachiyomi (Mihon) manga extensions. Their API (eu.kanade.tachiyomi.*) is Mihon's, Apache-2.0: see NOTICE.
//
// The extensions are made for Android 8 and later: they leave Java 8's default methods to the libraries' interfaces.
// The app is made for Android 6, so its own copy of those libraries has them moved out (desugared), and an extension
// meets an "abstract method". So the host and the libraries only extensions use (kotlinx.serialization above all) are
// made again for Android 8 into a DEX of their own (mangaRuntime), which the app carries and loads beside itself on
// Android 8 and later (MangaRuntime). What both share (Kotlin, coroutines, OkHttp, jsoup) is the app's.
plugins { id("com.android.library"); kotlin("plugin.serialization") }
android {
    namespace = "com.cinexdr.manga"
    compileSdk = 37
    defaultConfig { minSdk = 23; consumerProguardFiles("consumer-rules.pro"); testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17; isCoreLibraryDesugaringEnabled = true }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/mangaRuntime").get().asFile)
}
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

val rhino: Configuration by configurations.creating
dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    // The boot class (MangaRuntime) hands it the CloudStream engine's bot checks and DNS.
    implementation(project(":engine-android"))
    // What extensions call by name: the versions Mihon gives them, or later. Those of these groups go into the runtime DEX.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json-okio:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("com.squareup.okhttp3:okhttp-brotli:5.3.2")
    implementation("com.squareup.okhttp3:okhttp-zstd:5.3.2")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:5.3.2")
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("uy.kohesive.injekt:injekt-core:1.16.1")
    implementation("io.reactivex:rxjava:1.3.8")
    // Aniyomi's HttpServer, which some anime extensions serve their videos through.
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    // The app's, shared: Android's own settings screens.
    implementation("androidx.preference:preference-ktx:1.2.1")
    // QuickJS's stand-in (app.cash.quickjs) runs in Rhino, which is the app's: the CloudStream library's.
    compileOnly("org.mozilla:rhino:1.8.1"); rhino("org.mozilla:rhino:1.8.1") { isTransitive = false }
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
}
/** Groups whose classes the runtime DEX carries; Kotlin itself and AndroidX stay the app's. */
val ownGroups = setOf("org.jetbrains.kotlinx", "com.squareup.okhttp3", "com.squareup.okio", "com.squareup.zstd", "org.jsoup", "io.reactivex", "uy.kohesive.injekt", "org.brotli", "org.nanohttpd")
val mangaDex = files(provider {
    configurations.getByName("releaseRuntimeClasspath").incoming.artifactView {
        attributes { attribute(Attribute.of("artifactType", String::class.java), "android-classes-jar") }
        componentFilter { it is ModuleComponentIdentifier && it.group in ownGroups }
    }.files
})

/** D8 of a version that reads Kotlin 2.4's metadata. */
val d8: Configuration by configurations.creating
dependencies { d8("com.android.tools:r8:9.5.34") }

/** The host and its own libraries, as DEX for Android 8 and later: an asset the app loads (MangaRuntime). */
val mangaRuntime by tasks.registering(JavaExec::class) {
    dependsOn("bundleLibRuntimeToJarRelease")
    val hostJar = layout.buildDirectory.file("intermediates/runtime_library_classes_jar/release/bundleLibRuntimeToJarRelease/classes.jar")
    val out = layout.buildDirectory.dir("generated/mangaRuntime")
    val androidJar = androidComponents.sdkComponents.bootClasspath.map { it.first().asFile }
    inputs.files(hostJar, mangaDex, rhino); outputs.dir(out)
    classpath = d8; mainClass.set("com.android.tools.r8.D8")
    doFirst { out.get().asFile.apply { deleteRecursively(); mkdirs() } }
    argumentProviders.add(CommandLineArgumentProvider {
        listOf("--release", "--min-api", "26", "--lib", androidJar.get().absolutePath, "--classpath", rhino.singleFile.absolutePath, "--output", out.get().file("manga-runtime.jar").asFile.absolutePath) +
            hostJar.get().asFile.absolutePath + mangaDex.files.map { it.absolutePath }
    })
}
// Whatever reads the assets: their merge, packaging and lint.
tasks.matching { it.name != "mangaRuntime" && (it.name.endsWith("Assets") || it.name.contains("lint", ignoreCase = true)) && !it.name.startsWith("bundleLib") }.configureEach { dependsOn(mangaRuntime) }
