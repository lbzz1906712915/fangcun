plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lbzz.scan"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        applicationId = "com.lbzz.scan"
        minSdk = 26
        targetSdk = 34
        versionCode = 13
        versionName = "0.1.12.202612241529"
    }
    buildTypes {
        debug {
            // 装机包一律不做调试解释（与方寸/浏览器同一条规范）
            isDebuggable = (providers.gradleProperty("debuggable").orNull ?: "false").toBoolean()
            isMinifyEnabled = false
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) }
}

dependencies {
    implementation(project(":gallery:components"))
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    // 原生 3D 预览：SceneView（Filament），不经过 WebView/WebGL
    implementation("io.github.sceneview:sceneview:4.82.1")

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
}

tasks.named("preBuild") { dependsOn(rootProject.tasks.named("checkDesignRules")) }
