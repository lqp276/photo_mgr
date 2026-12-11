// Top-level build file. Plugin versions are declared here and applied per-module.
// AGP 8.3.0 + Gradle 8.5 is the locally cached toolchain pairing (see ~/.gradle);
// Kotlin 2.0.21 brings the Compose compiler plugin and kotlinx-serialization.
plugins {
    id("com.android.application") version "8.3.0" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21" apply false
}