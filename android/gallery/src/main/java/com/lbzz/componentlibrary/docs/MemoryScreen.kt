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
) {
    /** 列表次行：类型 + 更新时间，一眼分清纪律、项目与流水。 */
    val meta: String
        get() = listOf(memoryTypeLabel(type), updated.takeIf { it.isNotBlank() }?.let { "更新 $it" })
            .filterNotNull()
            .joinToString(" · ")
}

/** 类型分组顺序固定：先讲怎么做事，再是项目与参考，最后是用户偏好与流水笔记。 */
private val MemoryGroups = listOf(
    "feedback" to "纪律与反馈",
    "project" to "项目",
    "reference" to "参考口径",
    "user" to "用户偏好",
    "note" to "笔记与流水",
)

/** 服务端 type 的中文标签；未登记的类型原样显示，不丢内容。 */
internal fun memoryTypeLabel(type: String): String =
    MemoryGroups.firstOrNull { it.first == type }?.second ?: type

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
 * 一次拉 `kind=index` 的全目录（服务端已给名字、摘要、类型、更新时间），按类型分组摆出来；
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
    var entries by remember { mutableStateOf<List<MemoryEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf(0) }

    LaunchedEffect(base, token) {
        runCatching { parseMemory(DocsApi.memoryIndex()) }
            .onSuccess {
                entries = it
                error = null
            }
            .onFailure { if (entries == null) error = it.message ?: "读取失败" }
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
                    error != null && entries == null -> Text(
                        text = "记忆读取失败：$error",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Red,
                        modifier = Modifier.padding(start = FathomSpace.pageEdge, top = FathomSpace.md),
                    )

                    entries == null -> LoadingBlock("正在读取记忆…")

                    entries.isNullOrEmpty() -> Text(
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
                        val groups = entries.orEmpty().groupBy { it.type }
                        val order = MemoryGroups.map { it.first } +
                            groups.keys.filter { key -> MemoryGroups.none { it.first == key } }.sorted()
                        order.forEach { type ->
                            val list = groups[type].orEmpty()
                            if (list.isEmpty()) return@forEach
                            item(key = "g:$type") { GroupTitle(memoryTypeLabel(type), list.size) }
                            items(list, key = { "m:${it.file}" }) { entry ->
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
 * 服务端 index 回包 → 列表项。
 *
 * README 是登记簿不是记忆本体，不摆进列表；`archive/` 下的历史归档也不列（与检索口径一致）。
 */
private fun parseMemory(root: org.json.JSONObject): List<MemoryEntry> {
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
            ),
        )
    }
    return out
}
