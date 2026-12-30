package com.lbzz.guard.components.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.lbzz.guard.components.isBareFileName
import java.net.URLEncoder

/**
 * 正文链接的落点：本地文件还原成路径，站外链接交给浏览器。
 *
 * 组件里只有这一份判据：阅读页与聊天页点链接走的是同一套，App 不要再各写一份。
 */

/**
 * 站外链接默认开在「浏览器」App 自己的任务里；B 站链接优先交已安装的哔哩派。
 *
 * 两条硬要求（2026-11-17 用户报「浏览器跟方寸合并到一个应用里、切不回来」）：
 * - **指定包名 `com.lbzz.browser`**：宿主自己也可能声明 `VIEW` + `http/https`，
 *   不点名就会弹「打开方式」，还可能落回宿主自己；
 * - **带 `FLAG_ACTIVITY_NEW_TASK`**：不带它，浏览器会挂进宿主的任务栈，最近任务只剩一张卡。
 *   浏览器有自己的 taskAffinity，NEW_TASK 落成独立任务；再点链接复用同一个任务、不叠新的。
 * B 站链接点名 `com.android.purebilibili`（哔哩派），没装或拉起失败再走浏览器。
 * 没装浏览器时退回任意能开链接的应用（带 `CATEGORY_BROWSABLE`，同样不会再落回宿主）。
 *
 * 非 http(s) 的形态不落任何位置：落点本身不完整，跳过去只会打开不存在的东西。
 */
private const val BILIBILI_APP = "com.android.purebilibili"

private val bilibiliHosts = setOf(
    "www.bilibili.com",
    "bilibili.com",
    "m.bilibili.com",
    "b23.tv",
    "live.bilibili.com",
    "space.bilibili.com",
    "t.bilibili.com",
    "search.bilibili.com",
    "music.bilibili.com",
)

private fun isBilibiliHost(host: String?): Boolean =
    host?.lowercase() in bilibiliHosts

private fun openInNamedApp(context: Context, uri: Uri, packageName: String): Boolean =
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, uri)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .setPackage(packageName),
        )
    }.isSuccess

