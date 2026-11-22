package com.lbzz.servicemanager.ui.feature.chat

/**
 * 工具动作词典（旧聊天页 toolZh / guardToolZh 的同口径镜像）。
 *
 * 守护会把大部分动作名翻成中文；这里兜住原生名与 `mcp__guard_hub__*` 全名，
 * 保证同一轮里不会出现一半中文一半英文。未知工具原样显示，不猜。
 */
object ChatDictionary {
    private val engine = mapOf(
        "bash" to "执行命令", "shell" to "执行命令", "execute" to "调用守护工具",
        "powershell" to "执行命令", "read" to "读取文件",
        "write" to "写入文件", "edit" to "修改文件", "grep" to "搜索内容",
        "find" to "查找文件", "glob" to "查找文件", "ls" to "列目录", "list" to "列目录",
        "webfetch" to "抓取网页", "websearch" to "网页搜索", "task" to "派发子任务",
        "subagent" to "派发子任务", "todowrite" to "更新任务清单",
        "skill" to "加载技能", "codemode" to "调用守护工具",
    )

    // 2026-11-22：常驻 MCP 只有两条（检索、写记忆）；其余业务接口（含构建装机）走普通 HTTP，
    // 不出现在工具调用里，旧名译法一并清掉。
    private val guard = mapOf(
        "guard" to "调用守护能力",
        "guard_search" to "检索内容", "guard_memory_write" to "写记忆",
    )

    fun toolTitle(name: String): String {
        if (name.isBlank()) return "工具"
        val prefix = "mcp__guard_hub__"
        if (name.startsWith(prefix)) {
            val short = name.removePrefix(prefix)
            return guard[short]?.let { "$it（$short）" } ?: short
        }
        guard.forEach { (key, zh) -> if (name.endsWith(key)) return "$zh（$key）" }
        return engine[name] ?: name
    }
}
