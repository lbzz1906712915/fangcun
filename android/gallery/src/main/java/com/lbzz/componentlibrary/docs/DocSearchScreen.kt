package com.lbzz.componentlibrary.docs

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.R
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomCatalog
import com.lbzz.guard.components.FathomComponentEntry
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomSpace
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一条搜索结果：`source` 决定点开回车哪个页面。
 *
 * 六源同一形状（来源、标题、副标题、命中的那一句、命中的那一段 `body`、取全文的 `ref`），
 * 组件额外带登记项——点开进组件页（真样品），其余进只渲染这一段的片段页。
 */
internal data class DocHit(
    val source: String,
    val label: String,
    val title: String,
    val subtitle: String,
    val snippet: String,
    val body: String,
    val docId: String = "",
    val component: FathomComponentEntry? = null,
    /** 接口命中额外带模块 / 方法 / 路径：点开跳到菜单里同一页接口文档（不是截断片段）。 */
    val apiTarget: ApiTarget? = null,
    /** 记忆命中带记忆根内的文件名：点开进「记忆」板块的整篇，并停在命中段。 */
    val memoryFile: String = "",
) {
    /** 给人和 AI 看的主标题：记忆/技能/工具的名字是英文 slug，退到副标题当主标题。 */
    val main: String
        get() = if (isSlug(title) && subtitle.isNotBlank()) subtitle else title

    /** 次行：来源 + 另一种标识（slug 或段标题）。 */
    val secondary: String
        get() {
            val other = if (main == title) subtitle else title
            return if (other.isBlank()) label else "$label · $other"
        }

    /** 列表里那两行摘要：有命中句就用命中句，否则退到正文首行。 */
    val preview: String
        get() = snippet.ifBlank { body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() }
}

/** 一组的标题与命中（组顺序由服务端固定：文档→记忆→组件→技能→接口→工具）。 */
internal data class DocGroup(val source: String, val label: String, val hits: List<DocHit>)

private val Slug = Regex("^[A-Za-z0-9_.\\-]+$")

private fun isSlug(text: String): Boolean = Slug.matches(text.trim())

/**
 * 首页搜索的全部状态：词、分组命中、错误。放在根页面持有，进详情再返回时列表原样还在；
 * 只有把输入框清空才会清列表。
 */
internal class DocSearchState {
    var query by mutableStateOf("")
    var groups: List<DocGroup>? by mutableStateOf<List<DocGroup>?>(null)
    var error by mutableStateOf<String?>(null)

    /** 列表滚动位置也留着：退回来还停在上次看的那几条。 */
    val list = LazyListState()

    /** 已拿到的那个词：同一个词回到首页不重查，列表不闪、不重排。 */
    var loaded: String? = null

    companion object {
        /** 只存输入的词（可存盘）；命中在内存里，进程被杀后重查一遍即可。 */
        fun saver(): Saver<DocSearchState, String> = Saver(
            save = { it.query },
            restore = { DocSearchState().apply { query = it } },
        )
    }
}

/**
 * AI资产首页：只有一个搜索框，下面按来源分组的命中段。
 *
 * 一次调 `/api/v1/search/all` 覆盖六源（文档、记忆、组件、技能、接口文档、工具清单），
 * 每个词都要出现；组件先用本地登记表摆出来（断网也能搜组件），网络回来再换成服务端结果。
 * 点组件进组件页，点其余来源只打开命中的那一段——不摊整份文件。
 */
