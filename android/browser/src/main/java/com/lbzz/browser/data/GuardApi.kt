package com.lbzz.browser.data

import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 守护管理面客户端（浏览器独立 App 用的最小面）。
 *
 * 浏览器只用到书签、下载代取、cookie/localStorage 同步、密钥库填充这几组接口，
 * 所以这里只保留 `raw` / `json` 两条通道；地址优先级与鉴权头跟方寸里的
 * `ui/data/GuardApi.kt` 完全一致（先局域网、失败退隧道，每请求带 X-Android-ID）。
 *
 * 隧道地址不再写死（2026-11-30）：由 [Tunnel] 从守护的 `/api/v1/discovery` 自动跟进，
 * 换 frp 节点后只要在家连过一次就更新缓存。原先这里硬编码了 8.137.213.214，
 * 节点一换（现为 8.137.212.122）书签就只剩局域网能刷。
 *
 * 注意：方寸主 App（`DynamicTunnel`）、AI资产（`DocsApi`）、浏览器（`Tunnel`）各有一份
 * 同口径实现（discovery + 10 分钟限频 + 兜底常量），改网关地址时三处要一起改。
 */
object GuardApi {
    /**
     * 当前候选基址：局域网优先，局域网不通才退到隧道。
     *
     * 隧道档给两个：缓存里的当前节点 + 内置兜底节点。缓存落后（换节点后还没回过家）
     * 时，兜底那一档能让 App 在外面自行救回来——探通后顺手刷新缓存。
     */
    private fun bases(): List<String> {
        val ctx = appContext
        val tunnel = if (ctx != null) Tunnel.current(ctx) else Tunnel.DEFAULT_BASE
        return Tunnel.lanCandidates() + listOf(tunnel, Tunnel.DEFAULT_BASE).distinct()
    }

    @Volatile
    private var preferred = 0

    @Volatile
    private var androidId: String = "unknown"

    /** 上一次回探局域网的时间：走隧道期间每 15 秒最多回探一次。 */
    @Volatile
    private var lastLanProbeAt = 0L

    /** 回探去抖的锁：并发请求同时判定到点也只起一个回探线程。 */
    private val lanProbeLock = Any()

    /** 「上次是在外面通的」只信 10 分钟：回家久了再开 App 仍应先试局域网。 */
    private const val REMOTE_HINT_MS = 10 * 60 * 1000L

    /** 上次把首选项落盘的时间：不同档位之间还要按分钟限一次写盘。 */
    @Volatile
    private var lastPreferredSavedAt = 0L

    /** 上次连通过的基址：守护暂时不通时，离线包里的应用页仍要能按原来源打开。 */
    @Volatile
    private var lastBase: String? = null

