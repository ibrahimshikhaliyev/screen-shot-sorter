// AGP 9 compiles Kotlin itself ("built-in Kotlin"), so there is no kotlin-android plugin.
// AGP only ships a runtime dependency on an older Kotlin Gradle plugin; putting a newer one on the
// classpath makes the whole build use it, which the Compose compiler plugin version must match.
buildscript {
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
}
