package com.lbzz.fangcun.plugin.skills

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.guard.plugin.FangcunToolCard
import com.lbzz.guard.plugin.ModuleHost
import com.lbzz.guard.plugin.ToolCardSpec
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.MarkdownView
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomSubPageHint
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 技能页：OpenCode 自带技能与我的资产技能分两组列出（2026-12-03 用户定）。
 *
 * 数据只有一份来源：守护 `GET /api/v1/skills`——自带技能取自 serve 的技能目录，
 * 资产技能取自技能库（assets/skill），端上不再自己扫目录，也不硬编码名字。
 * 每条显示名字与描述，描述整段换行展示：它本来就是给模型看的触发条件，截断就没用了。
 *
 * 点一条进正文（[SkillDetail]）：正文按 `/api/v1/skills/{name}` 单取，清单里不传全文。
 * 进正文是页内一层，返回回到列表本身——技能页只占一层路由，不在导航栈里再叠一层。
 */
class SkillsModule : FangcunModule, FangcunToolCard {
    @Composable
    override fun Content(host: ModuleHost, onBack: () -> Unit) {
        SkillsScreen(host, onBack)
    }

    @Composable
    override fun ToolCard(host: ModuleHost): ToolCardSpec {
        val spec by produceState(
            initialValue = ToolCardSpec("技能", "技能", icon = "tools_skills"),
            host,
        ) {
            value = try {
                val root = host.json("/api/v1/skills")
                val count = root.optInt("count")
                val groups = root.optJSONArray("groups")
                var builtin = 0
                var asset = 0
                if (groups != null) {
                    for (i in 0 until groups.length()) {
                        val g = groups.optJSONObject(i) ?: continue
                        when (g.optString("source")) {
                            "builtin" -> builtin = g.optInt("count")
                            "asset" -> asset = g.optInt("count")
                        }
                    }
                }
                ToolCardSpec(
                    title = "技能",
                    description = if (builtin > 0 || asset > 0) "自带 $builtin · 资产 $asset" else "技能",
                    value = count.toString(),
                    unit = "个",
                    icon = "tools_skills",
                )
            } catch (e: Exception) {
                ToolCardSpec("技能", "读取失败", value = "--", warn = true, icon = "tools_skills")
            }
        }
        return spec
    }
}

@Composable
fun SkillsScreen(
    host: ModuleHost,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    var groups by remember { mutableStateOf<List<SkillGroup>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<SkillEntry?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        runCatching { parseSkills(host.json("/api/v1/skills")) }
            .onSuccess {
                groups = it
                error = null
                // 自带那一段读不到时后端会带 warning：照实提示，不把半份清单当完整的。
                val warn = it.firstOrNull()?.warning
                if (warn != null) notice = warn
            }
            .onFailure {
                val message = it.message ?: "读取失败"
                error = message
                if (groups != null) notice = "刷新失败：$message"
            }
        refreshing = false
    }

    LaunchedEffect(Unit) { load() }

    // 正文页是叠在列表上的一层：返回预览里列表还在底下，退场也走同一套页面转场。
    // 退场期间正文数据不能立刻清空，所以留一份最后打开的那条。
    var kept by remember { mutableStateOf<SkillEntry?>(null) }
    LaunchedEffect(opened) { if (opened != null) kept = opened }

    Box(modifier.fillMaxSize()) {
        FathomSubPage(
            title = "技能",
            onBack = onBack,
            modifier = Modifier,
            insetTop = insetTop,
            refreshing = refreshing,
            onRefresh = {
                refreshing = true
                scope.launch { load() }
            },
        ) { topInset ->
            Box(Modifier.fillMaxSize()) {
                val data = groups
                if (data == null) {
                    if (error == null) {
                        LoadingBlock("正在读取技能…")
                    } else {
                        FathomSubPageHint("技能加载失败：$error")
                    }
                } else if (data.all { it.skills.isEmpty() }) {
                    FathomSubPageHint("没有找到技能")
                } else {
                    FathomSubPageList(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = FathomSpace.pageEdge,
                            top = topInset + FathomSpace.xs,
                            end = FathomSpace.pageEdge,
                            bottom = FathomSpace.xxl,
                        ),
                    ) {
                        data.forEach { group ->
                            if (group.skills.isEmpty()) return@forEach
                            item(key = "header-${group.source}") {
                                GroupLabel(group.label, group.skills.size)
                            }
                            items(group.skills, key = { "${group.source}-${it.name}" }) { skill ->
                                SkillCard(skill = skill, onClick = { opened = skill })
                            }
                        }
                    }
                }
                FathomNoticeHost(
                    text = notice,
                    onDismiss = { notice = null },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        FathomPageLayer(
            visible = opened != null,
            predictiveBack = { opened = null },
        ) {
            kept?.let { skill ->
                SkillDetail(
                    host = host,
                    skill = skill,
                    onBack = { opened = null },
                    modifier = Modifier,
                    insetTop = insetTop,
                )
            }
        }
    }
}

/** 一组技能的标签行：组名 + 条数。 */
@Composable
private fun GroupLabel(label: String, count: Int) {
    Text(
        text = "$label · $count 个",
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
        color = FathomColors.MutedDim,
        modifier = Modifier.padding(top = FathomSpace.sm, bottom = FathomSpace.xs),
    )
}

/**
 * 一个技能一张卡：名字一行，描述整段换行，点卡看正文。
 *
 * 不用 [com.lbzz.guard.components.FathomListCard]：它只留一行副标题，
 * 描述（触发条件）会被截成省略号，等于看不出这个技能干什么。
 */
@Composable
private fun SkillCard(skill: SkillEntry, onClick: () -> Unit) {
    FathomCard(onClick = onClick) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        ) {
            Text(
                text = skill.title.ifBlank { skill.name },
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
            )
            Spacer(Modifier.height(FathomSpace.xs))
            Text(
                text = skill.description.ifBlank { "（没有写描述）" },
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        }
    }
}

/**
 * 技能正文页：SKILL.md 原文按 Markdown 渲染（frontmatter 不展示，描述另起一段）。
 *
 * 自带技能是只读的（在运行时安装包里），顶部如实标一句；资产技能这里也只读——
 * 改技能仍走技能库接口，不在这个页面开编辑入口。
 */
@Composable
private fun SkillDetail(
    host: ModuleHost,
    skill: SkillEntry,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    var detail by remember(skill.name) { mutableStateOf<SkillDetailData?>(null) }
    var error by remember(skill.name) { mutableStateOf<String?>(null) }
    var refreshing by remember(skill.name) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        runCatching { parseSkillDetail(host.json("/api/v1/skills/${skill.name}")) }
            .onSuccess { detail = it; error = null }
            .onFailure { error = it.message ?: "读取失败"; detail = null }
        refreshing = false
    }

    LaunchedEffect(skill.name) { load() }

    FathomSubPage(
        title = skill.title.ifBlank { skill.name },
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch { load() }
        },
    ) { topInset ->
        val data = detail
        when {
            data == null && error == null -> LoadingBlock("正在读取正文…")
            data == null -> FathomSubPageHint("正文加载失败：$error")
            else -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = FathomSpace.pageEdge)
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(FathomColors.CardInner)
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = FathomSpace.lg,
                        top = topInset + FathomSpace.lg,
                        end = FathomSpace.lg,
                        bottom = FathomSpace.huge,
                    ),
            ) {
                Text(
                    text = if (data.builtin) "${skill.name} · OpenCode 自带，只读" else "${skill.name} · 我的资产",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                    color = FathomColors.MutedDim,
                )
                if (data.description.isNotBlank()) {
                    Spacer(Modifier.height(FathomSpace.sm))
                    Text(
                        text = data.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Muted,
                    )
                }
                Spacer(Modifier.height(FathomSpace.md))
                MarkdownView(data.body.ifBlank { "（正文为空）" })
                if (data.files.isNotEmpty()) {
                    Spacer(Modifier.height(FathomSpace.md))
                    Text(
                        text = "附带文件：${data.files.joinToString("、")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                    )
                }
            }
        }
    }
}

