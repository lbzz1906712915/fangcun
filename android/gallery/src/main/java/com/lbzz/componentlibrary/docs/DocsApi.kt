package com.lbzz.componentlibrary.docs

import android.content.Context
import android.net.Uri
import android.provider.Settings
import com.lbzz.guard.update.GuardChannel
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
 * AI资产 APP 的取数客户端：只读 `/api/v1/api-docs*`、`/api/v1/memory` 与文件/仪表盘接口。
 *
 * 地址与方寸、浏览器同一口径：整张表由 [GuardChannel] 从守护下发并缓存，局域网优先、
 * 失败退隧道。App 里不再有手填地址，也不再逐接口判断能不能走隧道（2026-12-15 用户定：
 * 「移除设置页的接口设置，使用统一隧道访问」，与其它 App 对齐）。
 *
 * 每个请求带 `X-Device-ID`（管理面对非回环来源按设备白名单校验）。
 */
object DocsApi {
    /** 文档正文里代表「当前接口地址」的占位符；守护生成接口文档时写它，App 渲染时替换。 */
    const val BASE_TOKEN = "{{base}}"

    internal const val PREFS = "dev_docs"

    /** 上次连通的那一档地址：蜂窝冷启动时直接用，省一次局域网超时。 */
    private const val KEY_LAST_BASE = "last_base"

    @Volatile
    private var preferred = 0

    @Volatile
    private var lastBase: String? = null

    /** 出门在隧道上时顺手探一下家里通不通；回家后要把首选换回局域网。 */
    @Volatile
    private var lastLanProbeAt = 0L

    /** 上次请求所属的控制设备；切 Mac/Windows 后清掉旧的地址偏好与上次链路。 */
    @Volatile
    private var connectionDevice: String? = null

    private const val LAN_PROBE_INTERVAL_MS = 30_000L

