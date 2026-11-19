package com.lbzz.componentlibrary.docs

import android.content.Context
import android.net.Uri
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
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

    fun init(context: Context) {
        androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "unknown"
        configured = normalize(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BASE, null),
        ).takeUnless { it.isNullOrBlank() }
    }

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

    /** 「梦境」页清单（`/api/v1/dreams`）：按日期倒序，每条带一行摘要与当天指标。 */
    suspend fun dreamsIndex(limit: Int = 60): JSONObject = json("/api/v1/dreams?limit=$limit")

    /**
     * 某一天的梦境报告正文（`/api/v1/dreams/{date}`）；同样只读。
     *
     * 取 body 不取 markdown：frontmatter 是指标，页头已经单独摆过一行，
     * 塞进正文只会渲染成一串 `key: value` 和两条横线。
     */
    suspend fun dreamDoc(date: String): String =
        json("/api/v1/dreams/${Uri.encode(date)}").optString("body")

    /**
     * 梦境整篇页头的那一行：当天指标（处理会话、晋升、合并、归档、待裁决、健康分）。
     * 与列表页同一套数，不另编口径；全为 0 时返回 null，页头不占位。
     */
    suspend fun dreamDocMeta(date: String): String? {
        val root = json("/api/v1/dreams/${Uri.encode(date)}")
        val metrics = root.optJSONObject("metrics") ?: return null
        val parts = listOfNotNull(
            metrics.optInt("sessions").takeIf { it > 0 }?.let { "处理 $it 条会话" },
            metrics.optInt("promoted").takeIf { it > 0 }?.let { "晋升 $it" },
            metrics.optInt("merged").takeIf { it > 0 }?.let { "合并 $it" },
            metrics.optInt("archived").takeIf { it > 0 }?.let { "归档 $it" },
            metrics.optInt("disputed").takeIf { it > 0 }?.let { "待裁决 $it" },
            metrics.optInt("health").takeIf { it > 0 }?.let { "健康 $it" },
        )
        return parts.joinToString(" · ").takeIf { it.isNotBlank() }
    }

    private fun bases(): List<String> = configured?.let { listOf(it) } ?: fallbackBases

    /** 取 JSON 并在 IO 线程解析；失败抛异常，调用方按"如实文案"展示。 */
    suspend fun json(path: String): JSONObject = withContext(Dispatchers.IO) {
        val list = bases()
        val order = if (list.size == 1) listOf(0) else {
            val start = preferred.coerceIn(0, list.lastIndex)
            listOf(start, (start + 1) % list.size)
        }
        var lastError: Exception? = null
        for (index in order) {
            try {
                val text = call("${list[index]}$path")
                if (configured == null) preferred = index
                return@withContext JSONObject(text)
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
    }

    private fun call(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "GET"
        c.connectTimeout = 2500
        c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Android-ID", androidId)
        try {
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
