package com.lbzz.servicemanager.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 站外入口落到哪个子页面（通知、分享、文件管理器）。
 *
 * Activity 收到 Intent 时只写这里，不自己找页面；Compose 外壳起来后读一次、把路由压进栈。
 * 这样入口逻辑与页面栈不互相知道对方结构，迁移期也不用在 Activity 里复刻一份路由表。
 */
object GuardLaunch {
    var pending by mutableStateOf<Route?>(null)
        private set

    fun open(id: String, title: String = id, extra: String = "", external: Boolean = false) {
        pending = Route(id, title, extra, external)
    }

    /** 从别的 App 点链接进来：直接落到内置浏览页，返回时退回原 App（系统默认浏览器口径）。 */
    fun openLink(url: String, external: Boolean) {
        val host = runCatching { android.net.Uri.parse(url).host }.getOrNull()
        open("browser", host ?: "浏览器", url, external)
    }

    /** 取走并清空：外壳处理完就不再重放（否则每次重组都会再跳一次）。 */
    fun consume(): Route? {
        val route = pending ?: return null
        pending = null
        return route
    }
}

/**
 * 跨页动作：页面要求「回聊天页」（如文件页把选中文件引用进聊天附件条）。
 *
 * 页面不直接操作 pager 与页面栈——它们归外壳管；这里只登记一个意图，
 * 外壳每轮取一次并执行（子页退干净 + 滑回第 1 页）。
 */
object GuardShell {
    var chatRequested by mutableStateOf(false)
        private set

    fun goChat() {
        chatRequested = true
    }

    fun consumeChatRequest(): Boolean {
        if (!chatRequested) return false
        chatRequested = false
        return true
    }
}
