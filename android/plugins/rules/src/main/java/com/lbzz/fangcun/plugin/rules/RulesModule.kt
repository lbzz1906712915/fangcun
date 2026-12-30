package com.lbzz.fangcun.plugin.rules

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.guard.plugin.FangcunToolCard
import com.lbzz.guard.plugin.ModuleHost
import com.lbzz.guard.plugin.ToolCardSpec
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.FathomSubPageHint
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 规则页：把各层 AGENTS.md 拆成一条条规则（2026-12-03 用户定）。
 *
 * 列表一条 = 文件里一个顶层 `- ` 项（缩进续行属于同一条），标题只当分组标签。
 * 写回是「定点改」：只替换点中的那一块，其余字节原样保留；带块哈希，文件被外部改过
 * 守护就回 stale，这里提示刷新，不写半截。
 *
 * 编辑走 [FathomDialog] + [FathomInput]；删除放在同一个弹窗里（先确认再删），
 * 列表上不放手滑删除——规则是 AI 的行为约定，误删代价比重开一次弹窗大。
 */
class RulesModule : FangcunModule, FangcunToolCard {
    @Composable
    override fun Content(host: ModuleHost, onBack: () -> Unit) {
        RulesScreen(host, onBack)
    }

    @Composable
    override fun ToolCard(host: ModuleHost): ToolCardSpec {
        val spec by produceState(
            initialValue = ToolCardSpec("规则", "全局规则文件", icon = "tools_rules"),
            host,
        ) {
            value = try {
                val root = host.json("/api/v1/rules")
                val count = root.optInt("count")
                val files = root.optJSONArray("files")?.length() ?: 0
                ToolCardSpec(
                    title = "规则",
                    description = if (files > 0) "$files 份文件" else "规则",
                    value = count.toString(),
                    unit = "条",
                    icon = "tools_rules",
                )
            } catch (e: Exception) {
                ToolCardSpec("规则", "读取失败", value = "--", warn = true, icon = "tools_rules")
            }
        }
        return spec
    }
}

