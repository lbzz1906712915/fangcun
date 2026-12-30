package com.lbzz.fangcun.plugin.memory

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.guard.plugin.FangcunToolCard
import com.lbzz.guard.plugin.ModuleHost
import com.lbzz.guard.plugin.ToolCardSpec
import com.lbzz.guard.plugin.collectLinesWithRetry
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPageHint
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.MarkdownView
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 记忆根里的一篇（`/api/v1/memory?kind=index` 的 docs[] 去掉正文后的元数据）。 */
internal data class MemoryEntry(
    val file: String,
    val name: String,
    val description: String,
    val type: String,
    val updated: String,
    val created: String = "",
    /** 大分类：README.md 登记簿里的 `##` 分组名，未登记为空串。 */
    val group: String = "",
) {
    val meta: String
        get() = listOf(memoryTypeLabel(type), updated.takeIf { it.isNotBlank() }?.let { "更新 $it" })
            .filterNotNull()
            .joinToString(" · ")
}

internal data class MemoryCatalog(
    val entries: List<MemoryEntry>,
    val groups: List<String>,
)

private val FallbackGroups = listOf(
    "用户与协作方式",
    "执行纪律",
    "工程项目",
    "投资决策",
    "备考",
    "登记流水",
)

private val TypeLabels = mapOf(
    "feedback" to "纪律",
    "project" to "项目",
    "reference" to "参考",
    "user" to "偏好",
    "note" to "笔记",
)

internal fun memoryTypeLabel(type: String): String = TypeLabels[type] ?: type

internal fun parseMemory(root: JSONObject): MemoryCatalog {
    val arr: JSONArray = root.optJSONArray("docs") ?: JSONArray()
    val out = ArrayList<MemoryEntry>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val file = item.optString("file").trim()
        if (file.isEmpty() || file == "README.md" || file.startsWith("archive/")) continue
        if (item.optString("layer").trim() == "archive") continue
        out.add(
            MemoryEntry(
                file = file,
                name = item.optString("name").trim().ifEmpty { file.removeSuffix(".md") },
                description = item.optString("description").trim(),
                type = item.optString("type").trim().ifEmpty { "note" },
                updated = item.optString("updated").trim(),
                created = item.optString("created").trim(),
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

private data class MemorySection(
    val group: String,
    val entries: List<MemoryEntry>,
    val index: Int,
) {
    val count: Int get() = entries.size
}

private fun memorySections(catalog: MemoryCatalog?): List<MemorySection> {
    val entries = catalog?.entries.orEmpty()
    if (entries.isEmpty()) return emptyList()
    val groups = entries.groupBy { it.group }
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

/** 记忆板块：只看不改，按分类摆出来，点一条进整篇。 */
class MemoryModule : FangcunModule, FangcunToolCard {
    @Composable
    override fun Content(host: ModuleHost, onBack: () -> Unit) {
        MemoryScreen(host, onBack)
    }

    @Composable
    override fun ToolCard(host: ModuleHost): ToolCardSpec {
        val spec by produceState(
            initialValue = ToolCardSpec("记忆", "记忆", icon = "memory"),
            host,
        ) {
            value = try {
                val catalog = parseMemory(host.json("/api/v1/memory?kind=index"))
                val latestDay = catalog.entries.maxOfOrNull { it.created }.orEmpty()
                val recentlyAdded = if (latestDay.isBlank()) {
                    0
                } else {
                    catalog.entries.count { it.created == latestDay }
                }
                ToolCardSpec(
                    title = "记忆",
                    description = if (recentlyAdded > 0) "最近添加 $recentlyAdded 条" else "暂无记忆",
                    value = catalog.entries.size.toString(),
                    unit = "条",
                    icon = "memory",
                )
            } catch (e: Exception) {
                ToolCardSpec("记忆", "读取失败", value = "--", warn = true, icon = "memory")
            }
        }
        return spec
    }
}

private val MemoryListIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "list",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        fun dot(x: Float, y: Float) {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(x, y)
                lineTo(x + 0.01f, y)
            }
        }
        dot(3f, 6f)
        dot(3f, 12f)
        dot(3f, 18f)
        listOf(6f, 12f, 18f).forEach { y ->
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(8f, y)
                lineTo(21f, y)
            }
        }
    }.build()
}

