package com.lbzz.servicemanager.ui.shell

import android.content.Context
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONObject

/**
 * 设备连接状态唯一口径：直接读主机设备表里的 online（主机侧由子机长连接实时维护），
 * 再通过主机状态事件流更新，不在 APP 侧逐个发 HTTP 探活。
 */
internal object DeviceDock {
    val online: Map<String, Boolean> get() = GuardChannel.onlineStates

    fun isOnline(context: Context, device: GuardChannel.Device): Boolean =
        device.platform == "darwin" || (GuardChannel.onlineStates[device.id] ?: device.online)

    /** 常驻连主机设备状态流：连上先收整表，之后主机侧子机上下线由事件推送。 */
    suspend fun watch(context: Context) {
        val app = context.applicationContext
        var retries = 0
        while (currentCoroutineContext().isActive) {
            val host = GuardChannel.devices(app).firstOrNull { it.platform == "darwin" }
                ?: return
            var openedAt = 0L
            try {
                GuardApi.sseLinesForDevice(
                    device = host,
                    path = "/api/v1/peers/events",
                    onOpen = { openedAt = System.currentTimeMillis() },
                ).collect { line ->
                    val arr = runCatching { JSONObject(line).optJSONArray("devices") }.getOrNull()
                        ?: return@collect
                    GuardChannel.applyHostDevices(app, arr)
                    retries = 0
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
            }
            if (openedAt > 0 && System.currentTimeMillis() - openedAt > 5_000) retries = 0
            delay(minOf(1000L shl minOf(retries, 2), 4000L))
            retries = (retries + 1).coerceAtMost(3)
        }
    }
}
