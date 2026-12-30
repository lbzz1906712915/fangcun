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

/**
 * 底座热更模块统一构建：编译各 :plugins:* 模块，抽 classes.jar 用 SDK d8 转成单 DEX，
 * 发布到主机 dl/plugins/<id>/<id>-<versionCode>.dex 并重写 index.json。
 * 版本号与最低底座版本写在这里，改模块代码时同步 bump versionCode。
 */
data class AndroidPluginSpec(
    val module: String, val id: String, val name: String, val version: String,
    val versionCode: Int, val minBaseVersionCode: Int, val entry: String,
)
val androidPlugins = listOf(
    AndroidPluginSpec("schedule", "schedule", "定时任务", "1.0.2", 3, 410, "com.lbzz.fangcun.plugin.schedule.ScheduleModule"),
    AndroidPluginSpec("rules", "rules", "规则", "1.0.1", 2, 410, "com.lbzz.fangcun.plugin.rules.RulesModule"),
    AndroidPluginSpec("skills", "skills", "技能", "1.0.1", 2, 410, "com.lbzz.fangcun.plugin.skills.SkillsModule"),
    AndroidPluginSpec("env", "env", "环境", "1.0.1", 2, 410, "com.lbzz.fangcun.plugin.env.EnvModule"),
    AndroidPluginSpec("memory", "memory", "记忆", "1.0.2", 3, 418, "com.lbzz.fangcun.plugin.memory.MemoryModule"),
    AndroidPluginSpec("services", "services", "服务", "1.0.2", 3, 418, "com.lbzz.fangcun.plugin.services.ServicesModule"),
    AndroidPluginSpec("mac", "mac", "Mac", "1.0.3", 4, 418, "com.lbzz.fangcun.plugin.mac.MacModule"),
    AndroidPluginSpec("apidocs", "apidocs", "中枢", "1.0.1", 2, 410, "com.lbzz.fangcun.plugin.apidocs.ApiDocsModule"),
    AndroidPluginSpec("modeling", "modeling", "3D 建模", "1.0.0", 1, 1, "com.lbzz.fangcun.plugin.modeling.ModelingModule"),
    AndroidPluginSpec("manju", "manju", "漫剧追更", "1.0.7", 8, 410, "com.lbzz.fangcun.plugin.manju.ManjuModule"),
    AndroidPluginSpec("modules", "modules", "模块管理", "1.0.1", 2, 418, "com.lbzz.fangcun.plugin.modules.ModulesModule"),
)
tasks.register("publishAndroidPlugins") {
    dependsOn(androidPlugins.map { ":plugins:${it.module}:assembleDebug" })
    doLast {
        val sdkDir = System.getenv("ANDROID_HOME")?.takeIf { it.isNotBlank() }
            ?: System.getenv("ANDROID_SDK_ROOT")?.takeIf { it.isNotBlank() }
            ?: error("缺少 ANDROID_HOME")
        val buildTools = File(sdkDir, "build-tools").listFiles()?.filter { File(it, "d8").canExecute() }
            ?.sortedByDescending { it.name }?.firstOrNull() ?: error("SDK 里找不到 d8：$sdkDir")
        val platformDir = File(sdkDir, "platforms").listFiles()?.sortedByDescending { it.name }?.firstOrNull()
            ?: error("SDK 里找不到 platform：$sdkDir")
        val androidJar = File(platformDir, "android.jar")
        val aiRoot = System.getenv("FANGCUN_AI_ROOT")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home"), "Project").path
        val dlRoot = File(aiRoot, "assets/dl/plugins")
        dlRoot.mkdirs()
        val manifests = mutableListOf<String>()
        for (spec in androidPlugins) {
            val moduleDir = File(rootDir, "plugins/${spec.module}")
            val aarDir = File(moduleDir, "build/outputs/aar")
            val aar = aarDir.listFiles()?.firstOrNull { it.extension == "aar" && it.name.contains("debug") }
                ?: error("找不到模块 AAR：${spec.module} ($aarDir)")
            val work = File(rootDir, "plugins/${spec.module}/build/tmp/plugin-dex").apply {
                deleteRecursively(); mkdirs()
            }
            copy {
                from(zipTree(aar)); include("classes.jar"); into(work)
            }
            val classesJar = File(work, "classes.jar")
            if (!classesJar.exists()) error("AAR 里没有 classes.jar：${spec.module}")
            // 插件 ABI 闸门：只许引用主包 R8 keep 住的库（白名单与 app/proguard-rules.pro 同步）
            val abiCode = ProcessBuilder(
                "python3", File(rootDir, "tools/check-plugin-abi.py").absolutePath,
                classesJar.absolutePath, spec.id,
            ).inheritIO().start().waitFor()
            if (abiCode != 0) error("插件 ABI 检查未通过：${spec.id}")
            val dexOut = File(work, "dex").apply { mkdirs() }
            val code = ProcessBuilder(
                File(buildTools, "d8").absolutePath, "--min-api", "26", "--lib", androidJar.absolutePath,
                "--output", dexOut.absolutePath, classesJar.absolutePath,
            ).inheritIO().start().waitFor()
            if (code != 0) error("d8 退出码 $code：${spec.module}")
            val dex = File(dexOut, "classes.dex")
            if (!dex.exists()) error("d8 没有产出 classes.dex：${spec.module}")
            val sha = java.security.MessageDigest.getInstance("SHA-256").digest(dex.readBytes())
                .joinToString("") { "%02x".format(it) }
            val pluginDir = File(dlRoot, spec.id).apply { mkdirs() }
            val dexName = "${spec.id}-${spec.versionCode}.dex"
            dex.copyTo(File(pluginDir, dexName), overwrite = true)
            val manifest = """{
  "id": "${spec.id}",
  "name": "${spec.name}",
  "version": "${spec.version}",
  "versionCode": ${spec.versionCode},
  "minBaseVersionCode": ${spec.minBaseVersionCode},
  "entry": "${spec.entry}",
  "url": "/dl/plugins/${spec.id}/$dexName",
  "sha256": "$sha",
  "size": ${dex.length()}
}"""
            File(pluginDir, "manifest.json").writeText(manifest + "\n")
            manifests.add(manifest)
        }
        File(dlRoot, "index.json").writeText(
            "{\n  \"schema\": 1,\n  \"plugins\": [\n" +
                manifests.joinToString(",\n") + "\n  ]\n}\n"
        )
    }
}
