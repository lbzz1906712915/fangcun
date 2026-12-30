package com.lbzz.servicemanager

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * 设备上线信号：本机一进局域网（Wi-Fi 可用）就手套护，Mac 侧立刻感知"设备在线了"
 * 并自动补连无线调试。单播 HTTP 可靠，专补 mDNS 广播被 Wi-Fi 环境挡住的硬伤；
 * App 进程被系统冻结收不到回调的时段由守护兜底巡检（每 1.5 小时一班）接住。
 *
 * 三个动作源（App 信号 / Mac 侧 mDNS 监听 / 兜底定时）都汇到守护同一个手跑任务
 * （android_keepalive），共任务锁、不双跑。信号带 auto=true：守护侧设备都在线、
 * 或离线设备还在失败退避冷却里时会直接跳过，不跑任务也不写运行记录（2026-11-13 收紧）。
 * 30 秒去抖；发送失败静默，下一个网络事件再试。
 */
object NetAnnouncer {

    private const val MIN_INTERVAL_MS = 30_000L
    private const val RUN_PATH = "/api/v1/units/android_keepalive/actions/run"
    private const val READ_TIMEOUT_MS = 90_000

    @Volatile private var started = false
    @Volatile private var lastSent = 0L
    private val lock = Any()

    /** 进程启动时调一次；后续生命周期重复调用是幂等空转。 */
    fun start(context: Context) {
        if (started) return
        synchronized(lock) {
            if (started) return
            started = true
            val app = context.applicationContext
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = announce(app, "wifi", silent = true)
                })
        }
    }

    /** 回前台也发一次：系统刚把 App 解冻、正要操作设备的时刻，往往就是需要连接的时刻。 */
    fun onFront(context: Context) = announce(context, "front", silent = true)

    private fun announce(context: Context, reason: String, silent: Boolean) {
        // 精简版（Windows）没有安卓保活任务：发过去只会 404，白占一次连接。
        if (GuardChannel.isLite(context)) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (now - lastSent < MIN_INTERVAL_MS) return
            lastSent = now
        }
        Thread {
            try {
                runBlocking {
                    GuardApi.json(
                        RUN_PATH,
                        method = "POST",
                        body = JSONObject().put("auto", true).toString(),
                        readTimeoutMs = READ_TIMEOUT_MS,
                    )
                }
                Log.d("NetAnnouncer", "上线信号已发（$reason）")
            } catch (e: Exception) {
                if (!silent) Log.w("NetAnnouncer", "上线信号未送达（$reason）: ${e.message}")
                else Log.d("NetAnnouncer", "上线信号未送达（$reason）: ${e.message}")
            }
        }.start()
    }
}
