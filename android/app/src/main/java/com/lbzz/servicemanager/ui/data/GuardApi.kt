package com.lbzz.servicemanager.ui.data

import android.content.Context
import android.net.Uri
import android.provider.Settings
import com.lbzz.guard.update.GuardChannel
import com.lbzz.guard.update.GuardTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import kotlin.concurrent.thread

/**
 * 守护管理面客户端（Compose 版）。
 *
 * 口径照抄旧 MainActivity：先局域网地址、失败再走隧道地址；
 * 每个请求带 X-Device-ID（管理面对非回环来源按设备白名单校验）。
 */
object GuardApi {
    // 顺序即优先级：局域网不通才退到隧道；地址表由 GuardChannel 从 discovery 自动跟进
    // （换 frp 节点后不用改 App，只要在家连过一次就会更新缓存）。
    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var preferred = 0

    /** 出门在外顺便探一下家里通不通；回家后要把首选从隧道换回局域网。 */
    @Volatile
    private var lastLanProbeAt = 0L

    private const val LAN_PROBE_INTERVAL_MS = 30_000L

    // 局域网握手只需几十毫秒；超短超时保证出门/换网后立刻退隧道，不每轮白等 2.5 秒。
    private const val LAN_CONNECT_TIMEOUT_MS = 600
    private const val REMOTE_CONNECT_TIMEOUT_MS = 2500
    // 守护 15 秒一次 : ping，留 5 秒余量判死链。
    private const val SSE_READ_TIMEOUT_MS = 20_000

    @Volatile
    private var androidId: String = "unknown"

    private fun connectTimeoutFor(url: String): Int =
        if (GuardChannel.isLan(url)) LAN_CONNECT_TIMEOUT_MS else REMOTE_CONNECT_TIMEOUT_MS

    private fun currentBases(): List<String> {
        // 整张表（局域网 + 隧道）来自 GuardChannel 的 discovery 缓存，顺序即优先级。
        val ctx = appContext ?: return emptyList()
        return GuardChannel.candidates(ctx)
    }

