package com.lbzz.guard.update

import android.content.Context
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 守护地址表：局域网与公网隧道都由守护下发并缓存，所有 App 共用这一份（用户 2026-12-15 定）。
 *
 * 两个来源，任一拿到都整表落盘：
 * - /api/v1/discovery 的 daemon-gateway.routes（连过守护的 App 走这条，频率可高）；
 * - /dl/versions.json 顶层 routes（公开，任何 App 都能读，更新检查靠它）。
 * 连接时局域网优先、隧道兜底；换路由器、换 frp 节点都不用改包。
 *
 * [BOOTSTRAP] 只在一次都没连上过守护时兜底（装机自举），不参与日常寻址。
 */
object GuardChannel {

    private const val PREFS = "guard_channel"
    private const val KEY_ROUTES = "routes"

    /** 拉 discovery 的频率：节点换得很慢，10 分钟一次足够。 */
    private const val REFRESH_INTERVAL_MS = 10 * 60 * 1000L

    /** 拉失败（离线、白名单拒绝）时 1 分钟后再试：不留 10 分钟的空窗。 */
    private const val RETRY_INTERVAL_MS = 60 * 1000L

    data class Route(val base: String, val transport: String)

    /** 装机自举种子：缓存表为空时才用。 */
    private val BOOTSTRAP = listOf(
        Route("http://192.168.1.65:8888", "lan"),
        Route("http://8.137.212.122:16178", "frp"),
    )

    @Volatile
    private var cached: List<Route>? = null

    /** 整张地址表，局域网在前；没缓存过就返回自举种子。 */
    fun routes(context: Context): List<Route> {
        cached?.let { return it }
        val loaded = load(context)
        val value = loaded.ifEmpty { BOOTSTRAP }
        cached = value
        return value
    }

    /** 可连候选地址（按优先级）：所有 App 只认这张表。 */
    fun candidates(context: Context): List<String> = routes(context).map { it.base }

    /** 当前该用的公网隧道地址：缓存优先，没有缓存才落到自举种子。 */
    fun current(context: Context): String =
        routes(context).firstOrNull { it.transport == "frp" }?.base.orEmpty()

    /** 局域网直连候选：给「回家后换回局域网」的后台探测用。 */
    fun lanCandidates(context: Context): List<String> =
        routes(context).filter { it.transport == "lan" }.map { it.base }

    /** 判断某个地址是不是局域网：只看地址本身，不依赖缓存顺序。 */
    fun isLan(base: String): Boolean {
        val host = runCatching { URL(base).host }.getOrNull() ?: return false
        return host == "localhost" || host.endsWith(".local") ||
            host.startsWith("192.168.") || host.startsWith("10.") ||
            (host.startsWith("172.") &&
                host.split('.').getOrNull(1)?.toIntOrNull()?.let { it in 16..31 } == true)
    }

    /**
     * 读更新清单：按候选顺序找第一条能读通的地址，顺手把清单里的路由表落盘。
     *
     * 只有这里会 speculative 探测候选：更新检查是低频动作，先探再读比"缓存地址失败
     * 再换"少一次超时（2026-12-15 实录取证：抱着家里的局域网地址在蜂窝网干等 4 秒）。
     */
    data class Manifest(val base: String, val json: JSONObject)

    fun readManifest(context: Context): Manifest? {
        for (base in candidates(context)) {
            val body = getJson("$base/dl/versions.json", context, 2000, 6000) ?: continue
            rememberManifestRoutes(context, body)
            return Manifest(base, body)
        }
        return null
    }

    /** 把 versions.json 顶层的 routes（或旧版 tunnel 单值）记进地址表。 */
    fun rememberManifestRoutes(context: Context, manifest: JSONObject) {
        val routes = mutableListOf<Route>()
        val arr = manifest.optJSONArray("routes")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val base = o.optString("baseUrl").trim().trimEnd('/')
                if (!base.startsWith("http")) continue
                routes.add(Route(base, o.optString("transport").ifBlank {
                    if (isLan(base)) "lan" else "frp"
                }))
            }
        }
        if (routes.isEmpty()) {
            val tunnel = manifest.optString("tunnel").trim().trimEnd('/')
            if (tunnel.startsWith("http")) routes.add(Route(tunnel, "frp"))
        }
        save(context, routes)
    }

    /** 把 discovery 里的 daemon-gateway.routes 记进地址表。 */
    fun rememberDiscoveryRoutes(context: Context, discovery: JSONObject) {
        val arr = discovery.optJSONObject("services")
            ?.optJSONObject("daemon-gateway")
            ?.optJSONArray("routes") ?: return
        val routes = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val base = o.optString("baseUrl").trim().trimEnd('/')
            if (!base.startsWith("http")) return@mapNotNull null
            Route(base, o.optString("transport").ifBlank {
                if (isLan(base)) "lan" else "frp"
            }) to o.optInt("priority", 100)
        }
        if (routes.isEmpty()) return
        save(context, routes
            .sortedWith(compareBy({ if (it.first.transport == "lan") 0 else 1 }, { it.second }))
            .map { it.first })
    }

    /**
     * 后台拉一次 discovery 并更新地址表；失败静默，绝不阻塞调用方。
     *
     * 必须限频：业务请求成功后都会调，不限就是每个接口各拉一次（2026-11-30 实测 16~18 次/分钟）。
     */
    @Volatile
    private var lastFetchAt = 0L

    fun refreshAsync(context: Context, base: String) {
        val now = System.currentTimeMillis()
        if (now - lastFetchAt < REFRESH_INTERVAL_MS) return
        synchronized(this) {
            if (now - lastFetchAt < REFRESH_INTERVAL_MS) return
            lastFetchAt = now
        }
        val app = context.applicationContext
        val t = Thread {
            val json = getJson("$base/api/v1/discovery", app, 1500, 3000)
            if (json != null) {
                rememberDiscoveryRoutes(app, json)
            } else {
                // 没读到时 1 分钟后再试：不留 10 分钟空窗（离线、白名单拒绝都会走到这里）。
                lastFetchAt = System.currentTimeMillis() - REFRESH_INTERVAL_MS + RETRY_INTERVAL_MS
            }
        }
        t.isDaemon = true
        t.start()
    }

    private fun save(context: Context, routes: List<Route>) {
        if (routes.isEmpty()) return
        val old = cached
        cached = routes
        val arr = JSONArray()
        for (route in routes) {
            arr.put(JSONObject().put("baseUrl", route.base).put("transport", route.transport))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ROUTES, arr.toString()).apply()
        if (old != null && old != routes) {
            android.util.Log.i("GuardChannel", "地址表更新：$old → $routes")
        }
    }

    private fun load(context: Context): List<Route> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ROUTES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val base = o.optString("baseUrl").trim().trimEnd('/')
                if (!base.startsWith("http")) return@mapNotNull null
                Route(base, o.optString("transport").ifBlank {
                    if (isLan(base)) "lan" else "frp"
                })
            }
        }.getOrNull().orEmpty()
    }

    private fun getJson(url: String, context: Context, connectMs: Int, readMs: Int): JSONObject? {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            return null
        }
        return try {
            conn.connectTimeout = connectMs
            conn.readTimeout = readMs
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("X-Android-ID", deviceId(context))
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(text)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun deviceId(context: Context): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
}
