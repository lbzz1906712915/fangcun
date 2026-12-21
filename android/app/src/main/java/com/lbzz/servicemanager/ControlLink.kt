package com.lbzz.servicemanager

import android.content.Context
import android.provider.Settings
import com.lbzz.guard.update.GuardChannel
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 守护程序控制面的连接方式解析与请求封装。
 *
 * 连接方式按优先级选择：局域网优先，不可达才用公网隧道。地址表不写死——由 GuardChannel
 * 从守护的 /api/v1/discovery 取局域网与隧道两条路由并缓存，换路由器或换 frp 节点后自动跟上。
 * 选定后复用，请求失败时补探一次。
 *
 * 所有请求都带 X-Device-ID：控制面（非回环来源）按设备白名单校验，
 * 平板在公网也认得出自己。
 */
object ControlLink {

    /** 地址表按优先级排好：局域网在前、隧道兜底，整表来自 GuardChannel 的 discovery 缓存。 */
    private fun controlUrls(context: Context): List<String> = GuardChannel.candidates(context)

    @Volatile private var resolvedBase: String? = null
    @Volatile private var lastBaseVerifiedAt = 0L
    @Volatile private var lastLanReprobe = 0L
    @Volatile private var lastLanProbeAt = 0L
    @Volatile private var resolvedGeneration = -1
    private val baseLock = Any()

    /**
     * 设备切换后丢掉已经固化的地址：不清的话首个请求还会直奔旧设备，
     * 甚至有写操作落在原来那台机器上。
     */
    private fun invalidateIfDeviceSwitched() {
        val now = GuardChannel.generation
        if (now == resolvedGeneration) return
        synchronized(baseLock) {
            if (now == resolvedGeneration) return
            resolvedGeneration = now
            resolvedBase = null
            lastBaseVerifiedAt = 0L
        }
    }

    /** 当前缓存是局域网地址时，超过这个时间就重探，出门切蜂窝后不会抱着旧地址不放。 */
    private const val LAN_BASE_FRESH_MS = 10_000L

    /** 走隧道时后台探回局域网的间隔：回家后自动换回直连，不一直绕公网。 */
    private const val LAN_PROBE_INTERVAL_MS = 30_000L

    fun deviceId(context: Context): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"

    // 局域网握手只需几十毫秒；给很短超时，不通就立刻退隧道，不抱着死地址白等。
    private fun connectTimeoutFor(base: String, remoteMs: Int): Int =
        if (GuardChannel.isLan(base)) 600 else remoteMs

