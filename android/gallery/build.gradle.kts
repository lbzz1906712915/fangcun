plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lbzz.componentlibrary"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        applicationId = "com.lbzz.componentlibrary"
        minSdk = 26
        targetSdk = 34
        versionCode = 146
        versionName = "0.15.58.202612301609"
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
    implementation("androidx.activity:activity-compose:1.13.1")

    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
}

// 构建前先过设计闸门：组件库 App 也是界面代码，裸颜色/裸字号一样不让过
tasks.named("preBuild") { dependsOn(rootProject.tasks.named("checkDesignRules")) }
