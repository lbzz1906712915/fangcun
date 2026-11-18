package com.lbzz.servicemanager.ui.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 待发送附件（进程内单例）。
 *
 * 聊天页的加号上传与文件页的「引用」共用这一份：
 * - 聊天页自己 add（先挂 uploading，上传完补 macPath）；
 * - 文件页拿电脑侧绝对路径直接 [add]。
 *
 * 字段都用 Compose 状态持有：上传回调在后台线程改状态，界面照样会重绘。
 */
class ChatAttachment(
    name: String,
    image: Boolean = false,
    macPath: String? = null,
) {
    private val serial: Long = nextSerial++

    val id: Long get() = serial

    var name by mutableStateOf(name)
    var image by mutableStateOf(image)
    var macPath by mutableStateOf(macPath)
    var uploading by mutableStateOf(false)
    var err by mutableStateOf<String?>(null)

    /** 已上传成功、可随消息发出。 */
    val ready: Boolean get() = macPath != null && err == null && !uploading

    private companion object {
        var nextSerial = 0L
    }
}

object ChatAttachments {
    /** 单次最多挂 8 个（旧版附件条按屏宽横滑，超过这个数没有意义）。 */
    const val MAX = 8

    val items = mutableStateListOf<ChatAttachment>()

    /** 文件页「引用」入口：已有路径直接挂进来，重复路径不叠。 */
    fun add(macPath: String, name: String) {
        if (macPath.isBlank()) return
        if (items.any { it.macPath == macPath }) return
        if (items.size >= MAX) return
        items.add(
            ChatAttachment(
                name = name.ifBlank { macPath.substringAfterLast('/').ifBlank { "附件" } },
                // 引用来的图也要标「图」并可点开预览，类型按扩展名判（文件页不带 MIME）
                image = looksImagePath(macPath),
                macPath = macPath,
            ),
        )
    }

    private fun looksImagePath(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase() in
            setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "ico", "tif", "tiff")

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
