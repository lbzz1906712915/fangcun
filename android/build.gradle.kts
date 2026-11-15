plugins {
    id("com.android.application") version "8.12.3" apply false
    id("com.android.library") version "8.12.3" apply false
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}

/**
 * 设计闸门：颜色/字号/Compose 区/组件登记四项机械检查，任何模块构建前先跑。
 * 脚本在 tools/check-design-rules.py，规则改动只改那一个文件。
 */
tasks.register<Exec>("checkDesignRules") {
    group = "verification"
    description = "检查页面是否绕过设计 token 与组件库"
    workingDir = rootDir
    commandLine("python3", "tools/check-design-rules.py")
}
