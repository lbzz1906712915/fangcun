package com.lbzz.componentlibrary.docs

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.R
import com.lbzz.guard.components.DocArticle
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomSideNav
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 一份 md 文档（开发规范等）：正文来自 `/api/v1/documents/{id}`，页面只负责取数与排版。
 * 记忆板块复用同一页：传 `loader` 换取数来源（整篇记忆）、传 `meta` 在标题下补一行类型与更新时间。
 *
 * 标题位置按 [DocsLayout] 的统一口径：文档名只在页头出现一次，正文里与页名重复的一级标题
 * 不再渲染；副标题（[meta]）紧贴标题下方；正文从标题下 16dp 起，并和页头共用 [DocsPageColumn]
 * 的同一条左栏——把手形态下标题与正文一起让开把手，不会出现标题在把手右边、正文压在把手底下。
 *
 * 电脑上改了文件端上自己跟上：每 5 秒静默重取一次，内容没变不动界面；下拉刷新是手动口。
 * 大类切换交给 App 侧边栏；文档内部的标题跳转仍在页内：手机上右上角「目录」抽屉，
 * 平板直接把目录栏放在正文左侧。
 */
@Composable
fun MdDocScreen(
    id: String,
    title: String,
    base: String,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    anchor: String? = null,
    sectionOnly: Boolean = false,
    onOpenFull: (() -> Unit)? = null,
    /** 标题下的一行元信息（记忆的类型/作用域/更新时间）；空则不占位。 */
    meta: String? = null,
    /** 换掉正文取数：记忆板块传整篇记忆；不传就取 `documents/{id}`。 */
    loader: (suspend () -> String)? = null,
) {
    val compact = LocalConfiguration.current.screenWidthDp.dp < FathomBreakpoint.tablet

    var text by remember(id) { mutableStateOf<String?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshToken by remember { mutableStateOf(0) }
    var tocOpen by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    // 标题位置由 MarkdownView 排版时回报；目录里点一下按位置滚过去
    val offsets = remember { mutableStateMapOf<String, Int>() }

    // 取全文：默认取文档接口；记忆板块传 loader（一份记忆的整篇）
    suspend fun fetch(): String = loader?.invoke()
        ?: DocsApi.json("/api/v1/documents/${Uri.encode(id)}").optString("markdown")

    suspend fun load(force: Boolean) {
        if (!force && text != null) return
        runCatching { fetch() }
            .onSuccess {
                if (it.isBlank()) {
                    if (text == null) error = "这个板块还没有内容"
                } else {
                    text = it
                    error = null
                }
            }
            .onFailure { if (text == null) error = it.message ?: "读取失败" }
    }

    LaunchedEffect(id, base, refreshToken) {
        load(force = refreshToken > 0)
        refreshing = false
    }

    // 文档就是电脑上的 md 文件（记忆也一样）：轮询取全文，内容变了才换（相等赋值不会触发重组）
    LaunchedEffect(id, base) {
        while (true) {
            delay(5000)
            runCatching { fetch() }
                .onSuccess { if (it.isNotBlank() && it != text) { text = it; error = null } }
        }
    }

    val full = remember(text, base) { withBase(text.orEmpty(), base) }
    // 页头那行元信息：调用方给了就用（记忆列表），记忆详情从搜索直接进来时从 frontmatter 现取
    val metaLine = meta?.takeIf { it.isNotBlank() }
        ?: if (loader != null) memoryMetaFrom(text.orEmpty()) else null
    // 从搜索结果点进来：只摊开命中的那一段，不把整份文件摆出来；顶栏留「全文」入口。
    // 整份文档：页头已经显示文档名，正文首个同名一级标题去掉，避免同屏两个标题紧挨着。
    val body = remember(full, anchor, sectionOnly, title) {
        val shown = if (sectionOnly && anchor != null) sliceSection(full, anchor) ?: full else full
        if (sectionOnly) shown else dropPageTitle(shown, title)
    }
    val headings = remember(body, sectionOnly) { if (sectionOnly) emptyList() else docHeadings(body) }

    fun jump(heading: String) {
        val y = offsets[heading] ?: return
        tocOpen = false
        scope.launch { scroll.animateScrollTo(y) }
    }

    // 整份文档模式：从搜索结果点进来时滚到那一段（段页模式本来只显示这一段，不用滚）
    val anchorOffset = anchor?.takeIf { !sectionOnly }?.let { offsets[it] }
    LaunchedEffect(id, anchor, sectionOnly, anchorOffset) {
        scroll.scrollTo(anchorOffset ?: return@LaunchedEffect)
    }

    val page: @Composable () -> Unit = {
        DocsPageColumn(Modifier.fillMaxSize()) {
            DevTopBar(
                title = title,
                onMenu = onMenu,
                actions = {
                    if (sectionOnly && onOpenFull != null) {
                        Text(
                            text = "全文",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = FathomColors.Muted,
                            modifier = Modifier
                                .clickable { onOpenFull() }
                                .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
                        )
                    }
                    if (compact && headings.isNotEmpty()) {
                        FathomIconButton(
                            icon = painterResource(R.drawable.ic_list),
                            contentDescription = if (tocOpen) "收起目录" else "展开目录",
                            active = tocOpen,
                            onClick = { tocOpen = !tocOpen },
                            size = FathomButtonSize.Small,
                            shape = FathomButtonShape.Square,
                        )
                    }
                },
            )

            // 副标题只在页头正下方出现一行：类型 / 作用域 / 更新时间（文档页不传，不占位）
            if (!metaLine.isNullOrBlank()) DocsSubtitle(metaLine)

            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    text != null -> Column(
                        Modifier
                            .fillMaxSize()
                            .fathomOverflowFade(scroll)
                            .verticalScroll(scroll)
                            .padding(top = DocsLayout.headerToBody, bottom = FathomSpace.huge),
                    ) {
                        DocArticle(
                            markdown = body,
                            onHeadingOffset = { heading, y -> offsets[heading] = y },
                        )
                    }

                    error != null -> Text(
                        text = "文档读取失败：$error",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Red,
                        modifier = Modifier.padding(top = DocsLayout.headerToBody),
                    )

                    else -> LoadingBlock("正在读取文档…")
                }

                // 手机：右上角目录改成右侧边栏（与左侧 App 侧边栏同一套 FathomDrawer）
                if (compact) {
                    FathomDrawer(
                        visible = tocOpen && headings.isNotEmpty(),
                        onDismiss = { tocOpen = false },
                        side = FathomDrawerSide.End,
                        width = FathomDrawerWidth.of(LocalConfiguration.current.screenWidthDp.dp),
                        content = {
                            DocTocPane(
                                headings = headings,
                                onJump = { heading ->
                                    tocOpen = false
                                    jump(heading)
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                    )
                }
            }
        }
    }

    FathomPullRefresh(
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            refreshToken++
        },
        modifier = modifier.fillMaxSize(),
    ) {
        // 平板：目录常驻右栏（组件默认在左，这页要右侧）。把整页放进正文栏里，页头与正文才同一条竖线
        if (!compact && headings.isNotEmpty()) {
            FathomSideNav(
                side = FathomDrawerSide.End,
                width = 220.dp,
                nav = {
                    DocTocPane(
                        headings = headings,
                        onJump = { jump(it) },
                        modifier = Modifier.fillMaxSize(),
                    )
                },
                content = page,
            )
        } else {
            page()
        }
    }
}

/** 平板常驻目录：标题按层级缩进，点一下滚到对应段落。 */
@Composable
private fun DocTocPane(
    headings: List<String>,
    onJump: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
        contentPadding = PaddingValues(vertical = FathomSpace.xs),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
    ) {
        items(headings) { heading ->
            Text(
                text = heading,
                // 与正文同字号（DocArticle 正文本就是 bodyMedium），目录读起来才像正文的索引
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (heading.startsWith("# ")) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = FathomColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onJump(heading) }
                    .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
            )
        }
    }
}