    @Volatile
    private var androidId: String = "unknown"

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "unknown"
        lastBase = prefString(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), KEY_LAST_BASE)
            ?.trim()?.trimEnd('/')?.takeIf { it.startsWith("http") }
    }

    /** 媒体请求与上传都要带上设备标识（管理面对非回环来源按白名单校验）。 */
    val deviceId: String get() = androidId

    /**
     * 读一个「本该是字符串」的偏好，读不到或存成了别的类型都当没有。
     *
     * `getString` 遇到布尔/整数会抛 ClassCastException，而这个方法在 `MainActivity.onCreate`
     * 里跑——旧版本或手改偏好留下一个布尔值，App 就直接打不开（2026-12-01 两台设备同时闪退）。
     * 类型不对时顺手把这条脏值删掉，下次启动不再踩。
     */
    private fun prefString(prefs: android.content.SharedPreferences, key: String): String? =
        runCatching { prefs.getString(key, null) }
            .getOrElse {
                prefs.edit().remove(key).apply()
                null
            }

    /** 同一份偏好文件的读取口，给 [DocsUiState] 用：类型不对按「没设置」处理。 */
    internal fun prefStringOrNull(context: Context, key: String): String? =
        prefString(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), key)

    /** 当前候选地址表：局域网在前、隧道兜底，整表来自 [GuardChannel] 的缓存。 */
    private fun bases(): List<String> {
        val ctx = appContext ?: return emptyList()
        ensureDevice(ctx)
        return GuardChannel.candidates(ctx)
    }

    /** 控制设备换了就丢掉上一台的地址偏好，保证所有请求重新按新设备的地址表走。 */
    private fun ensureDevice(context: Context) {
        val id = GuardChannel.activeDevice(context).id
        if (connectionDevice != id) {
            connectionDevice = id
            preferred = 0
            lastBase = null
            lastLanProbeAt = 0L
        }
    }

    /** 切换设备后由外壳主动调一次，避免旧首页请求还在回填。 */
    fun resetForDevice(context: Context) {
        ensureDevice(context)
    }

    /**
     * 当前实际在用的基址：上次连通的那一档优先；没有记录或已不在表里就按首选。
     *
     * 媒体播放、阅读页 WebView 只认绝对地址，走不了「失败换地址」，所以这里必须给出
     * 一个当前真的能通的档——蜂窝冷启动时上次是隧道就还走隧道。
     */
    fun displayBase(context: Context): String {
        ensureDevice(context)
        val list = bases()
        if (list.isEmpty()) {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LAST_BASE, null).orEmpty()
        }
        val remembered = lastBase
        if (remembered != null && remembered in list) return remembered
        return list[preferred.coerceIn(0, list.lastIndex)]
    }

    /** 「记忆」板块目录（`/api/v1/memory?kind=index`）：名字、摘要、类型、更新时间，不含正文。 */
    suspend fun memoryIndex(): JSONObject = json("/api/v1/memory?kind=index")

    /** 一篇记忆的整篇正文；只读——写入、查重、校验都只在 AI 工具面，App 没有编辑口。 */
    suspend fun memoryDoc(file: String): String =
        json("/api/v1/memory?kind=doc&file=${Uri.encode(file)}").optString("content")

    /**
     * 记一次成功：切到这一档并落盘；顺手刷新地址表，隧道档还要探一次家里。
     *
     * 换 frp 节点后只要在家连过一次，出门继续能用（与方寸、浏览器同一口径）。
     */
    private fun noteSuccess(index: Int, list: List<String>) {
        val base = list.getOrNull(index) ?: return
        preferred = index
        if (base != lastBase) {
            lastBase = base
            appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.edit()?.putString(KEY_LAST_BASE, base)?.apply()
        }
        val ctx = appContext ?: return
        GuardChannel.refreshAsync(ctx, base)
        probeLanIfTunnelled(ctx, base)
    }

    /**
     * 现在走的是隧道时，顺手探一下家里的局域网通没通。
     *
     * 不探的话，出门切到隧道后首选会一直停在隧道地址，回到家也还在绕公网，白花流量还慢。
     */
    private fun probeLanIfTunnelled(context: Context, base: String) {
        if (GuardChannel.isLan(base)) return
        val lan = GuardChannel.lanCandidates(context).firstOrNull() ?: return
        val now = System.currentTimeMillis()
        if (now - lastLanProbeAt < LAN_PROBE_INTERVAL_MS) return
        lastLanProbeAt = now
        Thread {
            val ok = runCatching {
                val c = URL("$lan/help").openConnection() as HttpURLConnection
                c.connectTimeout = 1500
                c.readTimeout = 2500
                c.setRequestProperty("X-Device-ID", androidId)
                (if (c.responseCode in 200..299) c.inputStream else c.errorStream)
                    ?.use { it.readBytes() }
                c.disconnect()
                true
            }.getOrDefault(false)
            if (!ok) return@Thread
            preferred = 0
            GuardChannel.refreshAsync(context, lan)
        }.apply { isDaemon = true }.start()
    }

    /**
     * 一个地址都没试成时的提示。地址表只有局域网与隧道两档，两档都不通就是真连不上。
     */
    private fun noBaseError(): IllegalStateException =
        IllegalStateException("无法连接守护：局域网和隧道都不通")

    /** 请求顺序：从上次成功那一档开始，环形取完所有候选。 */
    private fun order(list: List<String>): List<Int> {
        if (list.size <= 1) return list.indices.toList()
        val begin = preferred.coerceIn(0, list.lastIndex)
        return list.indices.map { (begin + it) % list.size }
    }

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
     * 切一条接口的外网开关：状态存在守护那边（各设备同一份），页面不本地记。
     *
     * 开＝这条接口带设备标识就能从外网直接调；关＝只在本机回环可用。
     */
    suspend fun setTunnel(method: String, path: String, allowed: Boolean): JSONObject =
        post(
            "/api/v1/tunnel/route",
            JSONObject().apply {
                put("method", method)
                put("path", path)
                put("allowed", allowed)
            },
        )

    /**
     * 原样取回正文：日志页要行文本、不要先解析成 JSON。
     * 基址与失败换地址、`X-Device-ID` 与 [json] 同一套。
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
        var lastError: Exception? = null
        for (index in order(list)) {
            val c = URL("${list[index]}$path").openConnection() as HttpURLConnection
            var connected = false
            try {
                c.requestMethod = "GET"
                c.connectTimeout = 2_500
                c.readTimeout = 25_000
                c.setRequestProperty("Accept", "text/event-stream")
                c.setRequestProperty("X-Device-ID", androidId)
                if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
                connected = true
                noteSuccess(index, list)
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
        throw lastError ?: noBaseError()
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
        // [path] 是电脑上的绝对路径，不能当请求路径拼到基址后面——那会打到
        // GET /Users/xxx/文件.pdf 这种根本不存在的路由（实测 404）；真正取字节的是 files/raw。
        val route = "/api/v1/files/raw?path=" + Uri.encode(path)
        val list = bases()
        var lastError: Exception? = null
        for (index in order(list)) {
            try {
                val c = URL("${list[index]}$route").openConnection() as java.net.HttpURLConnection
                c.requestMethod = "GET"
                c.connectTimeout = 2500
                c.readTimeout = timeoutMs
                c.setRequestProperty("X-Device-ID", androidId)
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
                noteSuccess(index, list)
                return@withContext
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: noBaseError()
    }

    /**
     * 原始字节流上传：`POST /api/v1/files/upload?name=<文件名>`，回电脑侧绝对路径。
     *
     * 流式写正文（不把整文件读进内存）：必须先写完正文再取响应码，
     * 否则服务端在等 Content-Length 时撞 EOF。
     */
    suspend fun upload(name: String, file: java.io.File): String = withContext(Dispatchers.IO) {
        val list = bases()
        var lastError: Exception? = null
        for (index in order(list)) {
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
                c.setRequestProperty("X-Device-ID", androidId)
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
                noteSuccess(index, list)
                return@withContext obj.optString("path")
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: noBaseError()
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
        var lastError: Exception? = null
        for (index in order(list)) {
            try {
                val text = call("${list[index]}$path", method, body, connectMs, readMs)
                noteSuccess(index, list)
                return@withContext text
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: noBaseError()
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
        c.setRequestProperty("X-Device-ID", androidId)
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
