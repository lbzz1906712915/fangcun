package com.lbzz.servicemanager.ui.feature.pomodoro

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomText
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.SectionLabel
import com.lbzz.servicemanager.PomodoroService
import com.lbzz.servicemanager.ui.components.GuardSubPage
import kotlinx.coroutines.delay

/**
 * 番茄钟页（原 `page_pomodoro` + MainActivity 的 openPomodoroPage / buildPomodoroPage /
 * paintPomodoroState）。
 *
 * 口径照旧（只换实现，不加功能）：
 * - 计时主体在前台服务 [PomodoroService]：进页面 bindService 订阅状态，离开只解绑、不停服；
 * - 计时环 = 已完成占比（剩余/总时长 → 进度弧 + 阶段色），环心 MM:SS + 阶段副标；
 * - 开始前先要通知权限（Android 13+），没服务实例时用 ACTION_START 顺带拉起；
 * - 四个时长只在输入框失焦时写回服务（运行中也写，只影响下一阶段）；
 * - 「今日」完成数与专注分钟、底部口径说明都按原页。
 *
 * 与旧页的差异只有三处（都不影响行为）：环、输入框改用 Compose 自绘/自管焦点；
 * 阶段胶囊与状态胶囊取 FathomColors 语义色（旧页 red_ink 这类无 token 的偏色不再单列）；
 * 开始/暂停/重置/跳过统一用共享 FathomButton（四态里没有"安静+强调文字"，跳过按 Ghost 处理）。
 */
