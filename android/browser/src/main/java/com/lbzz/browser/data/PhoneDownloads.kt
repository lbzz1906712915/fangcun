package com.lbzz.browser.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一条手机侧下载：`uri` 是系统下载目录里的那份文件，台账只做索引，不复制内容。 */
data class PhoneDownload(
    val id: String,
    val name: String,
    val uri: String,
    val bytes: Long,
    val createdAt: String,
    val mime: String,
)

/** 正在落盘的一条：下载列表与通知栏都按它画进度（total=0 表示对方没报长度）。 */
data class DownloadTask(
    val id: String,
    val name: String,
    val read: Long,
    val total: Long,
    val paused: Boolean = false,
)

/** 暂停不是失败：已下的留在盘上，等续传接着写。 */
class DownloadPaused : Exception("已暂停")

/**
 * 一次下载的可暂停句柄：下载服务持有一份。
 *
 * 暂停＝立旗 + 断掉当前连接（阻塞中的读立刻抛出来），半截文件留在盘上；
 * 续传＝带上已落盘的那份发 Range 请求，对端不支持断点就丢掉半截重来。
 */
class Handle {
    @Volatile var paused = false

    /** 本次连接被暂停打断过：这条连接不能再用，下一轮重开。 */
    @Volatile var torn = false

    @Volatile var conn: HttpURLConnection? = null
    @Volatile var uri: Uri? = null
    @Volatile var name: String = ""
    @Volatile var read: Long = 0L
    @Volatile var total: Long = 0L

    fun pause() {
        paused = true
        torn = true
        runCatching { conn?.disconnect() }
    }

    fun begin() {
        paused = false
        torn = false
        conn = null
    }
}

/**
 * 浏览器下载落手机本地「下载」目录（2026-11-20 用户定：不再代下到电脑）。
 *
 * 口径：
 * 1. Android 10+ 走 MediaStore.Downloads（RELATIVE_PATH=Download，免存储权限、同名由系统自动改名）；
 *    更低版本落 App 外部私有目录，报真实路径，同样不申请存储权限；
 * 2. 落完在 `browser_downloads` 里记一条索引（id/名字/uri/体积/时刻），下载屏按它列；
 * 3. 删除＝连文件一起删：content:// 走 contentResolver，文件路径走 File.delete；
 * 4. 台账只是缓存，文件被系统清理或用户在文件管理里删掉时，删条目照样当成功。
 */
object PhoneDownloads {

    private const val PREFS = "browser_downloads"
    private const val KEY = "items"
    private const val MAX = 300

    /** 正在下载的任务：界面订阅它画进度条，下完就从列表消失。 */
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    /** 下载结束的提示（成功/失败都发一条），界面层收下后弹自己的提示条。 */
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun beginTask(id: String, name: String) {
        _tasks.update { listOf(DownloadTask(id, name, 0, 0)) + it.filterNot { t -> t.id == id } }
    }

    fun updateTask(id: String, read: Long, total: Long) {
        _tasks.update { list -> list.map { if (it.id == id) it.copy(read = read, total = total) else it } }
    }

    fun endTask(id: String) {
        _tasks.update { list -> list.filterNot { it.id == id } }
    }

    fun setPaused(id: String, paused: Boolean) {
        _tasks.update { list -> list.map { if (it.id == id) it.copy(paused = paused) else it } }
    }

