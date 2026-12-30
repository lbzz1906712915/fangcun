package com.lbzz.fangcun.plugin.env

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.guard.plugin.FangcunToolCard
import com.lbzz.guard.plugin.ModuleHost
import com.lbzz.guard.plugin.ToolCardSpec
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPageHint
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.LoadingBlock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal data class RuntimeLog(val version: String, val date: String, val note: String)

internal data class RuntimeInfo(
    val id: String,
    val label: String,
    val version: String,
    val targetVersion: String,
    val channel: String,
    val provider: String,
    val missing: Boolean,
    val description: String,
    val changelog: List<RuntimeLog>,
)

private data class EnvCheck(val latest: String?, val updateAvailable: Boolean, val note: String?)

private val RuntimeNames = mapOf(
    "python" to "Python",
    "node" to "Node.js",
    "jdk" to "JDK",
    "gradle" to "Gradle",
    "android-sdk" to "Android SDK",
    "frpc" to "frpc",
    "uv" to "uv",
    "opencode" to "OpenCode",
    "go" to "Go",
    "postgresql" to "PostgreSQL",
)

internal fun parseRuntimes(root: JSONObject): List<RuntimeInfo> {
    val arr = root.optJSONArray("units") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        if (o.optString("kind") != "runtime") return@mapNotNull null
        val id = o.optString("id")
        val status = o.optString("status")
        val logs = o.optJSONArray("changelog") ?: JSONArray()
        RuntimeInfo(
            id = id,
            label = RuntimeNames[id] ?: id,
            version = o.optString("version").ifBlank { status }.ifBlank { o.optString("currentVersion") },
            targetVersion = o.optString("targetVersion"),
            channel = o.optString("channel").ifBlank { "stable" },
            provider = o.optString("provider").ifBlank { "manual" },
            missing = status == "missing",
            description = o.optString("description").takeUnless { it == "null" }.orEmpty(),
            changelog = (0 until logs.length()).mapNotNull { idx ->
                val log = logs.optJSONObject(idx) ?: return@mapNotNull null
                val note = log.optString("note").takeUnless { it == "null" }.orEmpty()
                if (note.isBlank()) return@mapNotNull null
                RuntimeLog(
                    version = log.optString("version"),
                    date = log.optString("date").takeUnless { it == "null" }.orEmpty(),
                    note = note,
                )
            },
        )
    }
}

/** 环境页：检查更新在顶栏右上角，下面逐条运行时。 */
class EnvModule : FangcunModule, FangcunToolCard {
    @Composable
    override fun Content(host: ModuleHost, onBack: () -> Unit) {
        EnvScreen(host, onBack)
    }

    @Composable
    override fun ToolCard(host: ModuleHost): ToolCardSpec {
        val spec by produceState(
            initialValue = ToolCardSpec("环境", "受管运行时", icon = "tool_package"),
            host,
        ) {
            value = try {
                val list = parseRuntimes(host.json("/api/v1/units?kind=runtime"))
                val missing = list.count { it.missing }
                val outdated = list.count {
                    !it.missing && it.targetVersion.isNotBlank() && it.version != it.targetVersion
                }
                ToolCardSpec(
                    title = "环境",
                    description = when {
                        list.isEmpty() -> "暂无运行时"
                        missing > 0 -> "$missing 个未安装"
                        outdated > 0 -> "$outdated 个可更新"
                        else -> "全部就绪"
                    },
                    value = list.size.toString(),
                    unit = "个",
                    warn = missing > 0 || outdated > 0,
                    icon = "tool_package",
                )
            } catch (e: Exception) {
                ToolCardSpec("环境", "读取失败", value = "--", warn = true, icon = "tool_package")
            }
        }
        return spec
    }
}

