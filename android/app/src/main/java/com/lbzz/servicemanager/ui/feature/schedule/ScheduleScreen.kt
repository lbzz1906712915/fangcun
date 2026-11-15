package com.lbzz.servicemanager.ui.feature.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.GuardColors
import com.lbzz.guard.components.GuardToggleSwitch
import com.lbzz.guard.components.GuardFonts
import com.lbzz.guard.components.GuardRadius
import com.lbzz.guard.components.GuardSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.SubPageHint
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 定时任务页（原 page_schedule）。
 *
 * 口径照旧（2026-11-07 改版）：清单来自 GET /api/v1/schedule/tasks；点整张卡看运行流水
 * （GET /api/v1/schedule/tasks/{id}）。管理四件事——开关（点开关本身）、改时刻（时刻框右端笔）、
 * 立即运行（时刻框右端闪电）、以及清单之外的删除/恢复不在这里做（任务本体归守护代码）。
 *
 * 点击分工照抄旧实现：开关=启停，笔=改时刻，卡片其余地方（含时刻那一格）=执行情况。
 * 平板按宽度横向铺卡（每列至少 330dp、最多 4 列），手机单列。
 */
@Composable
fun ScheduleScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    var tasks by remember { mutableStateOf<List<ScheduleTask>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var editTarget by remember { mutableStateOf<ScheduleTask?>(null) }
    var detailTarget by remember { mutableStateOf<ScheduleTask?>(null) }
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    val scope = rememberCoroutineScope()

    /** 拉排班清单：首次先挂"读取中"，失败不清旧行，只在顶部说明这次没刷上。 */
    suspend fun load() {
        runCatching { parseTasks(GuardApi.json("/api/v1/schedule/tasks")) }
            .onSuccess { tasks = it; error = null }
            .onFailure { error = it.message ?: "读取失败" }
        refreshing = false
    }

    fun postEnabled(task: ScheduleTask, on: Boolean) {
        val key = "${task.id}:enabled"
        if (busy[key] == true) return
        busy[key] = true
        scope.launch {
            val e = runCatching {
                GuardApi.json(
                    "/api/v1/schedule/tasks/${task.id}/enabled",
                    method = "POST",
                    body = JSONObject().put("enabled", on).toString(),
                )
            }.exceptionOrNull()
            busy.remove(key)
            if (e != null) notice = "「${task.name}」开关没改成：${e.message ?: "网络错误"}"
            load()
        }
    }

    fun postTime(task: ScheduleTask, value: String) {
        val key = "${task.id}:time"
        if (busy[key] == true) return
        busy[key] = true
        scope.launch {
            val res = runCatching {
                GuardApi.json(
                    "/api/v1/schedule/tasks/${task.id}/time",
                    method = "POST",
                    body = JSONObject().put("time", value).toString(),
                )
            }
            busy.remove(key)
            val why = res.exceptionOrNull()?.let { it.message ?: "网络错误" }
                ?: runCatching { res.getOrNull()?.optString("message").orEmpty() }.getOrDefault("")
            if (why.isNotBlank()) notice = "时刻没改成：$why"
            load()
        }
    }

    /** 立即运行：守护当场跑一次并同步等结果，HTTP 200 只代表"跑完了"，成败看 task.lastOk。 */
    fun postRun(task: ScheduleTask) {
        val key = "${task.id}:run"
        if (busy[key] == true) return
        busy[key] = true
        scope.launch {
            val res = runCatching {
                GuardApi.json(
                    "/api/v1/schedule/tasks/${task.id}/run",
                    method = "POST",
                    body = "{}",
                    readTimeoutMs = 320_000,
                )
            }
            busy.remove(key)
            val e = res.exceptionOrNull()
            if (e != null) {
                notice = "「${task.name}」没跑起来：${e.message ?: "网络错误"}"
            } else {
                val resp = res.getOrNull()
                val done = resp?.optJSONObject("task")
                val secs = if (resp != null && !resp.isNull("seconds")) resp.optDouble("seconds") else 0.0
                when {
                    done == null -> notice = "「${task.name}」跑完了，但回包没有任务状态"
                    done.optBoolean("lastOk") -> notice = "「${task.name}」跑完了（${fmtSeconds(secs)}）"
                    else -> notice = "「${task.name}」跑失败了：${done.optString("lastResult", "无原因")}"
                }
            }
            load()
        }
    }

    LaunchedEffect(Unit) { load() }

    // 提示条替旧 Toast：同一条消息停留 2.6 秒后自己退场
    LaunchedEffect(notice) {
        val shown = notice ?: return@LaunchedEffect
        delay(2600)
        if (notice == shown) notice = null
    }

    GuardSubPage(
        title = "定时任务",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = { refreshing = true; scope.launch { load() } },
    ) {
        Box(Modifier.fillMaxSize()) {
            val list = tasks
            if (list == null) {
                if (error == null) {
                    LoadingBlock("正在读取排班…")
                } else {
                    SubPageHint("定时任务加载失败：$error")
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    // 旧页口径：宽度 ≥600dp 才分栏，每列至少 330dp，最多 4 列
                    val columns = if (maxWidth >= 600.dp) {
                        (maxWidth / 330.dp).toInt().coerceIn(1, 4)
                    } else 1
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = GuardSpace.pageEdge,
                            top = GuardSpace.xs,
                            end = GuardSpace.pageEdge,
                            bottom = GuardSpace.xxl,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(GuardSpace.lg),
                        verticalArrangement = Arrangement.spacedBy(GuardSpace.lg),
                    ) {
                        if (error != null) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = "定时任务加载失败：$error",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = GuardFonts.Mono),
                                    color = GuardColors.Red,
                                )
                            }
                        }
                        if (list.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = "守护里没有排班任务",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = GuardColors.Muted,
                                )
                            }
                        }
                        items(list, key = { it.id }) { task ->
                            ScheduleCard(
                                task = task,
                                enabledBusy = busy["${task.id}:enabled"] == true,
                                runBusy = busy["${task.id}:run"] == true,
                                onToggle = { on -> postEnabled(task, on) },
                                onEditTime = { editTarget = task },
                                onRun = { postRun(task) },
                                onOpenDetail = { detailTarget = task },
                            )
                        }
                    }
                }
            }
            notice?.let { NoticeBar(it, Modifier.align(Alignment.BottomCenter)) }
        }
    }

    val editing = editTarget
    if (editing != null) {
        ScheduleTimeDialog(
            task = editing,
            onDismiss = { editTarget = null },
            onSubmit = { value ->
                editTarget = null
                postTime(editing, value)
            },
        )
    }

    val watching = detailTarget
    if (watching != null) {
        ScheduleDetailDialog(task = watching, onDismiss = { detailTarget = null })
    }
}

