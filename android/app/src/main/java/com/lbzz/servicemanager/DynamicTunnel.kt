package com.lbzz.servicemanager

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 公网隧道地址的动态缓存：换 frp 节点后 App 不用重装。
 *
 * 守护的 /api/v1/discovery 是唯一真相（它现读 frpc 配置里的 serverAddr）。
 * 只要 App 和电脑在同一个局域网，探通局域网地址时就顺手拉一次 discovery，
 * 把 `daemon-gateway` 里 name=frp 的 baseUrl 存进 SharedPreferences；
 * 之后出门走隧道时用到的就是新节点地址，不再依赖写死的 IP。
 *
 * 兜底常量只在"装完还没连过一次局域网"时生效，不是真相。
 */
object DynamicTunnel {

    private const val PREFS = "guard_tunnel"
    private const val KEY_BASE = "tunnelBase"
    private const val FALLBACK = "http://8.137.212.122:16178"

    /** 拉 discovery 的频率：节点换得很慢，10 分钟一次足够。 */
    private const val REFRESH_INTERVAL_MS = 10 * 60 * 1000L

    /** 拉失败（离线、白名单拒绝）时 1 分钟后再试：不留 10 分钟的空窗。 */
    private const val RETRY_INTERVAL_MS = 60 * 1000L

    @Volatile
    private var cached: String? = null

    /** 局域网直连候选（电脑的家用地址）。端口固定 8888，不随节点变化。 */
    fun lanCandidates(): List<String> = listOf("http://192.168.1.65:8888")

    /** 当前该用的公网隧道地址：缓存优先，没有才用兜底。 */
    fun current(context: Context): String {
        cached?.let { return it }
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_BASE, null)
            ?.trim()?.trimEnd('/')
        val value = if (!saved.isNullOrBlank()) saved else FALLBACK
        cached = value
        return value
    }

    fun isLan(base: String): Boolean = lanCandidates().any { base.startsWith(it) }

    /**
     * 后台刷新：局域网刚探通时调用；失败静默，下次再试，绝不阻塞调用方。
     *
     * 必须限频：这个函数在每次局域网请求成功时都会被调用，不限的话就是每个接口
     * 各拉一次 discovery（2026-11-30 实测 16~18 次/分钟）。节点换得很慢，10 分钟一次够。
     */
    @Volatile
    private var lastFetchAt = 0L

    fun refreshAsync(context: Context, lanBase: String) {
        val now = System.currentTimeMillis()
        if (now - lastFetchAt < REFRESH_INTERVAL_MS) return
        synchronized(this) {
            if (now - lastFetchAt < REFRESH_INTERVAL_MS) return
            lastFetchAt = now
        }
        val app = context.applicationContext
        val t = Thread {
            val ok = try { fetch(app, lanBase) } catch (_: Exception) { false }
            // 没读到时 1 分钟后再试：不留 10 分钟空窗（离线、白名单拒绝都会走到这里）。
            if (!ok) lastFetchAt = System.currentTimeMillis() - REFRESH_INTERVAL_MS + RETRY_INTERVAL_MS
        }
        t.isDaemon = true
        t.start()
    }

    /** 同步拉一次 discovery 并落盘；返回是否读到了有效的隧道地址（读到但没变也算成功）。 */
    fun fetch(context: Context, lanBase: String): Boolean {
        val conn = URL("$lanBase/api/v1/discovery").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 1500
            conn.readTimeout = 3000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("X-Android-ID", ControlLink.deviceId(context))
            if (conn.responseCode !in 200..299) return false
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val frp = parseFrpBase(JSONObject(text)) ?: return false
            val old = current(context)
            if (frp == old) return true
            cached = frp
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_BASE, frp).apply()
            android.util.Log.i("DynamicTunnel", "隧道地址更新：$old → $frp")
            return true
        } finally {
            try { conn.disconnect() } catch (_: Exception) { }
        }
    }

    /** discovery 里取 frp 路由的 baseUrl（不带结尾斜杠）。 */
    private fun parseFrpBase(json: JSONObject): String? {
        val routes = json.optJSONObject("services")
            ?.optJSONObject("daemon-gateway")
            ?.optJSONArray("routes") ?: return null
        for (i in 0 until routes.length()) {
            val r = routes.optJSONObject(i) ?: continue
            if (r.optString("name") != "frp") continue
            val url = r.optString("baseUrl").trim().trimEnd('/')
            if (url.startsWith("http")) return url
        }
        return null
    }
}