@Composable
fun EnvScreen(
    host: ModuleHost,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    var runtimes by remember { mutableStateOf<List<RuntimeInfo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var checkingAll by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var detail by remember { mutableStateOf<RuntimeInfo?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val checks = remember { mutableStateMapOf<String, EnvCheck>() }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        runCatching { parseRuntimes(host.json("/api/v1/units?kind=runtime")) }
            .onSuccess { runtimes = it; error = null }
            .onFailure {
                error = it.message ?: "读取失败"
                if (runtimes == null) notice = "环境清单读取失败：${it.message ?: "无响应"}"
            }
        refreshing = false
    }

    suspend fun checkOne(runtime: RuntimeInfo) {
        if (runtime.missing) return
        runCatching {
            host.json(
                "/api/v1/units/${runtime.id}/actions/check",
                method = "POST",
                body = "{}",
                readTimeoutMs = 30_000,
            )
        }
            .onSuccess { out ->
                checks[runtime.id] = EnvCheck(
                    latest = out.optString("latest").takeIf { it.isNotBlank() && it != "null" },
                    updateAvailable = out.optBoolean("updateAvailable"),
                    note = out.optString("note").takeIf { it.isNotBlank() && it != "null" },
                )
            }
            .onFailure { notice = "${runtime.label} 检查失败：${it.message ?: "无响应"}" }
    }

    fun checkAll() {
        if (checkingAll) return
        val targets = runtimes.orEmpty().filter { !it.missing }
        if (targets.isEmpty()) return
        checkingAll = true
        scope.launch {
            try {
                coroutineScope {
                    targets.map { runtime -> async { checkOne(runtime) } }.awaitAll()
                }
            } finally {
                checkingAll = false
            }
        }
    }

    fun installRuntime(runtime: RuntimeInfo) {
        if (runtime.id in busy) return
        busy = busy + runtime.id
        scope.launch {
            val result = runCatching {
                host.json(
                    "/api/v1/units/${runtime.id}/actions/update",
                    method = "POST",
                    body = "{}",
                    readTimeoutMs = 20 * 60 * 1000,
                )
            }
            busy = busy - runtime.id
            result.onSuccess {
                checks.remove(runtime.id)
                load()
                notice = "${runtime.label} 已安装"
            }.onFailure {
                notice = "${runtime.label} 下载失败：${it.message ?: "无响应"}"
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    Box(modifier.fillMaxSize()) {
        FathomSubPage(
            title = "环境",
            onBack = onBack,
            modifier = Modifier,
            insetTop = insetTop,
            refreshing = refreshing,
            onRefresh = {
                refreshing = true
                scope.launch { load() }
            },
            actions = {
                FathomButton(
                    text = if (checkingAll) "检查中…" else "检查更新",
                    onClick = ::checkAll,
                    size = FathomButtonSize.Small,
                    tone = FathomButtonTone.Ghost,
                    enabled = !checkingAll && runtimes.orEmpty().any { !it.missing },
                )
            },
        ) { topInset ->
            Box(Modifier.fillMaxSize()) {
                val list = runtimes
                when {
                    list == null && error == null -> LoadingBlock("正在读取环境…")
                    list == null -> FathomSubPageHint("环境加载失败：$error")
                    list.isEmpty() -> FathomSubPageHint("没有登记运行时")
                    else -> FathomSubPageList(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = FathomSpace.pageEdge,
                            top = topInset + FathomSpace.xs,
                            end = FathomSpace.pageEdge,
                            bottom = FathomSpace.xxl,
                        ),
                    ) {
                        items(list, key = { it.id }) { runtime ->
                            RuntimeRow(
                                runtime = runtime,
                                check = checks[runtime.id],
                                busy = runtime.id in busy,
                                onInstall = { installRuntime(runtime) },
                                onClick = { detail = runtime },
                            )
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
    }

    detail?.let { runtime ->
        RuntimeDetailDialog(runtime = runtime, onDismiss = { detail = null })
    }
}

/** 运行时行：名字 + 状态副行，右侧版本；缺失时右侧改成下载按钮，整行点开详情。 */
@Composable
private fun RuntimeRow(
    runtime: RuntimeInfo,
    check: EnvCheck?,
    busy: Boolean,
    onInstall: () -> Unit,
    onClick: () -> Unit,
) {
    val hint = runtimeHint(runtime, check)
    FathomListCard(
        title = runtime.label,
        subtitle = hint.first,
        subtitleColor = hint.second,
        onClick = onClick,
        trailing = {
            if (runtime.missing) {
                FathomButton(
                    text = if (busy) "下载中…" else "下载",
                    onClick = onInstall,
                    size = FathomButtonSize.Small,
                    tone = FathomButtonTone.Primary,
                    enabled = !busy,
                )
            } else {
                Text(
                    text = runtime.version,
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

private fun runtimeHint(runtime: RuntimeInfo, check: EnvCheck?): Pair<String, Color> {
    if (runtime.missing) {
        val target = runtime.targetVersion.takeIf { it.isNotBlank() }
        val text = if (target != null) "目录里还没有这个运行时，可下载 $target" else "目录里还没有这个运行时"
        return text to FathomColors.Amber
    }
    if (check != null) {
        if (check.updateAvailable && check.latest != null) {
            return "可更新到 ${check.latest}" to FathomColors.AccentHi
        }
        if (check.note != null) return check.note to FathomColors.Amber
        if (check.latest != null) return "已是最新 ${check.latest}" to FathomColors.Green
        return "上游没有返回可用版本" to FathomColors.Amber
    }
    return (if (runtime.channel == "pinned") "锁定通道：${runtime.provider}" else runtime.provider) to
        FathomColors.MutedDim
}

/** 环境详情弹窗：一句话用途 + 最近的更新日志。 */
@Composable
private fun RuntimeDetailDialog(runtime: RuntimeInfo, onDismiss: () -> Unit) {
    FathomDialog(
        onDismiss = onDismiss,
        title = runtime.label,
        message = runtime.description.takeIf { it.isNotBlank() },
        confirm = FathomDialogAction("知道了") { onDismiss() },
        content = {
            Column(
                Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
            ) {
                Text(
                    text = "最近更新",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                )
                if (runtime.changelog.isEmpty()) {
                    Text(
                        text = "暂无更新日志",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.MutedDim,
                    )
                } else {
                    runtime.changelog.forEach { log ->
                        Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = log.version,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = FathomColors.White,
                                )
                                if (log.date.isNotBlank()) {
                                    Spacer(Modifier.width(FathomSpace.sm))
                                    Text(
                                        text = log.date,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = FathomColors.MutedDim,
                                    )
                                }
                            }
                            Text(
                                text = log.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = FathomColors.FgSoft,
                            )
                        }
                    }
                }
            }
        },
    )
}