// ---- 数据 ----

private data class ScheduleTask(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val tag: String,
    val ai: Boolean,
    val purpose: String,
    val time: String,
    val timeEditable: Boolean,
    val scheduleLabel: String,
    val nextRunAt: Long?,
    val doneToday: Boolean?,
    val lastRunAt: Long,
    val lastOk: Boolean,
    val lastTrigger: String,
    val lastResult: String,
)

private data class ScheduleRun(val line: String, val result: String, val ok: Boolean)

private data class ScheduleDetail(val state: String, val runs: List<ScheduleRun>)

private fun parseTasks(root: JSONObject): List<ScheduleTask> {
    val arr = root.optJSONArray("tasks") ?: JSONArray()
    val out = ArrayList<ScheduleTask>(arr.length())
    for (i in 0 until arr.length()) {
        out.add((arr.optJSONObject(i) ?: continue).toTask())
    }
    return out
}

private fun JSONObject.toTask(): ScheduleTask {
    val rawId = optString("id")
    return ScheduleTask(
        id = rawId,
        name = optString("name", rawId).ifBlank { rawId },
        enabled = optBoolean("enabled"),
        tag = optString("tag"),
        ai = optBoolean("ai"),
        purpose = optString("purpose"),
        time = optString("time", "--:--"),
        timeEditable = optBoolean("timeEditable"),
        scheduleLabel = optString("scheduleLabel"),
        nextRunAt = if (isNull("nextRunAt")) null else optLong("nextRunAt"),
        doneToday = if (isNull("doneToday")) null else optBoolean("doneToday"),
        lastRunAt = if (isNull("lastRunAt")) 0L else optLong("lastRunAt"),
        lastOk = optBoolean("lastOk"),
        lastTrigger = optString("lastTrigger"),
        lastResult = optString("lastResult"),
    )
}

