package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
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
 * 从首页搜索直接点进记忆详情时，列表页没被打开过、手上没有元数据，这一行只能现场从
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
 * 点一条进整篇（复用 [MdDocScreen] 的渲染与目录），首页搜索命中记忆也落到同一页并停在命中段。
 * 不在这里再放第二个搜索框——找记忆走首页搜索（全 App 只有一个输入框）。
 */
@Composable
internal fun MemoryScreen(
    base: String,
    onMenu: () -> Unit,
    onOpen: (MemoryEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalConfiguration.current.screenWidthDp.dp < FathomBreakpoint.tablet
    var catalog by remember { mutableStateOf<MemoryCatalog?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf(0) }

    LaunchedEffect(base, token) {
        runCatching { parseMemory(DocsApi.memoryIndex()) }
            .onSuccess {
                catalog = it
                error = null
            }
            .onFailure { if (catalog == null) error = it.message ?: "读取失败" }
        refreshing = false
    }

    FathomPullRefresh(
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            token++
        },
        modifier = modifier.fillMaxSize(),
    ) {
        Column(Modifier.fillMaxSize()) {
            DevTopBar(title = "记忆", onMenu = onMenu)

            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                when {
                    error != null && catalog == null -> Text(
                        text = "记忆读取失败：$error",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Red,
                        modifier = Modifier.padding(start = FathomSpace.pageEdge, top = FathomSpace.md),
                    )

                    catalog == null -> LoadingBlock("正在读取记忆…")

                    catalog?.entries.isNullOrEmpty() -> Text(
                        text = "记忆目录是空的",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Muted,
                        modifier = Modifier.padding(start = FathomSpace.pageEdge, top = FathomSpace.md),
                    )

                    else -> LazyColumn(
                        modifier = Modifier
                            .widthIn(max = if (compact) 720.dp else 880.dp)
                            .fillMaxSize()
                            .padding(horizontal = FathomSpace.pageEdge),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.xs),
                    ) {
                        // 大分类 = README.md 的六个 ## 分组（服务端按登记簿给出顺序）
                        val groups = catalog?.entries.orEmpty().groupBy { it.group }
                        val known = (catalog?.groups.orEmpty().ifEmpty { FallbackGroups })
                            .filter { groups.containsKey(it) }
                        val unknown = groups.keys.filter { it.isNotBlank() && it !in known }.sorted()
                        val ungrouped = groups[""].orEmpty()
                        (known + unknown).forEach { group ->
                            val list = groups[group].orEmpty()
                            item(key = "g:$group") { GroupTitle(group, list.size) }
                            items(list, key = { "m:${it.file}" }) { entry ->
                                MemoryRow(entry) { onOpen(entry) }
                            }
                        }
                        if (ungrouped.isNotEmpty()) {
                            item(key = "g:未归类") { GroupTitle("未归类", ungrouped.size) }
                            items(ungrouped, key = { "m:${it.file}" }) { entry ->
                                MemoryRow(entry) { onOpen(entry) }
                            }
                        }
                    }
                }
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
 * README 是登记簿不是记忆本体，不摆进列表；`archive/` 下的历史归档也不列（与检索口径一致）。
 * 大分类由服务端按 README.md 的 `##` 分组建好，这里只读不改。
 */
private fun parseMemory(root: org.json.JSONObject): MemoryCatalog {
    val arr: JSONArray = root.optJSONArray("docs") ?: JSONArray()
    val out = ArrayList<MemoryEntry>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val file = item.optString("file").trim()
        if (file.isEmpty() || file == "README.md" || file.startsWith("archive/")) continue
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
