package com.lbzz.browser.data

import android.content.Context
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * 「应用」栏的数据与本机离线包。
 *
 * 口径跟方寸的「扩展」完全一致（2026-11-09 用户定、2026-11-18 搬进浏览器）：
 * 1. 清单只认服务端 `GET /api/v1/h5/tools`（插件名、体积、依赖的共享库、内容指纹），端上不硬编码；
 * 2. 下载走 `GET /api/v1/h5/pull?plugin=`，zip 先解进 `.pull-<时间戳>` 临时目录，全解完才整目录归位；
 * 3. 插件本体落 `filesDir/h5/<插件>/`，共享算法库落 `filesDir/h5/_shared/<库>/`；
 * 4. 「已离线」只认 `index.html` 在不在；移除按引用计数删没人用的共享库。
 */
data class H5App(
    val plugin: String,
    val name: String,
    val description: String,
    val totalBytes: Long,
    val version: String,
    val shared: List<String>,
)

object H5Apps {

    /** 清点清单；网络不通就退上一次的清单缓存，都没有才抛异常（页面按如实文案展示）。 */
    suspend fun list(context: Context): List<H5App> = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("browser_h5", Context.MODE_PRIVATE)
        try {
            val text = GuardApi.raw("/api/v1/h5/tools")
            val parsed = parse(JSONObject(text))
            prefs.edit().putString("manifest", text).apply()
            parsed
        } catch (e: Exception) {
            val cached = prefs.getString("manifest", null) ?: throw e
            val parsed = parse(JSONObject(cached))
            if (parsed.isEmpty()) throw e
            parsed
        }
    }

    /** 上次成功拿到的清单缓存；从没成功过就空（页面据此决定要不要报错）。 */
    fun cached(context: Context): List<H5App> {
        val text = context.getSharedPreferences("browser_h5", Context.MODE_PRIVATE)
            .getString("manifest", null) ?: return emptyList()
        return runCatching { parse(JSONObject(text)) }.getOrDefault(emptyList())
    }

    fun root(context: Context): File = File(context.filesDir, "h5")

    /** 认 index.html 在不在：缺它等于没下全，不能冒充"已离线"。 */
    fun downloaded(context: Context, plugin: String): Boolean =
        plugin.isNotEmpty() && File(root(context), "$plugin/index.html").isFile

    /** 本机副本的内容指纹（与守护 `_dir_version` 同一条算法）：排序相对路径逐个喂 relpath + NUL + 内容。 */
    fun localVersion(context: Context, plugin: String): String? {
        val dir = File(root(context), plugin)
        if (!dir.isDirectory) return null
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            val files = dir.walkTopDown()
                .filter { it.isFile && it.name != ".DS_Store" && !it.name.startsWith("._") }
                .sortedBy { it.relativeTo(dir).path }
            for (f in files) {
                digest.update(f.relativeTo(dir).path.toByteArray(Charsets.UTF_8))
                digest.update(byteArrayOf(0))
                f.inputStream().use { ins ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                    }
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    /** `/h5/<相对路径>` → 本机离线包里的文件；没下载或路径可疑就回 null（照常走网络回源）。 */
    fun localFileFor(context: Context, rel: String): File? {
        if (rel.isBlank() || rel.contains("..")) return null
        val head = rel.substringBefore('/')
        val f = if (head.startsWith("_")) File(root(context), "_shared/$rel") else File(root(context), rel)
        return if (f.isFile) f else null
    }

    fun mimeOf(path: String): String = when {
        path.endsWith(".wasm") -> "application/wasm"
        path.endsWith(".js") || path.endsWith(".mjs") -> "text/javascript"
        path.endsWith(".css") -> "text/css"
        path.endsWith(".html") || path.endsWith(".htm") -> "text/html"
        path.endsWith(".json") -> "application/json"
        else -> MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
    }

    /**
     * 下载离线包：zip 先流式解进临时目录，全部解完才整目录归位。
     * 顶层以 `_` 开头的是共享算法库，进 `_shared/<库>/`；其余是插件本体，进 `h5/<插件>/`。
     */
    suspend fun pull(context: Context, base: String, plugin: String) = withContext(Dispatchers.IO) {
        val root = root(context)
        var tmp: File? = null
        var conn: HttpURLConnection? = null
        try {
            val c = (URL("$base/api/v1/h5/pull?plugin=" + URLEncoder.encode(plugin, "UTF-8")).openConnection()
                as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3000
                readTimeout = 180000
                setRequestProperty("X-Android-ID", GuardApi.deviceId())
            }
            conn = c
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val dir = File(root, ".pull-" + System.currentTimeMillis())
            tmp = dir
            if (!dir.mkdirs()) throw IllegalStateException("建不了临时目录")
            ZipInputStream(c.inputStream.buffered()).use { zin ->
                var entry = zin.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val out = File(dir, entry.name)
                        out.parentFile?.mkdirs()
                        out.outputStream().use { f -> zin.copyTo(f, 8192) }
                    }
                    zin.closeEntry()
                    entry = zin.nextEntry
                }
            }
            // 顶层归位：共享库（_ort/_mp 这类）进 _shared/，插件本体进 h5/<插件>/
            dir.listFiles()?.forEach { top ->
                val target = if (top.name.startsWith("_")) {
                    File(root, "_shared/${top.name}")
                } else {
                    File(root, top.name)
                }
                target.parentFile?.mkdirs()
                if (target.exists() && !target.deleteRecursively()) {
                    throw IllegalStateException("清旧副本失败：${top.name}")
                }
                if (!top.renameTo(target)) throw IllegalStateException("落盘失败：${top.name}")
            }
        } finally {
            runCatching { tmp?.deleteRecursively() }
            runCatching { conn?.disconnect() }
        }
    }

    /** 移除：先删插件本体，再按引用计数删没人用的共享库（删完再数，才不会把本体自己算进去）。 */
    suspend fun remove(context: Context, app: H5App, all: List<H5App>) = withContext(Dispatchers.IO) {
        val root = root(context)
        File(root, app.plugin).deleteRecursively()
        for (lib in app.shared) {
            val users = all.count { downloaded(context, it.plugin) && lib in it.shared }
            if (users == 0) File(root, "_shared/$lib").deleteRecursively()
        }
    }

    private fun parse(root: JSONObject): List<H5App> {
        val arr = root.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<H5App>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val plugin = o.optString("plugin")
            if (plugin.isEmpty()) continue
            out.add(
                H5App(
                    plugin = plugin,
                    name = o.optString("name").ifBlank { plugin },
                    description = o.optString("description"),
                    totalBytes = o.optLong("totalBytes"),
                    version = o.optString("version"),
                    shared = o.optJSONArray("shared").toNames(),
                ),
            )
        }
        return out
    }

    private fun JSONArray?.toNames(): List<String> {
        if (this == null) return emptyList()
        val out = ArrayList<String>(length())
        for (i in 0 until length()) out.add(optString(i))
        return out
    }

    /** 体积按 KB/MB 说人话，不甩字节数（与方寸同口径）。 */
    fun fmtBytes(b: Long): String = when {
        b >= 1024 * 1024 -> "%.1fMB".format(b / 1024.0 / 1024.0)
        b >= 1024 -> "%.0fKB".format(b / 1024.0)
        else -> "${b}B"
    }
}
