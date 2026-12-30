plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lbzz.guard.plugin"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        minSdk = 26
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    api(platform("androidx.compose:compose-bom:2026.12.00"))
    api("androidx.compose.runtime:runtime")
    api("androidx.compose.ui:ui")
}
