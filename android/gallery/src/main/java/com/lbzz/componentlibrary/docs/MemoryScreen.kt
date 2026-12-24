package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.R
import com.lbzz.guard.components.FathomBackdrop
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomSideNav
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.fathomBackdropSource
import com.lbzz.guard.components.fathomSidebarSwipe
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.runCatchingCancellable
import kotlinx.coroutines.launch
import org.json.JSONArray

/** 记忆根里的一篇（`/api/v1/memory?kind=index` 的 docs[] 去掉正文后的元数据）。 */
internal data class MemoryEntry(
    val file: String,
    val name: String,
    val description: String,
    val type: String,
    val updated: String,
    /** 大分类：README.md 登记簿里的 `##` 分组名，未登记为空串。 */
    val group: String = "",
) {
    /** 列表次行：类型 + 更新时间（大分类已经由分组表头交代，这里不重复）。 */
    val meta: String
        get() = listOf(memoryTypeLabel(type), updated.takeIf { it.isNotBlank() }?.let { "更新 $it" })
            .filterNotNull()
            .joinToString(" · ")
}

/** 一次 index 回包：条目 + 大分类顺序（顺序以 README.md 为准，不在这边另编一套）。 */
internal data class MemoryCatalog(
    val entries: List<MemoryEntry>,
    val groups: List<String>,
)

/** 大分类缺失时的兜底顺序：与 README 六组一致。 */
private val FallbackGroups = listOf(
    "用户与协作方式",
    "执行纪律",
    "工程项目",
    "投资决策",
    "备考",
    "登记流水",
)

/** 服务端 type 的中文短标签（只做列表次行，不承担大分类）。 */
private val TypeLabels = mapOf(
    "feedback" to "纪律",
    "project" to "项目",
    "reference" to "参考",
    "user" to "偏好",
    "note" to "笔记",
)

/** 服务端 type 的中文标签；未登记的类型原样显示，不丢内容。 */
internal fun memoryTypeLabel(type: String): String = TypeLabels[type] ?: type

/**
 * 从正文 frontmatter 里读一行元信息（类型 · 作用域 · 更新时间）。
 *
 * 记忆详情可能从别处直接进来、列表页没被打开过、手上没有元数据，这一行只能现场从
 * 正文头部取；取不到就返回 null，页头不占位。
 */
internal fun memoryMetaFrom(markdown: String): String? {
    if (!markdown.startsWith("---")) return null
    val end = markdown.indexOf("\n---", startIndex = 3)
    if (end < 0) return null
    val fields = HashMap<String, String>()
    markdown.substring(3, end).lineSequence().forEach { line ->
        val at = line.indexOf(':')
        if (at > 0) fields[line.take(at).trim()] = line.substring(at + 1).trim()
    }
    val parts = listOfNotNull(
        fields["type"]?.takeIf { it.isNotBlank() }?.let { memoryTypeLabel(it) },
        fields["scope"]?.takeIf { it.isNotBlank() }?.let { "作用域 $it" },
        fields["updated"]?.takeIf { it.isNotBlank() }?.let { "更新 $it" },
    )
    return parts.joinToString(" · ").takeIf { it.isNotBlank() }
}

/**
 * 「记忆」板块：只看不改。
 *
 * 一次拉 `kind=index` 的全目录（服务端已给名字、摘要、类型、更新时间与大分类），按大分类分组摆出来；
 * 右上角是分类导航（手机抽屉、平板常驻右栏，与文档页同一套），点一下跳到那一组。
 * 点一条进整篇（复用 [MdDocScreen] 的渲染与目录）。
 * 这里不放搜索框：找记忆就顺着分类翻，App 不再提供全局搜索（2026-11-26 用户定）。
 */
