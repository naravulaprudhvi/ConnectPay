// Top-level build file. Plugin versions live in gradle/libs.versions.toml.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    // Declared here so app/build.gradle.kts can apply it ONLY when google-services.json exists.
    alias(libs.plugins.google.services) apply false
}