@Composable
fun PomodoroScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val context = LocalContext.current

    // 服务状态镜像：服务每次推送都存成不可变快照，Compose 才能看到变化
    val uiState = remember { mutableStateOf(PomodoroUi()) }
    val ui = uiState.value
    val serviceRef = remember { mutableStateOf<PomodoroService?>(null) }

    var workText by remember { mutableStateOf("25") }
    var shortText by remember { mutableStateOf("5") }
    var longText by remember { mutableStateOf("15") }
    var everyText by remember { mutableStateOf("4") }
    /** 当前有焦点的输入框（0..3，-1 表示都没焦点）；有焦点的那个不被服务状态覆盖。 */
    var focusedField by remember { mutableStateOf(-1) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    val listener = remember { { s: PomodoroService.State -> uiState.value = s.toUi() } }

    // 绑定前台服务：进页面订一次状态，离开解绑（服务继续跑，通知栏不断）
    DisposableEffect(context) {
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val s = (binder as? PomodoroService.LocalBinder)?.getService() ?: return
                serviceRef.value = s
                s.addListener(listener)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                serviceRef.value?.removeListener(listener)
                serviceRef.value = null
            }
        }
        context.bindService(Intent(context, PomodoroService::class.java), conn, Context.BIND_AUTO_CREATE)
        onDispose {
            serviceRef.value?.removeListener(listener)
            serviceRef.value = null
            runCatching { context.unbindService(conn) }
        }
    }

    /** 四个输入框的当前分钟数；空/非数字按旧口径回落默认值（25/5/15/4）。 */
    fun configMinutes(): IntArray = intArrayOf(
        workText.toIntOrNull() ?: 25,
        shortText.toIntOrNull() ?: 5,
        longText.toIntOrNull() ?: 15,
        everyText.toIntOrNull() ?: 4,
    )

    /** 真发 start：服务已在就用 configure+resume，还没连上就带参数走 ACTION_START 顺带拉起。 */
    fun actuallyStart() {
        val cfg = configMinutes()
        if (cfg.any { it < 1 }) {
            error = "时长都得是正整数"
            return
        }
        val svc = serviceRef.value
        if (svc == null) {
            context.startService(
                Intent(context, PomodoroService::class.java)
                    .setAction(PomodoroService.ACTION_START)
                    .putExtra(PomodoroService.EXTRA_WORK_SEC, cfg[0] * 60)
                    .putExtra(PomodoroService.EXTRA_SHORT_SEC, cfg[1] * 60)
                    .putExtra(PomodoroService.EXTRA_LONG_SEC, cfg[2] * 60)
                    .putExtra(PomodoroService.EXTRA_LONG_EVERY, cfg[3]),
            )
        } else {
            svc.configureFromActivity(cfg[0] * 60, cfg[1] * 60, cfg[2] * 60, cfg[3])
            svc.resumeFromActivity()
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            actuallyStart()
        } else {
            error = "未授予通知权限，开始会失败"
        }
    }

    /** 「开始 / 继续」入口：先校验通知权限（Android 13+），拿到权限再真发 start。 */
    fun onStartClicked() {
        if (uiState.value.running) return
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        actuallyStart()
    }

    /** 输入框失焦时把四个时长写回服务；运行中也写，只是不影响当前阶段剩余秒数。 */
    fun pushConfig() {
        val cfg = configMinutes()
        if (cfg.any { it < 1 }) return
        serviceRef.value?.configureFromActivity(cfg[0] * 60, cfg[1] * 60, cfg[2] * 60, cfg[3])
    }

    // 番茄钟无远端数据，但下拉手势仍走全 App 统一节奏（组件层统一补足 0.25 秒最短可见）
    LaunchedEffect(refreshing) {
        if (refreshing) {
            delay(260)
            refreshing = false
        }
    }

    // 错误行 2.5 秒自动收起（旧页 showPomoError 同口径）
    LaunchedEffect(error) {
        val msg = error ?: return@LaunchedEffect
        delay(2500)
        if (error == msg) error = null
    }

    // 服务状态 → 输入框：只填没在编辑的那几个，焦点在框里绝不去覆盖用户输入
    LaunchedEffect(ui, focusedField) {
        if (focusedField != 0) workText = (ui.workSec / 60).toString()
        if (focusedField != 1) shortText = (ui.shortSec / 60).toString()
        if (focusedField != 2) longText = (ui.longSec / 60).toString()
        if (focusedField != 3) everyText = ui.longEvery.toString()
    }

    val total = ui.phaseTotalSec.coerceAtLeast(1)
    val elapsed = (total - ui.remainingSec).coerceAtLeast(0)
    val progress = elapsed.toFloat() / total

    val stateLabel = when {
        ui.running -> "运行中"
        ui.remainingSec in 1 until ui.phaseTotalSec -> "已暂停"
        else -> "未启动"
    }
    val stateColor = when {
        ui.running -> FathomColors.Green
        ui.remainingSec in 1 until ui.phaseTotalSec -> FathomColors.Amber
        else -> FathomColors.Muted
    }
    val startLabel = when {
        ui.running -> "运行中"
        ui.remainingSec in 1 until ui.phaseTotalSec -> "继续"
        else -> "开始"
    }

    GuardSubPage(
        title = "番茄钟",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        actions = { StateChip(stateLabel, stateColor) },
        refreshing = refreshing,
        onRefresh = { refreshing = true },
    ) {
        // 错误行固定在页头下方（滚动区外），与旧页 pos 一致：出现时把内容整体往下挤
        val msg = error
        if (msg != null) {
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.Red,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = FathomSpace.pageEdge, top = FathomSpace.sm, end = FathomSpace.pageEdge),
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = FathomSpace.pageEdge,
                    top = FathomSpace.md,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.xxl,
                ),
        ) {
            // 计时环 + 阶段胶囊 + 周期 + 运行小徽章
            FathomCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PomodoroRing(
                        progress = progress,
                        clock = fmtClock(ui.remainingSec),
                        sub = ui.phase.subtitle(),
                        valueColor = ui.phase.color(),
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PhasePill(ui.phase)
                        Text(
                            text = ui.cycleText(),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                            color = FathomColors.Muted,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = FathomSpace.md),
                        )
                        RunningChip(
                            when {
                                ui.running -> "运行"
                                ui.remainingSec in 1 until ui.phaseTotalSec -> "暂停"
                                else -> "待机"
                            },
                        )
                    }
                }
            }

            // 时长配置（分钟）：工作 / 短休 / 长休 + 几个一长休
            SectionLabel("时长（分钟）", Modifier.padding(top = FathomSpace.lg))
            FathomCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(FathomSpace.lg),
                    horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
                ) {
                    DurationField(
                        label = "工作",
                        value = workText,
                        hint = "25",
                        imeAction = ImeAction.Next,
                        onValue = { workText = it },
                        onFocus = { has -> focusedField = focusAfter(has, 0, focusedField); if (!has) pushConfig() },
                        modifier = Modifier.weight(1f),
                    )
                    DurationField(
                        label = "短休",
                        value = shortText,
                        hint = "5",
                        imeAction = ImeAction.Next,
                        onValue = { shortText = it },
                        onFocus = { has -> focusedField = focusAfter(has, 1, focusedField); if (!has) pushConfig() },
                        modifier = Modifier.weight(1f),
                    )
                    DurationField(
                        label = "长休",
                        value = longText,
                        hint = "15",
                        imeAction = ImeAction.Next,
                        onValue = { longText = it },
                        onFocus = { has -> focusedField = focusAfter(has, 2, focusedField); if (!has) pushConfig() },
                        modifier = Modifier.weight(1f),
                    )
                    DurationField(
                        label = "几个一长休",
                        value = everyText,
                        hint = "4",
                        imeAction = ImeAction.Done,
                        onValue = { everyText = it },
                        onFocus = { has -> focusedField = focusAfter(has, 3, focusedField); if (!has) pushConfig() },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // 启停控行：开始 / 暂停 / 重置 / 跳过
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
            ) {
                FathomButton(
                    text = startLabel,
                    onClick = { onStartClicked() },
                    modifier = Modifier
                        .weight(1.2f)
                        .heightIn(min = 44.dp),
                    tone = FathomButtonTone.Primary,
                    enabled = !ui.running,
                )
                FathomButton(
                    text = "暂停",
                    onClick = { serviceRef.value?.pauseFromActivity() },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp),
                    tone = FathomButtonTone.Ghost,
                    enabled = ui.running,
                )
                FathomButton(
                    text = "重置",
                    onClick = { serviceRef.value?.resetFromActivity() },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp),
                    tone = FathomButtonTone.Ghost,
                )
                FathomButton(
                    text = "跳过",
                    onClick = { serviceRef.value?.skipFromActivity() },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp),
                    tone = FathomButtonTone.Ghost,
                )
            }

            // 今日统计：完成番茄 + 专注分钟
            SectionLabel("今日", Modifier.padding(top = FathomSpace.xxl))
            FathomCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(14.dp)) {
                    TodayStat("完成番茄", ui.todayDone, Modifier.weight(1f))
                    TodayStat("专注分钟", ui.todayMinutes, Modifier.weight(1f))
                }
            }

            // 口径说明
            SectionLabel("口径", Modifier.padding(top = FathomSpace.xxl))
            FathomCard(Modifier.fillMaxWidth()) {
                Text(
                    text = "计时走前台服务：退到后台或锁屏，通知栏始终显示剩余时间与阶段；" +
                        "时间到会发一条带系统默认闹铃与振动的通知，同时屏幕内也会响铃振动。" +
                        "开始需要通知权限（Android 13+）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
    }
}