@Composable
internal fun DocSearchScreen(
    state: DocSearchState,
    base: String,
    onMenu: () -> Unit,
    onOpen: (DocHit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalConfiguration.current.screenWidthDp.dp < FathomBreakpoint.tablet

    LaunchedEffect(state.query, base) {
        val text = state.query.trim()
        if (text.isEmpty()) {
            state.groups = null
            state.error = null
            state.loaded = null
            return@LaunchedEffect
        }
        // 从详情页退回来：同一个词、结果还在，直接留着，不重查也不闪
        if (text == state.loaded && state.groups != null) return@LaunchedEffect
        // 组件是本地数据：先摆出来，不等网络，断网也能搜组件
        val local = localGroups(text)
        if (local.isNotEmpty()) {
            state.groups = local
            state.error = null
        }
        // 一边打字一边发请求没意义，停手一小会儿再查其余五源
        delay(180)
        runCatching {
            parseGroups(DocsApi.json("/api/v1/search/all?q=${Uri.encode(text)}&perSource=5"))
        }
            .onSuccess { groups ->
                state.groups = groups.ifEmpty { local }
                state.error = null
                state.loaded = text
            }
            .onFailure {
                if (local.isNotEmpty()) {
                    state.groups = local
                    state.error = null
                    state.loaded = text
                } else {
                    state.error = it.message ?: "搜索失败"
                }
            }
    }

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = if (compact) 720.dp else 880.dp)
                .fillMaxSize()
                .padding(horizontal = FathomSpace.pageEdge),
        ) {
            Spacer(Modifier.height(FathomSpace.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val chrome = LocalDocsChrome.current
                if (chrome.showMenu) {
                    FathomIconButton(
                        icon = painterResource(R.drawable.ic_menu),
                        contentDescription = "打开侧边栏",
                        onClick = onMenu,
                        size = FathomButtonSize.Small,
                        shape = FathomButtonShape.Square,
                    )
                    Spacer(Modifier.width(FathomSpace.sm))
                } else if (chrome.startInset > 0.dp) {
                    // 手机档：把手浮在页头最左，搜索框从它右边开始
                    Spacer(Modifier.width(chrome.startInset))
                }
                DocsSearchField(
                    query = state.query,
                    onQuery = { state.query = it },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(FathomSpace.lg))

            val groups = state.groups
            when {
                state.query.isBlank() -> Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) { SearchMark() }

                state.error != null -> Text(
                    text = "搜索失败：${state.error}",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Red,
                )

                groups == null -> Text(
                    text = "正在搜索…",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Muted,
                )

                groups.isEmpty() -> Text(
                    text = "没有搜到，换个词试试",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Muted,
                )

                else -> LazyColumn(
                    state = state.list,
                    verticalArrangement = Arrangement.spacedBy(FathomSpace.xs),
                ) {
                    groups.forEach { group ->
                        item(key = "group:${group.source}") {
                            GroupHeader(group.label, group.hits.size)
                        }
                        itemsIndexed(
                            group.hits,
                            key = { index, hit -> "hit:${group.source}:$index:${hit.title}" },
                        ) { _, hit ->
                            HitRow(hit) { onOpen(hit) }
                        }
                    }
                }
            }
        }
    }
}

/** 分组表头：来源名 + 条数，一眼看清这次命中分布在哪儿。 */
@Composable
private fun GroupHeader(label: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = FathomSpace.sm, bottom = FathomSpace.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.FgSoft,
        )
        Spacer(Modifier.width(FathomSpace.xs))
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.MutedDim,
        )
    }
}