    /**
     * 现在走的是隧道时，顺手在后台探一下家里的局域网通没通。
     *
     * 不改这个的话，出门切到隧道后首选会一直停在隧道地址，回到家也还在绕公网，
     * 白花流量还慢。探到就立刻把首选换回家，不阻塞当前请求。
     */
    private fun probeLanIfTunnelled(base: String) {
        if (GuardChannel.isLan(base)) return
        val lan = appContext?.let { GuardChannel.lanCandidates(it).firstOrNull() } ?: return
        val now = System.currentTimeMillis()
        if (now - lastLanProbeAt < LAN_PROBE_INTERVAL_MS) return
        lastLanProbeAt = now
        thread(name = "lan-probe") {
            val ok = runCatching { call("$lan/health", "GET", null, 2500) }.isSuccess
            if (!ok) return@thread
            preferred = 0
            appContext?.let { GuardChannel.refreshAsync(it, lan) }
        }
    }

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        // 隧道地址、换网刷新与 88FRP 面板取当前节点统一收在组件库，所有 App 同一套。
        GuardChannel.bootstrap(app)
    }

    internal fun contextOrNull(): Context? = appContext

    /**
     * 返回原始 JSON 字符串；失败抛异常，调用方按"如实文案"展示。
     *
     * [readTimeoutMs] 默认 8 秒；手动触发定时任务这类同步等结果的调用要自己放大
     * （守护侧硬上限 300 秒，短了会把还在跑的任务误报成失败）。
     */
    suspend fun raw(
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8000,
    ): String = withContext(Dispatchers.IO) {
        val app = appContext ?: throw IllegalStateException("无法连接守护")
        GuardTransport.request(app, preferred, onSuccess = { index, base ->
            preferred = index
            if (!GuardChannel.isLan(base)) probeLanIfTunnelled(base)
        }) { base -> call("$base$path", method, body, readTimeoutMs) }
    }

    /**
     * 取 JSON 并在 IO 线程上解析：`JSONObject(body)` 对模型库/工具清单这类大包是实打实的主线程开销，
     * 放在调用方上下文里会在打开页面那几帧上抢时间（表现为"刚进来卡一下"）。
     */
    suspend fun json(
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8000,
    ): JSONObject = withContext(Dispatchers.IO) {
        JSONObject(raw(path, method, body, readTimeoutMs))
    }

    /** 一次指定基址的 HTTP 应答（配对认领这类不进路由回退、由调用方自己判状态的请求用）。 */
    class HttpReply(val code: Int, val text: String)

    /**
     * 在指定基址上发一次 JSON 请求，不走候选地址回退也不带鉴权头。
     * 配对时地址就是用户扫码/手输给的那个，失败由调用方决定继续换地址还是如实报错。
     */
    suspend fun requestAt(
        base: String,
        path: String,
        method: String = "POST",
        body: String? = null,
        connectTimeoutMs: Int = 4000,
        readTimeoutMs: Int = 10000,
    ): HttpReply = withContext(Dispatchers.IO) {
        val c = URL("${base.trimEnd('/')}$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = connectTimeoutMs
            c.readTimeout = readTimeoutMs
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("X-Device-ID", androidId)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            HttpReply(code, text)
        } finally {
            runCatching { c.disconnect() }
        }
    }

    /** 点名访问某台设备：不改当前设备指针，按它自己的地址表逐条试。 */
    suspend fun jsonForDevice(
        context: Context,
        device: GuardChannel.Device,
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8000,
    ): JSONObject = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        for (attempt in 0..1) {
            val target = if (attempt == 0) device else GuardChannel.devices(context).firstOrNull { it.id == device.id } ?: device
            for (base in GuardChannel.candidates(target)) {
                try {
                    return@withContext JSONObject(call("$base$path", method, body, readTimeoutMs))
                } catch (e: java.io.IOException) {
                    // 只有网络层失败才换地址/刷新路由重试；HTTP 业务错误原样抛给调用方，避免重复写。
                    lastError = e
                }
            }
            if (attempt == 0 && GuardChannel.refreshRoutesOnFailure(context, "连接失败")) continue
            break
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }

    /**
     * 原始字节流上传：`POST /api/v1/files/upload?name=<文件名>`，回电脑侧绝对路径。
     *
     * 与 [raw] 同一套地址优先级；流式写正文（不把整文件读进内存），
     * 流式模式必须先写完正文再取响应码，否则服务端在等 Content-Length 时撞 EOF。
     */
    suspend fun upload(name: String, file: File): String = withContext(Dispatchers.IO) {
        val app = appContext ?: throw IllegalStateException("无法连接守护")
        GuardTransport.request(app, preferred, onSuccess = { index, _ -> preferred = index }) { base ->
            sendFile("$base/api/v1/files/upload?name=${Uri.encode(name)}", file)
        }
    }

    private fun sendFile(url: String, file: File): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = connectTimeoutFor(url)
        c.readTimeout = 120000
        c.doOutput = true
        c.setFixedLengthStreamingMode(file.length())
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Device-ID", androidId)
        applyAuth(c)
        c.outputStream.use { out -> file.inputStream().use { it.copyTo(out, 8192) } }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val resp = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code in 200..299) {
            val obj = JSONObject(resp)
            if (obj.optBoolean("ok")) return obj.optString("path")
            throw IllegalStateException(obj.optString("message").ifBlank { "上传失败" })
        }
        val message = runCatching { JSONObject(resp).optString("message") }.getOrDefault("")
        throw IllegalStateException(message.ifBlank { "HTTP $code" })
    }

    /**
     * 取原始字节（图片预览、文件 raw 这类二进制 GET）：与 [raw]、聊天消息同一套地址优先级。
     *
     * 从上次连通的那一档开始沿整张地址表回退，成功后固化首选并后台探回局域网；
     * 非 2xx 按服务端 message 抛出。
     */
    suspend fun bytes(path: String, readTimeoutMs: Int = 30000): ByteArray = withContext(Dispatchers.IO) {
        val app = appContext ?: throw IllegalStateException("无法连接守护")
        GuardTransport.request(app, preferred, onSuccess = { index, base ->
            preferred = index
            if (!GuardChannel.isLan(base)) probeLanIfTunnelled(base)
        }) { base -> receiveBytes("$base$path", readTimeoutMs) }
    }

    /**
     * 取一个当前确实连得上的守护基址（文件预览/视频这类只认绝对地址的请求用）。
     *
     * 与 [raw]/[bytes] 共用同一张候选地址表与首选；逐个 /help 探活，任意 HTTP 响应都算通，
     * 选中的地址写回首选并触发回家探局域网。
     */
    suspend fun activeBase(): String = withContext(Dispatchers.IO) {
        val app = appContext ?: throw IllegalStateException("未连接守护程序")
        GuardTransport.request(app, preferred, onSuccess = { index, base ->
            preferred = index
            if (!GuardChannel.isLan(base)) probeLanIfTunnelled(base)
        }) { base ->
            pingHelp(base)
            base
        }
    }

    /** /help 探活：只要拿到 HTTP 响应就算这个地址通（接口本身回 500/401 也算连得上）。 */
    private fun pingHelp(base: String) {
        val c = URL("$base/help").openConnection() as HttpURLConnection
        c.requestMethod = "GET"
        c.connectTimeout = connectTimeoutFor("$base/help")
        c.readTimeout = 2500
        c.setRequestProperty("X-Device-ID", androidId)
        applyAuth(c)
        c.setRequestProperty("Connection", "close")
        try {
            val code = c.responseCode
            (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() }
        } finally {
            runCatching { c.disconnect() }
        }
    }

    private fun receiveBytes(url: String, readTimeoutMs: Int): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "GET"
        c.connectTimeout = connectTimeoutFor(url)
        c.readTimeout = readTimeoutMs
        c.setRequestProperty("X-Device-ID", androidId)
        applyAuth(c)
        // 二进制回包不与后续 JSON 请求共用连接（理由见 ChatImages.loadChatImage）。
        c.setRequestProperty("Connection", "close")
        try {
            val code = c.responseCode
            if (code !in 200..299) {
                val resp = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val message = runCatching { JSONObject(resp).optString("message") }.getOrDefault("")
                throw IllegalStateException(message.ifBlank { "HTTP $code" })
            }
            return c.inputStream.use { it.readBytes() }
        } finally {
            runCatching { c.disconnect() }
        }
    }

    /**
     * 原始字节流下载：`GET /api/v1/files/raw?path=<绝对路径>`，正文写进 [sink]（由调用方关闭）。
     *
     * 与 [raw] 同一套地址优先级；非 2xx 抛服务端 message，失败文案如实带回。
     */
    suspend fun download(path: String, sink: java.io.OutputStream): Unit = withContext(Dispatchers.IO) {
        val list = currentBases()
        var lastError: Exception? = null
        for (index in orderedRouteIndices(list.size)) {
            val base = list[index]
            var wrote = false
            try {
                receiveFile("$base/api/v1/files/raw?path=${Uri.encode(path)}", sink) { wrote = true }
                preferred = index
                appContext?.let { GuardChannel.refreshAsync(it, base) }
                if (!GuardChannel.isLan(base)) probeLanIfTunnelled(base)
                return@withContext
            } catch (e: java.io.IOException) {
                // 已往调用方流里写过字节就不能再换地址重下，否则文件会拼成半截加一份。
                if (wrote) throw e
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }

    private fun orderedRouteIndices(size: Int): List<Int> {
        if (size <= 0) return emptyList()
        val start = preferred.coerceIn(0, size - 1)
        return List(size) { (start + it) % size }
    }

    private fun receiveFile(url: String, sink: java.io.OutputStream, onWrite: () -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "GET"
        c.connectTimeout = connectTimeoutFor(url)
        c.readTimeout = 120000
        c.setRequestProperty("X-Device-ID", androidId)
        applyAuth(c)
        // 二进制回包不与后续 JSON 请求共用连接（理由见 ChatImages.loadChatImage）。
        c.setRequestProperty("Connection", "close")
        try {
            val code = c.responseCode
            if (code !in 200..299) {
                val resp = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val message = runCatching { JSONObject(resp).optString("message") }.getOrDefault("")
                throw IllegalStateException(message.ifBlank { "HTTP $code" })
            }
            onWrite()
            c.inputStream.use { it.copyTo(sink, 8192) }
        } finally {
            runCatching { c.disconnect() }
        }
    }

    /**
     * 媒体直连地址：工具回包里的音频 url 是相对路径，播放器只认绝对地址。
     * 与请求同一份优先基址（局域网不通时自然落到隧道地址）。
     */
    fun absoluteUrl(path: String): String {
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        val list = currentBases()
        val base = list[preferred.coerceIn(0, (list.size - 1).coerceAtLeast(0))]
        return base + path
    }

    /** 媒体请求也要带 X-Device-ID：管理面对非回环来源按设备白名单校验。 */
    val deviceId: String get() = androidId

    val authToken: String get() = appContext?.let { GuardChannel.authToken(it) }.orEmpty()

    private fun applyAuth(c: HttpURLConnection) {
        val token = appContext?.let { GuardChannel.authToken(it) }.orEmpty()
        if (token.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer $token")
    }

    private fun call(url: String, method: String, body: String?, readTimeoutMs: Int): String {
        var attempt = exchange(url, method, body, readTimeoutMs, false)
        if (attempt.code in 200..299 && !isJsonObject(attempt.text)) {
            // 长连接上读到别处的字节（图片残留）才会走到这里：记一条日志留证据，
            // 读操作换一条干净连接重取一次；写操作不重发，避免同一笔操作执行两遍。
            android.util.Log.e(
                "GuardApi",
                "非 JSON 回包 url=$url status=${attempt.code} type=${attempt.type} head=${attempt.text.take(80)}",
            )
            if (method == "GET") {
                attempt = exchange(url, method, body, readTimeoutMs, true)
            }
            if (attempt.code in 200..299 && !isJsonObject(attempt.text)) {
                throw IllegalStateException(
                    "守护回的不是 JSON（HTTP ${attempt.code}，${attempt.type.ifBlank { "类型未知" }}）",
                )
            }
        }
        if (attempt.code in 200..299) return attempt.text
        // 守护把失败原因写在 message 里（如 pinned 通道必须指定版本），别只回一个裸状态码
        val message = runCatching { JSONObject(attempt.text).optString("message") }.getOrDefault("")
        throw IllegalStateException(if (message.isNotBlank()) message else "HTTP ${attempt.code}")
    }

    private class Exchange(val code: Int, val text: String, val type: String)

    /** JSONObject() 只认对象：正文首字符不是 `{` 时它会把整段当字面量报「cannot be converted」。 */
    private fun isJsonObject(text: String): Boolean = text.trimStart().startsWith("{")

    private fun exchange(
        url: String,
        method: String,
        body: String?,
        readTimeoutMs: Int,
        close: Boolean,
    ): Exchange {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = connectTimeoutFor(url)
        c.readTimeout = readTimeoutMs
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Device-ID", androidId)
        applyAuth(c)
        if (close) c.setRequestProperty("Connection", "close")
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        val type = c.contentType.orEmpty()
        if (close) c.disconnect()
        return Exchange(code, text, type)
    }

    /** /help 里声明过的接口版本号，用于界面标注"接口自述版本"。 */
    suspend fun helpVersion(): String = runCatching { json("/help").optString("version") }.getOrDefault("")

    private class SseOpen(
        val index: Int,
        val base: String,
        val conn: HttpURLConnection,
        val reader: BufferedReader,
    )

    /**
     * SSE 逐行读取：只 emit `data:` 行（心跳注释与 event 行由调用方忽略）。
     *
     * 局域网与隧道同时起跑（Happy Eyeballs），谁先完成握手用谁：局域网不通时隧道立刻胜出，
     * 不再每轮先在死地址上耗 connectTimeout/readTimeout；输掉的连接立即断开。
     * 连上之后断开就抛给调用方带 `since` 续传，不在单条流内静默换地址（换连接会重复推送）。
     * 读超时 20 秒（守护每 15 秒必然写一次 ping，超时＝连接真死了）。
     */
    fun sseLines(path: String, onOpen: () -> Unit = {}, onAlive: () -> Unit = {}): Flow<String> =
        sseLinesTo(currentBases(), path, preferred, onOpen, onAlive) { index, base ->
            preferred = index
            appContext?.let { GuardChannel.refreshAsync(it, base) }
        }

    /** 点名连某台设备的长连接：设备状态流固定连主机，不跟随当前设备指针。 */
    fun sseLinesForDevice(
        device: GuardChannel.Device,
        path: String,
        onOpen: () -> Unit = {},
        onAlive: () -> Unit = {},
    ): Flow<String> = sseLinesTo(GuardChannel.candidates(device), path, 0, onOpen, onAlive) { _, _ -> }

    private fun sseLinesTo(
        bases: List<String>,
        path: String,
        preferredIndex: Int,
        onOpen: () -> Unit,
        onAlive: () -> Unit,
        onWinner: (Int, String) -> Unit,
    ): Flow<String> = flow {
        val list = bases
        if (list.isEmpty()) throw IllegalStateException("无法连接守护")
        val start = preferredIndex.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        val order = list.indices.map { (start + it) % list.size }
        coroutineScope {
            val results = Channel<Any>(Channel.UNLIMITED)
            val conns = Collections.synchronizedSet(HashSet<HttpURLConnection>())
            val attempts = ArrayList<Job>(order.size)
            var winner: SseOpen? = null
            var closer: Job? = null
            try {
                for (index in order) {
                    attempts += launch(Dispatchers.IO) {
                        val conn = URL("${list[index]}$path").openConnection() as HttpURLConnection
                        conns.add(conn)
                        try {
                            conn.requestMethod = "GET"
                            conn.connectTimeout = connectTimeoutFor(list[index])
                            conn.readTimeout = SSE_READ_TIMEOUT_MS
                            conn.setRequestProperty("Accept", "text/event-stream")
                            conn.setRequestProperty("X-Device-ID", androidId)
                            applyAuth(conn)
                            val code = conn.responseCode
                            if (code !in 200..299) throw IllegalStateException("HTTP $code")
                            val reader = conn.inputStream.bufferedReader()
                            results.trySend(SseOpen(index, list[index], conn, reader))
                        } catch (e: Exception) {
                            conns.remove(conn)
                            runCatching { conn.disconnect() }
                            results.trySend(e)
                        }
                    }
                }
                var lastError: Exception? = null
                var failed = 0
                while (winner == null && failed < order.size) {
                    when (val r = results.receive()) {
                        is SseOpen -> winner = r
                        is Exception -> {
                            lastError = r
                            failed++
                        }
                    }
                }
                val open = winner ?: throw lastError ?: IllegalStateException("无法连接守护")
                // 输掉的连接立刻断，别留着占线程与守护侧订阅
                attempts.forEach { it.cancel() }
                synchronized(conns) {
                    conns.remove(open.conn)
                    conns.forEach { runCatching { it.disconnect() } }
                    conns.clear()
                }
                onWinner(open.index, open.base)
                // 只是握手成功，不代表业务链路已恢复：交给调用方用真数据（快照/首条事件）
                // 确认后再撤「正在重连」，别让等待条一闪就没。
                onOpen()
                // 离开页面/回前台重建流时立刻断开 socket，把卡在 readLine 的协程放出来
                closer = launch(Dispatchers.IO) {
                    try {
                        awaitCancellation()
                    } finally {
                        runCatching { open.conn.disconnect() }
                    }
                }
                open.reader.use { reader ->
                    while (currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: throw IllegalStateException("事件流已结束")
                        if (line.startsWith("data:")) {
                            emit(line.removePrefix("data:").trim())
                        } else if (line.startsWith(": ping")) {
                            // 服务端心跳（守护 15 秒一发）是"链路确实通着"的直接证据：闲置会话
                            // 可能几小时没有业务事件，只靠事件判断活死就会把重连条挂到天荒地老。
                            // 起手那句 `: ok` 不算——它跟握手同刻写出，不能证明数据链路已恢复。
                            onAlive()
                        }
                    }
                }
                throw IllegalStateException("事件流已结束")
            } catch (e: Exception) {
                // 主动取消流（离开页面/重建）时 socket 被 closer 断开，会把 IOException 抛到这里；
                // 恢复取消语义，别让调用方当成断线去挂「正在重连」。
                currentCoroutineContext().ensureActive()
                throw e
            } finally {
                attempts.forEach { it.cancel() }
                closer?.cancel()
                synchronized(conns) {
                    conns.forEach { runCatching { it.disconnect() } }
                    conns.clear()
                }
                winner?.let { runCatching { it.conn.disconnect() } }
            }
        }
    }.flowOn(Dispatchers.IO)

}

/**
 * /api/v1/tools 的一条清单项。
 *
 * 2026-11-26 审计：首页（服务卡/设备卡/工具坞）早已撤掉，原来那一整套解析
 * （GuardSnapshot/GuardService/GuardDevice/DeviceMetrics/toService/toMetrics）
 * 随之删除；方寸现在只用清单里的「定时任务在排班几条」这一枚数量。
 */
data class GuardTool(
    val id: String,
    val name: String,
    /** core 条目上守护现算的即时数量（定时任务=在排班数）；无此字段为 null。 */
    val count: Int? = null,
)

fun parseTools(root: JSONObject): List<GuardTool> {
    val arr = root.optJSONArray("tools") ?: return emptyList()
    val out = ArrayList<GuardTool>(arr.length())
    for (i in 0 until arr.length()) {
        val t = arr.optJSONObject(i) ?: continue
        out.add(
            GuardTool(
                id = t.optString("id"),
                name = t.optString("name").ifBlank { t.optString("id") },
                count = if (t.has("count") && !t.isNull("count")) t.optInt("count") else null,
            ),
        )
    }
    return out
}

/** /api/v1/models 的一个模型（只有 enabled 的算“库里可用”）。 */
data class GuardModel(
    val id: String,
    val name: String,
    val enabled: Boolean,
    /** 思考强度档位（OpenCode model variant，如 low/high/max）；没有就是空。 */
    val variants: List<String> = emptyList(),
)

/** /api/v1/models 的一个供应商分组。 */
data class GuardModelGroup(
    val id: String,
    val name: String,
    val models: List<GuardModel>,
    /**
     * 这一组在引擎侧的 provider id（守护 /api/v1/models 的 bridgeProvider，
     * 如 opengo-deepseek → opencode-go、opencode-free → opencode）；
     * 库里的几家就是分组 id 本身。回填会话模型时按它把引擎口径翻回分组。
     */
    val bridgeProvider: String = "",
)

/**
 * 选择列表里只放行的分组与模型（2026-12-18 用户定白名单）。
 *
 * 只从「可选」里拿掉：模型库里还留着，已选中的照样显示名称、发送照样按它走，
 * 余额/用量口径也不动。不在对应白名单里的分组整组不摆；组里不在白名单里的模型也不摆。
 * 要再加就按 `providerId/modelId` 往对应集合里添一行。
 *
 * 白名单按**当前连着的守机平台**取（GuardChannel.activeDevice().platform，守护自述的
 * darwin/windows），不是手机系统：两台守机的 /api/v1/models 分组 id 不一样，
 * 同一份白名单套到另一台上会整列表空掉（2026-12-19 Windows lite 就是这么空的）。
 * - Mac：opengo-deepseek 的 DeepSeek Flash、opencode-free 的 DeepSeek Flash Free、Command Code 的 DeepSeek Flash、TokenHub 的 MiniMax M4。
 * - Windows lite：provider id 是 opencode-go / opencode，只放行 OpenCode Go 的 DeepSeek Flash。
 */
object ModelPickHidden {
    private val macGroups = setOf(
        "opengo-deepseek",
        "opencode-free",
        "cmd",
        "tokenhub",
    )
    private val macModels = setOf(
        "opengo-deepseek/deepseek-v4.1-flash",
        "opencode-free/deepseek-v4.1-flash-free",
        "cmd/deepseek/deepseek-v4.1-flash",
        "tokenhub/MiniMax-M4",
    )
    private val windowsGroups = setOf(
        "opencode-go",
    )
    private val windowsModels = setOf(
        "opencode-go/deepseek-v4.1-flash",
    )

    private fun platformAllowedGroups(platform: String): Set<String> =
        if (platform == "darwin") macGroups else windowsGroups

    private fun platformAllowedModels(platform: String): Set<String> =
        if (platform == "darwin") macModels else windowsModels

    fun groupHidden(provider: String, platform: String): Boolean =
        provider !in platformAllowedGroups(platform)

    fun contains(provider: String, model: String, platform: String): Boolean =
        groupHidden(provider, platform) || "$provider/$model" !in platformAllowedModels(platform)
}

/**
 * 模型清单（GET /api/v1/models）：分组名、当前模型显示名、默认模型都从这里取。
 * [root] 保留原始回包，页面按需读价格等未建模字段，不为首页再拆一份解析。
 */
data class ModelCatalog(
    val groups: List<GuardModelGroup>,
    val defaultProvider: String,
    val defaultModel: String,
) {
    /** 库里启用的模型显示名；不在库（已关/已删）返回 null。 */
    fun modelName(provider: String, model: String): String? {
        val group = groups.firstOrNull { it.id == provider } ?: return null
        return group.models.firstOrNull { it.enabled && it.id == model }?.let {
            it.name.ifBlank { it.id }
        }
    }

    fun groupName(provider: String): String =
        groups.firstOrNull { it.id == provider }?.name?.ifBlank { provider } ?: provider

    /** 这个模型支持的思考强度档位；空=模型不支持选（顶栏不摆「思考」那颗）。 */
    fun variantsOf(provider: String, model: String): List<String> =
        groups.firstOrNull { it.id == provider }
            ?.models?.firstOrNull { it.id == model }?.variants
            .orEmpty()

    /** 旧 ensureChatModelSelection 口径：选择必须落在库里真实存在的模型上。 */
    fun effectiveSelection(provider: String?, model: String?): Pair<String, String>? {
        if (provider != null && model != null && modelName(provider, model) != null) {
            return provider to model
        }
        if (defaultProvider.isNotBlank() && defaultModel.isNotBlank() &&
            modelName(defaultProvider, defaultModel) != null
        ) {
            return defaultProvider to defaultModel
        }
        return groups.firstNotNullOfOrNull { group ->
            group.models.firstOrNull { it.enabled }?.let { group.id to it.id }
        }
    }

    /**
     * 引擎口径的会话模型（provider 是 cmd/opencode-go 这种）→ 分组 id + 模型 id；认不出返回 null。
     *
     * 守护把会话的 model.providerID 原样回给我们（不替端上猜分组），这里按
     * [GuardModelGroup.bridgeProvider] 反查：先认桥接组，再认分组 id 本身的同名情况。
     * 模型必须在这一组里且启用，避免把已下架的旧模型回填到顶栏。
     */
    fun sessionSelection(provider: String?, model: String?): Pair<String, String>? {
        val p = provider?.takeIf { it.isNotBlank() } ?: return null
        val m = model?.takeIf { it.isNotBlank() } ?: return null
        val byBridge = groups.firstOrNull { it.bridgeProvider == p && it.models.any { mm -> mm.id == m } }
        val target = byBridge ?: groups.firstOrNull { it.id == p && it.models.any { mm -> mm.id == m } }
            ?: return null
        return target.id to m
    }

    /** 别名映射：模型库侧 provider 与引擎侧 provider 不一致时，找到分组自己的 bridgeProvider。 */
    fun bridgeProviderOf(provider: String): String =
        groups.firstOrNull { it.id == provider }?.bridgeProvider?.takeIf { it.isNotBlank() } ?: provider
}

fun parseModels(root: JSONObject): ModelCatalog {
    val groups = ArrayList<GuardModelGroup>()
    root.optJSONArray("providers")?.let { arr ->
        for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i) ?: continue
            val models = ArrayList<GuardModel>()
            g.optJSONArray("models")?.let { ms ->
                for (j in 0 until ms.length()) {
                    val m = ms.optJSONObject(j) ?: continue
                    models.add(
                        GuardModel(
                            id = m.optString("id"),
                            name = m.optString("name").ifBlank { m.optString("id") },
                            enabled = m.optBoolean("enabled"),
                            variants = m.optJSONArray("variants").toStringList(),
                        ),
                    )
                }
            }
            groups.add(
                GuardModelGroup(
                    id = g.optString("id"),
                    name = g.optString("name").ifBlank { g.optString("id") },
                    models = models,
                    bridgeProvider = g.optString("bridgeProvider"),
                ),
            )
        }
    }
    val def = root.optJSONObject("default")
    return ModelCatalog(
        groups = groups,
        defaultProvider = def?.optString("provider").orEmpty(),
        defaultModel = def?.optString("model").orEmpty(),
    )
}

/** JSON 字符串数组 → List<String>（模型 variants 这种简单清单用）。 */
internal fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    val out = ArrayList<String>(length())
    for (i in 0 until length()) {
        val s = optString(i)
        if (s.isNotBlank()) out.add(s)
    }
    return out
}

/**
 * 模型行的计费标注：只取守护 /api/v1/models 透出的上游 cost（USD / 百万 token），
 * 只显示「输入-输出」两个数，上游没给价格就留空，绝不按名字猜价。
 * 模型页与聊天页的模型浮层共用这一份口径。
 */
internal fun modelPriceText(item: JSONObject): String {
    val pr = item.optJSONObject("pricing") ?: return ""
    val input = if (pr.has("inputPerMillion")) pr.optDouble("inputPerMillion", -1.0) else -1.0
    val output = if (pr.has("outputPerMillion")) pr.optDouble("outputPerMillion", -1.0) else -1.0
    if (input < 0 && output < 0) return ""
    fun money(v: Double): String = if (v == v.toLong().toDouble()) "${v.toLong()}" else "$v"
    return if (input >= 0 && output >= 0) "${money(input)}-${money(output)}"
    else if (input >= 0) "${money(input)}-"
    else "-${money(output)}"
}
