package com.lbzz.scan.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import com.lbzz.guard.update.GuardChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class PickedMedia(
    val uri: Uri,
    val name: String,
    val size: Long,
    val isVideo: Boolean,
)

data class ScanJob(
    val id: String,
    val name: String,
    val status: String,
    val stage: String,
    val progress: Double,
    val message: String,
    val error: String,
    val detail: String,
    val photos: Int,
    val videos: Int,
    val scaleMm: Double,
    val axis: String,
    val scaled: Boolean,
    val dims: List<Double>,
    val rawDims: List<Double>,
    val createdAt: String,
    val updatedAt: String,
    val elapsedMs: Long,
    val hasStl: Boolean,
    val hasObj: Boolean,
    val hasUsdz: Boolean,
) {
    companion object {
        private fun doubles(arr: JSONArray?): List<Double> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).map { arr.optDouble(it, 0.0) }
        }

        fun from(o: JSONObject): ScanJob = ScanJob(
            id = o.optString("id"),
            name = o.optString("name").ifBlank { o.optString("id") },
            status = o.optString("status"),
            stage = o.optString("stage"),
            progress = o.optDouble("progress", 0.0),
            message = o.optString("message"),
            error = o.optString("error"),
            detail = o.optString("detail"),
            photos = o.optInt("photos", 0),
            videos = o.optInt("videos", 0),
            scaleMm = o.optDouble("scaleMm", 0.0),
            axis = o.optString("axis", "max"),
            scaled = o.optBoolean("scaled", false),
            dims = doubles(o.optJSONArray("dims")),
            rawDims = doubles(o.optJSONArray("rawDims")),
            createdAt = o.optString("createdAt"),
            updatedAt = o.optString("updatedAt"),
            elapsedMs = o.optLong("elapsedMs", 0L),
            hasStl = o.optBoolean("hasStl", false),
            hasObj = o.optBoolean("hasObj", false),
            hasUsdz = o.optBoolean("hasUsdz", false),
        )
    }
}

object GuardApi {
    private const val PREFS = "scan_guard"
    private const val KEY_BASE = "base"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var androidId: String = "unknown"

    @Volatile
    private var preferredBase: String? = null

    @Volatile
    private var resolvedBase: String? = null

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    private val probeClient: OkHttpClient = client.newBuilder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    private val uploadClient: OkHttpClient = client.newBuilder()
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(0, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    private val transferClient: OkHttpClient = client.newBuilder()
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun init(context: Context) {
        appContext = context.applicationContext
        androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        resolvedBase = null
        preferredBase = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_BASE, null)
    }

    fun deviceId(): String = androidId

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun candidates(context: Context): List<String> {
        val all = GuardChannel.candidates(context)
        val first = preferredBase
        return if (first != null && first in all) listOf(first) + all.filter { it != first } else all
    }

