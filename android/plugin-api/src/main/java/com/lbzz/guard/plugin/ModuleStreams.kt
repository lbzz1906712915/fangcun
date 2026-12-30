package com.lbzz.guard.plugin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * 订阅一条模块 SSE 并在断流后按 1s→30s 退避重连；页面离开（协程取消）即停。
 * 记忆正文、模块清单这类「断线只需重连重拉」的页面共用这一份重试节奏。
 */
suspend fun ModuleHost.collectLinesWithRetry(
    path: String,
    deviceId: String? = null,
    onLine: suspend (String) -> Unit,
) {
    var backoff = 1000L
    while (currentCoroutineContext().isActive) {
        try {
            if (deviceId == null) collectLines(path, onLine) else collectLinesForDevice(deviceId, path, onLine)
            backoff = 1000L
        } catch (t: CancellationException) {
            throw t
        } catch (_: Throwable) {
        }
        delay(backoff)
        backoff = (backoff * 2).coerceAtMost(30_000L)
    }
}
