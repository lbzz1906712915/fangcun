package com.lbzz.servicemanager.ui.feature.schedule

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.guard.components.FathomSubPageHint
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 定时任务页（原 page_schedule）。
 *
 * 口径（2026-11-19 资产面）：清单来自 GET /api/v1/units?kind=task（unit.detail 就是任务行，
 * hidden/removed 不展示）；点整张卡看运行流水（GET /api/v1/units/{id} 的 runs/runStats）。
 * 管理四件事——开关、改时刻、立即运行都走同一动作通道
 * POST /api/v1/units/{id}/actions/{enable|disable|set-time|run}；
 * 删除/恢复不在这里做（任务本体归守护代码）。
 *
 * 点击分工：整张卡看执行情况，右侧只留「立即运行」；时刻不在 App 上改。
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
    var detailTarget by remember { mutableStateOf<ScheduleTask?>(null) }
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    val scope = rememberCoroutineScope()

    /** 拉排班清单：首次先挂"读取中"，失败不清旧行，只在顶部说明这次没刷上。 */
    suspend fun load() {
        runCatching { parseTasks(GuardApi.json("/api/v1/units?kind=task")) }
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
                    "/api/v1/units/${task.id}/actions/${if (on) "enable" else "disable"}",
                    method = "POST",
                    body = "{}",
                )
            }.exceptionOrNull()
            busy.remove(key)
            if (e != null) notice = "「${task.name}」开关没改成：${e.message ?: "网络错误"}"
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
                    "/api/v1/units/${task.id}/actions/run",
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

    GuardSubPage(
        title = "定时任务",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch {
                try {
                    load()
                } finally {
                    refreshing = false
                }
            }
        },
    ) { topInset ->
        Box(Modifier.fillMaxSize()) {
            val list = tasks
            if (list == null) {
                if (error == null) {
                    LoadingBlock("正在读取排班…")
                } else {
                    FathomSubPageHint("定时任务加载失败：$error")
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
                            start = FathomSpace.pageEdge,
                            top = topInset + FathomSpace.xs,
                            end = FathomSpace.pageEdge,
                            bottom = FathomSpace.xxl,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.subPageList),
                    ) {
                        if (error != null) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = "定时任务加载失败：$error",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                                    color = FathomColors.Red,
                                )
                            }
                        }
                        if (list.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = "守护里没有排班任务",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = FathomColors.Muted,
                                )
                            }
                        }
                        items(list, key = { it.id }) { task ->
                            ScheduleCard(
                                task = task,
                                enabledBusy = busy["${task.id}:enabled"] == true,
                                runBusy = busy["${task.id}:run"] == true,
                                onToggle = { on -> postEnabled(task, on) },
                                onRun = { postRun(task) },
                                onOpenDetail = { detailTarget = task },
                            )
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
    val scheduleLabel: String,
    /** 巡检类任务的周期（秒）；每日点分任务为 null。 */
    val intervalSeconds: Long?,
    val nextRunAt: Long?,
    val lastRunAt: Long,
    val lastOk: Boolean,
    /** 自毁日期 YYYY-MM-DD：非空表示这班到那天播完就自动摘掉排班。 */
    val retireDate: String?,
)

private data class ScheduleRun(val line: String, val result: String, val ok: Boolean)

private data class ScheduleDetail(val runs: List<ScheduleRun>)

private fun parseTasks(root: JSONObject): List<ScheduleTask> {
    val arr = root.optJSONArray("units") ?: JSONArray()
    val out = ArrayList<ScheduleTask>(arr.length())
    for (i in 0 until arr.length()) {
        val unit = arr.optJSONObject(i) ?: continue
        // 常驻能力型任务（连接保活）在服务卡里，已删除的排班也不进清单
        if (unit.optBoolean("hidden") || unit.optBoolean("removed")) continue
        out.add((unit.optJSONObject("detail") ?: continue).toTask())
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
        scheduleLabel = optString("scheduleLabel"),
        intervalSeconds = if (isNull("everySeconds")) null else optLong("everySeconds"),
        nextRunAt = if (isNull("nextRunAt")) null else optLong("nextRunAt"),
        lastRunAt = if (isNull("lastRunAt")) 0L else optLong("lastRunAt"),
        lastOk = optBoolean("lastOk"),
        retireDate = if (isNull("retireDate")) null else optString("retireDate").ifBlank { null },
    )
}

/**
 * 卡片左侧的大字：每日点分任务写时刻（03:40），巡检任务写周期（每 1.5 小时）。
 * 巡检类没有「每天几点」这回事，写时刻会让人误以为它每天只跑一次。
 */
