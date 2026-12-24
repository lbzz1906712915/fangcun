plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lbzz.browser"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        applicationId = "com.lbzz.browser"
        minSdk = 26
        targetSdk = 34
        versionCode = 41
        versionName = "1.7.22.202612241950"
    }
    buildTypes {
        debug {
            // 与方寸同口径：装机包不做调试解释，冷启动才不糊
            isDebuggable = (providers.gradleProperty("debuggable").orNull ?: "false").toBoolean()
            isMinifyEnabled = false
        }
    }
    buildFeatures {
        buildConfig = true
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
    // 设计系统与共享组件（颜色/字号/弹簧/基础控件）只有 :gallery:components 一份
    implementation(project(":gallery:components"))
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-ktx:1.13.1")

    // 「应用」栏的相机桥：CameraX 出帧，页面侧只认 window.onNativeFrame
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    // 相机绑定要 LifecycleOwner；Compose 里的 LocalLifecycleOwner 在 lifecycle-runtime-compose
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")

    // 扫一扫：相机预览用 camera-view，解码用纯 Java 的 ZXing（不依赖 Play 服务，离线可用）
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.zxing:core:3.5.3")

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
}

// 构建前先过设计闸门（裸颜色/裸字号/未登记组件一律不让过）
tasks.named("preBuild") { dependsOn(rootProject.tasks.named("checkDesignRules")) }