/** 下次运行那一行：停用与未知两种情况分开说，null（未知）不当成 false 渲染。 */
private fun nextText(task: ScheduleTask): String {
    if (!task.enabled) return "已停用 · 到点也不会跑"
    val next = task.nextRunAt ?: return task.scheduleLabel
    val tail = if (task.doneToday == true) " · 今天已跑过" else ""
    return "${task.scheduleLabel} · 下次 ${fmtTs(next)}（${fmtIn(next)}）$tail"
}

private fun lastText(task: ScheduleTask): String =
    if (task.lastRunAt <= 0L) {
        "还没有跑过 · 可点下面立即运行试一次"
    } else {
        "上次 ${fmtTs(task.lastRunAt)} · ${triggerText(task.lastTrigger)} · " +
            (if (task.lastOk) "成功" else "失败")
    }

private fun parseScheduleDetail(o: JSONObject): ScheduleDetail {
    val t = o.optJSONObject("task") ?: JSONObject()
    val sb = StringBuilder()
    sb.append(
        if (t.optBoolean("enabled")) t.optString("scheduleLabel")
        else "已停用 · " + t.optString("scheduleLabel"),
    )
    if (!t.isNull("nextRunAt")) {
        val next = t.optLong("nextRunAt")
        sb.append(" · 下次 ").append(fmtTs(next)).append("（").append(fmtIn(next)).append("）")
    }
    if (!t.isNull("doneToday")) sb.append(if (t.optBoolean("doneToday")) " · 今天已交差" else " · 今天还没跑")
    val stats = o.optJSONObject("runStats")
    if (stats != null && stats.optInt("kept") > 0) {
        sb.append("\n最近 ").append(stats.optInt("kept")).append(" 次：成功 ").append(stats.optInt("ok"))
            .append(" · 失败 ").append(stats.optInt("fail"))
    }
    // 记忆提炼这类任务还带自己的专用会话：没有流水时至少知道该去哪看后续
    val scratch = t.optJSONObject("detail")?.optString("scratchSessionId").orEmpty()
    if (scratch.isNotBlank()) sb.append("\n提炼会话：").append(scratch)

    val raw = o.optJSONArray("runs") ?: JSONArray()
    val runs = ArrayList<ScheduleRun>(raw.length())
    for (i in 0 until raw.length()) {
        val r = raw.optJSONObject(i) ?: continue
        val ok = r.optBoolean("ok")
        val secs = if (r.isNull("seconds")) "" else " · ${r.optDouble("seconds")}s"
        runs.add(
            ScheduleRun(
                line = "${fmtTs(r.optLong("at"))} · ${triggerText(r.optString("trigger"))} · " +
                    (if (ok) "成功" else "失败") + secs,
                result = r.optString("result"),
                ok = ok,
            ),
        )
    }
    return ScheduleDetail(state = sb.toString(), runs = runs)
}

/** 这一班是谁触发的：守护给的英文口径，App 翻成人话，未知值不猜。 */
private fun triggerText(trigger: String): String = when (trigger) {
    "manual" -> "手动"
    "startup" -> "启动补跑"
    "retry" -> "失败重试"
    "schedule" -> "到点"
    else -> trigger
}

private fun fmtTs(ms: Long): String =
    if (ms <= 0L) "--" else SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ms))

