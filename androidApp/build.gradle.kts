import java.util.Properties
plugins { id("com.android.application"); kotlin("plugin.compose") }
// The version is said once, in AppVersion.kt. "0.9.0-beta.1" is 900001; "0.9.0" is 900099, after every beta of it.
val appVersion = Regex("APP_VERSION = \"([^\"]+)\"").find(rootProject.file("shared/src/commonMain/kotlin/AppVersion.kt").readText())!!.groupValues[1]
val appCode = appVersion.split('-', limit = 2).let { parts -> parts[0].split('.').map { it.toInt() }.let { (a, b, c) -> a * 10_000_000 + b * 100_000 + c * 1_000 } + (parts.getOrNull(1)?.substringAfterLast('.')?.toIntOrNull() ?: 99) }
// The release key stays outside the repo (~/.cinexdr); every update must be signed with it.
val keys = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
android {
    namespace = "com.cinexdr.app"; compileSdk = 37
    defaultConfig { applicationId = "com.cinexdr.app"; minSdk = 23; targetSdk = 36; versionCode = appCode; versionName = appVersion }
    // Android 6 (API 23) lacks some of Java 8's library: desugaring brings it in, for the whole app.
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17; isCoreLibraryDesugaringEnabled = true }
    lint { checkDependencies = true; abortOnError = false; checkOnly += "NewApi" }
    if (keys != null) signingConfigs { create("release") { storeFile = file(keys["storeFile"] as String); storePassword = keys["storePassword"] as String; keyAlias = keys["keyAlias"] as String; keyPassword = keys["keyPassword"] as String } }
    buildTypes { release {
        isMinifyEnabled = true; isShrinkResources = false
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
    } }
    splits { abi { isEnable = true; reset(); include("armeabi-v7a", "arm64-v8a"); isUniversalApk = false } }
    packaging { resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module.bak") }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(project(":shared")); implementation(project(":engine-android"))
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    // TorrServer (GPL-3.0), where tools/torrserver.sh put it: torrents play with peers only where it is in the app.
    rootProject.file(".deps/torrserver/torrserver.aar").takeIf { it.exists() }?.let { implementation(files(it)) }
}
