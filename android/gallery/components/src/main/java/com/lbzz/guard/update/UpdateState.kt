package com.lbzz.guard.update

/** 检查更新的一趟状态机。设置页直接读 [UpdateCenter.state] 渲染，各 App 不再各养一份。 */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class Latest(val versionName: String) : UpdateState
    data class Downloading(val received: Long, val total: Long) : UpdateState
    data class Failed(val message: String) : UpdateState
    data class Ready(val versionName: String) : UpdateState
}