fun openExternalLink(context: Context, url: String) {
    val raw = url.trim()
    if (!raw.startsWith("http://", ignoreCase = true) && !raw.startsWith("https://", ignoreCase = true)) return
    val uri = Uri.parse(raw)
    if (isBilibiliHost(uri.host) && openInNamedApp(context, uri, BILIBILI_APP)) return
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

/** 本地 HTML 文件不在应用内预览，交给「浏览器」App 打开。 */
fun isHtmlFile(path: String): Boolean {
    val clean = path.substringBefore('?').substringBefore('#').trimEnd('/', '\\')
    val name = clean.substringAfterLast('/').substringAfterLast('\\')
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext == "html" || ext == "htm"
}

/**
 * 本地 HTML 甩给「浏览器」App：守护的 preview 接口按 text/html 内联回原文，
 * WebView 拿到的是网页而不是附件下载。连不上守护时返回 false。
 */
suspend fun openHtmlInBrowser(
    context: Context,
    path: String,
    baseUrl: suspend () -> String?,
    deviceId: String,
    authToken: String = "",
): Boolean {
    val base = runCatching { baseUrl() }.getOrNull() ?: return false
    val url = "$base/api/v1/files/preview?path=" + URLEncoder.encode(path, "UTF-8") +
        "&device_id=" + URLEncoder.encode(deviceId, "UTF-8") +
        authToken.takeIf { it.isNotBlank() }?.let { "&token=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
    openExternalLink(context, url)
    return true
}

/** Windows 文件页「电脑」层：只列所有盘符，由 Windows 守护单独应答，不当作磁盘路径展开。 */
const val WINDOWS_DRIVES_PATH = "::drives"

/** Windows 盘符路径（`C:\…` / `C:/…`）或 UNC 路径：分流与切段都靠它，Mac 路径不受影响。 */
fun isWindowsPath(path: String): Boolean {
    if (path.startsWith("\\\\")) return true
    return path.length >= 2 && path[0].isLetter() && path[1] == ':' &&
        (path.length == 2 || path[2] == '\\' || path[2] == '/')
}

/** 取路径最后一段：Mac 认 `/`，Windows 额外认 `\`。 */
fun fileNameOf(path: String): String {
    val cleaned = path.trimEnd('/', '\\')
    val cut = maxOf(cleaned.lastIndexOf('/'), cleaned.lastIndexOf('\\'))
    return if (cut >= 0) cleaned.substring(cut + 1) else cleaned
}

/** 该路径当前用的分隔符：Windows 默认反斜杠，已有正斜杠且无反斜杠时沿用正斜杠。 */
fun pathSeparatorOf(path: String): String =
    if (isWindowsPath(path) && (path.contains('\\') || !path.contains('/'))) "\\" else "/"

/** 上一级目录；Windows 盘根下一级回 `C:\`。 */
fun parentPathOf(path: String): String {
    val cleaned = path.trimEnd('/', '\\')
    val cut = maxOf(cleaned.lastIndexOf('/'), cleaned.lastIndexOf('\\'))
    if (cut < 0) return ""
    if (isWindowsPath(cleaned) && cut == 2) return cleaned.substring(0, 3)
    return if (cut == 0 && cleaned.startsWith("/")) "/" else cleaned.substring(0, cut)
}

/**
 * 正文里的裸文件名 → 绝对路径（`zh_male_x.mp3` → `/Users/mac/Project/output/voice-try/zh_male_x.mp3`）。
 *
 * 回答常把同一目录下的产物按名字列一串，名字本身不带目录；落点取名字**前面最近**的那处路径
 * （目录直接用，文件取其上一层），前面没有才取后面最近的。一处都没有就不收这个名字——
 * 点了会打开一个不存在的文件，不如让它保持纯文字。
 * 接口路径（`/v1/`、`/api/`）不是文件，跳过。
 */
fun inlineFilePaths(text: String): Map<String, String> {
    val unixPaths = PATH_TOKEN.findAll(text).mapNotNull { match ->
        val clean = match.value.trimEnd('.', ',', ':', ';', '，', '。', '；', '：', ')', '）', '>', '」', '】', '*', '`')
        if (clean.length < 4) return@mapNotNull null
        if (clean.startsWith("/v1/") || clean.startsWith("/api/")) return@mapNotNull null
        if ('?' in clean || '#' in clean) return@mapNotNull null
        val dir = if (clean.endsWith("/")) clean else clean.substringBeforeLast('/', "")
        if (dir.isEmpty()) null else match.range.first to dir
    }.toList()
    // Windows 绝对路径（`C:\dir\file`）：按自身分隔符取目录，Mac 仍走上面的 `/` 口径。
    val winPaths = WIN_PATH_TOKEN.findAll(text).mapNotNull { match ->
        val clean = match.value.trimEnd('.', ',', ':', ';', '，', '。', '；', '：', ')', '）', '>', '」', '】', '*', '`')
        if (clean.length < 4 || ('?' in clean || '#' in clean)) return@mapNotNull null
        val dir = if (clean.endsWith("\\") || clean.endsWith("/")) clean else {
            val cut = maxOf(clean.lastIndexOf('\\'), clean.lastIndexOf('/'))
            if (cut <= 2) "" else clean.substring(0, cut)
        }
        if (dir.isEmpty()) null else match.range.first to dir
    }.toList()
    val paths = (unixPaths + winPaths).sortedBy { it.first }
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
        out[name] = dir.trimEnd('/', '\\') + pathSeparatorOf(dir) + name
    }
    return out
}

/**
 * `file:///abs`、`/api/v1/files/{content,raw}?path=/abs`、裸绝对路径、`~/…`、
 * 以及配了目录的裸文件名都还原成路径；别的返回 null。
 */
fun resolveFileLink(url: String, names: Map<String, String> = emptyMap()): String? {
    val path = when {
        url.startsWith("file://", ignoreCase = true) -> {
            val raw = Uri.parse(url).path.orEmpty()
            // file:///C:/… 解析后带前导 /，还原成 Windows 盘符路径
            if (raw.length >= 3 && raw[0] == '/' && raw[1].isLetter() && raw[2] == ':') raw.substring(1) else raw
        }
        url.startsWith("/api/v1/files/content?") || url.startsWith("/api/v1/files/raw?") ->
            Uri.parse(url).getQueryParameter("path")
        // 裸路径：正文里常直接写 `~/Project/output/x.md` 或 `/Users/mac/…`，守护侧会展开 `~`
        url.startsWith("/") || url.startsWith("~/") -> url
        // Windows 盘符路径（`C:\…` / `C:/…`）
        isWindowsPath(url) -> url
        // 不带目录的裸文件名：按同段正文里的目录补成绝对路径（组件只认带后缀的词才交过来）
        else -> names[url]
    } ?: return null
    return path.takeIf { it.isNotBlank() }
}

/** 正文里的一个词：除空白与句读外的连续片段（名字两边的引号、顿号不算名字的一部分）。 */
private val WORD_TOKEN = Regex("[^\\s、，。；：;,!?\"'`（）()\\[\\]{}<>|*]+")

/** 路径词：`/a/b`、`~/a/b`、`./a/b`。 */
private val PATH_TOKEN = Regex("(?:~|\\.{0,2})?/\\S+")

/** Windows 绝对路径词：`C:\\a\\b` 或 `C:/a/b`。 */
private val WIN_PATH_TOKEN = Regex("[A-Za-z]:[\\\\/][^\\s、，。；：;,!?\"'`（）()\\[\\]{}<>|*]+")
