package com.lbzz.servicemanager.ui.feature.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.servicemanager.ControlLink
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * 离线语音模型的下载与存放（2026-12-01 用户定）。
 *
 * 为什么不塞进 APK：模型 160MB + 237MB，打进包里等于每改一行代码都要重传、重装这么大的包；
 * 方寸本来就要连守护，守护的 `/dl/` 又是免鉴权的静态目录，所以模型走「按需下载一次」。
 * 下完存在 App 私有目录（`filesDir/asr/`），识别仍然全在本机跑，不联网、不上传声音。
 *
 * 清单来自 `守护 /dl/asr/models.json`：每个模型若干分片，各带 size 与 sha256。
 * 下完先校验哈希再写 `.ok` 标记，之后 `installed` 只认这个标记，不再扫几百 MB 算一次哈希。
 */
internal object AsrModels {

    /** 一个可分片的模型文件。 */
    class Part(val path: String, val size: Long, val sha256: String)

    /** 清单里的一个模型：整包装好才算可用，缺一片都算没装。 */
    class Item(
        val id: String,
        val name: String,
        val description: String,
        val totalSize: Long,
        val parts: List<Part>,
    )

    /** 校验通过后落的标记文件。 */
    private const val OK = ".ok"

    /** 模型清单；null = 还没拉到。 */
    var items by mutableStateOf<List<Item>?>(null)
        private set

    /** 最近一次清单/下载的失败原因，页面拿来弹一句。 */
    var error by mutableStateOf<String?>(null)
        private set

    /** 正在下载的进度 0..1；没有这一项就是没在下。 */
    val progress = mutableStateMapOf<String, Float>()

    /**
     * 磁盘状态的版本号：装完、删掉都要 +1。
     * [installed] 是直接探文件，不 +1 的话「删掉后整页不会重画」，标识会一直挂在上面。
     */
    var generation by mutableStateOf(0)
        private set

    @Volatile private var loading = false

    /** 模型根目录：`filesDir/asr`，清单里的相对路径都从这里展开。 */
    fun root(context: Context) = File(context.filesDir, "asr")

    fun dir(context: Context, id: String) = File(root(context), id)

    /** 清单里的分片落到本机的完整路径。 */
    fun file(context: Context, path: String) = File(root(context), path)

    /** 装好了没有：只认校验后写下的 `.ok`，外加最后一片还在（清理过数据就重下）。 */
    fun installed(context: Context, id: String): Boolean = runCatching {
        val marker = File(dir(context, id), OK)
        marker.isFile && marker.readText().isNotBlank()
    }.getOrDefault(false)

    fun clearError() {
        error = null
    }

    /**
     * 拉一次清单。失败不抛：设置页照常显示上一份清单，只把原因挂在 [error] 上。
     */
    fun refresh(context: Context) {
        if (loading) return
        loading = true
        val app = context.applicationContext
        thread(name = "asr-manifest") {
            try {
                val base = ControlLink.base(app)
                    ?: error("连不上电脑上的守护，确认同一网络或隧道在线后再试")
                val conn = (URL("$base/dl/asr/models.json").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 8000
                }
                val body = try {
                    if (conn.responseCode !in 200..299) error("模型清单读不到（HTTP ${conn.responseCode}）")
                    conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
                items = parse(body)
                error = null
            } catch (e: Exception) {
                error = e.message ?: "模型清单读取失败"
            } finally {
                loading = false
            }
        }
    }

    private fun parse(body: String): List<Item> {
        val arr = JSONObject(body).optJSONArray("models") ?: return emptyList()
        val out = ArrayList<Item>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val files = o.optJSONArray("files") ?: continue
            val parts = ArrayList<Part>(files.length())
            for (k in 0 until files.length()) {
                val f = files.optJSONObject(k) ?: continue
                val path = f.optString("path")
                if (path.isBlank()) continue
                parts.add(Part(path, f.optLong("size"), f.optString("sha256")))
            }
            if (parts.isEmpty()) continue
            out.add(
                Item(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    description = o.optString("description"),
                    totalSize = o.optLong("totalSize", parts.sumOf { it.size }),
                    parts = parts,
                ),
            )
        }
        return out
    }

    /**
     * 下一个模型：逐片下载（支持 Range 续传，断了重按会接着下），每片校验 sha256，
     * 全部到位才写 `.ok`。进度按字节累加，页面直接读 [progress]。
     */
    fun install(context: Context, item: Item) {
        if (progress.containsKey(item.id)) return
        progress[item.id] = 0f
        val app = context.applicationContext
        thread(name = "asr-download-${item.id}") {
            try {
                val base = ControlLink.base(app) ?: error("连不上电脑上的守护")
                var done = 0L
                for (part in item.parts) {
                    val target = file(app, part.path)
                    target.parentFile?.mkdirs()
                    if (target.isFile && target.length() == part.size && sha256(target) == part.sha256) {
                        done += part.size
                        progress[item.id] = fraction(done, item.totalSize)
                        continue
                    }
                    val before = done
                    fetch(base, part, target) { got ->
                        progress[item.id] = fraction(before + got, item.totalSize)
                    }
                    if (sha256(target) != part.sha256) {
                        target.delete()
                        throw IllegalStateException("模型文件校验没通过，已删除，请重新下载")
                    }
                    done = before + part.size
                    progress[item.id] = fraction(done, item.totalSize)
                }
                File(dir(app, item.id), OK).writeText(item.id)
                error = null
                generation++
            } catch (e: Exception) {
                error = e.message ?: "模型下载失败"
            } finally {
                progress.remove(item.id)
            }
        }
    }

    /** 删掉一个模型：只动它自己的目录，别的模型不受影响。 */
    fun remove(context: Context, id: String) {
        progress.remove(id)
        runCatching { dir(context, id).deleteRecursively() }
        generation++
    }

    private fun fraction(done: Long, total: Long): Float =
        if (total <= 0) 0f else (done.toDouble() / total).toFloat().coerceIn(0f, 1f)

    private fun fetch(base: String, part: Part, target: File, onBytes: (Long) -> Unit) {
        var have = if (target.isFile) target.length() else 0L
        if (have > part.size) {
            target.delete()
            have = 0
        }
        if (have == part.size) {
            onBytes(part.size)
            return
        }
        val conn = (URL("$base/dl/asr/${part.path}").openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 30_000
            if (have > 0) setRequestProperty("Range", "bytes=$have-")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("下载失败（HTTP $code）")
            // 服务端不认续传（回 200 整份）就从零写，别把新内容接在旧字节后面
            val append = have > 0 && code == 206
            if (!append) have = 0
            FileOutputStream(target, append).use { out ->
                conn.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var got = have
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        got += n
                        onBytes(got)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        if (target.length() != part.size) {
            throw IllegalStateException("下载不完整，再点一次会接着续传")
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