    fun emitEvent(text: String) {
        _events.tryEmit(text)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 首页读台账：顺手清掉文件已经不在了的条目（用户可能在文件管理里删了）。 */
    suspend fun load(context: Context): List<PhoneDownload> = withContext(Dispatchers.IO) {
        val items = list(context)
        if (items.isEmpty()) return@withContext items
        val alive = items.filter { exists(context, it) }
        if (alive.size != items.size) write(context, alive)
        alive
    }

    /** 台账清单，新的在前。 */
    fun list(context: Context): List<PhoneDownload> {
        val raw = prefs(context).getString(KEY, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<PhoneDownload>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val uri = o.optString("uri")
            if (uri.isEmpty()) continue
            out.add(
                PhoneDownload(
                    id = o.optString("id").ifBlank { uri },
                    name = o.optString("name").ifBlank { "文件" },
                    uri = uri,
                    bytes = o.optLong("bytes"),
                    createdAt = o.optString("createdAt"),
                    mime = o.optString("mime"),
                ),
            )
        }
        return out
    }

    /**
     * 下一个文件并记账；失败抛异常，调用方按如实文案提示。
     *
     * [cookie] 与 [userAgent] 由调用方从 WebView 拿来——站点登录态下载才不会拿到 403 页面。
     * [onProgress] 边写边报（总量未知时 total=0）。
     * [handle] 非空时这条下载可暂停：暂停抛 [DownloadPaused]，半截文件留着给下一次续传。
     */
    suspend fun download(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        cookie: String?,
        handle: Handle? = null,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): PhoneDownload = withContext(Dispatchers.IO) {
        val from = if (handle != null && handle.uri != null) handle.read else 0L
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 300_000
            setRequestProperty("User-Agent", userAgent?.takeIf { it.isNotBlank() } ?: "Mozilla/5.0")
            if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
            if (from > 0) setRequestProperty("Range", "bytes=$from-")
        }
        handle?.conn = conn
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            // 206 且起点对得上才算真断点；对方忽略 Range 或文件变了就当从头下，半截丢掉
            val resume = from > 0 && code == 206 && handle?.uri != null && rangeStart(conn) == from
            val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val name = handle?.name?.takeIf { it.isNotBlank() }
                ?: sanitize(guessed.ifBlank { "download" })
            val mime = mimeType?.takeIf { it.isNotBlank() } ?: mimeOf(name)
            val len = conn.contentLengthLong.takeIf { it > 0 } ?: 0L
            val total = if (resume) from + len else len
            val start = if (resume) from else 0L
            handle?.name = name
            handle?.total = total
            onProgress(start, total)

            val saved: Uri = when {
                resume -> appendTo(context, handle!!.uri!!, conn, start, total, handle, onProgress)
                else -> {
                    handle?.uri?.let { runCatching { drop(context, it) } }
                    handle?.uri = null
                    handle?.read = 0L
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        saveToDownloads(context, name, mime, conn, total, handle, onProgress)
                    } else {
                        saveToPrivate(context, name, conn, total, handle, onProgress)
                    }
                }
            }
            handle?.uri = saved
            val resolved = readBack(context, saved)
            val item = PhoneDownload(
                id = System.currentTimeMillis().toString(36) + "-" + name.hashCode().toString(16),
                name = resolved.first.ifBlank { name },
                uri = saved.toString(),
                bytes = resolved.second,
                createdAt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()),
                mime = mime,
            )
            record(context, item)
            item
        } catch (e: Exception) {
            // 暂停打断的连接一律按暂停算：半截文件要留着
            if (handle?.torn == true) throw DownloadPaused()
            throw e
        } finally {
            handle?.conn = null
            runCatching { conn.disconnect() }
        }
    }

    /** 删除：文件与台账条目一起走。返回删不掉的条目名（空列表＝全删掉了）。 */
    suspend fun delete(context: Context, items: List<PhoneDownload>): List<String> =
        withContext(Dispatchers.IO) {
            val failed = ArrayList<String>()
            val gone = ArrayList<String>()
            for (item in items) {
                val ok = runCatching { erase(context, item) }.getOrDefault(false)
                if (ok) gone.add(item.id) else failed.add(item.name)
            }
            if (gone.isNotEmpty()) {
                val left = list(context).filterNot { it.id in gone }
                write(context, left)
            }
            failed
        }

    /** 下载被取消时清掉盘上的半截文件或未发布的 pending 行。 */
    fun discard(context: Context, uri: Uri?) {
        if (uri == null) return
        runCatching { drop(context, uri) }
    }

    /** 点开：交给系统按 MIME 打开（content:// 自带临时读权限，文件管理器里那份也能用）。 */
    fun open(context: Context, item: PhoneDownload): Boolean = runCatching {
        val uri = shareUri(context, item)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mime.ifBlank { mimeOf(item.name) })
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.isSuccess

    /**
     * 交给别的 App（打开/安装）用的 URI：Android 9 及以下落的是私有目录 file://，
     * targetSdk 24+ 直接外发会抛 FileUriExposedException，改为 FileProvider 授权读。
     */
    fun shareUri(context: Context, item: PhoneDownload): Uri {
        val uri = Uri.parse(item.uri)
        if (uri.scheme != "file") return uri
        val file = File(uri.path.orEmpty())
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    // ---- 落盘 ----------------------------------------------------------------

    private fun saveToDownloads(
        context: Context,
        name: String,
        mime: String,
        conn: HttpURLConnection,
        total: Long,
        handle: Handle?,
        onProgress: (Long, Long) -> Unit,
    ): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("系统下载目录不可写")
        // 先挂上句柄：暂停打断时这份半截要留下来续传
        handle?.uri = uri
        try {
            resolver.openOutputStream(uri)?.use { out ->
                conn.inputStream.use { input -> copyWithProgress(input, out, 0L, total, handle, onProgress) }
            } ?: throw IllegalStateException("系统下载目录不可写")
            publish(context, uri)
            return uri
        } catch (e: Exception) {
            if (handle?.torn != true) runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    /** Android 9 及以下没有 MediaStore.Downloads：落 App 外部私有目录，不需要存储权限。 */
    private fun saveToPrivate(
        context: Context,
        name: String,
        conn: HttpURLConnection,
        total: Long,
        handle: Handle?,
        onProgress: (Long, Long) -> Unit,
    ): Uri {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: throw IllegalStateException("没有可写目录")
        val file = File(dir, name)
        handle?.uri = Uri.fromFile(file)
        conn.inputStream.use { input ->
            file.outputStream().use { out -> copyWithProgress(input, out, 0L, total, handle, onProgress) }
        }
        return Uri.fromFile(file)
    }

    /** 续传：接着半截文件往后写，写完才把 pending 放掉。 */
    private fun appendTo(
        context: Context,
        uri: Uri,
        conn: HttpURLConnection,
        from: Long,
        total: Long,
        handle: Handle?,
        onProgress: (Long, Long) -> Unit,
    ): Uri {
        if (uri.scheme == "content") {
            val out = context.contentResolver.openOutputStream(uri, "wa")
                ?: throw IllegalStateException("系统下载目录不可写")
            out.use { conn.inputStream.use { input -> copyWithProgress(input, it, from, total, handle, onProgress) } }
            publish(context, uri)
        } else {
            val file = File(uri.path.orEmpty())
            FileOutputStream(file, true).use { out ->
                conn.inputStream.use { input -> copyWithProgress(input, out, from, total, handle, onProgress) }
            }
        }
        return uri
    }

    /** Content-Range 的起点：对不上已落盘的长度就不能接着写。 */
    private fun rangeStart(conn: HttpURLConnection): Long =
        conn.getHeaderField("Content-Range")
            ?.substringAfter("bytes ", "")
            ?.substringBefore('-')
            ?.trim()
            ?.toLongOrNull() ?: -1L

    /** 半截文件作废（对端不支持断点、或改从头下时）。 */
    private fun drop(context: Context, uri: Uri) {
        if (uri.scheme == "content") {
            context.contentResolver.delete(uri, null, null)
        } else {
            File(uri.path.orEmpty()).delete()
        }
    }

    private fun publish(context: Context, uri: Uri) {
        if (uri.scheme != "content") return
        context.contentResolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
            null,
            null,
        )
    }

    /** 边写边报进度：太密会把界面和通知栏刷爆，按 120ms 或整段结束才报一次。 */
    private fun copyWithProgress(
        input: InputStream,
        output: OutputStream,
        start: Long,
        total: Long,
        handle: Handle?,
        onProgress: (Long, Long) -> Unit,
    ) {
        val buffer = ByteArray(64 * 1024)
        var read = start
        var last = 0L
        while (true) {
            if (handle?.paused == true) throw DownloadPaused()
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            read += n
            handle?.read = read
            val now = SystemClock.elapsedRealtime()
            if (now - last >= 120 || (total > 0 && read >= total)) {
                last = now
                onProgress(read, total)
            }
        }
        onProgress(read, total)
    }

    /** 系统可能给同名文件自动改名：回读真实名与体积，台账才对得上文件管理器。 */
    private fun readBack(context: Context, uri: Uri): Pair<String, Long> {
        if (uri.scheme != "content") {
            val f = File(uri.path.orEmpty())
            return f.name to (if (f.isFile) f.length() else 0L)
        }
        val projection = arrayOf(
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.SIZE,
        )
        runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0).orEmpty() to c.getLong(1)
            }
        }
        return "" to 0L
    }

    /** 这份文件还在不在：content:// 查得到行且体积>0（或查不到但没抛异常时按存在算）。 */
    private fun exists(context: Context, item: PhoneDownload): Boolean {
        val uri = Uri.parse(item.uri)
        if (uri.scheme != "content") {
            val f = File(uri.path.orEmpty())
            return f.isFile
        }
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Downloads._ID),
                null,
                null,
                null,
            )?.use { c -> c.count > 0 } ?: false
        }.getOrDefault(false)
    }

    private fun erase(context: Context, item: PhoneDownload): Boolean {
        val uri = Uri.parse(item.uri)
        return if (uri.scheme == "content") {
            // 0 行也算成功：文件早被文件管理删掉了，条目一样要清掉
            context.contentResolver.delete(uri, null, null)
            true
        } else {
            val file = File(uri.path.orEmpty())
            !file.exists() || file.delete()
        }
    }

    // ---- 台账 ----------------------------------------------------------------

    private fun record(context: Context, item: PhoneDownload) {
        val items = list(context).filterNot { it.uri == item.uri }
        write(context, (listOf(item) + items).take(MAX))
    }

    private fun write(context: Context, items: List<PhoneDownload>) {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("name", item.name)
                    .put("uri", item.uri)
                    .put("bytes", item.bytes)
                    .put("createdAt", item.createdAt)
                    .put("mime", item.mime),
            )
        }
        prefs(context).edit().putString(KEY, arr.toString()).apply()
    }

    // ---- 小工具 --------------------------------------------------------------

    /** 文件名只留一段：去掉路径与非法字符，避免建目录或写到别处。 */
    private fun sanitize(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val clean = base.map { if (it in "\\/:*?\"<>|\u0000" || it.isISOControl()) '_' else it }
            .joinToString("")
        return clean.trim('.').ifBlank { "download" }
    }

    private fun mimeOf(name: String): String =
        MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
}

/** 体积按 KB/MB 说人话，不甩字节数。 */
internal fun fmtBytes(b: Long): String = when {
    b >= 1024 * 1024 -> "%.1fMB".format(b / 1024.0 / 1024.0)
    b >= 1024 -> "%.0fKB".format(b / 1024.0)
    else -> "${b}B"
}
