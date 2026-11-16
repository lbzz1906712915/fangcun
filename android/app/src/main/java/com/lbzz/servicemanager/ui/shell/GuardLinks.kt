package com.lbzz.servicemanager.ui.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * 正文里的链接点开（聊天页与阅读页共用这一处）。
 *
 * 守护交付的正文里带三种链接：`[名称](file:///绝对路径)`、`/api/v1/files/content?path=…`
 * 接口地址、以及普通 `https://`。手机上点了必须有落点，不能只是染色文字：
 * 文件链接进阅读页（图片/音频/PDF/文档都由它分流），站外链接交给系统浏览器。
 *
 * 相对链接与页内锚点不做——文档站自己的左栏导航走 [MarkdownView] 的标题回调，不靠链接。
 */
@Composable
fun rememberLinkOpener(): (String) -> Unit {
    val context = LocalContext.current
    val nav = LocalGuardNav.current
    return remember(context, nav) { { url: String -> openLink(context, nav, url) } }
}

fun openLink(context: Context, nav: GuardNavState, url: String) {
    val raw = url.trim()
    if (raw.isEmpty()) return

    val path = localFilePath(raw)
    if (path != null) {
        // 标题用文件名：阅读页顶部就靠它分清楚在读哪个文件
        nav.push(Route("reader:$path", path.substringAfterLast('/').ifBlank { "文件" }))
        return
    }

    if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
        // 没有浏览器可用时不要崩：链接点不开只是这一步失败，聊天页继续能用
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(raw))) }
    }
}

/** `file:///abs`、`/api/v1/files/{content,raw}?path=/abs`、裸绝对路径、`~/…` 都还原成路径；别的返回 null。 */
private fun localFilePath(url: String): String? {
    val path = when {
        url.startsWith("file://", ignoreCase = true) -> Uri.parse(url).path
        url.startsWith("/api/v1/files/content?") || url.startsWith("/api/v1/files/raw?") ->
            Uri.parse(url).getQueryParameter("path")
        // 裸路径：正文里常直接写 `~/AI/output/x.md` 或 `/Users/mac/…`，守护侧会展开 `~`
        url.startsWith("/") || url.startsWith("~/") -> url
        else -> null
    } ?: return null
    return path.takeIf { it.isNotBlank() }
}
