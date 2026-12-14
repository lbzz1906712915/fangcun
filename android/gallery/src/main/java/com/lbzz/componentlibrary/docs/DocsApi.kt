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
 * AI资产 APP 的取数客户端：只读 `/api/v1/api-docs*`、`/api/v1/memory` 与文件/仪表盘接口。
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
    private const val KEY_TUNNEL = "auto_tunnel"

    /** 手动关掉隧道的接口（存 `GET /api/v1/xxx` 这种清单键，换行分隔）；优先于默认值。 */
    private const val KEY_TUNNEL_OFF = "tunnel_off"

    /** 手动打开隧道的接口（同上格式）：用来覆盖「默认关」的那些。 */
    private const val KEY_TUNNEL_ON = "tunnel_on"

    /**
     * 默认允许走隧道的接口：只放这个 App 自己会发请求的那些。
     *
     * 其余一百来条（给 AI / 脚本 / 运维用的）默认只走局域网——手机在外网本来也用不上它们，
     * 开着等于把管理面白送给公网，而隧道那一跳是明文 HTTP（2026-11-30 用户定：
     * 「一些隧道不可能用得上的接口，没必要暴露出去，比如只给 AI 使用的接口」）。
     *
     * 键与接口清单一致：`METHOD /path`，`{…}` 占位符原样，不带查询串。
     */
    private val TUNNEL_DEFAULT_ON = setOf(
        // 日志页的接口名词典（不在接口清单里，但日志页会请求它）
        "GET /help",
        // 中枢自己要读的清单与正文
        "GET /api/v1/api-docs",
        "GET /api/v1/api-docs/md",
        // 仪表盘、记忆
        "GET /api/v1/memory",
        "GET /api/v1/settings",
        "GET /api/v1/snapshot",
        "GET /api/v1/units",
        "POST /api/v1/units/{id}/actions/{verb}",
        "GET /api/v1/mac/processes",
        "POST /api/v1/mac/processes/close",
        "GET /api/v1/mac/volume",
        // 文件页（含阅读器：图片/媒体直连 raw、preview）
        "GET /api/v1/files",
        "GET /api/v1/files/content",
        "GET /api/v1/files/raw",
        "GET /api/v1/files/preview",
        "GET /api/v1/files/zip-list",
        "GET /api/v1/files/zip-entry",
        "POST /api/v1/files/upload",
        "POST /api/v1/files/write",
        "POST /api/v1/files/rename",
        "POST /api/v1/files/delete",
        "POST /api/v1/files/compress",
        "POST /api/v1/browser/download",
        // 日志页
        "GET /api/v1/logs",
        "GET /api/v1/logs/detail",
        "GET /api/v1/logs/stream",
        // 隧道页自己的概览与签到（要能在外网看隧道状态）
        "GET /api/v1/tunnel/overview",
        "POST /api/v1/tunnel/checkin",
    )

    /** 内置兜底隧道地址：与 config/frpc-mac.toml 的 serverAddr 对齐（换节点后只救没连过局域网的新装）。 */
    private const val FALLBACK_TUNNEL = "http://8.137.212.122:16178"

    // 兜底：局域网优先，失败退隧道。隧道这一档不写死——[refreshTunnel] 在局域网通的时候
    // 从 `/api/v1/discovery` 取当前 frp 节点并落盘，换节点后不用重装 App
    // （2026-11-30：原来这里是死值 8.137.213.214，节点一换就只剩局域网能用）。
    @Volatile
    private var tunnelBase: String = FALLBACK_TUNNEL

    /**
     * 手动改过的接口：只在默认值上打洞，别把一百来条默认关的一次全落盘。
     * 打开清单 {打开}、关闭清单 {关闭}；两者互斥（改一边就把另一边剔掉）。
     */
    @Volatile
    private var tunnelOff: Set<String> = emptySet()

    @Volatile
    private var tunnelOn: Set<String> = emptySet()

    private fun bases(path: String?, method: String = "GET"): List<String> = configured?.let { listOf(it) }
        ?: (lanBases() + if (allowTunnel(path, method)) listOf(tunnelBase) else emptyList())

    /** 这一条接口能不能退到隧道：手动打开优先，其次手动关闭，都没有就按默认清单。 */
    fun allowTunnel(path: String?, method: String = "GET"): Boolean {
        if (path == null) return true
        val key = matchKey(path.substringBefore('?'), method) ?: return false
        return when {
            key in tunnelOn -> true
            key in tunnelOff -> false
            else -> key in TUNNEL_DEFAULT_ON
        }
    }

    /**
     * 实际请求路径对回接口清单的键：段数相同、`{…}` 段算通配。
     * 对不上任何一条（清单里没有的路径）按不允许隧道算——宁可少走公网。
     */
    private fun matchKey(path: String, method: String): String? =
        TUNNEL_DEFAULT_ON.union(tunnelOn).union(tunnelOff)
            .firstOrNull { key ->
                val space = key.indexOf(' ')
                space > 0 &&
                    key.take(space).equals(method, ignoreCase = true) &&
                    routeMatches(key.substring(space + 1), path)
            }

    /** 清单里的 `/api/v1/memory/{file}` 这种模板对实际路径：段数相同、`{…}` 段算通配。 */
    private fun routeMatches(pattern: String, path: String): Boolean {
        val pat = pattern.trim('/').split('/')
        val seg = path.trim('/').split('/')
        if (pat.size != seg.size) return false
        return pat.indices.all { i ->
            val p = pat[i]
            (p.startsWith("{") && p.endsWith("}")) || p == seg[i]
        }
    }

    /** 这条接口现在允不允许隧道（接口列表右侧的开关读它）。 */
    fun tunnelAllowed(key: String): Boolean = when {
        key in tunnelOn -> true
        key in tunnelOff -> false
        else -> key in TUNNEL_DEFAULT_ON
    }

    /** 这条接口在默认口径下允不允许隧道（用户没改过时就是它）。 */
    fun tunnelDefaultAllowed(key: String): Boolean = key in TUNNEL_DEFAULT_ON

    /** 页面拿来做 Compose 初值的快照：手动开/关各一份，默认值本身是常量不再回传。 */
    fun tunnelOverrides(): Pair<Set<String>, Set<String>> = tunnelOn to tunnelOff

    /**
     * 切一条接口的隧道开关：只记与默认值不同的那些。
     * 关掉时把首选拨回局域网：否则下一次请求会先按隧道档开始，白白多等一次公网连接超时。
     */
    fun setTunnelAllowed(context: Context, key: String, allowed: Boolean) {
        val dflt = key in TUNNEL_DEFAULT_ON
        tunnelOn = if (allowed && !dflt) tunnelOn + key else tunnelOn - key
        tunnelOff = if (!allowed && dflt) tunnelOff + key else tunnelOff - key
        if (!allowed) preferred = 0
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TUNNEL_ON, tunnelOn.joinToString("\n"))
            .putString(KEY_TUNNEL_OFF, tunnelOff.joinToString("\n"))
            .apply()
    }

    /** 局域网直连地址（电脑的家用地址），端口固定，不随节点变化。 */
    private fun lanBases(): List<String> = listOf("http://192.168.1.65:8888")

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
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        configured = normalize(prefString(prefs, KEY_BASE)).takeUnless { it.isNullOrBlank() }
        // 逐接口的隧道开关：只记与默认清单不同的那些，其余按 TUNNEL_DEFAULT_ON
        tunnelOn = prefString(prefs, KEY_TUNNEL_ON)
            ?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            ?: emptySet()
        tunnelOff = prefString(prefs, KEY_TUNNEL_OFF)
            ?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            ?: emptySet()
        // 上次学到的公网节点：局域网不在时直接用它（换节点后由 refreshTunnel 更新）
        tunnelBase = prefString(prefs, KEY_TUNNEL)?.trim()?.trimEnd('/')
            ?.takeIf { it.startsWith("http") } ?: FALLBACK_TUNNEL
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

    /** 设置页里手动保存的地址；null 表示自动。 */
    fun configuredBase(context: Context): String? {
        if (configured == null) {
            configured = normalize(
                prefString(
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
                    KEY_BASE,
                ),
            ).takeUnless { it.isNullOrBlank() }
        }
        return configured
    }

    /** 当前实际在用的基址：设置过就用手填的，否则用自动选中那一档。 */
    fun displayBase(context: Context): String {
        val list = bases(null)
        return configuredBase(context) ?: list[preferred.coerceIn(0, list.lastIndex)]
    }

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

    /**
     * 记一次成功：切到这一档；走的是局域网就顺手把公网节点刷成当前值。
     * 换 frp 节点后，只要在家连过一次，出门继续能用（与浏览器的 Tunnel 同一口径）。
     */
    private fun noteSuccess(index: Int) {
        preferred = index
        val ctx = appContext ?: return
        // 档位固定是「首批局域网、末尾隧道」，index 0 一定是局域网
        if (index == 0) refreshTunnel(ctx, lanBases().first())
    }

    /** 上一次拉 discovery 的时间：10 分钟一次足够；写盘也是。 */
    @Volatile
    private var lastTunnelFetchAt = 0L

    /**
     * 后台拉 `/api/v1/discovery`，把 `daemon-gateway` 里 name=frp 的 baseUrl 存下来。
     * 失败（离线、白名单拒绝）1 分钟后再试，不留 10 分钟空窗。
     */
    private fun refreshTunnel(context: Context, lanBase: String) {
        val now = System.currentTimeMillis()
        if (now - lastTunnelFetchAt < TUNNEL_REFRESH_MS) return
        synchronized(this) {
            if (now - lastTunnelFetchAt < TUNNEL_REFRESH_MS) return
            lastTunnelFetchAt = now
        }
        val app = context.applicationContext
        Thread {
            val ok = runCatching { fetchTunnel(app, lanBase) }.getOrDefault(false)
            if (!ok) lastTunnelFetchAt = System.currentTimeMillis() - TUNNEL_REFRESH_MS + TUNNEL_RETRY_MS
        }.apply { isDaemon = true }.start()
    }

    private fun fetchTunnel(context: Context, lanBase: String): Boolean {
        val conn = URL("$lanBase/api/v1/discovery").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 1500
            conn.readTimeout = 3000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("X-Android-ID", androidId)
            if (conn.responseCode !in 200..299) return false
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val frp = parseFrpBase(JSONObject(text)) ?: return false
            if (frp == tunnelBase) return true
            tunnelBase = frp
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_TUNNEL, frp).apply()
            android.util.Log.i("DocsApi", "隧道地址更新：$frp")
            return true
        } finally {
            runCatching { conn.disconnect() }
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

    /**
     * 一个地址都没试成时的提示。逐接口关掉隧道后「连不上」最常见的原因就是不在局域网，
     * 这里直接把话说清楚，免得用户以为是 App 坏了。
     */
    private fun noBaseError(path: String?, method: String = "GET"): IllegalStateException = IllegalStateException(
        if (allowTunnel(path, method)) "无法连接守护：局域网和隧道都不通"
        else "无法连接守护：这条接口的隧道访问已关闭，当前不在局域网内",
    )

    /** 拉 discovery 的频率：10 分钟一次足够；失败 1 分钟后再试。 */
    private const val TUNNEL_REFRESH_MS = 10 * 60 * 1000L
    private const val TUNNEL_RETRY_MS = 60 * 1000L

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
        val list = bases(path)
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
                if (configured == null) noteSuccess(index)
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
        throw lastError ?: noBaseError(path)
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
        val list = bases("/api/v1/files/raw")
        val order = if (configured != null || list.size == 1) listOf(0) else {
            val begin = preferred.coerceIn(0, list.lastIndex)
            listOf(begin, (begin + 1) % list.size)
        }
        var lastError: Exception? = null
        for (index in order) {
            try {
                val c = URL("${list[index]}$route").openConnection() as java.net.HttpURLConnection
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
                if (configured == null) noteSuccess(index)
                return@withContext
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: noBaseError(path)
    }

    /**
     * 原始字节流上传：`POST /api/v1/files/upload?name=<文件名>`，回电脑侧绝对路径。
     *
     * 流式写正文（不把整文件读进内存）：必须先写完正文再取响应码，
     * 否则服务端在等 Content-Length 时撞 EOF。
     */
    suspend fun upload(name: String, file: java.io.File): String = withContext(Dispatchers.IO) {
        val list = bases("/api/v1/files/upload", "POST")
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
                if (configured == null) noteSuccess(index)
                return@withContext obj.optString("path")
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: noBaseError("/api/v1/files/upload", "POST")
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
        val list = bases(path, method)
        val order = if (list.size == 1) listOf(0) else {
            val start = preferred.coerceIn(0, list.lastIndex)
            listOf(start, (start + 1) % list.size)
        }
        var lastError: Exception? = null
        for (index in order) {
            try {
                val text = call("${list[index]}$path", method, body, connectMs, readMs)
                if (configured == null) noteSuccess(index)
                return@withContext text
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: noBaseError(path, method)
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
