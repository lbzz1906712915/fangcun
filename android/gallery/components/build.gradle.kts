plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lbzz.guard.components"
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
    // 字体走 ResourcesCompat 取资源，只用到 core 这一层
    api("androidx.core:core-ktx:1.20.0")

    // View 层尺寸弹簧（AnimatedHeightLayout）：官方 SpringAnimation，别自己拿 ValueAnimator 拟弹簧
    implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")

    // 视频预览走 Media3 ExoPlayer：平台解码器之外再覆盖主流容器与流式源
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")

    // 组件库对外暴露 Compose 类型（Modifier/Color/TextStyle），必须 api 不能 implementation
    api(platform("androidx.compose:compose-bom:2026.12.00"))
    // 子页面的预测性返回（2026-12-02 用户定）：页面层自己接管系统返回手势，默认预览与各 App 同一份
    api("androidx.activity:activity-compose:1.13.1")
    api("androidx.compose.ui:ui")
    api("androidx.compose.ui:ui-graphics")
    api("androidx.compose.foundation:foundation")
    api("androidx.compose.animation:animation")
    api("androidx.compose.material3:material3")
    // 玻璃模糊走 Haze 2.3.0（门槛 minCompileSdk 37.1 + AGP 9.1，本工程已升到 37.1 / 9.5.3）：
    // haze 负责 source 采集，haze-blur 负责模糊；雾、染色、边光仍由 FathomGlass 自己叠
    implementation("dev.chrisbanes.haze:haze:2.3.0")
    implementation("dev.chrisbanes.haze:haze-blur:2.3.0")
    // 这里原来还挂着 ui-tooling-preview 与 debugImplementation("ui-tooling")。装机的包是 debug 档，
    // 于是 IDE 预览那套被一起打了进去：dex 里 164 个 androidx.compose.ui.tooling 类，还顺着
    // ui-tooling 拖进整套 Compose M2（androidx.compose.material，999 个类）。而四个模块里没有一个
    // @Preview（2026-11-29 全模块核对）——没有任何东西在用，已删除。要写预览时按需临时加回。
}
