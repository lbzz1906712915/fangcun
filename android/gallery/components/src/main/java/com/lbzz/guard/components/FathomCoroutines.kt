package com.lbzz.guard.components

import kotlinx.coroutines.CancellationException

/**
 * 同 [runCatching]，但不吞协程取消。
 *
 * 退页或 LaunchedEffect 换键时正在飞的请求会抛 CancellationException；被 [runCatching]
 * 吞掉后会当成「读取失败：The coroutine was canceled because it left the composition」
 * 显示出来。取消必须继续往外抛，状态留给真正失败的那一次写。
 */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
