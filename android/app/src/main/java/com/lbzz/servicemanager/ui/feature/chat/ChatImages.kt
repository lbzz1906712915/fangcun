package com.lbzz.servicemanager.ui.feature.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.servicemanager.ControlLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer

/** 聊天正文里出现的一处图片引用：本地图片路径，由守护 raw 接口取回后直接画出来。 */
internal data class ChatImageRef(val alt: String, val path: String)

internal object ChatImages {
    private val IMAGE_EXTS = setOf(
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "avif", "svg",
    )

    /** `![说明](路径)` 与 `[名称](图片路径)` 共用：只要目标是本地图片文件就转为内嵌图片。 */
    private val MD_LINK = Regex("""!?\[([^\]]*)\]\(([^)\s]+)(?:\s+"[^"]*")?\)""")

    /** 没包 Markdown、直接写在正文里的本地图片路径。 */
    private val BARE_PATH = Regex(
        """(?:file://|/Users/|~/)[^\s)\]>"'`]+""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 拆出正文里的本地图片引用：返回可继续走 Markdown 的文本 + 去重后的图片清单。
     * 由模型自己拼路径的历史消息也能显示，不要求它一定写标准 Markdown。
     */
    fun split(text: String): Pair<String, List<ChatImageRef>> {
        if (text.isEmpty()) return text to emptyList()
        val refs = ArrayList<ChatImageRef>()
        fun add(alt: String, path: String) {
            if (refs.none { it.path == path }) refs.add(ChatImageRef(alt, path))
        }
        var body = MD_LINK.replace(text) { match ->
            val path = localImagePath(match.groupValues[2])
            if (path == null) {
                match.value
            } else {
                add(match.groupValues[1], path)
                ""
            }
        }
        body = BARE_PATH.replace(body) { match ->
            val path = localImagePath(match.value)
            if (path == null) {
                match.value
            } else {
                add(path.substringAfterLast('/'), path)
                ""
            }
        }
        body = body.lines()
            .joinToString("\n") { it.trimEnd() }
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        return body to refs
    }

    private fun localImagePath(raw: String): String? {
        val target = raw.trim().trim('<', '>')
        val path = when {
            target.startsWith("file://", ignoreCase = true) -> Uri.parse(target).path
            target.startsWith("/Users/") || target.startsWith("~/") -> target
            target.startsWith("/api/v1/files/raw?") || target.startsWith("/api/v1/files/content?") ->
                Uri.parse(target).getQueryParameter("path")
            else -> null
        } ?: return null
        val ext = path.substringAfterLast('.', "").lowercase()
        return path.takeIf { ext in IMAGE_EXTS }
    }
}

private sealed interface ChatImageState {
    data object Loading : ChatImageState
    data class Ready(val bitmap: Bitmap) : ChatImageState
    data class Failed(val reason: String) : ChatImageState
}

private const val CHAT_IMAGE_MAX_PX = 900
private const val CHAT_IMAGE_CACHE_BYTES = 16 * 1024 * 1024

private val chatImageCache = object : LruCache<String, Bitmap>(CHAT_IMAGE_CACHE_BYTES) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
}

private suspend fun loadChatImage(context: Context, path: String): Bitmap? = withContext(Dispatchers.IO) {
    chatImageCache.get(path)?.takeIf { !it.isRecycled }?.let { return@withContext it }
    val base = ControlLink.base(context) ?: throw IllegalStateException("未连接守护程序")
    // SVG 守护侧先栅格化成 PNG，其余位图直取原始字节：统一在端上按最宽 900px 采样解码
    val encoded = URLEncoder.encode(path, "UTF-8")
    val rawUrl = if (path.substringAfterLast('.', "").equals("svg", ignoreCase = true)) {
        "$base/api/v1/files/preview?width=$CHAT_IMAGE_MAX_PX&path=$encoded"
    } else {
        "$base/api/v1/files/raw?path=$encoded"
    }
    val conn = URL(rawUrl).openConnection() as HttpURLConnection
    conn.requestMethod = "GET"
    conn.connectTimeout = 3000
    conn.readTimeout = 30000
    conn.setRequestProperty("X-Device-ID", ControlLink.deviceId(context))
    // 图片回包不与后续 JSON 请求共用连接：长连接上只要有一处没读完，守护侧不会断链，
    // 下一个请求就会读到图片的残留字节（表现为会话记录读出一段 JPEG 头）。
    conn.setRequestProperty("Connection", "close")
    try {
        if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
        val bytes = conn.inputStream.use { it.readBytes() }
        val bitmap = decodeSampled(bytes) ?: return@withContext null
        chatImageCache.put(path, bitmap)
        bitmap
    } finally {
        runCatching { conn.disconnect() }
    }
}

private fun decodeSampled(bytes: ByteArray): Bitmap? {
    // 统一走 Android 9+ 系统解码器（JPEG/PNG/WebP/GIF/BMP/HEIC/HEIF/AVIF），低版本系统不支持时直接报错
    if (Build.VERSION.SDK_INT < 28) return null
    return runCatching {
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            val zoom = minOf(1f, CHAT_IMAGE_MAX_PX.toFloat() / maxOf(width, height).toFloat())
            decoder.setTargetSize(
                (width * zoom).toInt().coerceAtLeast(1),
                (height * zoom).toInt().coerceAtLeast(1),
            )
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
        }
    }.getOrNull()
}

/** 聊天内嵌图片：直接画缩略图，点开进阅读页看大图。 */
@Composable
internal fun ChatInlineImage(
    path: String,
    alt: String,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var state by remember(path) { mutableStateOf<ChatImageState>(ChatImageState.Loading) }
    LaunchedEffect(path) {
        state = runCatching { loadChatImage(context, path) }.fold(
            onSuccess = { bitmap ->
                if (bitmap == null) ChatImageState.Failed("无法解码")
                else ChatImageState.Ready(bitmap)
            },
            onFailure = { ChatImageState.Failed(it.message ?: "加载失败") },
        )
    }
    when (val current = state) {
        is ChatImageState.Loading -> Box(
            modifier
                .width(180.dp)
                .height(110.dp)
                .clip(RoundedCornerShape(FathomRadius.card))
                .background(FathomColors.Card),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "正在加载图片…",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Muted,
            )
        }
        is ChatImageState.Failed -> Text(
            "图片加载失败：${current.reason}",
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.Red,
            modifier = modifier,
        )
        is ChatImageState.Ready -> Column(
            modifier,
            verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
        ) {
            Image(
                bitmap = current.bitmap.asImageBitmap(),
                contentDescription = alt.ifBlank { "图片" },
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .widthIn(max = 240.dp)
                    .clip(RoundedCornerShape(FathomRadius.card))
                    .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier),
            )
        }
    }
}
