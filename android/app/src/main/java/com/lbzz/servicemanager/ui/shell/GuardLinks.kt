package com.lbzz.servicemanager.ui.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.lbzz.guard.components.isBareFileName

/**
 * 正文里的链接点开（聊天页与阅读页共用这一处）。
 *
 * 守护交付的正文里带三种链接：`[名称](file:///绝对路径)`、`/api/v1/files/content?path=…`
 * 接口地址、以及普通 `https://`。手机上点了必须有落点，不能只是染色文字：
 * 文件链接进阅读页（图片/音频/PDF/文档都由它分流），站外链接交给系统浏览器。
 *
 * 相对链接与页内锚点不做——文档站自己的左栏导航走 [MarkdownView] 的标题回调，不靠链接。
 *
 * @param names 正文里的裸文件名 → 绝对路径（[inlinePaths] 的结果）：正文常把同目录下的一串产物
 *   按名字列出，名字本身不带路径，得靠同段正文里的目录补全；没有就传空表。
 */
@Composable
fun rememberLinkOpener(names: Map<String, String> = emptyMap()): (String) -> Unit {
    val context = LocalContext.current
    val nav = LocalGuardNav.current
    return remember(context, nav, names) { { url: String -> openLink(context, nav, url, names) } }
}

fun openLink(context: Context, nav: GuardNavState, url: String, names: Map<String, String> = emptyMap()) {
    val raw = url.trim()
    if (raw.isEmpty()) return

    val path = localFilePath(raw, names)
    if (path != null) {
        // 标题用文件名：阅读页顶部就靠它分清楚在读哪个文件；目录取最后一级目录名
        val title = path.trimEnd('/').substringAfterLast('/').ifBlank { "文件" }
        nav.push(Route("reader:$path", title))
        return
    }

    if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
        openInBrowser(context, raw)
        return
    }
    // 其余形态（相对路径、或在同段正文里找不到目录的裸文件名）不落任何位置：
    // 正文给的落点本身不完整，跳到别处只会打开一个不存在的东西。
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

/**
 * 正文里的裸文件名 → 绝对路径（`zh_male_x.mp3` → `/Users/mac/AI/output/voice-try/zh_male_x.mp3`）。
 *
 * 回答常把同一目录下的产物按名字列一串，名字本身不带目录；落点取名字**前面最近**的那处路径
 * （目录直接用，文件取其上一层），前面没有才取后面最近的。一处都没有就不收这个名字——
 * 点了会打开一个不存在的文件，不如让它保持纯文字。
 * 接口路径（`/v1/`、`/api/`）不是文件，跳过。
 */
fun inlinePaths(text: String): Map<String, String> {
    val paths = PATH_TOKEN.findAll(text).mapNotNull { match ->
        val clean = match.value.trimEnd('.', ',', ':', ';', '，', '。', '；', '：', ')', '）', '>', '」', '】', '*', '`')
        if (clean.length < 4) return@mapNotNull null
        if (clean.startsWith("/v1/") || clean.startsWith("/api/")) return@mapNotNull null
        if ('?' in clean || '#' in clean) return@mapNotNull null
        val dir = if (clean.endsWith("/")) clean else clean.substringBeforeLast('/', "")
        if (dir.isEmpty()) null else match.range.first to dir
    }.toList()
    if (paths.isEmpty()) return emptyMap()
    val out = HashMap<String, String>()
    // 裸文件名按词识别：中文名也算（`早听.mp3`），所以不按 ASCII 词界切
    for (word in WORD_TOKEN.findAll(text)) {
        val name = word.value
        if (!isBareFileName(name)) continue
        val at = word.range.first
        val dir = paths.lastOrNull { it.first < at }?.second
            ?: paths.firstOrNull { it.first > at }?.second
            ?: continue
        out[name] = dir.trimEnd('/') + "/" + name
    }
    return out
}

/** 正文里的一个词：除空白与句读外的连续片段（名字两边的引号、顿号不算名字的一部分）。 */
private val WORD_TOKEN = Regex("[^\\s、，。；：;,!?\"'`（）()\\[\\]{}<>|*]+")

/** 路径词：`/a/b`、`~/a/b`、`./a/b`。 */
private val PATH_TOKEN = Regex("(?:~|\\.{0,2})?/\\S+")

/** `file:///abs`、`/api/v1/files/{content,raw}?path=/abs`、裸绝对路径、`~/…`、以及配了目录的裸文件名都还原成路径；别的返回 null。 */
private fun localFilePath(url: String, names: Map<String, String> = emptyMap()): String? {
    val path = when {
        url.startsWith("file://", ignoreCase = true) -> Uri.parse(url).path
        url.startsWith("/api/v1/files/content?") || url.startsWith("/api/v1/files/raw?") ->
            Uri.parse(url).getQueryParameter("path")
        // 裸路径：正文里常直接写 `~/AI/output/x.md` 或 `/Users/mac/…`，守护侧会展开 `~`
        url.startsWith("/") || url.startsWith("~/") -> url
        // 不带目录的裸文件名：按同段正文里的目录补成绝对路径（components 只认带后缀的词才交过来）
        else -> names[url]
    } ?: return null
    return path.takeIf { it.isNotBlank() }
}
