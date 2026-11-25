package com.lbzz.componentlibrary.docs

import android.content.Context
import android.net.Uri
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * AI资产 APP 的取数客户端：只读 `/api/v1/documents*`、`/api/v1/api-docs*` 与 `/api/v1/memory`。
 *
 * 接口地址（基址）不再写死在文档里，也不再只认本机：设置页里可以改，存在端上
 * `dev_docs` 偏好里；没设置时仍按旧口径先局域网、失败退到隧道。文档正文里的
 * `{{base}}` 占位符在渲染时换成当前地址，换地方不用重装 App。
 *
 * 每个请求带 `X-Android-ID`（管理面对非回环来源按设备白名单校验）。两个 App 都用
 * 默认 debug 签名，同一台设备 ANDROID_ID 相同，白名单不用另加一条。
 */
object DocsApi {
    /** 文档正文里代表「当前接口地址」的占位符；守护生成接口文档时写它，App 渲染时替换。 */
    const val BASE_TOKEN = "{{base}}"

    internal const val PREFS = "dev_docs"
    private const val KEY_BASE = "api_base"

    private val fallbackBases = listOf("http://192.168.1.65:8888", "http://8.137.213.214:16178")

    @Volatile
    private var preferred = 0

    @Volatile
    private var configured: String? = null