private fun cycleText(task: ScheduleTask): String {
    val sec = task.intervalSeconds ?: return task.time
    val hours = sec / 3600.0
    return when {
        sec % 1800 == 0L && hours % 1.0 == 0.0 -> "每 ${hours.toInt()} 小时"
        sec % 1800 == 0L -> "每 ${hours} 小时"
        sec % 60 == 0L -> "每 ${sec / 60} 分钟"
        else -> "每 $sec 秒"
    }
}

private fun parseScheduleDetail(o: JSONObject): ScheduleDetail {
    // 弹窗只摆运行日志：排班状态、用途、分类都在列表卡上，不再拼进这里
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
    return ScheduleDetail(runs = runs)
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

private fun fmtSeconds(sec: Double): String =
    if (sec.isNaN() || sec <= 0.0) "--" else if (sec >= 60.0) "%.1f 分钟".format(sec / 60.0) else "%.1f 秒".format(sec)

// ---- 组件 ----

/**
 * 一任务一张卡（走 [FathomListCard]）：左边名字、「周期 · 状态」与一句用途，右边 AI 角标与立即运行。
 * 用途直接摆在卡面下方（最多两行），不再需要点进详情才知道这班在干什么。
 *
 * 启停开关不进列表（2026-11-18 用户定）：[onToggle] 与 [enabledBusy] 保留在签名里，
 * 启停接口与副作用照旧可用，只是当前没有入口；要恢复开关直接把它摆到右端即可。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
private fun ScheduleCard(
    task: ScheduleTask,
    enabledBusy: Boolean,
    runBusy: Boolean,
    onToggle: (Boolean) -> Unit,
    onRun: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    val failed = task.lastRunAt > 0L && !task.lastOk
    // 清单只放一句：周期（或时刻）；停用与上次失败各缀一个词。
    // 下次执行时刻不再写（2026-11-22 用户定）：那一列每秒都在变，扫列表只看周期就够。
    val sub = buildString {
        append(cycleText(task))
        if (!task.enabled) append(" · 已停用")
        if (failed) append(" · 上次失败")
    }
    FathomListCard(
        // 卡片标题最多 8 个字（2026-10-30 用户要求），弹窗与提示里仍用全名
        title = if (task.name.length > 8) task.name.take(8) + "…" else task.name,
        subtitle = sub,
        subtitleColor = if (failed) FathomColors.Amber else FathomColors.Muted,
        descriptionContent = { PurposeBlock(task.purpose) },
        // AI 角标贴标题右侧（2026-11-22 用户定）：不再跟右端的立即运行挤成一排
        titleTrailing = if (task.ai || task.retireDate != null) {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (task.ai) {
                        FathomChip(
                            text = "AI",
                            color = FathomColors.Accent,
                            background = FathomColors.GreenSoft,
                            textStyle = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                    if (task.retireDate != null) {
                        if (task.ai) Spacer(Modifier.width(FathomSpace.sm))
                        RetireBadge(task.retireDate)
                    }
                }
            }
        } else null,
        onClick = onOpenDetail,
        trailing = {
            GlyphChip(
                glyph = "▶",
                label = if (runBusy) "运行中" else "立即运行",
                sizeDp = 34,
                busy = runBusy,
                onClick = onRun,
            )
        },
    )
}

/**
 * 用途那块：一句说完的照旧整句摆；多步的（夜里那条链：清理、巡检、签到……）拆成紧凑的小点列表，
 * 每步一行、一行一颗小点，行距贴紧；句尾的补充说明接在列表下面。
 */
@Composable
private fun PurposeBlock(purpose: String) {
    if (purpose.isBlank()) return
    val parsed = remember(purpose) { splitPurpose(purpose) }
    Column(Modifier.padding(top = FathomSpace.xxs)) {
        if (parsed.steps.size < 2) {
            Text(
                text = purpose,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
            return@Column
        }
        parsed.steps.forEachIndexed { index, step ->
            Row(
                modifier = Modifier.padding(top = if (index == 0) 0.dp else FathomSpace.xxs),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    Modifier
                        .padding(top = 5.dp)
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(FathomColors.MutedDim),
                )
                Spacer(Modifier.width(FathomSpace.xs))
                Text(
                    text = step,
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                )
            }
        }
        if (parsed.note != null) {
            Text(
                text = parsed.note,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                modifier = Modifier.padding(top = FathomSpace.xxs),
            )
        }
    }
}

private data class PurposeSteps(val steps: List<String>, val note: String?)

/** 拆用途：句首的「依次」是连接词、不算一步；「、」隔开的是步骤，「；」后面那截是补充说明。 */
private fun splitPurpose(purpose: String): PurposeSteps {
    val text = purpose.trim().removeSuffix("。")
    val head = text.substringBefore('；')
    val note = text.substringAfter('；', "").trim().ifBlank { null }
    val steps = head.removePrefix("依次").split('、').map { it.trim() }.filter { it.isNotBlank() }
    return PurposeSteps(steps, note)
}

/** 右侧的小圆片动作：立即运行（▶），忙时压暗且不可点。 */
@Composable
private fun GlyphChip(
    glyph: String,
    label: String,
    sizeDp: Int,
    busy: Boolean = false,
    onClick: () -> Unit,
) {
    FathomIconButtonSlot(
        contentDescription = label,
        onClick = onClick,
        enabled = !busy,
        edge = sizeDp.dp,
        shape = FathomButtonShape.Square,
        tint = FathomColors.Accent,
    ) { tint, _ ->
        Text(
            text = glyph,
            style = MaterialTheme.typography.labelMedium,
            color = tint,
        )
    }
}

/**
 * 自毁标：定了结束日的排班，标题右边挂一枚到期时钟 + 日期。
 *
 * 图标是一圈开口的钟面加一根指针：缺口表示"停"、指针表示"到点即止"，
 * 比画炸弹或沙漏更容易在 9dp 内读出来。底色走 AmberSoft，和「上次失败」同一套警示语义，
 * 但不会跟它混——那张卡只有一个是 Amber 字，这里的 Amber 只出现在这颗小标里。
 */
@Composable
private fun RetireBadge(retireDate: String) {
    val short = retireDate.takeLast(5).replace('-', '.')
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.AmberSoft)
            .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xxs)
            .semantics { contentDescription = "这班排到 $retireDate，播完自动摘除" },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(9.dp)) {
                val w = size.width
                val h = size.height
                drawArc(
                    color = FathomColors.Amber,
                    startAngle = 300f,
                    sweepAngle = 300f,
                    useCenter = false,
                    style = Stroke(width = w * 0.16f, cap = StrokeCap.Round),
                )
                drawLine(
                    color = FathomColors.Amber,
                    start = Offset(w / 2f, h / 2f),
                    end = Offset(w / 2f, h * 0.24f),
                    strokeWidth = w * 0.16f,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = FathomColors.Amber,
                    start = Offset(w / 2f, h / 2f),
                    end = Offset(w * 0.72f, h * 0.66f),
                    strokeWidth = w * 0.16f,
                    cap = StrokeCap.Round,
                )
            }
            Spacer(Modifier.width(FathomSpace.xs))
            Text(
                text = short,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.Amber,
                maxLines = 1,
            )
        }
    }
}