// ---- 本页状态镜像 ----

/** 服务状态的可比较快照（直接拿服务里的可变 State 会让 Compose 看不出变化）。 */
private data class PomodoroUi(
    val phase: PomodoroService.Phase = PomodoroService.Phase.WORK,
    val remainingSec: Int = 25 * 60,
    val phaseTotalSec: Int = 25 * 60,
    val roundCount: Int = 0,
    val longEvery: Int = 4,
    val running: Boolean = false,
    val todayDone: Int = 0,
    val todayMinutes: Int = 0,
    val workSec: Int = 25 * 60,
    val shortSec: Int = 5 * 60,
    val longSec: Int = 15 * 60,
)

private fun PomodoroService.State.toUi(): PomodoroUi = PomodoroUi(
    phase = phase,
    remainingSec = remainingSec,
    phaseTotalSec = phaseTotalSec,
    roundCount = roundCount,
    longEvery = longEvery,
    running = running,
    todayDone = todayDone,
    todayMinutes = todayMinutes,
    workSec = workSec,
    shortSec = shortSec,
    longSec = longSec,
)

private fun fmtClock(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** 焦点回调 → 当前焦点框下标：拿到焦点就记自己，失去焦点只在还是自己时才清空。 */
private fun focusAfter(hasFocus: Boolean, index: Int, current: Int): Int =
    if (hasFocus) index else if (current == index) -1 else current

private fun PomodoroService.Phase.color(): Color = when (this) {
    PomodoroService.Phase.WORK -> FathomColors.Red
    PomodoroService.Phase.SHORT -> FathomColors.Green
    PomodoroService.Phase.LONG -> FathomColors.Purple
}

private fun PomodoroService.Phase.softColor(): Color = when (this) {
    PomodoroService.Phase.WORK -> FathomColors.RedSoft
    PomodoroService.Phase.SHORT -> FathomColors.GreenSoft
    PomodoroService.Phase.LONG -> FathomColors.PurpleSoft
}

private fun PomodoroService.Phase.label(): String = when (this) {
    PomodoroService.Phase.WORK -> "工作"
    PomodoroService.Phase.SHORT -> "短休"
    PomodoroService.Phase.LONG -> "长休"
}

private fun PomodoroService.Phase.subtitle(): String = when (this) {
    PomodoroService.Phase.WORK -> "工作中"
    PomodoroService.Phase.SHORT -> "短休中"
    PomodoroService.Phase.LONG -> "长休中"
}

private fun PomodoroUi.cycleText(): String = when (phase) {
    PomodoroService.Phase.WORK -> "第 ${roundCount + 1}/$longEvery 个"
    PomodoroService.Phase.SHORT -> "已完成 $roundCount/$longEvery · 短休"
    PomodoroService.Phase.LONG -> "已完成 $longEvery/$longEvery · 长休"
}

// ---- 页面局部组件 ----

/** 环心大数字：旧 PomodoroRingView 按环径 0.22 算（220dp 环≈45sp），这里从标题 token 往上推同档。 */
private val RingClockSize = FathomText.page * 3f
private val RingClockLine = RingClockSize * 1.15f

/** 计时环：底环 + 已完成弧（阶段色，圆头）+ 环心 MM:SS 与阶段副标。 */
@Composable
private fun PomodoroRing(progress: Float, clock: String, sub: String, valueColor: Color) {
    Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = size.minDimension * 0.075f
            val inset = stroke / 2f + 2.dp.toPx()
            val side = size.minDimension - inset * 2
            val topLeft = Offset((size.width - side) / 2f, (size.height - side) / 2f)
            val ringSize = Size(side, side)
            drawArc(
                color = FathomColors.Track,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = ringSize,
                style = Stroke(width = stroke),
            )
            if (progress > 0f) {
                drawArc(
                    color = valueColor,
                    startAngle = -90f,
                    sweepAngle = 360f * progress.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = ringSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = clock,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = RingClockSize.sp,
                    lineHeight = RingClockLine.sp,
                    fontFamily = FathomFonts.Mono,
                    fontWeight = FontWeight.Bold,
                ),
                color = FathomColors.White,
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.Muted,
            )
        }
    }
}

