package com.lbzz.servicemanager.ui.feature.chat

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.servicemanager.ui.data.GuardApi
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 待发送附件（进程内单例）。
 *
 * 三个入口共用这一份，谁都不用自己复制一套上传流程：
 * - 聊天页加号（选文件/选图/拍照）走 [enqueue]；
 * - 系统分享面板「引用到聊天」走 [enqueue]（在 Activity 里，多选逐个排队）；
 * - 文件页拿电脑侧绝对路径直接 [add]（那条路径已经在电脑上，不用再传）。
 *
 * 字段都用 Compose 状态持有：上传回调在后台线程改状态，界面照样会重绘。
 */
class ChatAttachment(
    name: String,
    image: Boolean = false,
    macPath: String? = null,
    refUrl: String? = null,
) {
    private val serial: Long = nextSerial++

    val id: Long get() = serial

    var name by mutableStateOf(name)
    var image by mutableStateOf(image)
    var macPath by mutableStateOf(macPath)

    /** 模型/网页地址引用：不落手机文件、不上传，随消息把地址交给 AI。 */
    var refUrl by mutableStateOf(refUrl)
    var uploading by mutableStateOf(false)
    var err by mutableStateOf<String?>(null)

    /** 已上传成功或地址引用可直接随消息发出。 */
    val ready: Boolean get() = (macPath != null || refUrl != null) && err == null && !uploading

    private companion object {
        var nextSerial = 0L
    }
}

object ChatAttachments {
    /** 单次最多挂 8 个（旧版附件条按屏宽横滑，超过这个数没有意义）。 */
    const val MAX = 8

    val items = mutableStateListOf<ChatAttachment>()

    /**
     * 收一条手机上的文件：先挂「上传中」占位，再备料 → 查大小 → 流式传给守护，
     * 拿到电脑侧路径后这条就变成可发送状态。
     *
     * 聊天页加号与系统分享面板「引用到聊天」都走这里，两条链只维护这一份。
     * 回 `null` = 已经挂上（上传中或已就绪）；回非空 = 失败原因，调用方自己弹提示。
     *
     * [cleanup] 是拍照这类"自己造出来的临时源文件"：内容已经被 [ChatExtras.prepare] 复制成
     * 上传用的缓存件，这一份就没用了，备料一结束就删（无论成败）。
     */
    suspend fun enqueue(
        context: Context,
        uri: Uri,
        image: Boolean,
        cleanup: File? = null,
    ): String? {
        if (items.size >= MAX) {
            cleanup?.delete()
            return "最多 $MAX 个附件"
        }
        val item = ChatAttachment(
            name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "附件",
            image = image,
        )
        item.uploading = true
        items.add(item)
        try {
            val prepared = ChatExtras.prepare(context, uri, image)
            cleanup?.delete()
            val file = prepared.file
            if (ChatExtras.tooLarge(file)) {
                file.delete()
                item.err = "超过 128 MB"
                return "文件超过 128 MB 上传上限"
            }
            item.name = prepared.displayName
            item.image = prepared.looksImage
            return try {
                item.macPath = GuardApi.upload(ChatExtras.uploadName(prepared.displayName), file)
                item.err = null
                null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                item.err = e.message ?: "上传失败"
                "「${item.name}」上传失败：${item.err}"
            } finally {
                file.delete()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            items.remove(item)
            cleanup?.delete()
            throw e
        } catch (e: Exception) {
            // 失败的那条留在附件条上（带 ⨯ 可摘）：Toast 一闪就没了，
            // 用户事后要能看出是哪个文件没引用上、为什么。
            cleanup?.delete()
            item.err = e.message ?: "读不出来"
            return "附件读不出来：${item.err}"
        } finally {
            item.uploading = false
        }
    }
    /** 文件页「引用」入口：已有路径直接挂进来，重复路径不叠。 */
    fun add(macPath: String, name: String) {
        if (macPath.isBlank()) return
        if (items.any { it.macPath == macPath }) return
        if (items.size >= MAX) return
        items.add(
            ChatAttachment(
                name = name.ifBlank { macPath.substringAfterLast('/').ifBlank { "附件" } },
                // 引用来的图也要标「图」并可点开预览，类型按扩展名判（文件页不带 MIME）
                image = isImageName(macPath),
                macPath = macPath,
            ),
        )
    }

    /** 地址引用：模型/网页只带 URL，不下载到手机、不上传回 Mac。 */
    fun addUrl(url: String, name: String): String? {
        val clean = url.trim()
        if (clean.isEmpty()) return "引用地址为空"
        if (items.size >= MAX) return "最多 $MAX 个附件"
        if (items.any { it.refUrl == clean }) return null
        items.add(
            ChatAttachment(
                name = name.ifBlank { "模型引用" },
                image = false,
                macPath = null,
                refUrl = clean,
            ),
        )
        return null
    }

    /**
     * 聊天里长按「引用」一条消息：把原文写成本地 .txt 走同一条上传路，挂进待发附件条。
     *
     * 复用附件条而不是另开一条引用通道：用户下一句话带着它发出去，模型看到的就是
     * 这段原文；发送前后、上传进度、失败重选的整套行为都不用重写一遍。
     */
    suspend fun enqueueText(context: Context, text: String): String? {
        if (text.isBlank()) return "这条消息没有可引用的正文"
        if (items.size >= MAX) return "最多 $MAX 个附件"
        val name = "引用-" + SimpleDateFormat("MMdd-HHmmss", Locale.US).format(Date())
        val file = File(context.cacheDir, "quote-${System.currentTimeMillis()}.txt")
        try {
            file.writeText(text)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return "引用失败：${e.message ?: "写不出临时文件"}"
        }
        // 走同一条上传路：附件名用「引用-时间戳.txt」，落进消息就是 `[附件 引用-…]`
        val item = ChatAttachment(name = name, image = false, macPath = null)
        item.uploading = true
        items.add(item)
        return try {
            val path = GuardApi.upload(ChatExtras.uploadName(name), file)
            item.macPath = path
            item.err = null
            null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            item.err = e.message ?: "上传失败"
            "「${item.name}」引用失败：${item.err}"
        } finally {
            item.uploading = false
            file.delete()
        }
    }
    private val IMAGE_EXTS = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "ico", "tif", "tiff",
    )

    /** 按扩展名认图片：附件条、聊天正文图片、收件箱回包的纯路径共用这一份。 */
    fun isImageName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in IMAGE_EXTS

    fun remove(item: ChatAttachment) {
        items.remove(item)
    }

    fun removeAll(list: Collection<ChatAttachment>) {
        items.removeAll(list.toSet())
    }

    fun clear() {
        items.clear()
    }

    /** 还有附件在上传：发送前拦一下，避免消息先走、文件后到。 */
    val busyUploading: Boolean get() = items.any { it.uploading }

    /** 这一轮能带走的附件（失败项不参与发送，但留在条上让用户重选）。 */
    val readyItems: List<ChatAttachment> get() = items.filter { it.ready }
}
