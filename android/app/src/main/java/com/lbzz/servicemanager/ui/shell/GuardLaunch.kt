package com.lbzz.servicemanager.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * 站外入口落到哪个子页面（通知、分享、文件管理器）。
 *
 * Activity 收到 Intent 时只写这里，不自己找页面；Compose 外壳起来后收集、把路由压进栈。
 * 队列用 Channel 缓存：冷启动外壳还没挂上时入口不丢，挂上后按到达顺序处理，空闲不轮询。
 */
object GuardLaunch {
    private val routeChannel = Channel<Route>(Channel.UNLIMITED)
    val routes: Flow<Route> = routeChannel.receiveAsFlow()

    fun open(id: String, title: String = id) {
        routeChannel.trySend(Route(id, title))
    }

    /** 点任务通知进来：直接落到对应会话（外壳负责退子页面再交给聊天页打开）。 */
    var chatRequest by mutableStateOf<String?>(null)

    fun openChat(sessionId: String) {
        if (sessionId.isNotBlank()) chatRequest = sessionId
    }
}

/**
 * 别的 App 点链接、在「打开方式」里选了「方寸·下载到电脑」进来的那条链接。
 *
 * 方寸不渲染网页，链接进来只是一件待办：聊天页底部挂一条「下载到电脑」，
 * 点了才让守护把文件抓到电脑 ~/Project/.tmp/（与「浏览器」App 里点下载同一个接口）。
 * Activity 只登记这里，界面自己取——跟 [GuardLaunch] 同一套口径。
 */
object LinkDownload {
    var pending by mutableStateOf<String?>(null)
        private set

    fun offer(url: String?) {
        pending = url?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun dismiss() {
        pending = null
    }
}

/**
 * 别的 App 分享文件、在分享面板里点了「引用到聊天」。
 *
 * 附件本身由 `ChatAttachments` 管（与聊天页加号同一条上传链）；这里只记一笔「该回聊天页了」——
 * 分享常常发生在方寸停在阅读页/设置页的时候，不退回聊天，附件条在子页面底下谁也看不见。
 * 与 [GuardLaunch] / [LinkDownload] 同一套口径：Activity 只登记，外壳自己取。
 */
object ShareQuote {
    /** 收到分享的次数；外壳拿它当 LaunchedEffect 的 key，每加一次回一次聊天页。 */
    var received by mutableStateOf(0)
        private set

    fun offer() {
        received += 1
    }
}
