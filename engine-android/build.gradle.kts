// Runs CloudStream extensions on Android. Kotlin sources from SkyStream's cs3_engine (GPL-3.0), without its Flutter parts.
plugins { id("com.android.library") }
android {
    namespace = "dev.akash.cs3engine.android"
    compileSdk = 37
    defaultConfig { minSdk = 23; consumerProguardFiles("consumer-rules.pro"); testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17; isCoreLibraryDesugaringEnabled = true }
}
kotlin { compilerOptions {
    jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    optIn.addAll("com.lagradost.cloudstream3.InternalAPI", "com.lagradost.cloudstream3.Prerelease")
} }
dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation("com.lagradost.api:library:1.0.1")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("com.github.Blatzar:NiceHttp:0.4.18")
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.26.3")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.google.code.gson:gson:2.13.2")
    // Extensions' DEX rewritten on Android before 8.0 (OldJava).
    implementation("com.android.tools.smali:smali-dexlib2:3.0.10")
    testImplementation("junit:junit:4.13.2")
    api("androidx.appcompat:appcompat:1.7.1")
    api("androidx.preference:preference-ktx:1.2.1")
    api("com.google.android.material:material:1.14.0")
    api("androidx.recyclerview:recyclerview:1.4.0")
    // Extensions that draw their settings with Compose use CloudStream's Material 3 (StreamPlay's CsSettingsDialog).
    // Of the app's Compose version (1.12): only there for them, so kept whole by consumer-rules.pro.
    implementation("androidx.compose.material3:material3:1.5.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
}