private fun fmtIn(ms: Long): String {
    var left = ((ms - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
    val d = left / 86400; left %= 86400
    val h = left / 3600; left %= 3600
    val m = left / 60
    return if (d > 0L) "${d}天${h}小时后" else if (h > 0L) "${h}小时${m}分后" else if (m > 0L) "${m}分后" else "不到 1 分钟后"
}

private fun fmtSeconds(sec: Double): String =
    if (sec.isNaN() || sec <= 0.0) "--" else if (sec >= 60.0) "%.1f 分钟".format(sec / 60.0) else "%.1f 秒".format(sec)

// ---- 组件 ----

/** 一任务一卡：开关、改时刻、立即运行；点卡片其余地方看运行流水。 */
@Composable
private fun ScheduleCard(
    task: ScheduleTask,
    enabledBusy: Boolean,
    runBusy: Boolean,
    onToggle: (Boolean) -> Unit,
    onEditTime: () -> Unit,
    onRun: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(GuardRadius.pill))
            .background(GuardColors.Card)
            .clickable(role = Role.Button, onClick = onOpenDetail)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    // 卡片标题最多 8 个字（2026-10-30 用户要求），弹窗与提示里仍用全名
                    text = if (task.name.length > 8) task.name.take(8) + "…" else task.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = GuardColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (task.tag.isNotBlank()) {
                    Spacer(Modifier.width(GuardSpace.md))
                    Pill(task.tag, GuardColors.Muted, bold = false)
                }
                if (task.ai) {
                    Spacer(Modifier.width(GuardSpace.sm))
                    Pill("AI", GuardColors.Accent, bold = true)
                }
            }
            Spacer(Modifier.width(GuardSpace.md))
            GuardToggleSwitch(
                checked = task.enabled,
                onCheckedChange = { if (!enabledBusy) onToggle(it) },
                enabled = !enabledBusy,
            )
        }

        if (task.purpose.isNotBlank()) {
            Text(
                text = task.purpose,
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.FgSoft,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = GuardSpace.sm),
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = GuardSpace.lg)
                .clip(RoundedCornerShape(9.dp))
                .background(GuardColors.CardInner)
                .padding(start = GuardSpace.lg, end = GuardSpace.md, top = GuardSpace.md, bottom = GuardSpace.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = task.time,
                style = MaterialTheme.typography.titleLarge.copy(fontFamily = GuardFonts.Mono),
                color = if (task.enabled) GuardColors.White else GuardColors.White.copy(alpha = 0.45f),
                maxLines = 1,
            )
            Text(
                text = nextText(task),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = GuardFonts.Mono),
                color = GuardColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = GuardSpace.lg),
            )
            if (task.timeEditable) {
                Spacer(Modifier.width(GuardSpace.md))
                GlyphChip(glyph = "✎", sizeDp = 28, onClick = onEditTime)
            }
            Spacer(Modifier.width(GuardSpace.md))
            GlyphChip(
                glyph = "▶",
                sizeDp = 34,
                busy = runBusy,
                onClick = onRun,
            )
        }

        Text(
            text = lastText(task),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = GuardFonts.Mono),
            color = when {
                task.lastRunAt <= 0L -> GuardColors.MutedDim
                task.lastOk -> GuardColors.Green
                else -> GuardColors.Amber
            },
            modifier = Modifier.padding(top = GuardSpace.md),
        )
        if (task.lastResult.isNotBlank()) {
            Text(
                text = task.lastResult,
                style = MaterialTheme.typography.labelSmall,
                color = if (task.lastRunAt <= 0L || task.lastOk) GuardColors.MutedDim else GuardColors.Amber,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = GuardSpace.xxs),
            )
        }
    }
}

@Composable
private fun Pill(text: String, color: Color, bold: Boolean) {
    Box(
        Modifier
            .clip(RoundedCornerShape(GuardRadius.pill))
            .background(GuardColors.GreenSoft)
            .padding(horizontal = 7.dp, vertical = 1.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 时刻框右端的小圆片动作：改时刻（笔）／立即运行（▶），忙时压暗且不可点。 */
@Composable
private fun GlyphChip(
    glyph: String,
    sizeDp: Int,
    busy: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(sizeDp.dp)
            .graphicsLayer { alpha = if (busy) 0.45f else 1f }
            .clip(RoundedCornerShape(9.dp))
            .background(GuardColors.Panel)
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            style = MaterialTheme.typography.labelMedium,
            color = GuardColors.Accent,
        )
    }
}

@Composable
private fun NoticeBar(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(horizontal = GuardSpace.pageEdge, vertical = GuardSpace.lg)
            .clip(RoundedCornerShape(GuardRadius.pill))
            .background(GuardColors.Panel)
            .padding(horizontal = GuardSpace.xl, vertical = GuardSpace.md),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = GuardColors.FgSoft)
    }
}

/**
 * 点任务卡看执行情况：清单只带最后一次，完整流水走 GET /api/v1/schedule/tasks/{id}。
 * 打开即先挂"正在读"，回包前不给任何结论。
 */
