package com.lbzz.browser.data

import android.content.Context
import android.provider.Settings
import com.lbzz.guard.update.GuardChannel
import com.lbzz.guard.update.GuardTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 守护管理面客户端（浏览器独立 App 用的最小面）。
 *
 * 浏览器只用到书签、密钥库这几组接口，所以这里只保留 `raw` / `json` 两条通道；
 * 地址优先级与鉴权头跟方寸里的 `ui/data/GuardApi.kt` 同口径（先局域网、失败退隧道，
 * 每请求带 X-Device-ID）。地址不写死：全 App 共用组件库的 [GuardChannel]。
 */
object GuardApi {
    private fun bases(): List<String> = appContext?.let { GuardChannel.candidates(it) } ?: emptyList()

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

    /** 记基址要落盘，init 时留一份 applicationContext。 */
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        appContext = context.applicationContext
        val prefs = context.getSharedPreferences("browser_guard", Context.MODE_PRIVATE)
        // 上次是在外面（走隧道）通的，10 分钟内再开就别先白等一次局域网超时：
        // 直接以隧道开头，局域网交给紧接着的后台回探（回探成功就切回来）。
        val savedMode = prefs.getInt("preferred", 0)
        val savedAt = prefs.getLong("preferred_at", 0L)
        if (savedMode > 0 && System.currentTimeMillis() - savedAt < REMOTE_HINT_MS) {
            preferred = 1
        }
        // 启动查 88FRP 当前节点、换网重拉、与主 App 共用面板账号都在组件库一层完成。
        GuardChannel.bootstrap(context.applicationContext)
    }

    /** 探活：只认 /help 返回 2xx，后台回探局域网也走这一份。 */
    private fun probeHelp(base: String): Boolean = runCatching {
        val c = URL("$base/help").openConnection() as HttpURLConnection
        c.connectTimeout = 1500
        c.readTimeout = 2500
        c.setRequestProperty("X-Device-ID", androidId)
        applyAuth(c)
        val code = c.responseCode
        c.inputStream?.use { it.readBytes() }
        c.disconnect()
        code in 200..299
    }.getOrDefault(false)

    /** 原始 JSON 字符串；失败抛异常，调用方按"如实文案"展示。 */
    suspend fun raw(
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8000,
    ): String = withContext(Dispatchers.IO) {
        val app = appContext ?: throw IllegalStateException("无法连接守护")
        GuardTransport.request(app, preferred, onSuccess = { _, base -> noteSuccess(base) }) { base ->
            // 局域网只值得等 1.5 秒（同网段要么立刻通，要么就是不在家）；
            // 出门时不为它白吃满 2.5 秒。隧道走公网，连得慢一点是正常的。
            call(
                "$base$path", method, body, readTimeoutMs,
                connectMs = if (GuardChannel.isLan(base)) 1500 else 4000,
            )
        }
    }

    /**
     * 记一次成功：首选档切成这一档；走的是局域网就顺手刷新隧道地址，
     * 走的是隧道就在后台回探局域网（回家自动切回来，密钥接口只在局域网放行）。
     */
    private fun noteSuccess(base: String) {
        val mode = if (GuardChannel.isLan(base)) 0 else 1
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
        if (mode == 0) {
            lastLanProbeAt = 0L
        } else {
            scheduleLanReprobe(ctx)
        }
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
            val lan = bases().firstOrNull { GuardChannel.isLan(it) } ?: return@Thread
            if (probeHelp(lan)) {
                preferred = 0
                lastLanProbeAt = 0L
                GuardChannel.refreshAsync(app, lan)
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

    private fun applyAuth(c: HttpURLConnection) {
        val token = appContext?.let { GuardChannel.authToken(it) }.orEmpty()
        if (token.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer $token")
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
        c.setRequestProperty("X-Device-ID", androidId)
        applyAuth(c)
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code in 200..299) return text
        val msg = runCatching { JSONObject(text).optString("message") }.getOrNull()?.takeIf { it.isNotBlank() }
        throw IllegalStateException(msg ?: "HTTP $code")
    }
}
