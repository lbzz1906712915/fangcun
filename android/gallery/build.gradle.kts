plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lbzz.componentlibrary"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.lbzz.componentlibrary"
        minSdk = 26
        targetSdk = 34
        versionCode = 39
        versionName = "0.6.8"
    }
    buildTypes {
        debug {
            // 与主 App 同口径：装机默认不做调试解释，冷启动才不糊
            isDebuggable = (providers.gradleProperty("debuggable").orNull ?: "false").toBoolean()
            isMinifyEnabled = false
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    // 组件本体仍然只有一份，就挂在本 App 下面（:gallery:components）
    implementation(project(":gallery:components"))
    implementation("androidx.activity:activity-compose:1.12.4")

    // OCR 入口：拍照 → 纸边检测 → 裁切增强 → 识别 → 存 PDF
    // 相机停在 1.5.3：1.6.x 起要求 targetSdk 顶到 36，本 App 还是 34（见工程细则「依赖版本」）。
    implementation("androidx.camera:camera-core:1.5.3")
    implementation("androidx.camera:camera-camera2:1.5.3")
    implementation("androidx.camera:camera-lifecycle:1.5.3")
    implementation("androidx.camera:camera-view:1.5.3")
    // 2.11 起要求 compileSdk 37 / AGP 9，项目还在 36 / 8.12，停在 2.10（刚好要 compileSdk 35）
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")

    // 纸边检测：ONNX Runtime 端上推理，模型放 assets（Apache-2.0，4.8MB）
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")

    // 中文文字识别：模型随包内置，不依赖 Google Play 服务，国内机也能用
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
}

// 构建前先过设计闸门：组件库 App 也是界面代码，裸颜色/裸字号一样不让过
tasks.named("preBuild") { dependsOn(rootProject.tasks.named("checkDesignRules")) }