@Composable
fun MemoryScreen(
    host: ModuleHost,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    var catalog by remember { mutableStateOf<MemoryCatalog?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var tocOpen by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<MemoryEntry?>(null) }
    var kept by remember { mutableStateOf<MemoryEntry?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val width = FathomDrawerWidth.of(LocalConfiguration.current.screenWidthDp.dp)

    suspend fun load() {
        runCatching { parseMemory(host.json("/api/v1/memory?kind=index")) }
            .onSuccess { catalog = it; error = null }
            .onFailure { if (catalog == null) error = it.message ?: "读取失败" }
        refreshing = false
    }

    LaunchedEffect(Unit) { load() }
    LaunchedEffect(opened) { if (opened != null) kept = opened }

    val sections = remember(catalog) { memorySections(catalog) }

    fun jump(group: String) {
        val index = sections.firstOrNull { it.group == group }?.index ?: return
        tocOpen = false
        scope.launch { listState.animateScrollToItem(index) }
    }

    Box(modifier.fillMaxSize()) {
        FathomSubPage(
            title = "记忆",
            onBack = onBack,
            modifier = Modifier,
            insetTop = insetTop,
            refreshing = refreshing,
            onRefresh = {
                refreshing = true
                scope.launch { load() }
            },
            actions = {
                if (sections.isNotEmpty()) {
                    FathomIconButton(
                        icon = rememberVectorPainter(MemoryListIcon),
                        contentDescription = if (tocOpen) "收起分类" else "展开分类",
                        active = tocOpen,
                        onClick = { tocOpen = !tocOpen },
                        size = FathomButtonSize.Small,
                        shape = FathomButtonShape.Square,
                    )
                }
            },
        ) { topInset ->
            val data = catalog
            when {
                error != null && data == null -> FathomSubPageHint("记忆读取失败：$error")
                data == null -> LoadingBlock("正在读取记忆…")
                data.entries.isEmpty() -> FathomSubPageHint("记忆目录是空的")
                else -> MemoryList(
                    sections = sections,
                    listState = listState,
                    onOpen = { opened = it },
                    topInset = topInset,
                )
            }
        }

        FathomDrawer(
            visible = tocOpen && sections.isNotEmpty(),
            onDismiss = { tocOpen = false },
            side = FathomDrawerSide.End,
            width = width,
            content = {
                MemoryGroupNav(
                    sections = sections,
                    onJump = { jump(it) },
                    modifier = Modifier.fillMaxSize(),
                )
            },
        )

        FathomPageLayer(
            visible = opened != null,
            predictiveBack = { opened = null },
        ) {
            kept?.let { entry ->
                MemoryDocScreen(
                    host = host,
                    entry = entry,
                    onBack = { opened = null },
                    modifier = Modifier,
                    insetTop = insetTop,
                )
            }
        }
    }
}

@Composable
private fun MemoryList(
    sections: List<MemorySection>,
    listState: LazyListState,
    onOpen: (MemoryEntry) -> Unit,
    topInset: Dp,
) {
    FathomSubPageList(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = FathomSpace.pageEdge,
            top = topInset + FathomSpace.xs,
            end = FathomSpace.pageEdge,
            bottom = FathomSpace.xxl,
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

@Composable
private fun MemoryDocScreen(
    host: ModuleHost,
    entry: MemoryEntry,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    var text by remember(entry.file) { mutableStateOf<String?>(null) }
    var error by remember(entry.file) { mutableStateOf<String?>(null) }
    var refreshing by remember(entry.file) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun fetch(): String =
        host.json("/api/v1/memory?kind=doc&file=${Uri.encode(entry.file)}").optString("content")

    suspend fun load() {
        runCatching { fetch() }
            .onSuccess {
                text = it
                error = null
            }
            .onFailure { if (text == null) error = it.message ?: "读取失败" }
        refreshing = false
    }

    LaunchedEffect(entry.file) { load() }
    LaunchedEffect(entry.file) {
        host.collectLinesWithRetry("/api/v1/memory/events?file=${Uri.encode(entry.file)}") {
            runCatching { fetch() }
                .onSuccess { if (it.isNotBlank() && it != text) { text = it; error = null } }
        }
    }

    FathomSubPage(
        title = entry.name.ifBlank { entry.file },
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch { load() }
        },
    ) { topInset ->
        when {
            text != null -> Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = FathomSpace.pageEdge)
                    .padding(top = topInset + FathomSpace.md, bottom = FathomSpace.huge),
            ) {
                if (entry.meta.isNotBlank()) {
                    Text(
                        text = entry.meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                    )
                    Spacer(Modifier.height(FathomSpace.md))
                }
                MarkdownView(text.orEmpty())
            }
            error != null -> FathomSubPageHint("正文加载失败：$error")
            else -> LoadingBlock("正在读取正文…")
        }
    }
}