@Composable
private fun ScheduleDetailDialog(task: ScheduleTask, onDismiss: () -> Unit) {
    var detail by remember(task.id) { mutableStateOf<ScheduleDetail?>(null) }
    var loadError by remember(task.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(task.id) {
        runCatching { parseScheduleDetail(GuardApi.json("/api/v1/schedule/tasks/${task.id}")) }
            .onSuccess { detail = it }
            .onFailure { loadError = it.message ?: "读取失败" }
    }

    val loaded = detail
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GuardColors.Panel,
        shape = RoundedCornerShape(GuardRadius.card),
        title = {
            Text(
                text = task.name,
                style = MaterialTheme.typography.titleLarge,
                color = GuardColors.White,
            )
        },
        text = {
            val stateText = when {
                loaded != null -> loaded.state
                loadError != null -> "读不到执行情况：$loadError"
                else -> "正在读这台守护的运行记录…"
            }
            Column {
                Text(
                    text = stateText,
                    style = MaterialTheme.typography.bodySmall,
                    color = GuardColors.Muted,
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = GuardSpace.lg)
                        .height(1.dp)
                        .background(GuardColors.Border),
                )
                if (loaded != null) {
                    if (loaded.runs.isEmpty()) {
                        Text(
                            text = "这台守护还没留它的运行记录：刚登记、刚被删除过，或还没到点。可点「立即运行」试一次。",
                            style = MaterialTheme.typography.bodySmall,
                            color = GuardColors.MutedDim,
                            modifier = Modifier.padding(top = GuardSpace.lg),
                        )
                    } else {
                        LazyColumn(
                            Modifier
                                .fillMaxWidth()
                                .height(300.dp)
                                .padding(top = GuardSpace.lg),
                        ) {
                            itemsIndexed(loaded.runs) { index, run ->
                                Column(Modifier.padding(top = if (index == 0) 0.dp else GuardSpace.sm)) {
                                    Text(
                                        text = run.line,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = GuardFonts.Mono),
                                        color = if (run.ok) GuardColors.Green else GuardColors.Red,
                                    )
                                    if (run.result.isNotBlank()) {
                                        Text(
                                            text = run.result,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (run.ok) GuardColors.MutedDim else GuardColors.Amber,
                                            maxLines = 5,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = GuardSpace.xxs),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = GuardColors.Accent) }
        },
    )
}

/** 改时刻：校验交给守护（它才知道这个任务能不能改时刻），失败原因原样上屏。 */
@Composable
private fun ScheduleTimeDialog(
    task: ScheduleTask,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var text by remember(task.id) { mutableStateOf(task.time) }
    var hint by remember(task.id) { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(task.id) {
        delay(120)
        runCatching { focus.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GuardColors.Panel,
        shape = RoundedCornerShape(GuardRadius.card),
        title = {
            Text(
                text = "运行时刻 · ${task.name}",
                style = MaterialTheme.typography.titleLarge,
                color = GuardColors.White,
            )
        },
        text = {
            Column {
                TextField(
                    value = text,
                    onValueChange = { if (it.length <= 5) { text = it; hint = null } },
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "HH:MM，24 小时制，例如 03:30",
                            style = MaterialTheme.typography.bodySmall,
                            color = GuardColors.MutedDim,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = GuardFonts.Mono),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = GuardColors.CardInner,
                        unfocusedContainerColor = GuardColors.CardInner,
                        focusedIndicatorColor = GuardColors.Accent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = GuardColors.White,
                        unfocusedTextColor = GuardColors.White,
                        cursorColor = GuardColors.Accent,
                        focusedPlaceholderColor = GuardColors.MutedDim,
                        unfocusedPlaceholderColor = GuardColors.MutedDim,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus),
                )
                val warn = hint
                if (warn != null) {
                    Text(
                        text = warn,
                        style = MaterialTheme.typography.labelSmall,
                        color = GuardColors.Red,
                        modifier = Modifier.padding(top = GuardSpace.sm),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val value = text.trim()
                if (value.isEmpty()) hint = "先填上时刻，例如 03:30" else onSubmit(value)
            }) { Text("保存", color = GuardColors.Accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = GuardColors.Muted) }
        },
    )
}
