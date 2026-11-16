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
 * 注意：两个 App 各有一份基址，改网关地址时两处要一起改。
 */
object GuardApi {
    // 顺序即优先级：局域网不通才退到隧道
    private val bases = listOf("http://192.168.1.65:8888", "http://8.137.213.214:16178")

    @Volatile
    private var preferred = 0

    @Volatile
    private var androidId: String = "unknown"

    fun init(context: Context) {
        androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
    }

    /** 原始 JSON 字符串；失败抛异常，调用方按"如实文案"展示。 */
    suspend fun raw(
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8000,
    ): String = withContext(Dispatchers.IO) {
        val order = listOf(preferred, (preferred + 1) % bases.size)
        var lastError: Exception? = null
        for (index in order) {
            val base = bases[index]
            try {
                val result = call("$base$path", method, body, readTimeoutMs)
                preferred = index
                return@withContext result
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法连接守护")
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
        throw IllegalStateException("HTTP $code")
    }
}