    /** 记基址要落盘，init 时留一份 applicationContext。 */
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        appContext = context.applicationContext
        val prefs = context.getSharedPreferences("browser_guard", Context.MODE_PRIVATE)
        // 上次连通的基址可能是换节点前的隧道地址：不是局域网、也不是当前隧道地址就丢弃，
        // 免得「应用」栏按一个已经下线的旧节点拼页面地址。
        lastBase = prefs.getString("last_base", null)
            ?.takeIf { it in bases() }
        // 上次是在外面（走隧道）通的，10 分钟内再开就别先白等一次局域网超时：
        // 直接以隧道开头，局域网交给紧接着的后台回探（回探成功就切回来）。
        val savedMode = prefs.getInt("preferred", 0)
        val savedAt = prefs.getLong("preferred_at", 0L)
        if (savedMode > 0 && System.currentTimeMillis() - savedAt < REMOTE_HINT_MS) {
            preferred = 1
        }
    }

    /** 设备标识：H5 应用页与上传/下载接口都按它认设备。 */
    fun deviceId(): String = androidId

    /** 上次连通的基址（没探到就用它拼应用页地址：页面资源全在本机离线包里，不必真连上）。 */
    fun lastBase(): String? {
        val value = lastBase ?: return null
        val ctx = appContext ?: return value
        // 隧道换了节点（别人在家刷新过缓存）：旧地址不再拼页面，交给 base() 现探
        return value.takeIf { Tunnel.isLan(it) || it == Tunnel.current(ctx) }
    }

    /** 记一笔基址，跨进程也留着。 */
    private fun rememberBase(context: Context, base: String) {
        lastBase = base
        context.getSharedPreferences("browser_guard", Context.MODE_PRIVATE)
            .edit().putString("last_base", base).apply()
    }

    /**
     * 当前连得通的守护基址（「应用」栏开 H5 页要用它拼地址：WebView 只认完整 URL，
     * 不能像接口那样每次现挑）。探 /help，局域网优先、失败退隧道；都探不通回 null。
     */
    suspend fun base(): String? = withContext(Dispatchers.IO) {
        for (base in orderedBases()) {
            val ok = runCatching {
                val c = URL("$base/help").openConnection() as HttpURLConnection
                c.connectTimeout = 1500
                c.readTimeout = 2500
                c.setRequestProperty("X-Android-ID", androidId)
                val code = c.responseCode
                c.inputStream?.use { it.readBytes() }
                c.disconnect()
                code in 200..299
            }.getOrDefault(false)
            if (ok) {
                noteSuccess(base)
                appContext?.let { rememberBase(it, base) }
                return@withContext base
            }
        }
        null
    }

    /** 原始 JSON 字符串；失败抛异常，调用方按"如实文案"展示。 */
    suspend fun raw(
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8000,
    ): String = withContext(Dispatchers.IO) {
        val list = orderedBases()
        var lastError: Exception? = null
        for (base in list) {
            try {
                // 局域网只值得等 1.5 秒（同网段要么立刻通，要么就是不在家）；
                // 出门时不为它白吃满 2.5 秒。隧道走公网，连得慢一点是正常的。
                val result = call(
                    "$base$path", method, body, readTimeoutMs,
                    connectMs = if (Tunnel.isLan(base)) 1500 else 4000,
                )
                noteSuccess(base)
                return@withContext result
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }

    /**
     * 记一次成功：首选档切成这一档；走的是局域网就顺手刷新隧道地址，
     * 走的是隧道就在后台回探局域网（回家自动切回来，密钥接口只在局域网放行）。
     */
    private fun noteSuccess(base: String) {
        val mode = if (Tunnel.isLan(base)) 0 else 1
        val changed = preferred != mode
        preferred = mode
        val ctx = appContext ?: return
        // 记下在家还是在外：冷启动时省掉第一次白等（在外面时局域网必然超时）。
        // 只在状态变了才落盘，免得每个请求都写一次偏好。
        if (changed || System.currentTimeMillis() - lastPreferredSavedAt > 60_000L) {
            lastPreferredSavedAt = System.currentTimeMillis()
            ctx.getSharedPreferences("browser_guard", Context.MODE_PRIVATE)
                .edit().putInt("preferred", mode).putLong("preferred_at", System.currentTimeMillis()).apply()
        }
        // 不管哪一档通了都顺手拉一次 discovery：局域网通了能跟节点，
        // 走隧道时如果入口没变、只是远端改了口，也能跟着换。
        Tunnel.refreshAsync(ctx, base)
        if (mode == 0) {
            lastLanProbeAt = 0L
        } else {
            scheduleLanReprobe(ctx)
        }
    }

    /**
     * 候选地址按"上次成功的那档优先"排：[局域网, 缓存的隧道节点, 内置兜底节点]。
     *
     * 只记「在家」还是「在外面」两态：在家的那档永远排第一；在外面时以隧道开头
     * （缓存节点在前、兜底在后），局域网垫底，由 [scheduleLanReprobe] 在后台探回来。
     * 不按具体下标轮转，免得兜底节点偶尔成功一次就把局域网挤到后面。
     */
    private fun orderedBases(): List<String> {
        val list = bases()
        if (list.size < 2) return list
        val start = if (preferred == 0) 0 else 1
        return list.indices.sortedBy { (it - start + list.size) % list.size }.map { list[it] }
    }

    /**
     * 走隧道时后台回探局域网：15 秒最多一次；探通就把首选改回局域网。
     * 放后台线程是因为请求本身没有理由为回探吃一次 2.5 秒连接超时。
     */
    private fun scheduleLanReprobe(context: Context) {
        val now = System.currentTimeMillis()
        if (now - lastLanProbeAt < 15_000L) return
        synchronized(lanProbeLock) {
            if (now - lastLanProbeAt < 15_000L) return
            lastLanProbeAt = now
        }
        val app = context.applicationContext
        Thread {
            val lan = bases().firstOrNull { Tunnel.isLan(it) } ?: return@Thread
            val ok = runCatching {
                val c = URL("$lan/help").openConnection() as HttpURLConnection
                c.connectTimeout = 1500
                c.readTimeout = 2500
                c.setRequestProperty("X-Android-ID", androidId)
                val code = c.responseCode
                c.inputStream?.use { it.readBytes() }
                c.disconnect()
                code in 200..299
            }.getOrDefault(false)
            if (ok) {
                preferred = 0
                lastLanProbeAt = 0L
                Tunnel.refreshAsync(app, lan)
            }
        }.apply { isDaemon = true }.start()
    }

    /** 取 JSON 并在 IO 线程上解析（书签清单这种包不算大，但也没必要占主线程）。 */
    suspend fun json(
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8000,
    ): JSONObject = withContext(Dispatchers.IO) {
        JSONObject(raw(path, method, body, readTimeoutMs))
    }

    private fun call(
        url: String,
        method: String,
        body: String?,
        readTimeoutMs: Int,
        connectMs: Int = 2500,
    ): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = connectMs
        c.readTimeout = readTimeoutMs
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Android-ID", androidId)
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code in 200..299) return text
        throw IllegalStateException("HTTP $code")
    }
}