/** 一组技能：source 是 builtin/asset，label 是组名。 */
data class SkillGroup(
    val source: String,
    val label: String,
    val skills: List<SkillEntry>,
    val warning: String? = null,
)

/** 一条技能：只认名字与描述，正文不在清单里。 */
data class SkillEntry(
    val name: String,
    val title: String,
    val description: String,
)

/** 一份技能正文：body 已去掉 frontmatter，描述单独拎出来。 */
data class SkillDetailData(
    val name: String,
    val builtin: Boolean,
    val description: String,
    val body: String,
    val files: List<String>,
)

fun parseSkills(root: JSONObject): List<SkillGroup> {
    val arr = root.optJSONArray("groups") ?: return emptyList()
    // warning 是整份清单级别的（自带那一段读失败），挂在第一组上随列表一起带走。
    val warnings = root.optJSONArray("warnings")
    val firstWarning = if (warnings != null && warnings.length() > 0) {
        warnings.optString(0).ifBlank { null }
    } else {
        null
    }
    val out = ArrayList<SkillGroup>(arr.length())
    for (i in 0 until arr.length()) {
        val g = arr.optJSONObject(i) ?: continue
        val items = g.optJSONArray("skills") ?: continue
        val skills = ArrayList<SkillEntry>(items.length())
        for (j in 0 until items.length()) {
            val o = items.optJSONObject(j) ?: continue
            skills.add(
                SkillEntry(
                    name = o.optString("name"),
                    title = o.optString("title"),
                    description = o.optString("description"),
                ),
            )
        }
        out.add(
            SkillGroup(
                source = g.optString("source"),
                label = g.optString("label"),
                skills = skills,
                warning = if (i == 0) firstWarning else null,
            ),
        )
    }
    return out
}

fun parseSkillDetail(root: JSONObject): SkillDetailData {
    val files = ArrayList<String>()
    root.optJSONArray("files")?.let { arr ->
        for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(files::add)
    }
    return SkillDetailData(
        name = root.optString("name"),
        builtin = root.optString("source") == "builtin",
        description = root.optString("description"),
        // SKILL.md 的 frontmatter 只是元数据，正文区从 --- 之后开始画
        body = stripFrontmatter(root.optString("content")),
        files = files,
    )
}

/** 去掉 SKILL.md 开头的 `---` 元数据块，只留正文；不是这个形状就原样返回。 */
internal fun stripFrontmatter(text: String): String {
    val trimmed = text.trimStart('\n')
    if (!trimmed.startsWith("---")) return text.trim()
    val end = trimmed.indexOf("\n---", startIndex = 3)
    if (end < 0) return text.trim()
    val rest = trimmed.substring(end + 4)
    // 收尾那一行 `---` 后面可能还有空行，一并吃掉
    return rest.trimStart('\n', '\r').trim()
}
