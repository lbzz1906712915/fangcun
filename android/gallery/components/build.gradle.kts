plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lbzz.guard.components"
    compileSdk = 36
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
    api("androidx.core:core-ktx:1.13.1")

    // View 层尺寸弹簧（AnimatedHeightLayout）：官方 SpringAnimation，别自己拿 ValueAnimator 拟弹簧
    implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")

    // 组件库对外暴露 Compose 类型（Modifier/Color/TextStyle），必须 api 不能 implementation
    api(platform("androidx.compose:compose-bom:2026.03.01"))
    api("androidx.compose.ui:ui")
    api("androidx.compose.ui:ui-graphics")
    api("androidx.compose.ui:ui-tooling-preview")
    api("androidx.compose.foundation:foundation")
    api("androidx.compose.animation:animation")
    api("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