/**
 * 点任务卡看执行情况：清单只带最后一次，完整流水走 GET /api/v1/units/{id} 的 runs/runStats。
 * 打开即先挂"正在读"，回包前不给任何结论。
 */
@Composable
private fun ScheduleDetailDialog(task: ScheduleTask, onDismiss: () -> Unit) {
    var detail by remember(task.id) { mutableStateOf<ScheduleDetail?>(null) }
    var loadError by remember(task.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(task.id) {
        runCatching {
            val unit = GuardApi.json("/api/v1/units/${task.id}").optJSONObject("unit")
                ?: error("守护没有这个任务单元")
            parseScheduleDetail(
                JSONObject()
                    .put("task", unit.optJSONObject("detail") ?: JSONObject())
                    .put("runs", unit.optJSONArray("runs") ?: JSONArray())
                    .put("runStats", unit.optJSONObject("runStats") ?: JSONObject()),
            )
        }
            .onSuccess { detail = it }
            .onFailure { loadError = it.message ?: "读取失败" }
    }

    val loaded = detail
    FathomDialog(
        onDismiss = onDismiss,
        title = "",
        cancel = FathomDialogAction("关闭", tone = FathomButtonTone.Transparent, onClick = onDismiss),
    ) {
        // 只摆运行日志：执行情况、用途、分类都已在列表卡上，弹窗不再重复
        if (loaded == null) {
            Text(
                text = if (loadError != null) "读不到执行情况：$loadError"
                else "正在读这台守护的运行记录…",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        } else if (loaded.runs.isEmpty()) {
            Text(
                text = "这台守护还没留它的运行记录：刚登记、刚被删除过，或还没到点。可点「立即运行」试一次。",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth().height(300.dp)) {
                itemsIndexed(loaded.runs) { index, run ->
                    Column(Modifier.padding(top = if (index == 0) 0.dp else FathomSpace.sm)) {
                        Text(
                            text = run.line,
                            style = MaterialTheme.typography.labelSmall
                                .copy(fontFamily = FathomFonts.Mono),
                            color = if (run.ok) FathomColors.Green else FathomColors.Red,
                        )
                        if (run.result.isNotBlank()) {
                            Text(
                                text = run.result,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (run.ok) FathomColors.MutedDim else FathomColors.Amber,
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = FathomSpace.xxs),
                            )
                        }
                    }
                }
            }
        }
    }
}