    /** 探活：轻量的 /help（约 1ms），局域网成功时绝不被更快的隧道抢走。
     *
     *  只要拿到一个 HTTP 响应就算这个地址是通的：探活回答的是「连不连得上」，不是
     *  「这个接口对不对」。以前只认 2xx，接口自身抛 500（或设备不在白名单回 401）就会被
     *  判成整个 App 掉线，播放页直接说「未连接守护程序」，把真正的原因埋掉。
     */
    private fun ping(context: Context, base: String): Boolean {
        return try {
            val c = URL("$base/help").openConnection() as HttpURLConnection
            c.connectTimeout = connectTimeoutFor(base, 1500)
            c.readTimeout = 2500
            c.setRequestProperty("X-Device-ID", deviceId(context))
            // 响应码只用来把连接走完（不读会占着连接）；不参与可达判断
            runCatching { (if (c.responseCode in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() } }
            // 任一形态探通都顺手刷新整张地址表（局域网或隧道，后台线程，失败静默）。
            GuardChannel.refreshAsync(context, base)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun probeBase(context: Context): String? {
        for (base in controlUrls(context)) {
            // 局域网失败继续试隧道；失败不缓存成全局选择。
            if (ping(context, base)) return base
        }
        return null
    }

    /** 走隧道时后台探一次局域网，通了立刻换回直连。 */
    private fun probeLanIfTunnelled(context: Context, base: String) {
        if (GuardChannel.isLan(base)) return
        val now = System.currentTimeMillis()
        if (now - lastLanProbeAt < LAN_PROBE_INTERVAL_MS) return
        lastLanProbeAt = now
        val app = context.applicationContext
        val t = Thread {
            for (lan in GuardChannel.lanCandidates(app)) {
                if (!ping(app, lan)) continue
                if (lan in controlUrls(app)) {
                    resolvedBase = lan
                    lastBaseVerifiedAt = System.currentTimeMillis()
                }
                return@Thread
            }
        }
        t.isDaemon = true
        t.start()
    }

    /** 当前连接基址；未定就探一次（探不通返回 null）。 */
    fun base(context: Context): String? {
        invalidateIfDeviceSwitched()
        val urls = controlUrls(context)
        if (urls.isEmpty()) return null
        val cached = resolvedBase
        val now = System.currentTimeMillis()
        // 局域网地址可能随出门失效：缓存过旧就重新探活；隧道地址出门也能用，直接复用。
        if (cached != null && cached in urls &&
            (!GuardChannel.isLan(cached) || now - lastBaseVerifiedAt < LAN_BASE_FRESH_MS)) return cached
        synchronized(baseLock) {
            val again = resolvedBase
            val checkNow = System.currentTimeMillis()
            if (again != null && again in urls &&
                (!GuardChannel.isLan(again) || checkNow - lastBaseVerifiedAt < LAN_BASE_FRESH_MS)) return again
            val found = probeBase(context)
            if (found != null) {
                resolvedBase = found
                lastBaseVerifiedAt = System.currentTimeMillis()
            }
            return found
        }
    }

    /** 重探一次基址：缓存的地址可能已经失效（出门后局域网不通）。15 秒去抖防风暴。 */
    private fun reprobe(context: Context) {
        // 先作废缓存：被去抖跳过时下一次 base() 仍会重新探，不会抱着死地址继续试
        resolvedBase = null
        lastBaseVerifiedAt = 0L
        val now = System.currentTimeMillis()
        if (now - lastLanReprobe < 15_000) return
        lastLanReprobe = now
        probeBase(context)?.let {
            resolvedBase = it
            lastBaseVerifiedAt = System.currentTimeMillis()
        }
    }

    private fun execute(
        context: Context,
        method: String,
        path: String,
        body: String?,
        readTimeoutMs: Int,
    ): JSONObject {
        noteIfOnMain(path)
        invalidateIfDeviceSwitched()
        val urls = controlUrls(context)
        if (urls.isEmpty()) throw IllegalStateException("未连接守护程序")
        // 从缓存地址开始，连不上就沿整张表换下一条；蜂窝下缓存仍是局域网地址也不能把请求卡死。
        // 只对网络层错误换地址：HTTP 4xx/5xx 是服务端已经答复的业务错误，换隧道重发只会掩盖原因/重复写操作。
        val start = resolvedBase?.let { urls.indexOf(it) }?.takeIf { it >= 0 } ?: 0
        var lastError: Exception? = null
        for (i in urls.indices) {
            val base = urls[(start + i) % urls.size]
            try {
                val result = request(context, base, method, path, body, readTimeoutMs)
                resolvedBase = base
                lastBaseVerifiedAt = System.currentTimeMillis()
                GuardChannel.refreshAsync(context, base)
                probeLanIfTunnelled(context, base)
                return result
            } catch (e: IOException) {
                lastError = e
            }
        }
        resolvedBase = null
        lastBaseVerifiedAt = 0L
        throw lastError ?: IllegalStateException("未连接守护程序")
    }

    private fun request(
        context: Context,
        base: String,
        method: String,
        path: String,
        body: String?,
        readTimeoutMs: Int,
    ): JSONObject {
        val c = URL("$base$path").openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = connectTimeoutFor(base, 2500)
        c.readTimeout = readTimeoutMs
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Device-ID", deviceId(context))
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        c.disconnect()
        if (code !in 200..299) {
            // 错误文案优先级：顶层 message → Envelope error.message → HTTP 状态码
            // （busy 拒绝等场景守护只给 error.message，缺了 fallback 会只见"HTTP 409"没有原因）
            val msg = try {
                val j = JSONObject(text)
                j.optString("message").ifBlank {
                    j.optJSONObject("error")?.optString("message").orEmpty()
                }.ifBlank { "HTTP $code" }
            } catch (_: Exception) { "HTTP $code" }
            throw IllegalStateException(msg)
        }
        return JSONObject(text)
    }

    fun get(context: Context, path: String, readTimeoutMs: Int = 8000): JSONObject =
        execute(context, "GET", path, null, readTimeoutMs)

    /** 主线程调网络＝ANR 预备动作：只记一条日志，不在这里偷偷改线程模型（调用方必须自己切后台）。
     *  2026-11-13 卡死复盘用：真机卡住时先看 logcat 里有没有这行，别再靠猜。 */
    private fun noteIfOnMain(path: String) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            android.util.Log.e("ControlLink", "主线程发起网络请求：$path（会造成卡顿/ANR）")
        }
    }

    fun post(context: Context, path: String, body: JSONObject, readTimeoutMs: Int = 8000): JSONObject =
        execute(context, "POST", path, body.toString(), readTimeoutMs)

    /** 一条 SSE 长连接的句柄：页面退场时 cancel 断连；cancel 后回调不再触发。 */
    class SseStream internal constructor() {
        @Volatile private var cancelled = false
        @Volatile private var conn: HttpURLConnection? = null
        fun cancel() {
            cancelled = true
            val c = conn; conn = null
            try { c?.disconnect() } catch (_: Exception) {}
        }
        internal fun isCancelled() = cancelled
        /** 连接建好后挂上来；若已 cancel 则立即断开，不再读流。 */
        internal fun attach(c: HttpURLConnection): Boolean {
            if (cancelled) { try { c.disconnect() } catch (_: Exception) {}; return false }
            conn = c
            return true
        }
        internal fun detach(c: HttpURLConnection) { if (conn === c) conn = null }
    }

    /**
     * SSE 流式 GET：OpenCode 原生事件流（GET /api/v1/bridge/events）专用——
     * 复用 base 解析与 X-Device-ID，后台线程逐行读 text/event-stream，每凑齐一帧
     * （event + data，空行分隔）回调一次；回调在后台线程，上 UI 由调用方转。
     * 守护端每 5 秒一行 : ping 心跳，所以读超时设 25 秒：Wi-Fi 打盹、隧道掐线往往
     * 不回 RST，readTimeout=0 会让连接永远干等——超时抛错走 onError，由调用方重连。
     */
    fun sseGet(context: Context, path: String,
               onEvent: (event: String, data: String) -> Unit,
               onError: (String) -> Unit): SseStream =
        sseStream(context, "GET", path, null, onEvent, onError)

    private fun sseStream(context: Context, method: String, path: String, body: JSONObject?,
                          onEvent: (event: String, data: String) -> Unit,
                          onError: (String) -> Unit): SseStream {
        val handle = SseStream()
        val t = Thread {
            var c: HttpURLConnection? = null
            try {
                val base = base(context) ?: throw IllegalStateException("未连接守护程序")
                c = URL("$base$path").openConnection() as HttpURLConnection
                if (!handle.attach(c)) return@Thread
                c.requestMethod = method
                c.connectTimeout = connectTimeoutFor(base, 4000)
                c.readTimeout = 25_000   // 见 sseGet 注释：25 秒无字节=僵死，主动报错让调用方重连
                c.setRequestProperty("Accept", "text/event-stream")
                c.setRequestProperty("X-Device-ID", deviceId(context))
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                }
                val code = c.responseCode
                android.util.Log.d("SSE", "connect $method $path -> $code")
                if (code !in 200..299) {
                    val text = try { c.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty() } catch (_: Exception) { "" }
                    // Envelope 错误信息在 error.message（顶层 message 是旧形状），两处都认
                    val msg = try {
                        val j = JSONObject(text)
                        j.optString("message").ifBlank {
                            j.optJSONObject("error")?.optString("message").orEmpty()
                        }.ifBlank { "HTTP $code" }
                    } catch (_: Exception) { "HTTP $code" }
                    throw IllegalStateException(msg)
                }
                val reader = c.inputStream.bufferedReader(Charsets.UTF_8)
                var event = "message"
                val data = StringBuilder()
                // 终态标记：done 与 error 都是一轮的结束。error 之后守护会关流，
                // 只认 done 的话，客户端会再补一条"流已结束但未收到完成事件"，
                // 在真正的报错后面又跟一句连接错误，误导用户（2026-11-03 根因之一）。
                var sawTerminal = false
                while (!handle.isCancelled()) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> {
                            if (data.isNotEmpty()) data.append('\n')
                            data.append(line.removePrefix("data:").trimStart())
                        }
                        line.isEmpty() -> {
                            if (data.isNotEmpty()) {
                                val payload = data.toString(); data.setLength(0)
                                val ev = event; event = "message"
                                if (ev == "done" || ev == "error") sawTerminal = true
                                if (!handle.isCancelled()) onEvent(ev, payload)
                            }
                        }
                        else -> Unit  // ": ping" 等注释行
                    }
                }
                android.util.Log.d("SSE", "stream ended ($path)")
                if (!handle.isCancelled() && !sawTerminal) onError("流已结束但未收到完成事件")
            } catch (e: Exception) {
                android.util.Log.w("SSE", "stream error ($path): ${e.message}")
                if (!handle.isCancelled()) {
                    // 连不上（电脑换 IP、地址失效）：作废缓存地址，让下一次尝试重新探测。
                    // 旧版只有普通请求会重探，SSE 续传抱着死地址永远失败（2026-10-30 断联修复）
                    if (e is java.net.ConnectException || e is java.net.UnknownHostException ||
                        e is javax.net.ssl.SSLException) reprobe(context)
                    onError(e.message ?: "流式连接失败")
                }
            } finally {
                c?.let { handle.detach(it); try { it.disconnect() } catch (_: Exception) {} }
            }
        }
        t.isDaemon = true
        t.start()
        return handle
    }
}