@Composable
fun RulesScreen(
    host: ModuleHost,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    var rules by remember { mutableStateOf<List<GuardRule>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<GuardRule?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        runCatching { parseRules(host.json("/api/v1/rules")) }
            .onSuccess { rules = it; error = null }
            .onFailure {
                val message = it.message ?: "读取失败"
                error = message
                // 已经有一份清单时（下拉刷新失败）不要整页换成错误：接着看旧的，只弹一句提示。
                if (rules != null) notice = "刷新失败：$message"
            }
        refreshing = false
    }

    LaunchedEffect(Unit) { load() }

    FathomSubPage(
        title = "规则",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch { load() }
        },
    ) { topInset ->
        Box(Modifier.fillMaxSize()) {
            val list = rules
            if (list == null) {
                if (error == null) {
                    LoadingBlock("正在读取规则…")
                } else {
                    FathomSubPageHint("规则加载失败：$error")
                }
            } else if (list.isEmpty()) {
                FathomSubPageHint("没有找到 AGENTS.md，或文件里没有规则条目")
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
                    itemsIndexed(list, key = { _, rule -> rule.id }) { index, rule ->
                        Column(Modifier.fillMaxWidth()) {
                            val firstOfFile = list.indexOfFirst { it.file == rule.file }
                            // 文件变了才画一条文件标签：同一份文件的规则连在一起，不重复标。
                            if (index == firstOfFile) {
                                FileLabel(rule.fileLabel, count = list.count { it.file == rule.file })
                            }
                            RuleCard(rule = rule, ordinal = index - firstOfFile + 1, onClick = { editing = rule })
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

    val target = editing
    if (target != null) {
        // 弹窗里的条数与列表同一口径：这份文件里的第几条
        val list = rules.orEmpty()
        val at = list.indexOfFirst { it.id == target.id }
        val ordinal = if (at < 0) 1 else at - list.indexOfFirst { it.file == target.file } + 1
        key(target.id) {
            RuleEditDialog(
                host = host,
                rule = target,
                ordinal = ordinal,
                onDismiss = { editing = null },
                onSaved = { text ->
                    editing = null
                    scope.launch {
                        // 本地先改，失败再整表重读：保存成功时列表立刻反映新内容，不用等一轮网
                        rules = rules?.map { if (it.id == target.id) it.copy(text = text) else it }
                        load()
                    }
                },
                onDeleted = {
                    editing = null
                    scope.launch { load() }
                },
            )
        }
    }
}

/** 一份文件的标签行：文件相对路径 + 规则条数。 */
@Composable
private fun FileLabel(label: String, count: Int) {
    Text(
        text = "$label · $count 条",
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
        color = FathomColors.MutedDim,
        modifier = Modifier.padding(top = FathomSpace.sm, bottom = FathomSpace.xs),
    )
}

/**
 * 一条规则一张卡：正文整段换行展示（规则是一句话约定，截成一行就分不清哪条），
 * 底下用单行小字标注「分区 · 第 N 条」。点卡进编辑弹窗——删除也在那里，列表上不摆第二个动作。
 *
 * 不用 [FathomListCard]：它只给一行标题 + 一行副标题，长规则会被截成省略号。
 * 卡面仍走 [FathomCard]，材质与其它列表页一致。
 */
/**
 * 规则正文按纯文本读：AGENTS.md 已经是纯文本，不再有 markdown 标记要抹
 * （2026-12-03 用户定：文件里不留 `**`，列表与编辑框都按原样显示）。
 */
@Composable
private fun RuleCard(rule: GuardRule, ordinal: Int, onClick: () -> Unit) {
    val body = rule.text.trim()
    FathomCard(onClick = onClick) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        ) {
            val pathRows = if (ordinal == 1) parsePathLines(body) else null
            if (pathRows != null) {
                Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
                    pathRows.forEach { (label, path) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FathomRadius.row))
                                .background(FathomColors.CardInner.copy(alpha = 0.45f))
                                .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = FathomColors.AccentHi,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(0.32f),
                            )
                            Text(
                                text = path,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                                color = FathomColors.FgSoft,
                                modifier = Modifier.weight(0.68f),
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = body.ifBlank { "（空条目）" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.White,
                )
            }
            Spacer(Modifier.height(FathomSpace.xs))
            Text(
                text = "${rule.section.ifBlank { "未分组" }} · 第${cnOrdinal(ordinal)}条",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.MutedDim,
            )
        }
    }
}


/** AGENTS.md 第一条路径表：每行「名称：路径」拆成键值行，路径用等宽字显示。 */
private fun parsePathLines(text: String): List<Pair<String, String>>? {
    val lines = text.lines().map { it.removePrefix("- ").trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return null
    val rows = ArrayList<Pair<String, String>>(lines.size)
    for (line in lines) {
        val colon = line.indexOfFirst { it == '：' || it == ':' }
        if (colon <= 0) return null
        val label = line.substring(0, colon).trim()
        val path = line.substring(colon + 1).trim()
        if (label.isEmpty() || path.isEmpty()) return null
        if (!(path.startsWith("/") || path.startsWith("~/") || path.startsWith("http://") || path.startsWith("https://"))) {
            return null
        }
        rows.add(label to path)
    }
    return rows
}

/** 条数用中文（第一条、第十五条）：规则是人读的约定，阿拉伯数字读起来像行号。 */
private fun cnOrdinal(n: Int): String {
    val digits = "零一二三四五六七八九"
    fun below100(v: Int): String = when {
        v < 10 -> digits[v].toString()
        v == 10 -> "十"
        v < 20 -> "十" + digits[v - 10]
        v % 10 == 0 -> digits[v / 10] + "十"
        else -> digits[v / 10] + "十" + digits[v % 10]
    }
    return when {
        n < 1 -> "零"
        n < 100 -> below100(n)
        n % 100 == 0 -> digits[n / 100] + "百"
        else -> digits[n / 100] + "百" + (if (n % 100 < 10) "零" else "") + below100(n % 100)
    }
}

/**
 * 编辑一条规则：正文多行编辑，底部「保存」，弹窗里另给「删除这条」。
 *
 * 保存/删除都带清单里的 `hash`：文件在这期间被别人改过，守护回 stale，
 * 这里如实提示并让用户刷新，而不是把新旧内容揉在一起写回去。
 */
@Composable
private fun RuleEditDialog(
    host: ModuleHost,
    rule: GuardRule,
    ordinal: Int,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
    onDeleted: () -> Unit,
) {
    // 编辑器里就是文件里的原样正文：改什么存什么，不再替用户抹任何标记。
    val input = rememberTextFieldState(rule.text)
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // 失败原因就摆在输入框下面：提示条在弹窗后面，弹着窗时用户看不见。
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    FathomDialog(
        onDismiss = onDismiss,
        title = if (rule.section.isBlank()) "编辑规则" else rule.section,
        message = "${rule.fileLabel} · 第${cnOrdinal(ordinal)}条",
        confirm = FathomDialogAction(
            label = if (busy) "保存中…" else "保存",
            enabled = !busy && input.text.isNotBlank(),
            onClick = save@{
                if (busy) return@save
                busy = true
                error = null
                scope.launch {
                    val text = input.text.toString()
                    val result = runCatching {
                        host.json(
                            "/api/v1/rules/edit",
                            method = "POST",
                            body = JSONObject()
                                .put("file", rule.file)
                                .put("line", rule.line)
                                .put("hash", rule.hash)
                                .put("text", text)
                                .toString(),
                        )
                    }
                    busy = false
                    val e = result.exceptionOrNull()
                    if (e != null) error = e.message ?: "网络错误" else onSaved(text.trim())
                }
            },
        ),
        cancel = FathomDialogAction(
            label = "关闭",
            tone = FathomButtonTone.Transparent,
            enabled = !busy,
            onClick = onDismiss,
        ),
    ) {
        FathomInput(
            state = input,
            placeholder = "规则正文（首行不用写 - ）",
            maxLines = 6,
            glass = false,
            fill = FathomColors.Track,
            modifier = Modifier.fillMaxWidth(),
        )
        val message = error
        if (message != null) {
            Spacer(Modifier.height(FathomSpace.sm))
            Text(
                text = "没保存上：$message",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Red,
            )
        }
        Spacer(Modifier.height(FathomSpace.sm))
        FathomButton(
            text = "删除这条",
            onClick = { confirmDelete = true },
            tone = FathomButtonTone.Ghost,
            size = FathomButtonSize.Small,
            enabled = !busy,
        )
    }

    if (confirmDelete) {
        FathomDialog(
            onDismiss = { confirmDelete = false },
            title = "删除这条规则？",
            message = "会从 ${rule.fileLabel} 里整块删掉（含缩进续行），其余内容不动。",
            confirm = FathomDialogAction(
                label = "删除",
                tone = FathomButtonTone.Danger,
                onClick = delete@{
                    if (busy) return@delete
                    busy = true
                    error = null
                    // 关掉确认层、保留编辑层：删除失败时错误还能显示在同一个弹窗里
                    confirmDelete = false
                    scope.launch {
                        val result = runCatching {
                            host.json(
                                "/api/v1/rules/delete",
                                method = "POST",
                                body = JSONObject()
                                    .put("file", rule.file)
                                    .put("line", rule.line)
                                    .put("hash", rule.hash)
                                    .toString(),
                            )
                        }
                        busy = false
                        val e = result.exceptionOrNull()
                        if (e != null) error = e.message ?: "网络错误" else onDeleted()
                    }
                },
            ),
            cancel = FathomDialogAction(
                label = "取消",
                tone = FathomButtonTone.Transparent,
                onClick = { confirmDelete = false },
            ),
        )
    }
}

/** /api/v1/rules 的一条：行号与 hash 是写回时的定位凭据。 */
data class GuardRule(
    val id: String,
    val file: String,
    val fileLabel: String,
    val section: String,
    val line: Int,
    val text: String,
    val hash: String,
)

fun parseRules(root: JSONObject): List<GuardRule> {
    val arr = root.optJSONArray("rules") ?: return emptyList()
    val out = ArrayList<GuardRule>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        out.add(
            GuardRule(
                id = o.optString("id"),
                file = o.optString("file"),
                fileLabel = o.optString("fileLabel"),
                section = o.optString("section"),
                line = o.optInt("line"),
                text = o.optString("text"),
                hash = o.optString("hash"),
            ),
        )
    }
    return out
}