/** 页头右侧状态徽章：运行中=绿、已暂停=琥珀、未启动=灰。 */
@Composable
private fun StateChip(label: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.AccentSoft)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.xs),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FathomFonts.Mono,
                fontWeight = FontWeight.Bold,
            ),
            color = color,
        )
    }
}

/** 阶段胶囊：工作=红、短休=绿、长休=紫。 */
@Composable
private fun PhasePill(phase: PomodoroService.Phase) {
    Box(
        Modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(phase.softColor())
            .padding(horizontal = 10.dp, vertical = FathomSpace.xs),
    ) {
        Text(
            text = phase.label(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FathomFonts.Mono,
                fontWeight = FontWeight.Bold,
            ),
            color = phase.color(),
        )
    }
}

/** 环卡右下角小徽章：运行 / 暂停 / 待机。 */
@Composable
private fun RunningChip(label: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.Muted.copy(alpha = 0.12f))
            .padding(horizontal = FathomSpace.md, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FathomFonts.Mono,
                fontWeight = FontWeight.Bold,
            ),
            color = FathomColors.Muted,
        )
    }
}

/** 一个时长输入：标题 + 40dp 数字框；空值时显示旧页的 hint。 */
@Composable
private fun DurationField(
    label: String,
    value: String,
    hint: String,
    imeAction: ImeAction,
    onValue: (String) -> Unit,
    onFocus: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val numberStyle = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = FathomFonts.Mono,
        fontWeight = FontWeight.Bold,
        color = FathomColors.White,
        textAlign = TextAlign.Center,
    )
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.MutedDim,
            maxLines = 1,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = FathomSpace.xs),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(FathomColors.PanelDark),
            )
            if (value.isEmpty()) {
                Text(
                    text = hint,
                    style = numberStyle,
                    color = FathomColors.MutedDim,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = { onValue(it.filter { c -> c.isDigit() }) },
                singleLine = true,
                textStyle = numberStyle,
                cursorBrush = SolidColor(FathomColors.Accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = imeAction),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FathomSpace.sm)
                    .onFocusChanged { onFocus(it.isFocused) },
            )
        }
    }
}

/** 今日统计的一格：大数字 + 灰说明。 */
@Composable
private fun TodayStat(label: String, value: Int, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.headlineSmall.copy(
                fontFamily = FathomFonts.Mono,
                fontWeight = FontWeight.Bold,
            ),
            color = FathomColors.White,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.MutedDim,
            modifier = Modifier.padding(top = FathomSpace.xxs),
        )
    }
}
