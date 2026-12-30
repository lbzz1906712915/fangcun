package com.lbzz.servicemanager.ui.shell

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.lbzz.guard.components.files.inlineFilePaths
import com.lbzz.guard.components.files.isHtmlFile
import com.lbzz.guard.components.files.openExternalLink
import com.lbzz.guard.components.files.openHtmlInBrowser
import com.lbzz.guard.components.files.resolveFileLink
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.launch

/**
 * 正文里的链接点开（聊天页用；阅读页在组件库的预览页里自己处理）。
 *
 * 守护交付的正文里带三种链接：`[名称](file:///绝对路径)`、`/api/v1/files/content?path=…`
 * 接口地址、以及普通 `https://`。手机上点了必须有落点，不能只是染色文字：
 * 文件链接进阅读页（图片/音频/PDF/文档都由它分流），站外链接交给浏览器。
 *
 * 判据与落点都在组件库里（[resolveFileLink] / [inlineFilePaths] / [openExternalLink]），
 * 这里只决定文件链接往哪个路由压。
 *
 * @param names 正文里的裸文件名 → 绝对路径（[inlinePaths] 的结果）：正文常把同目录下的一串产物
 *   按名字列出，名字本身不带路径，得靠同段正文里的目录补全；没有就传空表。
 */
@Composable
fun rememberLinkOpener(names: Map<String, String> = emptyMap()): (String) -> Unit {
    val context = LocalContext.current
    val nav = LocalGuardNav.current
    val scope = rememberCoroutineScope()
    return remember(context, nav, names, scope) { { url: String -> scope.launch { openLink(context, nav, url, names) } } }
}

suspend fun openLink(context: Context, nav: GuardNavState, url: String, names: Map<String, String> = emptyMap()) {
    val raw = url.trim()
    if (raw.isEmpty()) return

    val path = resolveFileLink(raw, names)
    if (path != null) {
        if (isHtmlFile(path)) {
            openHtmlFile(context, path)
            return
        }
        // 标题用文件名：阅读页顶部就靠它分清楚在读哪个文件；目录取最后一级目录名
        val title = path.trimEnd('/').substringAfterLast('/').ifBlank { "文件" }
        nav.push(Route("reader:$path", title))
        return
    }

    // 站外链接交给浏览器；其余形态（相对路径、找不到目录的裸文件名）不落任何位置
    openExternalLink(context, raw)
}

/** 本地 HTML 不经阅读页，直接甩给浏览器 App。 */
suspend fun openHtmlFile(context: Context, path: String) {
    openHtmlInBrowser(context, path, { GuardApi.activeBase() }, GuardApi.deviceId, GuardApi.authToken)
}

/** 站外链接的落点在组件库里统一，这里只是给聊天页留的入口。 */
fun openInBrowser(context: Context, url: String) = openExternalLink(context, url)

/** 正文里的裸文件名 → 绝对路径；判据在组件库，聊天页与阅读页同一套。 */
fun inlinePaths(text: String): Map<String, String> = inlineFilePaths(text)
