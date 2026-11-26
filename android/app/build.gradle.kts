plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lbzz.servicemanager"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.lbzz.servicemanager"
        minSdk = 26
        targetSdk = 34
        versionCode = 48
        versionName = "1.3.18"
    }
    buildTypes {
        debug {
            // 装机装的就是这一档，但它不是「给人调试的包」（2026-11-15 用户报「打开前 5 秒特别卡」）。
            // debuggable=true 会让 ART 走调试解释器、安装时不做 AOT 编译，Compose 首帧要现 JIT 好几秒。
            // 关掉之后安装即按 speed 编译，冷启动和首屏滚动才有 release 的手感。
            // 需要真调试时临时在命令行加 -Pdebuggable=true，不改这里的默认值。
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
    // 设计系统与共享组件（tokens / 字体 / 基础组件）归属组件库 App（:gallery:components），
    // 方寸只是消费者；页面只允许引用这里的东西，不许自己写色值和字重
    implementation(project(":gallery:components"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    // CameraX 1.4.2 起预编译 .so 按 16 KB 页对齐（1.3.4 的 libimage_processing_util_jni.so 是 4 KB 对齐，Android 15+ 会弹兼容性警告）
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("io.noties.markwon:core:4.6.2")
    // GFM 表格：core 不含表格解析，缺它时 `|` 行原样显示（2026-11-09 用户报"表格里一堆竖线"）
    implementation("io.noties.markwon:ext-tables:4.6.2")
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    // 图片预览缩放/平移/分块解码用成熟件（2026-11-09 用户点名别自己造轮子）：Maven Central 直取
    implementation("com.davemorrissey.labs:subsampling-scale-image-view-androidx:3.10.0")

    // Compose：新界面统一走这套。BOM 2026.03.01 = Compose 1.10.6，是 compileSdk 36 能用到的最后一档稳定版
    // （BOM 2026.05 起要求 compileSdk 37 / AGP 9.1，本项目暂不升到 37）
    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    // ui-tooling 是 IDE 预览/布局检查器用的，运行期不参与界面；debugImplementation 把它塞进
    // 日常装机包只会加体积与类初始化开销（2026-11-15 起去掉）。要用预览时临时加回本地依赖。
}

// 构建前先过设计闸门（裸颜色/裸字号/原生控件/未登记组件一律不让过）
tasks.named("preBuild") { dependsOn(rootProject.tasks.named("checkDesignRules")) }