    @Volatile
    private var androidId: String = "unknown"

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "unknown"
        configured = normalize(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BASE, null),
        ).takeUnless { it.isNullOrBlank() }
    }

    /** 媒体请求与上传都要带上设备标识（管理面对非回环来源按白名单校验）。 */
    val deviceId: String get() = androidId

    /** 设置页里手动保存的地址；null 表示自动。 */
    fun configuredBase(context: Context): String? {
        if (configured == null) {
            configured = normalize(
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BASE, null),
            ).takeUnless { it.isNullOrBlank() }
        }
        return configured
    }

    /** 当前实际在用的基址：设置过就用手填的，否则用自动选中那一档。 */
    fun displayBase(context: Context): String =
        configuredBase(context) ?: fallbackBases[preferred.coerceIn(0, fallbackBases.lastIndex)]

    /**
     * 保存接口地址：传空串/null 恢复自动。返回规范化后的地址（恢复自动时为空串）。
     * 格式不对抛 [IllegalArgumentException]。
     */
    fun saveBase(context: Context, raw: String?): String {
        val value = normalize(raw) ?: throw IllegalArgumentException("地址格式不对，要 http:// 或 https:// 开头")
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (value.isBlank()) prefs.edit().remove(KEY_BASE).apply() else prefs.edit().putString(KEY_BASE, value).apply()
        configured = value.takeUnless { it.isBlank() }
        return value
    }

    /** 补协议、去尾部斜杠；空串合法（= 自动），其他不合法的 URL 返回 null。 */
    fun normalize(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return ""
        val withScheme = if (text.startsWith("http://", true) || text.startsWith("https://", true)) {
            text
        } else {
            "http://$text"
        }
        val trimmed = withScheme.trimEnd('/')
        return runCatching {
            val url = URL(trimmed)
            if (url.host.isNullOrBlank()) null else trimmed
        }.getOrNull()
    }

    /** 「记忆」板块目录（`/api/v1/memory?kind=index`）：名字、摘要、类型、更新时间，不含正文。 */
    suspend fun memoryIndex(): JSONObject = json("/api/v1/memory?kind=index")

    /** 一篇记忆的整篇正文；只读——写入、查重、校验都只在 AI 工具面，App 没有编辑口。 */
    suspend fun memoryDoc(file: String): String =
        json("/api/v1/memory?kind=doc&file=${Uri.encode(file)}").optString("content")

    private fun bases(): List<String> = configured?.let { listOf(it) } ?: fallbackBases

    /** 取 JSON 并在 IO 线程解析；失败抛异常，调用方按"如实文案"展示。 */
    suspend fun json(path: String): JSONObject = request(path, "GET", null, 2500, 8_000)

    /** 带方法与正文的 JSON 请求（隧道签到这类 POST 用）：与 [json] 同一条地址链。 */
    suspend fun json(
        path: String,
        method: String,
        body: String? = null,
        readTimeoutMs: Int = 15_000,
    ): JSONObject = request(path, method, body, 2500, readTimeoutMs)

    /**
     * 管理面写操作（启停服务、切换自动重启、检查运行时）：POST 一段 JSON，回包仍按 JSON 解析。
     *
     * 超时给得比读文档长：启停要等症状确认、检查运行时要去上游问版本，几秒内回不来很正常。
     */
    suspend fun post(path: String, body: JSONObject = JSONObject(), timeoutMs: Int = 15_000): JSONObject =
        request(path, "POST", body.toString(), timeoutMs, timeoutMs)

    /**
     * 原样取回正文：日志页要行文本、不要先解析成 JSON。
     * 基址与失败换地址、`X-Android-ID` 与 [json] 同一套。
     */
    suspend fun raw(
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8_000,
    ): String = withContext(Dispatchers.IO) { requestText(path, method, body, 2_500, readTimeoutMs) }

    /**
     * SSE 事件流（日志页的实时行）：与 [raw] 同一套基址优先级，
     * 连上过就不再换地址重来——重复推送比断流更糟，交给调用方续传。
     */
    fun sseLines(path: String, onOpen: () -> Unit = {}, onAlive: () -> Unit = {}): Flow<String> = flow {
        val list = bases()
        val order = if (list.size == 1) listOf(0) else {
            val begin = preferred.coerceIn(0, list.lastIndex)
            listOf(begin, (begin + 1) % list.size)
        }
        var lastError: Exception? = null
        for (index in order) {
            val c = URL("${list[index]}$path").openConnection() as HttpURLConnection
            var connected = false
            try {
                c.requestMethod = "GET"
                c.connectTimeout = 2_500
                c.readTimeout = 25_000
                c.setRequestProperty("Accept", "text/event-stream")
                c.setRequestProperty("X-Android-ID", androidId)
                if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
                connected = true
                if (configured == null) preferred = index
                onOpen()
                c.inputStream.bufferedReader().use { reader ->
                    while (currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: throw IllegalStateException("事件流已结束")
                        if (line.startsWith("data:")) {
                            emit(line.removePrefix("data:").trim())
                        } else if (line.startsWith(": ping")) {
                            onAlive()
                        }
                    }
                }
                return@flow
            } catch (e: Exception) {
                lastError = e
                if (connected) throw e
            } finally {
                runCatching { c.disconnect() }
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }.flowOn(Dispatchers.IO)

    /** 文件页/阅读页的 JSON 请求：与文档同一套基址与失败换地址，回包仍是 JSON。 */
    suspend fun files(
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 20_000,
    ): JSONObject = request(path, method, body, 2500, readTimeoutMs)

    /** 文件接口这个绝对地址：媒体播放器只认绝对 URL，基址与请求同一档。 */
    fun absoluteUrl(path: String): String {
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        val ctx = appContext ?: return path
        return displayBase(ctx) + path
    }

    /**
     * 原始字节流下载：`GET /api/v1/files/raw?path=<绝对路径>`，正文写进 [sink]（由调用方关闭）。
     *
     * 与 [request] 同一套地址优先级；非 2xx 抛服务端 message，失败文案如实带回。
     */
    suspend fun download(
        path: String,
        sink: java.io.OutputStream,
        timeoutMs: Int = 120_000,
    ): Unit = withContext(Dispatchers.IO) {
        val list = bases()
        val order = if (configured != null || list.size == 1) listOf(0) else {
            val begin = preferred.coerceIn(0, list.lastIndex)
            listOf(begin, (begin + 1) % list.size)
        }
        var lastError: Exception? = null
        for (index in order) {
            try {
                val c = URL("${list[index]}$path").openConnection() as java.net.HttpURLConnection
                c.requestMethod = "GET"
                c.connectTimeout = 2500
                c.readTimeout = timeoutMs
                c.setRequestProperty("X-Android-ID", androidId)
                try {
                    val code = c.responseCode
                    if (code !in 200..299) {
                        val text = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                        val message = runCatching { JSONObject(text).optString("message") }.getOrDefault("")
                        throw IllegalStateException(message.ifBlank { "HTTP $code" })
                    }
                    c.inputStream.use { it.copyTo(sink, 8192) }
                } finally {
                    runCatching { c.disconnect() }
                }
                if (configured == null) preferred = index
                return@withContext
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }

    /**
     * 原始字节流上传：`POST /api/v1/files/upload?name=<文件名>`，回电脑侧绝对路径。
     *
     * 流式写正文（不把整文件读进内存）：必须先写完正文再取响应码，
     * 否则服务端在等 Content-Length 时撞 EOF。
     */
    suspend fun upload(name: String, file: java.io.File): String = withContext(Dispatchers.IO) {
        val list = bases()
        val order = if (list.size == 1) listOf(0) else {
            val begin = preferred.coerceIn(0, list.lastIndex)
            listOf(begin, (begin + 1) % list.size)
        }
        var lastError: Exception? = null
        for (index in order) {
            try {
                val url = "${list[index]}/api/v1/files/upload?name=${Uri.encode(name)}"
                val c = URL(url).openConnection() as java.net.HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 2500
                c.readTimeout = 120_000
                c.doOutput = true
                c.setFixedLengthStreamingMode(file.length())
                c.setRequestProperty("Content-Type", "application/octet-stream")
                c.setRequestProperty("Accept", "application/json")
                c.setRequestProperty("X-Android-ID", androidId)
                c.outputStream.use { out -> file.inputStream().use { it.copyTo(out, 8192) } }
                val code = c.responseCode
                val text = (if (code in 200..299) c.inputStream else c.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val message = runCatching { JSONObject(text).optString("message") }.getOrDefault("")
                    throw IllegalStateException(message.ifBlank { "HTTP $code" })
                }
                val obj = JSONObject(text)
                if (!obj.optBoolean("ok")) throw IllegalStateException(obj.optString("message").ifBlank { "上传失败" })
                if (configured == null) preferred = index
                return@withContext obj.optString("path")
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }

    private suspend fun request(
        path: String,
        method: String,
        body: String?,
        connectMs: Int,
        readMs: Int,
    ): JSONObject = withContext(Dispatchers.IO) {
        JSONObject(requestText(path, method, body, connectMs, readMs))
    }

    /** 与 [request] 同一套地址优先级，只是不解析：原样把正文带回去。 */
    private suspend fun requestText(
        path: String,
        method: String,
        body: String?,
        connectMs: Int,
        readMs: Int,
    ): String = withContext(Dispatchers.IO) {
        val list = bases()
        val order = if (list.size == 1) listOf(0) else {
            val start = preferred.coerceIn(0, list.lastIndex)
            listOf(start, (start + 1) % list.size)
        }
        var lastError: Exception? = null
        for (index in order) {
            try {
                val text = call("${list[index]}$path", method, body, connectMs, readMs)
                if (configured == null) preferred = index
                return@withContext text
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }

    private fun call(
        url: String,
        method: String,
        body: String?,
        connectMs: Int,
        readMs: Int,
    ): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = connectMs
        c.readTimeout = readMs
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Android-ID", androidId)
        try {
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code in 200..299) return text
            val message = runCatching { JSONObject(text).optString("message") }.getOrDefault("")
            throw IllegalStateException(message.ifBlank { "HTTP $code" })
        } finally {
            runCatching { c.disconnect() }
        }
    }
}
