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

    @Volatile
    private var androidId: String = "unknown"

    private fun currentBases(): List<String> {
        val ctx = appContext
        return DynamicTunnel.lanCandidates() +
            (if (ctx != null) DynamicTunnel.current(ctx) else "")
                .let { if (it.isBlank()) emptyList() else listOf(it) }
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

/** /status 的解析结果：只取首页要用的字段，其余页面各自按需解析。 */
data class GuardService(
    val id: String,
    val name: String,
    val port: Int,
    val running: Boolean,
    val healthy: Boolean,
    val category: String,
    val lifecycle: String,
    val giveUp: Boolean,
    val giveUpReason: String?,
    /** 守护给的现成详情（巡检节奏 + 最后一轮结果）；没有就退回 [process] · [lifecycle]。 */
    val detail: String = "",
    /** 行首短标：守护给了就用（如 ADB / 88FRP），没有按端口或“进程”补。 */
    val tag: String = "",
    /** 排班任务支撑的服务：启停落到任务开关上，服务行本身没有 start/stop。 */
    val taskId: String = "",
    val process: String = "",
    /** 有没有可看的日志：false 时这行点不进日志页（守护按日志文件实测，缺字段按端口推）。 */
    val hasLogs: Boolean = true,
)

/** Mac 指标：devices[].metrics，缺字段为 null（界面写“不可用”，不拿 0 冒充）。 */
data class DeviceMetrics(
    val cpu: Double? = null,
    val temperature: Double? = null,
    val memory: Double? = null,
    val battery: Double? = null,
    /** 启动盘已用占比（与 Finder 同口径）。 */
    val disk: Double? = null,
    /** 开机时长（秒）：界面按天/小时折算，不在这里格式化。 */
    val uptimeSeconds: Double? = null,
)

data class GuardDevice(
    val key: String,
    val name: String,
    val statusText: String,
    val connection: String,
    val busy: Boolean,
    val debuggable: Boolean,
    val self: Boolean,
    val serial: String,
    /** 守护还没回话时为 null：界面不拿 false 冒充“离线”。 */
    val discovered: Boolean? = null,
    val hint: String = "",
    val metrics: DeviceMetrics? = null,
)

data class GuardSnapshot(
    val version: String,
    /** 三态：守护没报该字段时为 null，界面不拿默认 false 冒充“关”。 */
    val autoRelaunch: Boolean?,
    val services: List<GuardService>,
    val devices: List<GuardDevice>,
    /** 环境数（snapshot.units 里 kind=runtime 的条数），首页「服务 / 环境」卡用。 */
    val runtimes: Int = 0,
)

/** 工具执行端点：清单里 `endpoint{method,path}` 原样声明，App 不猜。 */
data class JsonEndpoint(
    val method: String,
    val path: String,
)

/** 下拉项：`options[]{label,value}`。 */
data class GuardOption(
    val label: String,
    val value: String,
)

/**
 * 参数声明：`params[]{key,label,type,default,min,max,step,options[],required}`。
 *
 * 控件按 [type] 自动生成（select / slider / text / textarea），缺省按 text 处理——
 * 与旧外壳 `showToolForm` 的分支口径一致。
 */
data class FathomParam(
    val key: String,
    val label: String,
    val type: String,
    val required: Boolean,
    val default: String,
    val min: Double,
    val max: Double,
    val step: Double,
    val options: List<GuardOption>,
)

/** /api/v1/tools 的一条清单项：核心坞与常用宫格都从这里取，App 不写死条目与顺序。 */
data class GuardTool(
    val id: String,
    val name: String,
    val description: String,
    val client: String,
    val core: Boolean,
    val dockRow: Int,
    val icon: String,
    /** 分组页里的条目（如 stocks）：首页宫格不出现，只在分组页展示。 */
    val group: String = "",
    /** 模型入口固定成 Mac 指标下方的长条，不进宫格。 */
    val homeStrip: Boolean = false,
    /** 自己成卡的条目（行情卡这类），不占宫格位。 */
    val homeCard: Boolean = false,
    /** 走同形入口卡的条目（当前是浏览器），不占宫格位。 */
    val homeEntry: Boolean = false,
    /** 服务端工具的执行端点；App 页面入口/分组入口没有。 */
    val endpoint: JsonEndpoint? = null,
    /** 表单参数声明；无参数工具为空（旧外壳直接执行）。 */
    val params: List<FathomParam> = emptyList(),
    /** core 条目上守护现算的即时数量（文件=临时区条目数，定时任务=在排班数）；无此字段为 null。 */
    val count: Int? = null,
)

fun parseTools(root: JSONObject): List<GuardTool> {
    val arr = root.optJSONArray("tools") ?: return emptyList()
    val out = ArrayList<GuardTool>(arr.length())
    for (i in 0 until arr.length()) {
        val t = arr.optJSONObject(i) ?: continue
        // 扩展（h5 离线包）已整体并入浏览器 App：这类条目在方寸里不再有入口，
        // 清单里即便还带着，也在解析这一层就丢掉，免得首页/宫格漏出一格点不开的壳。
        if (t.optString("h5").isNotBlank()) continue
        val ep = t.optJSONObject("endpoint")
        out.add(
            GuardTool(
                id = t.optString("id"),
                name = t.optString("name").ifBlank { t.optString("id") },
                description = t.optString("description"),
                client = t.optString("client"),
                core = t.optBoolean("core"),
                dockRow = t.optInt("dockRow", 1),
                icon = t.optString("icon"),
                group = t.optString("group"),
                homeStrip = t.optBoolean("homeStrip"),
                homeCard = t.optBoolean("homeCard"),
                homeEntry = t.optBoolean("homeEntry"),
                endpoint = ep?.let {
                    JsonEndpoint(
                        method = it.optString("method", "POST").uppercase(),
                        path = it.optString("path"),
                    )
                },
                params = t.optJSONArray("params").toParamList(),
                count = if (t.has("count") && !t.isNull("count")) t.optInt("count") else null,
            ),
        )
    }
    return out
}

private fun JSONArray?.toParamList(): List<FathomParam> {
    if (this == null) return emptyList()
    val out = ArrayList<FathomParam>(length())
    for (i in 0 until length()) {
        val p = optJSONObject(i) ?: continue
        // 旧外壳读 key；兼容声明里写 name 的条目
        val key = p.optString("key").ifBlank { p.optString("name") }
        if (key.isEmpty()) continue
        val options = ArrayList<GuardOption>()
        p.optJSONArray("options")?.let { arr ->
            for (j in 0 until arr.length()) {
                val o = arr.optJSONObject(j) ?: continue
                options.add(GuardOption(o.optString("label"), o.optString("value")))
            }
        }
        out.add(
            FathomParam(
                key = key,
                label = p.optString("label").ifBlank { key },
                type = p.optString("type").ifBlank { "text" },
                required = p.optBoolean("required"),
                default = p.optString("default"),
                min = p.optDouble("min", 0.0),
                max = p.optDouble("max", 1.0),
                step = p.optDouble("step", 0.1),
                options = options,
            ),
        )
    }
    return out
}

fun parseStatus(root: JSONObject): GuardSnapshot {
    val servicesObj = root.optJSONObject("services") ?: JSONObject()
    val order = root.optJSONArray("servicesOrder") ?: JSONArray()
    val ordered = ArrayList<GuardService>()
    // 顺序以 servicesOrder 为准（契约：App 不写死端口/顺序），清单外的按对象自身顺序补在后面
    for (i in 0 until order.length()) {
        val id = order.optString(i)
        servicesObj.optJSONObject(id)?.let { ordered.add(it.toService()) }
    }
    val known = ordered.map { it.id }.toHashSet()
    // 清单外的按对象自身顺序补在后面，但兼容别名槽位（aliasOf 指向真实服务，如
    // practice-front → practice 同进程）不补：否则同一服务在首页占两行。
    servicesObj.keys().forEach { key ->
        if (key in known) return@forEach
        val obj = servicesObj.optJSONObject(key) ?: return@forEach
        if (obj.optString("aliasOf").isNotBlank()) return@forEach
        ordered.add(obj.toService())
    }

    val devicesArr = root.optJSONArray("devices") ?: JSONArray()
    val devices = ArrayList<GuardDevice>()
    for (i in 0 until devicesArr.length()) {
        val d = devicesArr.optJSONObject(i) ?: continue
        devices.add(
            GuardDevice(
                key = d.optString("key"),
                name = d.optString("name"),
                statusText = d.optString("statusText"),
                connection = d.optString("connection"),
                busy = d.optBoolean("busy"),
                debuggable = d.optBoolean("debuggable"),
                self = d.optBoolean("self"),
                serial = d.optString("deviceId").ifBlank { d.optString("serial") },
                // 旧守护不报 discovered：按“未调试”落实，不许永远假呼吸
                discovered = if (d.has("discovered")) d.optBoolean("discovered") else null,
                hint = d.optString("hint"),
                metrics = d.optJSONObject("metrics")?.toMetrics(),
            ),
        )
    }

    return GuardSnapshot(
        version = root.optString("version"),
        autoRelaunch = if (root.has("autoRelaunch") && !root.isNull("autoRelaunch")) {
            root.optBoolean("autoRelaunch")
        } else null,
        services = ordered,
        devices = devices,
    )
}

private fun JSONObject.toMetrics(): DeviceMetrics {
    fun number(key: String): Double? =
        if (has(key) && !isNull(key)) optDouble(key) else null
    return DeviceMetrics(
        cpu = number("cpuPercent"),
        temperature = number("temperatureC"),
        memory = number("memoryPercent"),
        battery = number("batteryPercent"),
        disk = number("diskPercent"),
        uptimeSeconds = number("uptimeSeconds"),
    )
}

private fun JSONObject.toService(): GuardService {
    val heal = optJSONObject("selfHeal")
    return GuardService(
        id = optString("id"),
        name = optString("name"),
        port = optInt("port"),
        running = optBoolean("running"),
        healthy = optBoolean("healthy"),
        category = optString("category"),
        lifecycle = optString("lifecycle"),
        giveUp = heal?.optBoolean("giveUp") ?: false,
        giveUpReason = heal?.optString("reason")?.takeIf { it.isNotBlank() && it != "null" },
        detail = optString("detail"),
        tag = optString("tag"),
        taskId = optString("taskId"),
        process = optString("process"),
        // 旧守护没有这个字段：退回「有端口就有日志」，与旧版行为一致
        hasLogs = optBoolean("hasLogs", optInt("port") > 0),
    )
}

/** /api/v1/models 的一个模型（只有 enabled 的算“库里可用”）。 */
data class GuardModel(
    val id: String,
    val name: String,
    val enabled: Boolean,
    /** 思考强度档位（OpenCode model variant，如 low/medium/high）；没有就是空。 */
    val variants: List<String> = emptyList(),
)

/** /api/v1/models 的一个供应商分组。 */
data class GuardModelGroup(
    val id: String,
    val name: String,
    val models: List<GuardModel>,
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

/**
 * 资产面快照（GET /api/v1/snapshot）→ 首页同一种 [GuardSnapshot]。
 *
 * 守护 2026-11-19 起把服务/任务/运行时收成同一张单元表：这里只挑 servicesOrder 里的
 * 服务槽位（纯排班任务不进首页服务卡），单元 detail 本身就是 /status 的整行状态，
 * 所以解析仍走 [parseStatus]，不另立一套字段口径。
 */
fun parseSnapshot(root: JSONObject): GuardSnapshot {
    val units = root.optJSONArray("units") ?: JSONArray()
    val byId = HashMap<String, JSONObject>()
    for (i in 0 until units.length()) {
        val u = units.optJSONObject(i) ?: continue
        val id = u.optString("id")
        if (id.isNotBlank()) byId[id] = u
    }
    val services = JSONObject()
    val order = JSONArray()
    val rawOrder = root.optJSONArray("servicesOrder") ?: JSONArray()
    for (i in 0 until rawOrder.length()) {
        val id = rawOrder.optString(i)
        val unit = byId[id] ?: continue
        val row = unit.optJSONObject("detail")?.let { JSONObject(it.toString()) } ?: JSONObject()
        row.put("id", id)
        row.put("name", unit.optString("name"))
        if (row.optInt("port") == 0) row.put("port", unit.optInt("port"))
        row.put("running", unit.optString("status") != "stopped" &&
            unit.optString("status") != "disabled")
        row.put("healthy", unit.optBoolean("healthy"))
        unit.optString("taskId").takeIf { it.isNotBlank() }?.let { row.put("taskId", it) }
        services.put(id, row)
        order.put(id)
    }
    val base = JSONObject()
    base.put("version", root.optString("version"))
    if (root.has("autoRelaunch")) base.put("autoRelaunch", root.optBoolean("autoRelaunch"))
    base.put("services", services)
    base.put("servicesOrder", order)
    root.optJSONArray("devices")?.let { base.put("devices", it) }
    var runtimes = 0
    for (i in 0 until units.length()) {
        if (units.optJSONObject(i)?.optString("kind") == "runtime") runtimes++
    }
    return parseStatus(base).copy(runtimes = runtimes)
}