@Composable
internal fun MemoryScreen(
    base: String,
    onBack: () -> Unit,
    onOpen: (MemoryEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalConfiguration.current.screenWidthDp.dp < FathomBreakpoint.tablet
    var catalog by remember { mutableStateOf<MemoryCatalog?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf(0) }
    var tocOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(base, token) {
        runCatchingCancellable { parseMemory(DocsApi.memoryIndex()) }
            .onSuccess {
                catalog = it
                error = null
            }
            .onFailure { if (catalog == null) error = it.message ?: "读取失败" }
        refreshing = false
    }

    // 导航与列表用同一份分组结果：分类、篇数、表头在列表里的下标（点一下滚到那一组）
    val sections = remember(catalog) { memorySections(catalog) }

    fun jump(group: String) {
        val index = sections.firstOrNull { it.group == group }?.index ?: return
        tocOpen = false
        scope.launch { listState.animateScrollToItem(index) }
    }

    val page: @Composable () -> Unit = {
        DocsPageScaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = { backdrop, onHeightChanged ->
                DevTopBar(
                    title = "记忆",
                    onBack = onBack,
                    backdrop = backdrop,
                    onHeightChanged = onHeightChanged,
                    actions = {
                        // 平板上分类栏常驻，页头不再给入口；手机走右上角抽屉
                        if (compact && sections.isNotEmpty()) {
                            FathomIconButton(
                                icon = painterResource(R.drawable.ic_list),
                                contentDescription = if (tocOpen) "收起分类" else "展开分类",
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
                error != null && catalog == null -> Text(
                    text = "记忆读取失败：$error",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Red,
                    modifier = Modifier.padding(top = topInset + DocsLayout.headerToBody),
                )

                catalog == null -> LoadingBlock("正在读取记忆…")

                catalog?.entries.isNullOrEmpty() -> Text(
                    text = "记忆目录是空的",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Muted,
                    modifier = Modifier.padding(top = topInset + DocsLayout.headerToBody),
                )

                else -> MemoryList(
                    sections = sections,
                    listState = listState,
                    onOpen = onOpen,
                    topInset = topInset,
                    backdrop = backdrop,
                )
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        FathomPullRefresh(
            refreshing = refreshing,
            onRefresh = {
                refreshing = true
                token++
            },
            // 手机档：往左划拉出右侧分类，往右划推回去（全 App 同一口径）。没有左栏：右划交给外层。
            modifier = Modifier
                .fillMaxSize()
                .fathomSidebarSwipe(
                    startOpen = false,
                    endOpen = tocOpen && sections.isNotEmpty(),
                    onOpenEnd = { tocOpen = true },
                    onClose = { tocOpen = false },
                    enabled = compact && sections.isNotEmpty(),
                ),
        ) {
            // 平板：分类栏常驻右栏。整页放进正文栏，页头与列表才是同一条左栏
            if (!compact && sections.isNotEmpty()) {
                FathomSideNav(
                    side = FathomDrawerSide.End,
                    width = 220.dp,
                    nav = {
                        MemoryGroupNav(
                            sections = sections,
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
        // 手机：分类是与 App 侧栏同一套的浮层侧栏，通高贴边、盖住顶栏。
        // 它挂在整页最外层（下拉刷新之外），不缩在正文栏里，否则右边空一截、上面被页头压住
        if (compact) {
            DocsPageSidePanel(
                visible = tocOpen && sections.isNotEmpty(),
                onDismiss = { tocOpen = false },
                panel = {
                    MemoryGroupNav(
                        sections = sections,
                        onJump = { jump(it) },
                        modifier = Modifier.fillMaxSize(),
                    )
                },
            )
        }
    }
}

/** 一个分类在列表里的位置：分类名、篇数、表头那条 item 的下标。 */
private data class MemorySection(
    val group: String,
    val entries: List<MemoryEntry>,
    val index: Int,
) {
    val count: Int get() = entries.size
}

/**
 * 分类与列表位置一起算：列表是扁平的「表头 + 若干条」，这里把每组的表头下标标出来，
 * 导航点一下直接滚到那一组，不用按像素估算。
 */
private fun memorySections(catalog: MemoryCatalog?): List<MemorySection> {
    val entries = catalog?.entries.orEmpty()
    if (entries.isEmpty()) return emptyList()
    val groups = entries.groupBy { it.group }
    // 大分类顺序以 README.md 为准（服务端给），登记簿改了顺序列表与导航一起变
    val known = (catalog?.groups.orEmpty().ifEmpty { FallbackGroups }).filter { groups.containsKey(it) }
    val unknown = groups.keys.filter { it.isNotBlank() && it !in known }.sorted()
    val out = ArrayList<MemorySection>(known.size + unknown.size + 1)
    var index = 0
    (known + unknown).forEach { group ->
        val list = groups[group].orEmpty()
        out.add(MemorySection(group, list, index))
        index += list.size + 1
    }
    val ungrouped = groups[""].orEmpty()
    if (ungrouped.isNotEmpty()) out.add(MemorySection("未归类", ungrouped, index))
    return out
}

/** 分类列表本体：按分类摆表头与条目。横向栏由页面 [DocsPageColumn] 统一给。 */
@Composable
private fun MemoryList(
    sections: List<MemorySection>,
    listState: LazyListState,
    onOpen: (MemoryEntry) -> Unit,
    topInset: Dp,
    backdrop: FathomBackdrop?,
) {
    // 条目按分类重新取一份：sections 只带名字与篇数，具体条目仍在调用方那份目录里
    FathomSubPageList(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .fathomOverflowFade(listState)
            .then(if (backdrop != null) Modifier.fathomBackdropSource(backdrop) else Modifier),
        contentPadding = PaddingValues(
            top = topInset + DocsLayout.headerToBody,
            bottom = FathomSpace.huge,
        ),
    ) {
        sections.forEach { section ->
            item(key = "g:${section.group}") { GroupTitle(section.group, section.count) }
            items(section.entries, key = { "m:${it.file}" }) { entry ->
                MemoryRow(entry) { onOpen(entry) }
            }
        }
    }
}

/** 分类导航：每行「名字 + 篇数」，点一下滚到那一组（结构同文档页的目录）。 */
@Composable
private fun MemoryGroupNav(
    sections: List<MemorySection>,
    onJump: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
        contentPadding = PaddingValues(vertical = FathomSpace.xs),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
    ) {
        items(sections, key = { "nav:${it.group}" }) { section ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onJump(section.group) }
                    .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = section.group,
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = section.count.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                    color = FathomColors.MutedDim,
                )
            }
        }
    }
}

/** 分组表头：类型 + 篇数。 */
@Composable
private fun GroupTitle(label: String, count: Int) {
    Text(
        text = "$label · $count",
        style = MaterialTheme.typography.labelSmall,
        color = FathomColors.FgSoft,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = FathomSpace.sm, bottom = FathomSpace.xxs),
    )
}

/** 一篇记忆：名字 + 一句话摘要 + 类型与更新时间。整行可点。 */
@Composable
private fun MemoryRow(entry: MemoryEntry, onClick: () -> Unit) {
    FathomCard(onClick = onClick) {
        Column(Modifier.fillMaxWidth().padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md)) {
            Text(
                text = entry.name.ifBlank { entry.file },
                style = MaterialTheme.typography.titleSmall,
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.description.isNotBlank()) {
                Text(
                    text = entry.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = FathomSpace.xxs),
                )
            }
            Text(
                text = entry.meta,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = FathomSpace.xxs),
            )
        }
    }
}

/**
 * 服务端 index 回包 → 条目与大分类顺序。
 *
 * README 是登记簿不是记忆本体，不摆进列表；`layer=archive` 的历史归档也不列（与检索口径一致）。
 * 大分类由服务端按 README.md 的 `##` 分组建好，这里只读不改。
 */
internal fun parseMemory(root: org.json.JSONObject): MemoryCatalog {
    val arr: JSONArray = root.optJSONArray("docs") ?: JSONArray()
    val out = ArrayList<MemoryEntry>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val file = item.optString("file").trim()
        if (file.isEmpty() || file == "README.md" || file.startsWith("archive/")) continue
        // 归档改的是 frontmatter 的 layer，不是路径；按 layer 过滤才不会把归档篇当现行记忆列出
        if (item.optString("layer").trim() == "archive") continue
        out.add(
            MemoryEntry(
                file = file,
                name = item.optString("name").trim().ifEmpty { file.removeSuffix(".md") },
                description = item.optString("description").trim(),
                type = item.optString("type").trim().ifEmpty { "note" },
                updated = item.optString("updated").trim(),
                group = item.optString("group").trim(),
            ),
        )
    }
    val groupsArr = root.optJSONArray("groups") ?: JSONArray()
    val order = ArrayList<String>(groupsArr.length())
    for (i in 0 until groupsArr.length()) {
        val name = groupsArr.optString(i).trim()
        if (name.isNotEmpty()) order.add(name)
    }
    return MemoryCatalog(out, order)
}
