import java.io.File
import java.security.MessageDigest

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lbzz.fangcun.plugin.schedule"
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
    // 全部由底座在运行时提供，模块包只打自己的类，避免把 Compose/组件库再打一份。
    compileOnly(project(":plugin-api"))
    compileOnly(project(":gallery:components"))
    compileOnly(platform("androidx.compose:compose-bom:2026.12.00"))
    compileOnly("androidx.compose.runtime:runtime")
    compileOnly("androidx.compose.ui:ui")
    compileOnly("androidx.compose.foundation:foundation")
    compileOnly("androidx.compose.material3:material3")
}
