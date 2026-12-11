plugins {
    val kotlinV = "2.4.21"; val agp = "9.1.0"; val compose = "1.12.2"
    id("com.android.application") version agp apply false
    id("com.android.library") version agp apply false
    id("com.android.kotlin.multiplatform.library") version agp apply false
    kotlin("multiplatform") version kotlinV apply false
    kotlin("jvm") version kotlinV apply false
    kotlin("plugin.compose") version kotlinV apply false
    kotlin("plugin.serialization") version kotlinV apply false
    id("org.jetbrains.compose") version compose apply false
}
