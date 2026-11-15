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

    private val guard = mapOf(
        "guard_memory_search" to "检索记忆", "guard_memory_dupcheck" to "记忆查重",
        "guard_memory_verify" to "核对记忆原文", "guard_market_query" to "查行情",
        "guard_bili_extract" to "提取视频文案", "guard_archive_digest" to "归档摘要",
        "guard_archive_ledger_get" to "读提炼台账", "guard_archive_ledger_set" to "写提炼台账",
        "guard_android_build_install" to "构建装机", "guard_android_busy_list" to "查设备占用",
        "guard_android_reconnect" to "重连设备", "guard_android_busy_set" to "标记设备占用",
        "guard_git_sync" to "同步资产仓库", "guard_secret_list" to "列密钥名",
        "guard_secret_get" to "取密钥", "guard_secret_set" to "写密钥",
        "guard_system_help" to "查守护自述", "guard_system_catalog" to "查能力清单",
        "guard_schedule_tasks_list" to "读定时任务", "guard_schedule_tasks_detail" to "查定时任务",
        "guard_skill_list" to "列技能", "guard_skill_get" to "读技能",
        "guard_skill_set" to "写技能", "guard_skill_delete" to "删技能",
        "guard_opencode_sessions_list" to "列引擎会话",
        "guard_opencode_session_digest" to "读引擎会话摘要",
        "guard_opencode_session_delete" to "删引擎会话",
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