/** md 里 1–3 级标题，按出现顺序；正文里没有标题时返回空表（不显示目录）。 */
private fun docHeadings(markdown: String): List<String> =
    markdown.lineSequence()
        .map { it.trim() }
        .filter { it.startsWith("#") }
        .mapNotNull { line ->
            val level = line.takeWhile { it == '#' }.length
            if (level !in 1..3) return@mapNotNull null
            val name = line.drop(level).trim()
            if (name.isEmpty()) null else name
        }
        .toList()

/**
 * 去掉文件开头与页名重复的一级标题：页头已经是这份文档的唯一标题位，
 * 正文再摆一遍就变成两行标题挤在一起。只处理开头这一处，正文中间的同名标题照常保留。
 */
private fun dropPageTitle(markdown: String, title: String): String {
    val lines = markdown.lines()
    var at = 0
    while (at < lines.size && lines[at].isBlank()) at++
    val line = lines.getOrNull(at)?.trim().orEmpty()
    if (!line.startsWith("# ")) return markdown
    if (line.removePrefix("# ").trim() != title.trim()) return markdown
    var end = at + 1
    while (end < lines.size && lines[end].isBlank()) end++
    return lines.subList(end, lines.size).joinToString("\n")
}

/**
 * 按标题名切出一段：从该标题行到下一个同级或更高级标题之前（含标题行本身）。
 * 段页只显示这一段；找不到标题（文件刚改过）返回 null，调用方退回全文。
 */
private fun sliceSection(markdown: String, heading: String): String? {
    val lines = markdown.lines()
    var start = -1
    var level = 0
    for ((index, raw) in lines.withIndex()) {
        val line = raw.trim()
        val depth = line.takeWhile { it == '#' }.length
        if (depth in 1..6 && line.drop(depth).trim() == heading) {
            start = index
            level = depth
            break
        }
    }
    if (start < 0) return null
    var end = lines.size
    for (index in start + 1 until lines.size) {
        val line = lines[index].trim()
        val depth = line.takeWhile { it == '#' }.length
        if (depth in 1..level) {
            end = index
            break
        }
    }
    return lines.subList(start, end).joinToString("\n").trimEnd()
}
