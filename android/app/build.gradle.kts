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
        // 版本号由构建链路推（2026-12-18 用户定）：POST /v1/android/build 构建前把
        // versionCode +1、versionName 末尾换成构建时间戳，更新中心只比 versionCode。
        // 不要手改这两行。
        versionCode = 96
        versionName = "1.4.0.202612180803"
        // 只装 arm64：两台手机都是 arm64，别的 ABI 白占体积
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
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
    // activity-ktx 已去掉：App 只用 ComponentActivity 和 registerForActivityResult（activity-compose 里都有），
    // by viewModels 之类的 ktx 扩展一个没用（2026-11-29 核对）。

    // 这里曾经挂着 CameraX、Markwon、media3-ExoPlayer、subsampling-scale-image-view 四项依赖，
    // 但 App 源码对它们零引用（2026-11-29 核对：拍照走系统相机 Intent，Markdown 用组件库自带的
    // MarkdownView，音频用 android.media.MediaPlayer，PDF/大图用自家 PdfPageView）——
    // 白白往包里塞了约 6MB 的类。要用时再按需加回，别整包挂进来。

    // Compose：新界面统一走这套。BOM 2026.03.01 = Compose 1.10.6。
    // compileSdk 36 的上限是 BOM 2026.06.01（Compose 1.11.4，minCompileSdk 35），2026.08.00 起要 37 / AGP 9.1
    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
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