/** 一条命中：主标题 + 来源与段标题 + 命中的那截原文。整行可点。 */
@Composable
private fun HitRow(hit: DocHit, onClick: () -> Unit) {
    FathomCard(onClick = onClick) {
        Column(Modifier.fillMaxWidth().padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md)) {
            Text(
                text = hit.main,
                style = MaterialTheme.typography.titleSmall,
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hit.secondary.isNotBlank()) {
                Spacer(Modifier.height(FathomSpace.xxs))
                Text(
                    text = hit.secondary,
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hit.preview.isNotBlank()) {
                Spacer(Modifier.height(FathomSpace.xxs))
                Text(
                    text = hit.preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 组件命中：直接查编进包里的登记表，跟 App 组件页同一份数据。
 *
 * 空白拆词、每个词都要出现（和服务端同一口径），名字/中文名优先，其次用途与参数；
 * 只回组件本身，点开就是组件页，不存在第二份组件文档。
 */
/**
 * 空态标记：只取 App 图标里那三根横线，居中摆在搜索页剩下的空白处。
 * 不搬图标底色（黑色方底是启动图标的事），线条颜色跟主题走。
 */
@Composable
private fun SearchMark(modifier: Modifier = Modifier) {
    Column(
        modifier,
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        MarkBar(44.dp, FathomColors.Accent)
        MarkBar(64.dp, FathomColors.FgSoft)
        MarkBar(32.dp, FathomColors.Muted)
    }
}

@Composable
private fun MarkBar(width: Dp, color: Color) {
    Box(
        Modifier
            .size(width, 14.dp)
            .background(color, RoundedCornerShape(7.dp)),
    )
}

private fun localGroups(query: String): List<DocGroup> {
    val entries = componentHits(query)
    if (entries.isEmpty()) return emptyList()
    return listOf(DocGroup("component", "组件", entries))
}

private fun componentHits(query: String): List<DocHit> {
    // `#标签` 只是服务端的收窄条件，本地组件检索按字面匹配，先剥掉免得一个都搜不到
    val terms = query.trim().lowercase().split(Regex("\\s+"))
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
    if (terms.isEmpty()) return emptyList()
    val scored = FathomCatalog.entries.mapNotNull { entry ->
        val hay = buildString {
            append(entry.name).append('\n').append(entry.zh).append('\n')
            append(entry.purpose).append('\n').append(entry.params).append('\n')
            entry.usage.forEach { append(it).append('\n') }
            entry.arguments.forEach {
                append(it.name).append(' ').append(it.type).append(' ').append(it.note).append('\n')
            }
            entry.notes.forEach { append(it).append('\n') }
        }.lowercase()
        if (!terms.all { hay.contains(it) }) return@mapNotNull null
        var weight = 0
        for (term in terms) {
            if (entry.zh.lowercase().contains(term)) weight += 8 // 中文名命中权重最高
            if (entry.name.lowercase().contains(term)) weight += 8
            weight += 3 * entry.purpose.lowercase().split(term).size.minus(1)
            weight += hay.split(term).size.minus(1)
        }
        weight to entry
    }.sortedWith(compareByDescending<Pair<Int, FathomComponentEntry>> { it.first }.thenBy { it.second.name })
    return scored.map { (_, entry) ->
        DocHit(
            source = "component",
            label = "组件",
            title = entry.zh.ifEmpty { entry.name },
            subtitle = "组件 · ${entry.name}",
            snippet = entry.purpose,
            body = "",
            component = entry,
        )
    }
}

/** 服务端给的 `ref` 里带引号的那个标识（`docs.get('工程细则')` → `工程细则`）。 */
private fun quoted(ref: String): String {
    val start = ref.indexOfAny(charArrayOf('\'', '"'))
    if (start < 0) return ""
    val end = ref.indexOfAny(charArrayOf('\'', '"'), start + 1)
    return if (end > start) ref.substring(start + 1, end).trim() else ""
}

/** 服务端六源分组的形状：`groups[]` 每组 `{source,label,hits[]}`；组序照服务端给。 */
private fun parseGroups(json: JSONObject): List<DocGroup> {
    val arr: JSONArray = json.optJSONArray("groups") ?: JSONArray()
    val out = ArrayList<DocGroup>(arr.length())
    for (i in 0 until arr.length()) {
        val group = arr.optJSONObject(i) ?: continue
        val source = group.optString("source").trim()
        val label = group.optString("label").trim().ifEmpty { source }
        val hits = group.optJSONArray("hits") ?: JSONArray()
        val list = ArrayList<DocHit>(hits.length())
        for (j in 0 until hits.length()) {
            val item = hits.optJSONObject(j) ?: continue
            val title = item.optString("title").trim()
            if (title.isEmpty()) continue
            val entry = if (source == "component") {
                val name = item.optString("subtitle").removePrefix("组件 · ").trim()
                FathomCatalog.entry(name)
            } else {
                null
            }
            // 接口命中带 module/method/path：拿它定位菜单里那页接口文档；
            // 三个缺一个就当普通片段，别跳到一篇对不上的接口
            val apiTarget = if (source == "api") {
                val module = item.optString("module").trim()
                val method = item.optString("method").trim()
                val path = item.optString("path").trim()
                if (module.isNotEmpty() && method.isNotEmpty() && path.isNotEmpty()) {
                    ApiTarget(module, method, path)
                } else {
                    null
                }
            } else {
                null
            }
            list.add(
                DocHit(
                    source = source,
                    label = label,
                    title = title,
                    subtitle = item.optString("subtitle").trim(),
                    snippet = item.optString("snippet").trim(),
                    body = item.optString("body").trim(),
                    docId = if (source == "doc") quoted(item.optString("ref")) else "",
                    component = entry,
                    apiTarget = apiTarget,
                    memoryFile = if (source == "memory") item.optString("file").trim() else "",
                ),
            )
        }
        if (list.isNotEmpty()) out.add(DocGroup(source, label, list))
    }
    return out
}
