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
/**
 * @param baseDir 裸文件名（`zh_male_x.mp3`）的所在目录：正文常把同目录下的一串产物按名字列出，
 *   名字本身不带路径，得靠同段正文里的目录补全；没有就传 null。
 */
@Composable
fun rememberLinkOpener(baseDir: String? = null): (String) -> Unit {
    val context = LocalContext.current
    val nav = LocalGuardNav.current
    return remember(context, nav, baseDir) { { url: String -> openLink(context, nav, url, baseDir) } }
}

fun openLink(context: Context, nav: GuardNavState, url: String, baseDir: String? = null) {
    val raw = url.trim()
    if (raw.isEmpty()) return

    val path = localFilePath(raw, baseDir)
    if (path != null) {
        // 标题用文件名：阅读页顶部就靠它分清楚在读哪个文件；目录取最后一级目录名
        val title = path.trimEnd('/').substringAfterLast('/').ifBlank { "文件" }
        nav.push(Route("reader:$path", title))
        return
    }

    if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
        openInBrowser(context, raw)
    }
}

/**
 * 站外链接一律开在「浏览器」App 自己的任务里。
 *
 * 两条硬要求（2026-11-17 用户报「浏览器跟方寸合并到一个应用里、切不回来」）：
 * - **指定包名 `com.lbzz.browser`**：方寸自己也声明了 `VIEW` + `http/https`
 *   （承接下载链接那一路），不点名就会弹「打开方式」，还可能落回方寸自己的下载条；
 * - **带 `FLAG_ACTIVITY_NEW_TASK`**：不带它，浏览器会挂进方寸的任务栈，最近任务只剩一张卡，
 *   看起来就是两个 App 合并了。浏览器有自己的 taskAffinity，NEW_TASK 落成独立任务；
 *   再点链接复用同一个任务、不叠新的。
 * 没装浏览器时退回任意能开链接的应用（带 `CATEGORY_BROWSABLE`，同样不会再落回方寸）。
 */
fun openInBrowser(context: Context, url: String) {
    val uri = Uri.parse(url)
    val named = Intent(Intent.ACTION_VIEW, uri)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .setPackage("com.lbzz.browser")
    // 没有浏览器可用时不要崩：链接点不开只是这一步失败，页面继续能用
    if (runCatching { context.startActivity(named) }.isSuccess) return
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, uri)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** `file:///abs`、`/api/v1/files/{content,raw}?path=/abs`、裸绝对路径、`~/…`、以及配了目录的裸文件名都还原成路径；别的返回 null。 */
private fun localFilePath(url: String, baseDir: String? = null): String? {
    val path = when {
        url.startsWith("file://", ignoreCase = true) -> Uri.parse(url).path
        url.startsWith("/api/v1/files/content?") || url.startsWith("/api/v1/files/raw?") ->
            Uri.parse(url).getQueryParameter("path")
        // 裸路径：正文里常直接写 `~/AI/output/x.md` 或 `/Users/mac/…`，守护侧会展开 `~`
        url.startsWith("/") || url.startsWith("~/") -> url
        // 不带目录的裸文件名：拼到同段正文里提到的目录下（components 只认带后缀的词才交过来）
        !url.contains('/') && baseDir != null -> baseDir.trimEnd('/') + "/" + url
        else -> null
    } ?: return null
    return path.takeIf { it.isNotBlank() }
}
