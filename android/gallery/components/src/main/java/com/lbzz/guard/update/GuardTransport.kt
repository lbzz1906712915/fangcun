package com.lbzz.guard.update

import android.content.Context
import java.io.IOException

/**
 * 全 App 共用的守护寻址：候选地址按上次成功的档位优先，全部失败时到 88FRP 面板取当前节点再重试一次。
 * 各 App 只提供具体请求怎么发，不再各写一份选路与重试。
 *
 * 只有网络层异常（[IOException]）才换地址/刷新路由重试；业务错误（HTTP 4xx/5xx 已由服务端答复）
 * 原样抛出，避免同一个写请求被重发两次或把真实原因盖掉。
 */
object GuardTransport {
    data class Route(val index: Int, val base: String)

    fun ordered(context: Context, preferred: Int): List<Route> {
        val list = GuardChannel.candidates(context)
        if (list.isEmpty()) return emptyList()
        val start = preferred.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        return list.indices.map { (start + it) % list.size }.map { Route(it, list[it]) }
    }

    suspend fun <T> request(
        context: Context,
        preferred: Int,
        onSuccess: (index: Int, base: String) -> Unit = { _, _ -> },
        block: suspend (base: String) -> T,
    ): T {
        var lastError: Exception? = null
        for (attempt in 0..1) {
            for (route in ordered(context, preferred)) {
                try {
                    val result = block(route.base)
                    onSuccess(route.index, route.base)
                    GuardChannel.refreshAsync(context, route.base)
                    return result
                } catch (e: IOException) {
                    lastError = e
                }
            }
            if (attempt == 0 && GuardChannel.refreshRoutesOnFailure(context, "连接失败")) continue
            break
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }
}
