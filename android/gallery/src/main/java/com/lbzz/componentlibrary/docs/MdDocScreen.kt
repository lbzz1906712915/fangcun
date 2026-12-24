package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomSideNav
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.fathomBackdropSource
import com.lbzz.guard.components.fathomSidebarSwipe
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.runCatchingCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 一篇长文（记忆整篇）：正文由调用方给的 [loader] 取，页面只负责取数与排版；
 * 传 `meta` 在标题下补一行类型与更新时间（记忆的类型/作用域/更新时间）。
 * 2026-12-03 起规范类文档不再进 App：做法与界面口径在技能 `dev-docs` 里，这页只剩记忆。
 *
 * 标题位置按 [DocsLayout] 的统一口径：文档名只在页头出现一次，正文里与页名重复的一级标题
 * 不再渲染；副标题（[meta]）紧贴标题下方；正文从标题下 16dp 起，并和页头共用 [DocsPageColumn]
 * 的同一条左栏——把手形态下标题与正文一起让开把手，不会出现标题在把手右边、正文压在把手底下。
 *
 * 电脑上改了文件端上自己跟上：每 5 秒静默重取一次，内容没变不动界面；下拉刷新是手动口。
 * 大类切换交给首页卡片；长文内部的标题跳转在页内：手机上右上角「目录」抽屉，
 * 平板直接把目录栏放在正文左侧。
 */
@Composable
fun MdDocScreen(
    id: String,
    title: String,
    base: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** 标题下的一行元信息（记忆的类型/作用域/更新时间）；空则不占位。 */
    meta: String? = null,
    /** 正文取数：记忆板块传整篇记忆。 */
    loader: suspend () -> String,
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

    // 取全文：调用方给 loader（现在只有记忆整篇这一种）
    suspend fun fetch(): String = loader()

    suspend fun load(force: Boolean) {
        if (!force && text != null) return
        runCatchingCancellable { fetch() }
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

    // 正文就是电脑上的 md 文件：轮询取全文，内容变了才换（相等赋值不会触发重组）
    LaunchedEffect(id, base) {
        while (true) {
            delay(5000)
            runCatchingCancellable { fetch() }
                .onSuccess { if (it.isNotBlank() && it != text) { text = it; error = null } }
        }
    }

    val full = remember(text, base) { withBase(text.orEmpty(), base) }
    // 页头那行元信息：调用方给了就用，没给就从 frontmatter 现取
    val metaLine = meta?.takeIf { it.isNotBlank() } ?: memoryMetaFrom(text.orEmpty())
    // 整份文档：页头已经显示文档名，正文首个同名一级标题去掉，避免同屏两个标题紧挨着。
    val body = remember(full, title) { dropPageTitle(full, title) }
    val headings = remember(body) { docHeadings(body) }

    fun jump(heading: String) {
        val y = offsets[heading] ?: return
        tocOpen = false
        scope.launch { scroll.animateScrollTo(y) }
    }

    val page: @Composable () -> Unit = {
        DocsPageScaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = { backdrop, onHeightChanged ->
                DevTopBar(
                    title = title,
                    onBack = onBack,
                    backdrop = backdrop,
                    onHeightChanged = onHeightChanged,
                    actions = {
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
            },
        ) { topInset, backdrop ->
            when {
                text != null -> Column(
                    Modifier
                        .fillMaxSize()
                        .fathomOverflowFade(scroll)
                        .verticalScroll(scroll)
                        .then(if (backdrop != null) Modifier.fathomBackdropSource(backdrop) else Modifier)
                        .padding(bottom = FathomSpace.huge),
                ) {
                    Spacer(Modifier.height(topInset))
                    // 副标题只在页头正下方出现一行：类型 / 作用域 / 更新时间（没有就不占位）
                    if (!metaLine.isNullOrBlank()) DocsSubtitle(metaLine)
                    Spacer(Modifier.height(DocsLayout.headerToBody))
                    DocArticle(
                        markdown = body,
                        onHeadingOffset = { heading, y -> offsets[heading] = y },
                    )
                }

                error != null -> Text(
                    text = "读取失败：$error",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Red,
                    modifier = Modifier.padding(top = topInset + DocsLayout.headerToBody),
                )

                else -> LoadingBlock("正在读取内容…")
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        FathomPullRefresh(
            refreshing = refreshing,
            onRefresh = {
                refreshing = true
                refreshToken++
            },
            // 手机档：往左划拉出右侧目录，往右划推回去（全 App 同一口径）。没有左栏：右划交给外层。
            modifier = Modifier
                .fillMaxSize()
                .fathomSidebarSwipe(
                    startOpen = false,
                    endOpen = tocOpen && headings.isNotEmpty(),
                    onOpenEnd = { tocOpen = true },
                    onClose = { tocOpen = false },
                    enabled = compact && headings.isNotEmpty(),
                ),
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
        // 手机：目录是与 App 侧栏同一套的浮层侧栏，通高贴边、盖住顶栏。
        // 它挂在整页最外层（下拉刷新之外），不缩在正文栏里，否则右边空一截、上面被页头压住
        if (compact) {
            DocsPageSidePanel(
                visible = tocOpen && headings.isNotEmpty(),
                onDismiss = { tocOpen = false },
                panel = {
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
 * 去掉文件开头与页名重复的一级标题：页头已经是这份内容的唯一标题位，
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
