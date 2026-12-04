package com.lbzz.servicemanager.ui.data

import android.content.Context
import android.net.Uri
import android.provider.Settings
import com.lbzz.servicemanager.DynamicTunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * 守护管理面客户端（Compose 版）。
 *
 * 口径照抄旧 MainActivity：先局域网地址、失败再走隧道地址；
 * 每个请求带 X-Android-ID（管理面对非回环来源按设备白名单校验）。
 */
object GuardApi {
    // 顺序即优先级：局域网不通才退到隧道；隧道地址由 DynamicTunnel 从 /discovery 自动跟进
    // （换 frp 节点后不用改 App，只要在家连过一次就会更新缓存）。
    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var preferred = 0

    /** 出门在外顺便探一下家里通不通；回家后要把首选从隧道换回局域网。 */
    @Volatile
    private var lastLanProbeAt = 0L

    private const val LAN_PROBE_INTERVAL_MS = 30_000L

    @Volatile
    private var androidId: String = "unknown"

    private fun currentBases(): List<String> {
        val ctx = appContext
        return DynamicTunnel.lanCandidates() +
            (if (ctx != null) DynamicTunnel.current(ctx) else "")
                .let { if (it.isBlank()) emptyList() else listOf(it) }
    }

    /**
     * 现在走的是隧道时，顺手在后台探一下家里的局域网通没通。
     *
     * 不改这个的话，出门切到隧道后首选会一直停在隧道地址，回到家也还在绕公网，
     * 白花流量还慢。探到就立刻把首选换回家，不阻塞当前请求。
     */
    private fun probeLanIfTunnelled(base: String) {
        if (DynamicTunnel.isLan(base)) return
        val lan = DynamicTunnel.lanCandidates().firstOrNull() ?: return
        val now = System.currentTimeMillis()
        if (now - lastLanProbeAt < LAN_PROBE_INTERVAL_MS) return
        lastLanProbeAt = now
        thread(name = "lan-probe") {
            val ok = runCatching { call("$lan/api/v1/asr/engines", "GET", null, 2500) }.isSuccess
            if (!ok) return@thread
            preferred = 0
            appContext?.let { DynamicTunnel.refreshAsync(it, lan) }
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
    }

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
        // 先把首选地址试一遍，失败换另一个，成功后把首选固定下来
        val list = currentBases()
        val start = preferred.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        val order = listOf(start, (start + 1) % list.size).distinct()
        var lastError: Exception? = null
        for (index in order) {
            val base = list[index]
            try {
                val result = call("$base$path", method, body, readTimeoutMs)
                preferred = index
                if (DynamicTunnel.isLan(base)) appContext?.let { DynamicTunnel.refreshAsync(it, base) }
                else probeLanIfTunnelled(base)
                return@withContext result
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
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

    /**
     * 原始字节流上传：`POST /api/v1/files/upload?name=<文件名>`，回电脑侧绝对路径。
     *
     * 与 [raw] 同一套地址优先级；流式写正文（不把整文件读进内存），
     * 流式模式必须先写完正文再取响应码，否则服务端在等 Content-Length 时撞 EOF。
     */
    suspend fun upload(name: String, file: File): String = withContext(Dispatchers.IO) {
        val list = currentBases()
        val start = preferred.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        val order = listOf(start, (start + 1) % list.size).distinct()
        var lastError: Exception? = null
        for (index in order) {
            try {
                val path = sendFile("${list[index]}/api/v1/files/upload?name=${Uri.encode(name)}", file)
                preferred = index
                if (DynamicTunnel.isLan(list[index])) appContext?.let { DynamicTunnel.refreshAsync(it, list[index]) }
                return@withContext path
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }

    private fun sendFile(url: String, file: File): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 2500
        c.readTimeout = 120000
        c.doOutput = true
        c.setFixedLengthStreamingMode(file.length())
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Android-ID", androidId)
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
     * 原始字节流下载：`GET /api/v1/files/raw?path=<绝对路径>`，正文写进 [sink]（由调用方关闭）。
     *
     * 与 [raw] 同一套地址优先级；非 2xx 抛服务端 message，失败文案如实带回。
     */
    suspend fun download(path: String, sink: java.io.OutputStream): Unit = withContext(Dispatchers.IO) {
        val list = currentBases()
        val start = preferred.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        val order = listOf(start, (start + 1) % list.size).distinct()
        var lastError: Exception? = null
        for (index in order) {
            try {
                receiveFile("${list[index]}/api/v1/files/raw?path=${Uri.encode(path)}", sink)
                preferred = index
                if (DynamicTunnel.isLan(list[index])) appContext?.let { DynamicTunnel.refreshAsync(it, list[index]) }
                return@withContext
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }

    private fun receiveFile(url: String, sink: java.io.OutputStream) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "GET"
        c.connectTimeout = 2500
        c.readTimeout = 120000
        c.setRequestProperty("X-Android-ID", androidId)
        try {
            val code = c.responseCode
            if (code !in 200..299) {
                val resp = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val message = runCatching { JSONObject(resp).optString("message") }.getOrDefault("")
                throw IllegalStateException(message.ifBlank { "HTTP $code" })
            }
            c.inputStream.use { it.copyTo(sink, 8192) }
        } finally {
            runCatching { c.disconnect() }
        }
    }

    /**
     * 语音输入：16k 单声道 PCM16 原始字节推给守护，回识别文字。
     *
     * 识别全在电脑上跑（2026-12-02 用户定），手机不再下载任何模型。
     * [readTimeoutMs] 默认 20 秒（用户定）：一句常 4~8 秒，超过就是卡住了，
     * 宁可早点报失败、把输入框放开，也不让人对着转写点阵干等。
     */
    suspend fun dictate(pcm: ByteArray, readTimeoutMs: Int = 20000): String =
        withContext(Dispatchers.IO) {
            val list = currentBases()
            val start = preferred.coerceIn(0, (list.size - 1).coerceAtLeast(0))
            val order = listOf(start, (start + 1) % list.size).distinct()
            var lastError: Exception? = null
            for (index in order) {
                val base = list[index]
                try {
                    val text = postPcm("$base/api/v1/asr/dictate", pcm, readTimeoutMs)
                    preferred = index
                    if (DynamicTunnel.isLan(base)) {
                        appContext?.let { DynamicTunnel.refreshAsync(it, base) }
                    } else probeLanIfTunnelled(base)
                    return@withContext text
                } catch (e: java.net.SocketTimeoutException) {
                    // 超时是电脑那边卡住了，换个地址只会再干等一轮；直接报失败
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }
            throw lastError ?: IllegalStateException("无法连接守护")
        }

    private fun postPcm(url: String, pcm: ByteArray, readTimeoutMs: Int): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 2500
        c.readTimeout = readTimeoutMs
        c.doOutput = true
        c.setFixedLengthStreamingMode(pcm.size)
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Android-ID", androidId)
        // 流式模式必须先写完正文再取响应码，否则服务端在等 Content-Length 时撞 EOF
        c.outputStream.use { it.write(pcm) }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val resp = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code in 200..299) {
            val obj = JSONObject(resp)
            if (obj.optBoolean("ok")) return obj.optString("text")
            throw IllegalStateException(obj.optString("message").ifBlank { "语音转写失败" })
        }
        val message = runCatching { JSONObject(resp).optString("message") }.getOrDefault("")
        throw IllegalStateException(message.ifBlank { "HTTP $code" })
    }

    /**
     * 语音热词表（存在电脑上，2026-12-02 用户定）：读当前这份。
     *
     * 词表归守护管，识别时它自己读，所以每句录音的请求里不带任何热词数据；
     * 手机端只在设置页打开/改动时跟这里同步一次。
     */
    suspend fun hotwords(): List<String> =
        json("/api/v1/asr/hotwords").optJSONArray("hotwords").toWords()

    /** 整表替换：把改完的整份交回去，返回守护真正存下的那份（已去重、截断）。 */
    suspend fun saveHotwords(words: List<String>): List<String> {
        val body = JSONObject().put("hotwords", JSONArray(words)).toString()
        return json("/api/v1/asr/hotwords", "POST", body).optJSONArray("hotwords").toWords()
    }

    /** 识别引擎清单（GET /api/v1/asr/engines）：设置页列出可选档位与当前生效项。 */
    suspend fun asrEngines(): List<AsrEngine> {
        val arr = json("/api/v1/asr/engines").optJSONArray("engines") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { o ->
                AsrEngine(
                    id = o.optString("id"),
                    label = o.optString("label").ifBlank { o.optString("id") },
                    size = o.optString("size"),
                    hint = o.optString("hint"),
                    active = o.optBoolean("active"),
                )
            }
        }
    }

    /** 切换识别引擎：守护落盘后立刻换模型重起，返回换过的整份清单。 */
    suspend fun setAsrEngine(id: String): List<AsrEngine> {
        val body = JSONObject().put("engine", id).toString()
        val arr = json("/api/v1/asr/engine", "POST", body, readTimeoutMs = 30000)
            .optJSONArray("engines") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { o ->
                AsrEngine(
                    id = o.optString("id"),
                    label = o.optString("label").ifBlank { o.optString("id") },
                    size = o.optString("size"),
                    hint = o.optString("hint"),
                    active = o.optBoolean("active"),
                )
            }
        }
    }

    private fun JSONArray?.toWords(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).map { optString(it) }.filter { it.isNotBlank() }
    }

    /**
     * 按下麦克风时后台预热电脑上的模型；失败不提示，真正识别时会把原因带出来。
     *
     * 走和普通请求同一套地址回退（局域网不通就试隧道）：在外网时只试局域网的话
     * 预热永远打空，抬手那一句就得多等一次模型加载。
     */
    fun warmDictation() {
        thread(name = "asr-warm") {
            val list = currentBases()
            if (list.isEmpty()) return@thread
            val start = preferred.coerceIn(0, list.size - 1)
            for (index in listOf(start, (start + 1) % list.size).distinct()) {
                if (runCatching { call("${list[index]}/api/v1/asr/warm", "POST", "{}", 3000) }.isSuccess) {
                    preferred = index
                    return@thread
                }
            }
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

    /** 媒体请求也要带 X-Android-ID：管理面对非回环来源按设备白名单校验。 */
    val deviceId: String get() = androidId

    private fun call(url: String, method: String, body: String?, readTimeoutMs: Int): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 2500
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
        // 守护把失败原因写在 message 里（如 pinned 通道必须指定版本），别只回一个裸状态码
        val message = runCatching { JSONObject(text).optString("message") }.getOrDefault("")
        throw IllegalStateException(if (message.isNotBlank()) message else "HTTP $code")
    }

    /** /help 里声明过的接口版本号，用于界面标注"接口自述版本"。 */
    suspend fun helpVersion(): String = runCatching { json("/help").optString("version") }.getOrDefault("")

    /**
     * SSE 逐行读取：只 emit `data:` 行（心跳注释与 event 行由调用方忽略）。
     *
     * 生命周期口径：读超时 25 秒（守护每 15 秒必然写一次 ping，超时＝连接真死了），
     * 出错就抛给调用方，由调用方带 `since` 重连——这里不做静默换地址，
     * 因为已经推送过的事件换条连接会重复、丢一条就少一条。
     */
    fun sseLines(path: String, onOpen: () -> Unit = {}, onAlive: () -> Unit = {}): Flow<String> = flow {
        val list = currentBases()
        val start = preferred.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        val order = listOf(start, (start + 1) % list.size).distinct()
        var lastError: Exception? = null
        for (index in order) {
            val conn = URL("${list[index]}$path").openConnection() as HttpURLConnection
            var connected = false
            try {
                conn.requestMethod = "GET"
                conn.connectTimeout = 2500
                conn.readTimeout = 25000
                conn.setRequestProperty("Accept", "text/event-stream")
                conn.setRequestProperty("X-Android-ID", androidId)
                if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
                connected = true
                preferred = index
                if (DynamicTunnel.isLan(list[index])) appContext?.let { DynamicTunnel.refreshAsync(it, list[index]) }
                // 只是握手成功，不代表业务链路已恢复：交给调用方用真数据（快照/首条事件）
                // 确认后再撤「正在重连」，别让等待条一闪就没。
                onOpen()
                conn.inputStream.bufferedReader().use { reader ->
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
                return@flow
            } catch (e: Exception) {
                lastError = e
                // 已经连上过就别换地址重来：重复推送比重连更糟，交给调用方带 seq 续传
                if (connected) throw e
            } finally {
                conn.disconnect()
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }.flowOn(Dispatchers.IO)

}

/** /api/v1/asr/engines 的一档识别引擎（模型在电脑上，切换后由守护重起子进程）。 */
data class AsrEngine(
    val id: String,
    val label: String,
    /** 参数量，如 0.8B；守护没给就空。 */
    val size: String,
    /** 一句话取向说明。 */
    val hint: String,
    val active: Boolean,
)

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
 * 选择列表里不摆的模型（2026-11-25 用户点名拿掉：DeepSeek V4 Pro、Qwen3.8-Flash）。
 *
 * 只从「可选」里拿掉：模型库里还留着，已选中的照样显示名称、发送照样按它走，
 * 余额/用量口径也不动。要再加就把 `providerId/modelId` 往 [keys] 里添一行。
 */
object ModelPickHidden {
    private val keys = setOf(
        "opengo-deepseek/deepseek-v4-pro",
        "bai/qwen3.8-flash",
    )

    fun contains(provider: String, model: String): Boolean = "$provider/$model" in keys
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
