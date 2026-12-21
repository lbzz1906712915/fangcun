plugins {
    id("com.android.application") version "9.5.3" apply false
    id("com.android.library") version "9.5.3" apply false
    // AGP 9 起内置 Kotlin 支持，org.jetbrains.kotlin.android 不再需要（2026-12-19 升级时移除）
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}

/**
 * 设计闸门：颜色/字号/Compose 区/组件登记四项机械检查，任何模块构建前先跑。
 * 脚本在 tools/check-design-rules.py，规则改动只改那一个文件。
 *
 * 派生文档闸门：DesignToken 文档是生成物，改源头再重新生成；手改过的产物在这里拦下，
 * 不允许「改完文档就算」，否则下一次生成就把它覆盖了（开发规范已删，这条现在是唯一守卫）。
 */
tasks.register<Exec>("checkDesignRules") {
    group = "verification"
    description = "检查页面是否绕过设计 token 与组件库"
    workingDir = rootDir
    commandLine("python3", "tools/check-design-rules.py")
    dependsOn("checkDerivedDocs")
}

tasks.register<Exec>("checkDerivedDocs") {
    group = "verification"
    description = "生成的文档与登记表/源码是否一致"
    workingDir = rootDir
    commandLine("python3", "tools/gen-component-doc.py", "--check")
}