    private fun probe(base: String) {
        val req = Request.Builder()
            .url("$base/help")
            .header("X-Device-ID", androidId)
            .get()
            .build()
        probeClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
        }
    }

    suspend fun base(): String = withContext(Dispatchers.IO) {
        val context = appContext ?: throw IllegalStateException("应用还没初始化")
        resolvedBase?.let { return@withContext it }
        var lastError: Exception? = null
        for (base in candidates(context)) {
            try {
                probe(base)
                preferredBase = base
                resolvedBase = base
                prefs(context).edit().putString(KEY_BASE, base).apply()
                runCatching { GuardChannel.refreshAsync(context, base) }
                return@withContext base
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IllegalStateException("连不上 Mac 上的方寸服务", lastError)
    }

    private fun parseResponse(code: Int, text: String): JSONObject {
        val obj = runCatching { JSONObject(text) }.getOrNull()
            ?: if (code in 200..299) JSONObject() else throw IllegalStateException("HTTP $code：${text.take(120)}")
        if (code !in 200..299 || obj.optBoolean("ok", true).not()) {
            val msg = obj.optString("message").ifBlank { obj.optString("error") }.ifBlank { "HTTP $code" }
            throw IllegalStateException(msg)
        }
        return obj
    }

    private fun callJson(base: String, path: String, method: String = "GET", body: JSONObject? = null): JSONObject {
        val builder = Request.Builder()
            .url("$base$path")
            .header("X-Device-ID", androidId)
            .header("Accept", "application/json")
        if (method == "GET") {
            builder.get()
        } else {
            val payload = (body ?: JSONObject()).toString()
            builder.method(method, payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
        }
        client.newCall(builder.build()).execute().use { resp ->
            return parseResponse(resp.code, resp.body.string())
        }
    }

    suspend fun listJobs(): List<ScanJob> = withContext(Dispatchers.IO) {
        val base = base()
        val obj = callJson(base, "/api/v1/model3d/jobs")
        val arr = obj.optJSONArray("items") ?: JSONArray()
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { ScanJob.from(it) } }
    }

    suspend fun getJob(id: String): ScanJob = withContext(Dispatchers.IO) {
        val base = base()
        val obj = callJson(base, "/api/v1/model3d/jobs/$id")
        ScanJob.from(obj.getJSONObject("job"))
    }

    suspend fun scaleJob(id: String, axis: String, mm: Double): ScanJob = withContext(Dispatchers.IO) {
        val base = base()
        val body = JSONObject().put("axis", axis).put("mm", mm)
        val obj = callJson(base, "/api/v1/model3d/jobs/$id/scale", "POST", body)
        ScanJob.from(obj.getJSONObject("job"))
    }

    suspend fun deleteJob(id: String) = withContext(Dispatchers.IO) {
        val base = base()
        callJson(base, "/api/v1/model3d/jobs/$id", "DELETE")
    }

    fun pickedMedia(context: Context, uri: Uri, videoHint: Boolean): PickedMedia? {
        val resolver = context.contentResolver
        var name = ""
        var size = 0L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ni >= 0) name = c.getString(ni).orEmpty()
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        }
        val mime = runCatching { resolver.getType(uri) }.getOrNull().orEmpty()
        val ext = name.substringAfterLast('.', "").lowercase()
        val isVideo = videoHint || mime.startsWith("video/") || ext in setOf("mp4", "mov", "m4v")
        if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/') ?: "media"
        if (!name.contains('.')) name += if (isVideo) ".mp4" else ".jpg"
        return PickedMedia(uri = uri, name = name, size = size, isVideo = isVideo)
    }

    suspend fun upload(
        context: Context,
        files: List<PickedMedia>,
        detail: String,
        scaleMm: Double?,
        name: String,
        onProgress: (Float) -> Unit,
    ): ScanJob = withContext(Dispatchers.IO) {
        if (files.isEmpty()) throw IllegalStateException("先选视频或照片")
        val base = base()
        val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
        builder.addFormDataPart("detail", detail)
        if (scaleMm != null && scaleMm > 0) {
            builder.addFormDataPart("scale_mm", scaleMm.toString())
            builder.addFormDataPart("axis", "max")
        }
        if (name.isNotBlank()) builder.addFormDataPart("name", name)
        files.forEach { media ->
            val body = ProgressBody(context, media) { sent, total ->
                if (total > 0) onProgress((sent.toFloat() / total).coerceIn(0f, 1f))
            }
            builder.addFormDataPart(if (media.isVideo) "videos" else "photos", media.name, body)
        }
        val req = Request.Builder()
            .url("$base/api/v1/model3d/jobs")
            .header("X-Device-ID", androidId)
            .post(builder.build())
            .build()
        uploadClient.newCall(req).execute().use { resp ->
            val obj = parseResponse(resp.code, resp.body.string())
            ScanJob.from(obj.getJSONObject("job"))
        }
    }

    suspend fun bytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        val base = base()
        val req = Request.Builder()
            .url("$base$path")
            .header("X-Device-ID", androidId)
            .get()
            .build()
        transferClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            resp.body.bytes()
        }
    }

    suspend fun downloadFile(path: String, dest: File): File = withContext(Dispatchers.IO) {
        val base = base()
        val req = Request.Builder()
            .url("$base$path")
            .header("X-Device-ID", androidId)
            .get()
            .build()
        transferClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            dest.parentFile?.mkdirs()
            resp.body.byteStream().use { input -> dest.outputStream().use { output -> input.copyTo(output) } }
        }
        dest
    }

    suspend fun fileUrl(path: String): String = withContext(Dispatchers.IO) { base() + path }

    suspend fun resultUrl(jobId: String): String = withContext(Dispatchers.IO) {
        base() + "/api/v1/model3d/jobs/$jobId/result"
    }

    private class ProgressBody(
        private val context: Context,
        private val media: PickedMedia,
        private val onProgress: (Long, Long) -> Unit,
    ) : RequestBody() {
        override fun contentType(): MediaType? {
            val mime = runCatching { context.contentResolver.getType(media.uri) }.getOrNull()
            return (mime ?: if (media.isVideo) "video/mp4" else "image/jpeg").toMediaTypeOrNull()
        }

        override fun contentLength(): Long = if (media.size > 0) media.size else -1L

        override fun writeTo(sink: BufferedSink) {
            val input = context.contentResolver.openInputStream(media.uri)
                ?: throw IOException("打不开已选文件：${media.name}")
            input.use { ins ->
                val buf = ByteArray(64 * 1024)
                var sent = 0L
                var lastReported = 0L
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    sink.write(buf, 0, n)
                    sent += n
                    if (sent - lastReported >= 128 * 1024 || sent == media.size) {
                        lastReported = sent
                        onProgress(sent, media.size)
                    }
                }
                onProgress(sent, media.size)
            }
        }
    }
}
