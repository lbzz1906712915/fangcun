package com.lbzz.fangcun.plugin.services

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lbzz.guard.components.FathomBackToBottom
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipPadding
import com.lbzz.guard.components.FathomChipShape
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDangerAt
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSlider
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomSubPageHint
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.FathomText
import com.lbzz.guard.components.FathomToggleSwitch
import com.lbzz.guard.components.FathomWarnAt
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.SectionLabel
import com.lbzz.guard.components.fathomLevelOf
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.guard.components.runCatchingCancellable
import com.lbzz.guard.components.tone
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.guard.plugin.FangcunToolCard
import com.lbzz.guard.plugin.LocalModuleHost
import com.lbzz.guard.plugin.ModuleHost
import com.lbzz.guard.plugin.DashMetrics
import com.lbzz.guard.plugin.DashProc
import com.lbzz.guard.plugin.DashService
import com.lbzz.guard.plugin.DashSnapshot
import com.lbzz.guard.plugin.DashVolume
import com.lbzz.guard.plugin.parseProcesses
import com.lbzz.guard.plugin.parseSnapshot
import com.lbzz.guard.plugin.parseVolume
import com.lbzz.guard.plugin.ToolCardSpec
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

class ServicesModule : FangcunModule, FangcunToolCard {
    @Composable
    override fun Content(host: ModuleHost, onBack: () -> Unit) {
        ServicesScreen(onBack)
    }

    @Composable
    override fun ToolCard(host: ModuleHost): ToolCardSpec {
        val spec by produceState(
            initialValue = ToolCardSpec("服务", "服务单元", icon = "server"),
            host,
        ) {
            value = try {
                val snap = parseSnapshot(host.json("/api/v1/snapshot"))
                val normal = snap.services.count { it.running }
                val abnormal = snap.services.size - normal
                ToolCardSpec(
                    title = "服务",
                    description = when {
                        snap.services.isEmpty() -> "暂无服务"
                        abnormal > 0 -> "正常 $normal · 异常 $abnormal"
                        else -> "全部正常"
                    },
                    value = if (snap.services.isNotEmpty()) "$normal/${snap.services.size}" else "--",
                    warn = abnormal > 0,
                    icon = "server",
                )
            } catch (e: Exception) {
                ToolCardSpec("服务", "读取失败", value = "--", warn = true, icon = "server")
            }
        }
        return spec
    }
}

@Composable
internal fun ServicesScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val host = LocalModuleHost.current
    var snapshot by remember { mutableStateOf<DashSnapshot?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var autoBusy by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tunnelOpen by remember { mutableStateOf(false) }
    var logService by remember { mutableStateOf<DashService?>(null) }
    var keptLog by remember { mutableStateOf<DashService?>(null) }
    val notice = rememberFathomNotice()
    val scope = rememberCoroutineScope()

    suspend fun load() {
        runCatchingCancellable { parseSnapshot(host.json("/api/v1/snapshot")) }
            .onSuccess { snapshot = it; error = null }
            .onFailure { error = it.message ?: "读取失败" }
    }
    LaunchedEffect(Unit) { load() }
    LaunchedEffect(logService) { if (logService != null) keptLog = logService }

    fun setAutoRelaunch(want: Boolean) {
        if (autoBusy) return
        autoBusy = true
        scope.launch {
            val ok = runCatchingCancellable {
                host.json("/api/v1/settings", "POST", JSONObject().put("autoRelaunch", want).toString())
            }.isSuccess
            autoBusy = false
            if (ok) load() else notice.show("切换自动重启失败：无响应", isError = true)
        }
    }

    fun toggleService(service: DashService, want: Boolean) {
        if (service.id in busy) return
        busy = busy + service.id
        scope.launch {
            val path = if (service.taskId.isNotBlank()) {
                "/api/v1/units/${service.taskId}/actions/${if (want) "enable" else "disable"}"
            } else {
                "/api/v1/units/${service.id}/actions/${if (want) "start" else "stop"}"
            }
            val ok = runCatchingCancellable { host.json(path, "POST", "{}") }.isSuccess
            busy = busy - service.id
            if (ok) load() else notice.show("${service.name} 操作失败：后端未确认状态", isError = true)
        }
    }

    val services = snapshot?.services.orEmpty()
    val auto = snapshot?.autoRelaunch
    val logTarget = logService
    Box(modifier.fillMaxSize()) {
        FathomSubPage(
            title = "服务",
            onBack = onBack,
            actions = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "自动拉起",
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Muted,
                    )
                    Spacer(Modifier.width(FathomSpace.sm))
                    FathomToggleSwitch(
                        checked = auto == true,
                        onCheckedChange = if (auto == null) null else ::setAutoRelaunch,
                        enabled = !autoBusy && auto != null,
                    )
                }
            },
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
            modifier = Modifier.fillMaxSize(),
        ) { topInset ->
            FathomSubPageList(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = FathomSpace.pageEdge,
                    top = topInset + FathomSpace.sm,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.xxxl,
                ),
            ) {
                when {
                    snapshot == null && error != null -> item(key = "error") {
                        Text(
                            text = "读取失败：$error",
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.Amber,
                            modifier = Modifier.padding(vertical = FathomSpace.md),
                        )
                    }
                    snapshot == null -> item(key = "loading") {
                        Text(
                            text = "正在读取服务清单…",
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.MutedDim,
                            modifier = Modifier.padding(vertical = FathomSpace.md),
                        )
                    }
                }
                items(services, key = { it.id }) { service ->
                    ServiceRow(
                        service = service,
                        autoRelaunch = auto,
                        busy = service.id in busy,
                        onToggle = { want -> toggleService(service, want) },
                        onOpen = when {
                            service.id == "tunnel" -> { { tunnelOpen = true } }
                            service.hasLogs && service.port > 0 -> { { logService = service } }
                            else -> null
                        },
                    )
                }
            }
        }
        FathomPageLayer(visible = tunnelOpen, predictiveBack = if (tunnelOpen) ({ tunnelOpen = false }) else null) {
            TunnelScreen(onBack = { tunnelOpen = false })
        }
        FathomPageLayer(visible = logTarget != null, predictiveBack = if (logTarget != null) ({ logService = null }) else null) {
            keptLog?.let { log ->
                LogsScreen(
                    serviceId = log.id,
                    serviceName = log.name,
                    port = log.port,
                    running = log.running,
                    onBack = { logService = null },
                )
            }
        }
        FathomNoticeHost(state = notice, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun ServiceRow(
    service: DashService,
    autoRelaunch: Boolean?,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpen: (() -> Unit)? = null,
) {
    val host = LocalModuleHost.current
    val chevron = host.iconPainter("chevron_right")
    FathomListCard(
        title = service.name,
        subtitle = listOfNotNull(
            if (service.port > 0) "端口 ${service.port}" else null,
            processLabel(service.process),
            if (!service.running && !service.healthy) "健康检查未通过" else null,
        ).joinToString(" · ").ifBlank { "—" },
        titleTrailing = {
            FathomChip(
                if (service.running) "运行中" else "已停止",
                tone = if (service.running) FathomChipTone.Green else FathomChipTone.Red,
            )
        },
        onClick = onOpen,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    service.id == "tunnel" -> Unit
                    autoRelaunch == false -> FathomToggleSwitch(
                        checked = service.running,
                        onCheckedChange = onToggle,
                        enabled = !busy,
                    )
                    autoRelaunch == null -> Text(
                        "读取中…",
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                    )
                }
                if (onOpen != null) {
                    Spacer(Modifier.width(FathomSpace.sm))
                    if (chevron != null) {
                        Image(
                            painter = chevron,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            colorFilter = ColorFilter.tint(FathomColors.MutedDim),
                        )
                    }
                }
            }
        },
    )
}

private fun processLabel(process: String): String = when (process.lowercase()) {
    "python3", "python", "guard" -> "Python3"
    "node", "nodejs" -> "Node"
    "frpc" -> "Go"
    "opencode" -> "TypeScript"
    "" -> ""
    else -> process
}





/**
 * 隧道页（原 page_tunnel）。
 *
 * 数据只来自 GET /api/v1/tunnel/overview，不编造：签到卡（剩余流量 + 签到状态 + 延迟）、
 * 通道列表（真连探测状态）、官方按天流量 2×2（今天/7 天/30 天/本月额度）。
 * 手动签到 POST /api/v1/tunnel/checkin（守护每天 0 点另有一班自动签到）。
 *
 * 口径照旧：ok=false 只换下面那行说明，不清已有数据；请求失败才清空；
 * 运行与否只认 `status == "运行中"`（面板 is_active 常年 null）；
 * 赠送余额那两行只在真有未兑换余额时出现。
 */
@Composable
fun TunnelScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var view by remember { mutableStateOf<TunnelView?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var detailText by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var latency by remember { mutableStateOf("延迟 测试中…") }
    var latencyBusy by remember { mutableStateOf(false) }
    var checkinBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val host = LocalModuleHost.current

    /** 拉总览：成功顺手把延迟那格刷成这一发的往返耗时（旧实现同一口径）。 */
    suspend fun load(notice: String? = null) {
        latency = "延迟 测试中…"
        latencyBusy = true
        val started = System.nanoTime()
        val result = runCatchingCancellable { host.raw("/api/v1/tunnel/overview") }
        val elapsed = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        latencyBusy = false
        latency = if (result.isFailure) "延迟 失败 · 点击重试" else "延迟 $elapsed ms · 点击刷新"

        val body = result.getOrNull()
        when {
            result.isFailure -> {
                view = null
                detailText = "获取失败：${result.exceptionOrNull()?.message ?: "读取失败"}"
            }
            else -> {
                val root = runCatching { JSONObject(body!!) }.getOrNull()
                when {
                    root == null -> detailText = "返回数据格式错误"
                    !root.optBoolean("ok") -> {
                        // 未启用/面板报错：只换说明，已有数据留在页上（旧实现同口径）
                        detailText = root.optString("message", "读取失败")
                    }
                    else -> {
                        val parsed = root.toTunnelView()
                        view = parsed
                        detailText = notice ?: parsed.detail
                    }
                }
            }
        }
        loaded = true
        refreshing = false
    }

    LaunchedEffect(Unit) { load() }

    /** 只测延迟：旧实现的延迟格点一下单发 refresh=1，不碰页面上的数字与列表。 */
    fun measureLatency() {
        if (latencyBusy) return
        scope.launch {
            latencyBusy = true
            latency = "延迟 测试中…"
            val started = System.nanoTime()
            val error = runCatchingCancellable { host.raw("/api/v1/tunnel/overview?refresh=1") }.exceptionOrNull()
            latency = if (error != null) {
                "延迟 失败 · 点击重试"
            } else {
                "延迟 ${((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)} ms · 点击刷新"
            }
            latencyBusy = false
        }
    }

    /** 手动签到：拿到回包那句话就写进说明行，然后整页重读一次（余额/状态都变了）。 */
    fun checkin() {
        if (checkinBusy || view == null) return
        checkinBusy = true
        scope.launch {
            val outcome = runCatchingCancellable { host.json("/api/v1/tunnel/checkin", "POST") }
            checkinBusy = false
            val message = outcome.fold(
                onSuccess = { it.optString("message").ifBlank { "签到完成" } },
                onFailure = { "签到失败：${it.message ?: "网络错误"}" },
            )
            load(notice = message)
        }
    }

    FathomSubPage(
        title = "隧道",
        onBack = onBack,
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
        modifier = modifier,
    ) { topInset ->
        BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding()) {
            // 平板通道卡横向铺开、手机单列：与旧 applyCardFlow(list, 300, 3) 同一判定
            val widthDp = maxWidth.value
            val columns = if (widthDp >= 600f) (widthDp / 300f).toInt().coerceIn(1, 3) else 1
            val channels = view?.channels.orEmpty()
            val failed = loaded && view == null
            val remaining = when {
                view != null -> view!!.remaining
                failed -> "剩余流量 读取失败"
                else -> "剩余流量 读取中…"
            }
            val stateText = when {
                checkinBusy -> "签到中…"
                view != null -> if (view!!.signed) "已签到" else "未签到"
                failed -> "读取失败"
                else -> "读取中…"
            }
            val stateColor = when {
                checkinBusy -> FathomColors.Muted
                view != null -> if (view!!.signed) FathomColors.Green else FathomColors.Red
                else -> FathomColors.Muted
            }
            val stateBg = when {
                checkinBusy -> FathomColors.AccentSoft
                view != null -> if (view!!.signed) FathomColors.GreenSoft else FathomColors.RedSoft
                else -> FathomColors.AccentSoft
            }

            FathomSubPageList(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = FathomSpace.pageEdge,
                    top = topInset + FathomSpace.lg,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.md,
                ),
            ) {
                item {
                    SignCard(
                        remaining = remaining,
                        stateText = stateText,
                        stateColor = stateColor,
                        stateBg = stateBg,
                        giftDetail = view?.giftDetail,
                        latency = latency,
                        latencyEnabled = !latencyBusy,
                        checkinEnabled = view != null && !checkinBusy,
                        onCheckin = { checkin() },
                        onLatency = { measureLatency() },
                    )
                }
                item { SectionLabel("通道") }
                // 旧实现：通道列表为空时列表位置什么都不画，这里照旧不编空态文案
                itemsIndexed(channels.chunked(columns)) { _, line ->
                    Row(Modifier.fillMaxWidth()) {
                        for (i in 0 until columns) {
                            if (i > 0) Spacer(Modifier.width(FathomSpace.md))
                            val channel = line.getOrNull(i)
                            if (channel != null) {
                                TunnelChannelCard(channel, Modifier.weight(1f))
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                item { SectionLabel("官方按天流量") }
                item {
                    TrafficCard(
                        today = view?.today ?: "--",
                        week = view?.week ?: "--",
                        month = view?.month ?: "--",
                        percent = view?.percent,
                    )
                }
                val detail = detailText
                if (detail != null) {
                    item {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                            color = FathomColors.Amber,
                            modifier = Modifier.padding(start = FathomSpace.xs),
                        )
                    }
                }
            }
        }
    }
}

/** 签到卡：剩余流量 + 签到状态胶囊（点它手动签到）+ 赠送余额说明 + 延迟格。 */
@Composable
private fun SignCard(
    remaining: String,
    stateText: String,
    stateColor: Color,
    stateBg: Color,
    giftDetail: String?,
    latency: String,
    latencyEnabled: Boolean,
    checkinEnabled: Boolean,
    onCheckin: () -> Unit,
    onLatency: () -> Unit,
) {
    FathomCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(FathomSpace.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = remaining,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = FathomColors.White,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(FathomSpace.md))
                StatusChip(
                    text = stateText,
                    color = stateColor,
                    background = stateBg,
                    onClick = if (checkinEnabled) onCheckin else null,
                    description = "手动签到",
                )
            }
            if (giftDetail != null) {
                Text(
                    text = giftDetail,
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            Box(
                Modifier
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(FathomColors.CardInner)
                    .border(1.dp, FathomColors.Border, RoundedCornerShape(9.dp))
                    .clickable(enabled = latencyEnabled, role = Role.Button) { onLatency() }
                    .padding(horizontal = 10.dp, vertical = FathomSpace.sm),
            ) {
                Text(
                    text = latency,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                    color = FathomColors.Accent,
                )
            }
        }
    }
}

/** 一张通道卡：名称 + 远端端口 + 状态胶囊（绿=在线、灰=未知、红=离线/其它）。 */
@Composable
private fun TunnelChannelCard(channel: TunnelChannel, modifier: Modifier = Modifier) {
    val online = channel.status == "运行中"
    val unknown = channel.status == "未知" || channel.status == "状态未知"
    val label = when {
        online -> "在线"
        channel.status == "已断开" -> "离线"
        unknown -> "未知"
        channel.status.length > 4 -> channel.status.take(3) + "…"
        else -> channel.status
    }
    val color = when {
        online -> FathomColors.Green
        unknown -> FathomColors.Muted
        else -> FathomColors.Red
    }
    val background = when {
        online -> FathomColors.GreenSoft
        unknown -> FathomColors.AccentSoft
        else -> FathomColors.RedSoft
    }
    FathomListCard(
        modifier = modifier,
        title = channel.name,
        subtitle = "远端 :${channel.remotePort}",
        subtitleColor = FathomColors.MutedDim,
        trailing = { StatusChip(text = label, color = color, background = background) },
    )
}

/** 官方按天流量：2×2 指标格，最后一格是本月额度条 + 百分比。 */
@Composable
private fun TrafficCard(today: String, week: String, month: String, percent: Int?) {
    FathomCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(FathomSpace.lg)) {
            Row {
                MetricBox("今天", today, Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                MetricBox("7 天", week, Modifier.weight(1f))
            }
            Row(Modifier.padding(top = 10.dp)) {
                MetricBox("30 天", month, Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                QuotaBox(percent, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MetricBox(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(FathomSpace.lg),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.MutedDim,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = FathomFonts.Mono,
                fontWeight = FontWeight.SemiBold,
            ),
            color = FathomColors.White,
            maxLines = 1,
            modifier = Modifier.padding(top = FathomSpace.xxs),
        )
    }
}

@Composable
private fun QuotaBox(percent: Int?, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(FathomSpace.lg),
    ) {
        Text(
            text = "本月额度",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.MutedDim,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = FathomSpace.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FathomBar(progress = (percent ?: 0) / 100f, modifier = Modifier.weight(1f))
            Text(
                text = if (percent != null) "$percent%" else "--%",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FathomFonts.Mono,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = FathomColors.White,
                maxLines = 1,
                modifier = Modifier.padding(start = FathomSpace.md),
            )
        }
    }
}

/** 状态胶囊：实心底 + 同色字；给了 onClick 就是可点的（签到状态那格）。 */
@Composable
private fun StatusChip(
    text: String,
    color: Color,
    background: Color,
    onClick: (() -> Unit)? = null,
    description: String? = null,
) {
    FathomChip(
        text = text,
        color = color,
        background = background,
        shape = FathomChipShape.Square,
        padH = FathomSpace.md,
        padV = 3.dp,
        textStyle = MaterialTheme.typography.labelSmall.copy(
            fontFamily = FathomFonts.Mono,
            fontWeight = FontWeight.SemiBold,
        ),
        onClick = onClick,
        onClickLabel = description,
        role = Role.Button,
    )
}

private data class TunnelChannel(
    val name: String,
    val remotePort: Int,
    val status: String,
)

private data class TunnelView(
    val remaining: String,
    val signed: Boolean,
    val channels: List<TunnelChannel>,
    val today: String,
    val week: String,
    val month: String,
    val percent: Int?,
    val giftDetail: String?,
    val detail: String?,
)

/** 总览回包 → 页面模型；格式化口径照抄旧实现（GB/MB 两档、百分比取整并夹在 0..100）。 */
private fun JSONObject.toTunnelView(): TunnelView {
    val used = optDouble("usedGb", 0.0)
    val limit = optDouble("limitGb", 0.0)
    val remaining = (limit - used).coerceAtLeast(0.0)
    val traffic = optJSONObject("traffic")
    val gift = if (isNull("giftTrafficGb")) Double.NaN else optDouble("giftTrafficGb", Double.NaN)
    val giftShown = !gift.isNaN() && gift > 0.0001

    val channels = ArrayList<TunnelChannel>()
    optJSONArray("tunnels")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            channels.add(
                TunnelChannel(
                    name = o.optString("name"),
                    remotePort = o.optInt("remotePort"),
                    status = o.optString("status", "状态未知"),
                ),
            )
        }
    }

    return TunnelView(
        remaining = if (limit > 0) "剩余流量 ${gbValue(remaining)}" else "剩余流量 --",
        signed = optBoolean("signedInToday", false),
        channels = channels,
        today = traffic?.let { gb(it.optLong("today")) } ?: "--",
        week = traffic?.let { gb(it.optLong("sevenDays")) } ?: "--",
        month = traffic?.let { gb(it.optLong("thirtyDays")) } ?: "--",
        percent = if (limit > 0) (used / limit * 100).toInt().coerceIn(0, 100) else null,
        giftDetail = if (giftShown) "赠送余额 ${gbValue(gift)} · 点签到自动兑换进套餐" else null,
        detail = if (giftShown) "赠送余额 ${gbValue(gift)} 未兑换，签到后自动并入套餐" else null,
    )
}

/** 字节 → "x.x MB" / "x.xx GB"（1024 进制，旧实现同口径）。 */
private fun gb(bytes: Long): String {
    val mb = bytes / 1048576.0
    return if (mb >= 1024) "%.2f GB".format(mb / 1024.0) else "%.1f MB".format(mb)
}

/** 已经换算好的 GB 值 → 文案：≥1 GB 用两位小数，小于 1 GB 折成整数 MB。 */
private fun gbValue(gb: Double): String =
    if (gb >= 1.0) "%.2f GB".format(gb) else "%.0f MB".format(gb * 1024.0)




/**
 * 服务日志页（2026-11-18 重设计草稿）。
 *
 * 行为契约照旧（改版只动排版，不动取数口径）：
 * - 进页先拉最近 20 行（`/api/v1/logs?port=&limit=20`，翻更早带 `&before=`），
 *   再挂 SSE 实时流（`/api/v1/logs/stream?port=&tail=0`）；历史与流有短暂重叠，
 *   按守护端行号去重，老日志没有行号时按原文去重；
 * - 原本贴底才随新行自动滚到底，用户往上翻就不抢滚动；滑到顶部自动续拉更早一页；
 * - 下拉刷新重置分页指针、重拉最新一页；
 * - 接口行带 detail 的可点开详情，首次展开才按行号向守护查完整输入/输出；
 * - 退页即断流，不留后台长连接。
 *
 * 这一版重排（草稿，确认后再同步组件库 `:gallery:components`）：
 * - 按天分组＋吸顶日期头（今天 / 昨天 / 11月16日 周三），时间收进左侧窄槽，
 *   每个时间点在每行只出现一次，正文不再被时间挤成窄条；
 * - 级别不再每行画一条左边线，只有错误/警告行带淡底色，安静的行不抢眼；
 * - 顶部筛选条：全部 / 错误 / 警告 / 接口 / 其他，带实时条数；
 * - 实时状态从「插一行提示文字」改成常驻徽标（脉动点＋文字），断流不污染日志正文；
 * - 往上翻时右下浮出「回到最新」，点一下回到底并恢复跟随；
 * - 平板走两栏：左边清单一栏、右边详情一栏，点行不展开而换右栏；手机仍然行内展开；
 * - 详情改成请求/响应两段等宽代码块＋复制钮，不再用缩进树。
 *
 * 接口名走守护自描述词典（`/help` 的 dict），App 不硬编码。
 */
@Composable
fun LogsScreen(
    serviceId: String,
    serviceName: String,
    port: Int,
    running: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val buffer = remember(port) { LogBuffer() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val host = LocalModuleHost.current
    val slackPx = with(LocalDensity.current) { FathomSpace.huge.toPx() }
    var dict by remember { mutableStateOf(PathDict()) }
    var busy by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var loadedOnce by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(LogFilter.All) }
    var link by remember { mutableStateOf(LinkState.Connecting) }
    /** 最新一页回来时要落到最新一行：首帧列表还没量完，用列表真实条目数驱动。 */
    var pendingBottom by remember(port) { mutableStateOf(true) }
    var selectedKey by remember { mutableStateOf<String?>(null) }

    /** 是否停在最新一行附近（旧页口径：距底 < 32dp 才算贴底）。 */
    fun atBottom(): Boolean {
        val info = listState.layoutInfo
        if (info.totalItemsCount == 0) return true
        val last = info.visibleItemsInfo.lastOrNull() ?: return true
        if (last.index != info.totalItemsCount - 1) return false
        return last.offset + last.size - info.viewportEndOffset <= slackPx.toInt()
    }

    suspend fun pinToBottom() {
        if (listState.layoutInfo.totalItemsCount > 0) {
            listState.scrollToItem(listState.layoutInfo.totalItemsCount - 1)
        }
    }

    /** 实时流追加一行：原本贴底才跟着滚。 */
    suspend fun appendLive(raw: String, detail: JSONObject?) {
        val stick = atBottom()
        if (buffer.add(raw, detail, detail?.optInt("n", -1) ?: -1) && stick) pinToBottom()
    }

    /** 历史分页：old=false 拉最新一页，old=true 往前翻一页。 */
    suspend fun loadPage(old: Boolean) {
        // 上一页还在飞就先跳过；下拉刷新不能因此留着转圈
        if (busy || (old && !buffer.earlier)) {
            refreshing = false
            return
        }
        busy = true
        val suffix = if (buffer.before == Int.MAX_VALUE) "" else "&before=${buffer.before}"
        try {
            val d = JSONObject(host.raw("/api/v1/logs?port=$port&limit=20$suffix"))
            val lines = d.optJSONArray("lines") ?: JSONArray()
            val details = d.optJSONArray("details")
            buffer.before = d.optInt("nextBefore", 0)
            buffer.earlier = d.optBoolean("hasEarlier", false)
            // 回包是最旧→最新：倒序插到顶部，插完顺序与回包一致
            for (i in lines.length() - 1 downTo 0) {
                val detail = if (details != null && i < details.length()) details.optJSONObject(i) else null
                buffer.add(lines.optString(i), detail, detail?.optInt("n", -1) ?: -1, atTop = true)
            }
            loadedOnce = true
            // 首屏/刷新落到最新一行；翻更早时视口由 LazyColumn 按 key 自己锚住，不手动挪
            if (!old) {
                // 分组头与页脚也占条目，落到底用列表真实末项
                pendingBottom = true
                pinToBottom()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            buffer.addNotice("日志加载失败：${e.message ?: "无响应"}", atTop = true)
            loadedOnce = true
            link = LinkState.Offline
        } finally {
            busy = false
            refreshing = false
        }
    }

    /**
     * 实时流循环：4xx＝守护明确不供这个端口的流（临时服务不在清单里），说清楚就不再重连；
     * 其余断流（含读超时）换徽标为「连接中」、2 秒后重连，不再往正文里插提示行。
     */
    suspend fun streamLoop() {
        while (currentCoroutineContext().isActive) {
            var rejected = false
            try {
                // 「已连接」以握手成功为准：tail=0 的流在第一条新日志之前不发任何数据，
                // 只看 data 行会让徽标在真的连着时一直停在「连接中」（用户 2026-11-18 报）。
                host.collectStream(
                    path = "/api/v1/logs/stream?port=$port&tail=0",
                    onOpen = { link = LinkState.Live },
                    onAlive = { link = LinkState.Live },
                ) { payload ->
                    link = LinkState.Live
                    val obj = runCatching { JSONObject(payload) }.getOrNull() ?: return@collectStream
                    val raw = obj.optString("line")
                    if (raw.isEmpty()) return@collectStream
                    appendLive(raw, obj.optJSONObject("detail"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                rejected = e.message?.startsWith("HTTP 4") == true
            }
            if (rejected) {
                link = LinkState.Unavailable
                return
            }
            link = LinkState.Retrying
            delay(2000)
        }
    }

    LaunchedEffect(port) { loadPage(old = false) }

    // 退页即断流：和旧页 openPage(onLeave = { stopLogStream() }) 同一个口径
    DisposableEffect(port) {
        val job = scope.launch { streamLoop() }
        onDispose { job.cancel() }
    }

    // 接口名词典（/help 的 dict）：拉不到就保持空表、日志原样显示
    LaunchedEffect(Unit) {
        runCatchingCancellable { host.json("/help") }.onSuccess { root ->
            val d = root.optJSONObject("dict") ?: return@onSuccess
            dict = PathDict(
                paths = d.optJSONObject("paths").strMap(),
                segments = d.optJSONObject("segments").strMap(),
                skip = d.optJSONArray("skip")?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optString(it) }.toSet()
                } ?: PathDict().skip,
            )
        }
    }

    // 最新一页落底：等列表量出条目数再滚，首帧 layoutInfo 为空时不会卡在顶部
    LaunchedEffect(port) {
        snapshotFlow { listState.layoutInfo.totalItemsCount }.collect { count ->
            if (pendingBottom && count > 0) {
                listState.scrollToItem(count - 1)
                pendingBottom = false
            }
        }
    }

    // 滑到顶就续拉更早一页（旧页：scrollY < 60 触发）
    LaunchedEffect(port) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { index ->
            if (index <= 0 && buffer.entries.isNotEmpty()) loadPage(old = true)
        }
    }

    // 筛选、分组、计数统一在这里算：日志条目只解析一次，dict 换对象才重算
    val model by remember {
        derivedStateOf { buildModel(buffer.entries.toList(), filter, dict) }
    }
    val total by remember { derivedStateOf { buffer.entries.size } }

    // 选中的详情条目只在宽屏有意义；条目被挤出缓冲时自然失效
    val selectedEntry = selectedKey?.let { key -> buffer.entries.firstOrNull { it.key == key } }

    FathomSubPage(
        title = "$serviceName 日志",
        onBack = onBack,
        actions = { LiveBadge(link) },
        subHeader = {
            LogFilterBar(
                filter = filter,
                counts = model.counts,
                onFilter = { filter = it },
            )
        },
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            buffer.before = Int.MAX_VALUE
            buffer.earlier = true
            scope.launch { loadPage(old = false) }
        },
        modifier = modifier,
    ) { topInset ->
        BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding()) {
            val wide = maxWidth >= FathomBreakpoint.tablet
            when {
                total == 0 && !loadedOnce -> LoadingBlock("正在读取日志…", Modifier.padding(top = topInset))
                total == 0 -> FathomSubPageHint("这里还没有日志", Modifier.padding(top = topInset))
                else -> Box(Modifier.fillMaxSize()) {
                    val list: @Composable (Modifier) -> Unit = { listModifier ->
                        LogList(
                            model = model,
                            port = port,
                            listState = listState,
                            wide = wide,
                            selectedKey = selectedKey,
                            hasEarlier = buffer.earlier,
                            filter = filter,
                            onFilter = { filter = it },
                            onOpen = { entry ->
                                if (wide) {
                                    selectedKey = if (selectedKey == entry.key) null else entry.key
                                } else {
                                    entry.expanded = !entry.expanded
                                }
                            },
                            topInset = topInset,
                            modifier = listModifier,
                        )
                    }
                    if (wide) {
                        Row(Modifier.fillMaxSize()) {
                            list(Modifier.weight(1.15f))
                            Box(
                                Modifier
                                    .width(FathomSpace.xxs)
                                    .fillMaxHeight()
                                    .background(FathomColors.BorderSoft),
                            )
                            DetailPane(
                                entry = selectedEntry,
                                port = port,
                                onClose = { selectedKey = null },
                                modifier = Modifier.weight(1f).padding(top = topInset),
                            )
                        }
                    } else {
                        list(Modifier.fillMaxSize())
                        FathomBackToBottom(
                            state = listState,
                            onClick = {
                                scope.launch {
                                    listState.animateScrollToItem(
                                        (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0),
                                    )
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .navigationBarsPadding()
                                .padding(FathomSpace.lg),
                        )
                    }
                }
            }
        }
    }
}

// ---- 筛选条与连接徽标（草稿组件） ----

/** 日志筛选项：级别归并成四档＋全部，计数按当前缓冲实时算。 */
private enum class LogFilter(val label: String) {
    All("全部"),
    Error("错误"),
    Warn("警告"),
    Request("接口"),
    Other("其他"),
}

/** SSE 连接状态：只在徽标上表达，断流不往日志正文插提示行。 */
private enum class LinkState { Live, Connecting, Retrying, Unavailable, Offline }

@Composable
private fun LogFilterBar(
    filter: LogFilter,
    counts: Map<LogFilter, Int>,
    onFilter: (LogFilter) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = FathomSpace.pageEdge, end = FathomSpace.pageEdge, bottom = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        ) {
            LogFilter.entries.forEach { item ->
                val active = item == filter
                val count = counts[item] ?: 0
                FathomChip(
                    text = "${item.label} $count",
                    tone = if (active) FathomChipTone.Accent else FathomChipTone.Neutral,
                    textStyle = chipLabelStyle(active),
                    onClick = { onFilter(item) },
                )
            }
        }
    }
}

@Composable
private fun chipLabelStyle(active: Boolean): TextStyle =
    MaterialTheme.typography.labelSmall.copy(
        fontFamily = FathomFonts.Mono,
        fontSize = FathomText.micro.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
    )

@Composable
private fun LiveBadge(link: LinkState) {
    val (text, color, pulsing) = when (link) {
        LinkState.Live -> Triple("已连接", FathomColors.Green, true)
        LinkState.Connecting -> Triple("连接中", FathomColors.Muted, true)
        LinkState.Retrying -> Triple("连接中", FathomColors.Amber, true)
        LinkState.Unavailable -> Triple("无实时流", FathomColors.Muted, false)
        LinkState.Offline -> Triple("离线", FathomColors.Red, false)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        PulseDot(color = color, pulsing = pulsing)
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FathomFonts.Mono,
                fontSize = FathomText.micro.sp,
            ),
            color = color,
            maxLines = 1,
        )
    }
}

/** 6dp 圆点：连接正常时做 1.4s 呼吸，静态状态只画实心点。 */
@Composable
private fun PulseDot(color: Color, pulsing: Boolean) {
    val alpha = if (pulsing) {
        val transition = rememberInfiniteTransition(label = "log-live-dot")
        val animated by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(FathomDuration.breath),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "log-live-dot-alpha",
        )
        animated
    } else {
        1f
    }
    Box(
        Modifier
            .size(FathomSpace.sm)
            .clip(RoundedCornerShape(FathomRadius.full))
            .background(color.copy(alpha = alpha)),
    )
}

// ---- 日志清单（草稿组件） ----

private data class LogRowData(val entry: LogEntry, val style: LogStyle)

private data class LogDay(val key: String, val label: String, val rows: List<LogRowData>)

private data class LogModel(
    val days: List<LogDay>,
    val counts: Map<LogFilter, Int>,
    val visible: Int,
)

private fun buildModel(entries: List<LogEntry>, filter: LogFilter, dict: PathDict): LogModel {
    val counts = HashMap<LogFilter, Int>()
    val buckets = LinkedHashMap<String, MutableList<LogRowData>>()
    for (entry in entries) {
        val style = entry.style(dict)
        for (f in LogFilter.entries) {
            if (f != LogFilter.All && style.matches(f)) counts[f] = (counts[f] ?: 0) + 1
        }
        if (!style.matches(filter)) continue
        buckets.getOrPut(style.dayKey) { ArrayList() }.add(LogRowData(entry, style))
    }
    counts[LogFilter.All] = entries.size
    var visible = 0
    val days = buckets.map { (key, rows) ->
        visible += rows.size
        LogDay(key, dayLabel(key), rows)
    }
    return LogModel(days, counts, visible)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LogList(
    model: LogModel,
    port: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    wide: Boolean,
    selectedKey: String?,
    hasEarlier: Boolean,
    filter: LogFilter,
    onFilter: (LogFilter) -> Unit,
    onOpen: (LogEntry) -> Unit,
    topInset: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    if (model.visible == 0) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = topInset + FathomSpace.huge),
            ) {
                Text(
                    text = "这一档没有日志",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Muted,
                )
                Spacer(Modifier.height(FathomSpace.md))
                FathomChip(
                    text = "看全部",
                    tone = FathomChipTone.Accent,
                    padding = FathomChipPadding.Wide,
                    onClick = { onFilter(LogFilter.All) },
                )
            }
        }
        return
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = topInset + FathomSpace.sm,
            bottom = FathomSpace.md,
        ),
    ) {
        model.days.forEach { day ->
            stickyHeader(key = "day-${day.key}") {
                DayHeader(day)
            }
            items(day.rows, key = { it.entry.key }) { row ->
                LogRow(
                    data = row,
                    wide = wide,
                    selected = wide && row.entry.key == selectedKey,
                    onOpen = { onOpen(row.entry) },
                )
                if (!wide && row.entry.expanded) {
                    DetailBody(
                        entry = row.entry,
                        port = port,
                        modifier = Modifier.padding(
                            start = FathomSpace.pageEdge,
                            end = FathomSpace.pageEdge,
                            bottom = FathomSpace.sm,
                        ),
                    )
                }
            }
        }
        if (!hasEarlier) {
            item(key = "log-start") {
                Text(
                    text = "— 已到最早 —",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = FathomText.micro.sp),
                    color = FathomColors.MutedDim,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = FathomSpace.xl),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun DayHeader(day: LogDay) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(FathomColors.Bg)
            .padding(start = FathomSpace.pageEdge, end = FathomSpace.pageEdge, top = FathomSpace.lg, bottom = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = day.label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = FathomText.caption.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = FathomColors.FgSoft,
            maxLines = 1,
        )
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            text = "${day.rows.size}",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FathomFonts.Mono,
                fontSize = FathomText.micro.sp,
            ),
            color = FathomColors.MutedDim,
        )
        Spacer(Modifier.width(FathomSpace.md))
        Box(Modifier.weight(1f).height(FathomSpace.xxs).background(FathomColors.BorderSoft))
    }
}

/**
 * 一行日志：左侧时间槽（每行只出现一次）＋级别标签＋正文，接口行带方法色。
 * 只有错误/警告行铺淡底色，其余行留白，长列表不至于花。
 */
@Composable
private fun LogRow(data: LogRowData, wide: Boolean, selected: Boolean, onOpen: () -> Unit) {
    val style = data.style
    val actionable = data.entry.detail != null
    // 4xx 琥珀、5xx 红：失败的接口调用在整行底色和状态码上都要看得出来
    val alertColor = when {
        !style.failed -> null
        (style.status ?: 0) >= 500 -> FathomColors.Red
        else -> FathomColors.Amber
    }
    val tint = when {
        selected -> FathomColors.AccentSoft
        alertColor != null -> alertColor.copy(alpha = 0.07f)
        style.kind == LogKind.Error -> FathomColors.Red.copy(alpha = 0.07f)
        style.kind == LogKind.Warn -> FathomColors.Amber.copy(alpha = 0.05f)
        else -> Color.Transparent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(tint)
            .then(if (actionable) Modifier.clickable { onOpen() } else Modifier)
            .height(IntrinsicSize.Min)
            .padding(
                start = FathomSpace.pageEdge,
                end = FathomSpace.pageEdge,
                top = FathomSpace.sm,
                bottom = FathomSpace.sm,
            ),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = style.clock,
            style = monoMicroStyle(),
            color = FathomColors.MutedDim,
            maxLines = 1,
            modifier = Modifier.width(clockWidth()),
        )
        Text(
            text = style.tag,
            style = monoMicroStyle().copy(fontWeight = FontWeight.Bold),
            color = style.tagColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(tagWidth()),
        )
        Row(Modifier.weight(1f), verticalAlignment = Alignment.Top) {
            Text(
                text = style.message,
                style = monoMicroStyle(),
                color = style.messageColor,
                modifier = Modifier.weight(1f),
            )
            val status = style.status
            if (status != null && style.failed) {
                // 状态码紧跟路径右侧：一眼看出这次调用是 401 还是 500
                Text(
                    text = "$status",
                    style = monoMicroStyle().copy(fontWeight = FontWeight.Bold),
                    color = alertColor ?: FathomColors.Red,
                    maxLines = 1,
                    modifier = Modifier.padding(start = FathomSpace.sm),
                )
            }
            val via = style.viaLabel
            if (via != null) {
                // 调用来源跟在接口名右侧，不单独占第二行
                Text(
                    text = via,
                    style = monoMicroStyle(),
                    color = style.viaColor ?: FathomColors.Muted,
                    maxLines = 1,
                    modifier = Modifier.padding(start = FathomSpace.sm),
                )
            }
        }
        if (actionable) {
            Spacer(Modifier.width(FathomSpace.md))
            ChevronGlyph(
                down = if (wide) false else data.entry.expanded,
                color = if (selected) FathomColors.AccentHi else FathomColors.MutedDim,
            )
        }
    }
}

/** 时间槽宽度：8 位等宽数字（12:34:56）刚好放下，不随字号档位截断。 */
private fun clockWidth() = FathomSpace.huge + FathomSpace.xxxl // 56dp

/** 级别标签槽：最长的 DELETE 也放得下，后面的正文左边缘齐。 */
private fun tagWidth() = FathomSpace.huge + FathomSpace.lg // 44dp

/** 自绘折角箭头：向下/向右两态，不引矢量图，也不拿字符当图标。 */
@Composable
private fun ChevronGlyph(down: Boolean, color: Color) {
    Canvas(Modifier.size(FathomSpace.lg)) {
        val w = size.width
        val h = size.height
        val stroke = FathomSpace.xxs.toPx()
        if (down) {
            drawLine(color, Offset(w * 0.2f, h * 0.38f), Offset(w * 0.5f, h * 0.66f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.8f, h * 0.38f), Offset(w * 0.5f, h * 0.66f), stroke, StrokeCap.Round)
        } else {
            drawLine(color, Offset(w * 0.38f, h * 0.2f), Offset(w * 0.66f, h * 0.5f), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * 0.38f, h * 0.8f), Offset(w * 0.66f, h * 0.5f), stroke, StrokeCap.Round)
        }
    }
}

// ---- 详情（草稿组件） ----

/** 平板右栏：没有选中时给一句占位，选中后请求/响应两段代码块。 */
@Composable
private fun DetailPane(entry: LogEntry?, port: Int, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        if (entry == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "选一条日志看输入输出",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.MutedDim,
                )
            }
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = FathomSpace.xl,
                        top = FathomSpace.sm,
                        end = FathomSpace.pageEdge,
                        bottom = FathomSpace.xl,
                    ),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "接口详情",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = FathomText.caption.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = FathomColors.FgSoft,
                        modifier = Modifier.weight(1f),
                    )
                    FathomChip(
                        text = "收起",
                        tone = FathomChipTone.Neutral,
                        onClick = onClose,
                    )
                }
                Spacer(Modifier.height(FathomSpace.md))
                DetailBody(entry = entry, port = port)
            }
        }
    }
}

/** 行内展开（手机）与右栏（平板）共用同一份详情取数：首次展开才向守护查行号。 */
@Composable
private fun DetailBody(entry: LogEntry, port: Int, modifier: Modifier = Modifier) {
    val host = LocalModuleHost.current
    LaunchedEffect(entry.key) {
        if (entry.fetch != null) return@LaunchedEffect
        entry.fetch = DetailFetch.Loading
        entry.fetch = try {
            val root = host.json("/api/v1/logs/detail?port=$port&n=${entry.lineNo}")
            val detail = root.optJSONObject("detail")
            if (detail == null) DetailFetch.Failed("这条日志没有接口详情") else DetailFetch.Loaded(detail)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DetailFetch.Failed("详情加载失败：${e.message ?: "无响应"}")
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(FathomSpace.lg),
    ) {
        when (val fetch = entry.fetch) {
            null, DetailFetch.Loading -> LoadingHint("正在加载日志详情…")
            is DetailFetch.Failed -> Text(
                text = fetch.message,
                style = codeStyle(),
                color = FathomColors.Muted,
            )
            is DetailFetch.Loaded -> {
                val detail = fetch.detail
                if (detail.optBoolean("_truncated", false)) {
                    FathomChip(text = "已截断", tone = FathomChipTone.Amber)
                    Spacer(Modifier.height(FathomSpace.sm))
                }
                CodeSection(title = "请求", value = detail.opt("in"))
                Spacer(Modifier.height(FathomSpace.sm))
                CodeSection(title = "响应", value = detail.opt("out"))
            }
        }
    }
}

/** 请求/响应：JSON 先格式化，默认只露一行标题，点开才摊全文（两段都摊开会把整屏撑满）。 */
@Composable
private fun CodeSection(title: String, value: Any?) {
    val text = prettyValue(value)
    val isJson = text.trimStart().startsWith("{") || text.trimStart().startsWith("[")
    val lineCount = if (text.isBlank()) 0 else text.lines().size
    var open by remember(text) { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(FathomRadius.row))
                .clickable(enabled = lineCount > 0) { open = !open }
                .padding(vertical = FathomSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = FathomText.micro.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = FathomColors.FgSoft,
            )
            Spacer(Modifier.width(FathomSpace.sm))
            Text(
                text = when {
                    lineCount == 0 -> "无"
                    isJson -> "$lineCount 行"
                    else -> "${text.length} 字"
                },
                style = monoMicroStyle(),
                color = FathomColors.MutedDim,
            )
            Spacer(Modifier.weight(1f))
            if (lineCount > 0) {
                ChevronGlyph(
                    down = open,
                    color = if (open) FathomColors.AccentHi else FathomColors.MutedDim,
                )
            }
        }
        if (lineCount == 0) {
            Text(
                text = "（无）",
                style = codeStyle(),
                color = FathomColors.MutedDim,
                modifier = Modifier.padding(start = FathomSpace.sm, bottom = FathomSpace.xs),
            )
        } else {
            AnimatedVisibility(visible = open) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(FathomRadius.row))
                        .background(FathomColors.Bg),
                ) {
                    // 等宽不折行：缩进结构和字段名横向滑着看，比折断成锯齿清楚
                    Text(
                        text = text,
                        style = codeStyle(),
                        color = FathomColors.FgSoft,
                        softWrap = false,
                        modifier = Modifier
                            .horizontalScroll(scroll)
                            .padding(FathomSpace.md),
                    )
                }
            }
        }
        Spacer(Modifier.height(FathomSpace.xs))
    }
}

private fun prettyValue(value: Any?): String = when (value) {
    null -> ""
    is JSONObject -> value.toString(2)
    is JSONArray -> value.toString(2)
    is String -> prettyJsonString(value)
    else -> value.toString()
}

/** 字符串里裹着 JSON（有些接口把请求体当字符串回传）就先解出来再缩进，解不动就原样。 */
private fun prettyJsonString(raw: String): String {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return raw
    return try {
        when (val parsed = JSONTokener(trimmed).nextValue()) {
            is JSONObject -> parsed.toString(2)
            is JSONArray -> parsed.toString(2)
            else -> raw
        }
    } catch (e: Exception) {
        raw
    }
}

// ---- 样式 ----

@Composable
private fun monoMicroStyle(): TextStyle =
    MaterialTheme.typography.labelSmall.copy(
        fontFamily = FathomFonts.Mono,
        fontSize = FathomText.micro.sp,
    )

@Composable
private fun codeStyle(): TextStyle =
    MaterialTheme.typography.labelSmall.copy(
        fontFamily = FathomFonts.Mono,
        fontSize = FathomText.caption.sp,
        lineHeight = FathomText.caption.sp * FathomText.lineHeight,
    )

// ---- 日志行解析（判断顺序照旧，只把时间拆成「天 + 时刻」） ----

private enum class LogKind { Error, Warn, Request, System, Info }

private val TS_RE = Regex("^(\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?Z?)\\s+(.*)$")
private val METHOD_RE = Regex("\\b(GET|POST|PUT|PATCH|DELETE|OPTIONS|HEAD)\\b")
private val PREFIX_RE = Regex("^\\[[IWE]\\] \\[[^\\]]*\\]\\s*")
private val HEX_RE = Regex("\\[[0-9a-f]{16}\\]\\s*")

private data class LogStyle(
    val dayKey: String,
    val clock: String,
    val tag: String,
    val tagColor: Color,
    val kind: LogKind,
    val viaLabel: String?,
    val viaColor: Color?,
    val message: String,
    val messageColor: Color,
    /** 接口行的 HTTP 状态码；非接口行或老记录没有就是 null。 */
    val status: Int? = null,
    /** 请求方法；「接口」筛选按它判定，不看 kind（失败的调用也还是接口）。 */
    val method: String? = null,
) {
    val failed: Boolean get() = (status ?: 0) >= 400

    val baseFilter: LogFilter
        get() = when (kind) {
            LogKind.Error -> LogFilter.Error
            LogKind.Warn -> LogFilter.Warn
            LogKind.Request -> LogFilter.Request
            LogKind.System, LogKind.Info -> LogFilter.Other
        }

    /**
     * 一条日志能不能落进某个筛选。错误与接口不是互斥的：一次 500 既是接口调用也是
     * 异常，计数两边都算，这样「错误」能抓到失败请求，「接口」也不会漏掉它们
     * （2026-11-18 用户报「异常状态的接口捕捉不到」）。
     */
    fun matches(f: LogFilter): Boolean = when (f) {
        LogFilter.All -> true
        LogFilter.Error -> kind == LogKind.Error || failed
        LogFilter.Warn -> kind == LogKind.Warn
        LogFilter.Request -> method != null
        LogFilter.Other -> baseFilter == LogFilter.Other
    }
}

private fun decodeLog(raw: String, detail: JSONObject?, dict: PathDict): LogStyle {
    val parsed = TS_RE.find(raw)
    val instant = parsed?.groupValues?.get(1)
    val body = parsed?.groupValues?.get(2) ?: raw
    val method = METHOD_RE.find(body)?.groupValues?.get(1)
    val status = detail?.optInt("status", 0)?.takeIf { it > 0 }
    val failed = (status ?: 0) >= 400
    val endpoint = method
        ?.let { methodName ->
            Regex("\\b$methodName\\s+([^\\s]+)").find(body)?.groupValues?.get(1)
                ?.substringBefore('?')
                ?.ifBlank { "/" }
        }
        ?.let { translatePath(it, dict) }
    // 状态码优先于方法：一次 400/401/500 是异常，不能因为带着 GET 就混进正常接口
    // （2026-11-18 用户报：日志里只看得见正常调用）。展示行本身不带状态码，
    // 靠 /api/v1/logs 的 details[i].status 判。
    val kind = when {
        failed -> LogKind.Error
        method != null -> LogKind.Request
        body.startsWith("[错误]") || body.contains(" ERROR ", ignoreCase = true) -> LogKind.Error
        body.startsWith("[警告]") || body.startsWith("[W]") || body.contains(" WARN ", ignoreCase = true) -> LogKind.Warn
        body.startsWith("[E]") -> LogKind.Error
        body.startsWith("[I]") -> LogKind.Info
        body.startsWith("[守护程序]") -> LogKind.System
        else -> LogKind.Info
    }
    val tag = when {
        method != null -> method
        kind == LogKind.Error -> "错误"
        kind == LogKind.Warn -> "警告"
        body.startsWith("[守护程序]") -> "守护"
        body.startsWith("[I]") -> "连接"
        else -> "信息"
    }
    val tagColor = when {
        // 异常调用连方法标签一起变色，扫列表时不用逐行读路径
        failed && (status ?: 0) >= 500 -> FathomColors.Red
        failed -> FathomColors.Amber
        method == "GET" -> FathomColors.Green
        method == "POST" -> FathomColors.Accent
        method == "PUT" || method == "PATCH" -> FathomColors.Amber
        method == "DELETE" -> FathomColors.Red
        method == "OPTIONS" || method == "HEAD" -> FathomColors.Muted
        kind == LogKind.Error -> FathomColors.Red
        kind == LogKind.Warn -> FathomColors.Amber
        kind == LogKind.System -> FathomColors.Purple
        else -> FathomColors.Muted
    }
    // 来源通道：局域网=绿、隧道=琥珀、本机=灰；调用来源设备拼在通道前（老记录无 via/src 不标）
    val via = detail?.optString("via")
    val src = detail?.optString("src")?.takeIf { it.isNotBlank() && it != "null" }
    val viaLabel = when (via) {
        "tunnel" -> "隧道"
        "lan" -> "局域网"
        "local" -> "本机"
        else -> null
    }?.let { if (src != null) "$src · $it" else it }
    val viaColor = when (via) {
        "tunnel" -> FathomColors.Amber
        "lan" -> FathomColors.Green
        "local" -> FathomColors.Muted
        else -> null
    }
    val cleaned = if (endpoint == null) {
        val stripped = body.replace(PREFIX_RE, "").replace(HEX_RE, "").trim()
        stripped.ifBlank { body.trim() }
    } else {
        endpoint
    }
    val message = cleaned.removePrefix("[错误] ").removePrefix("[警告] ").trim()
    val messageColor = when {
        failed && (status ?: 0) >= 500 -> FathomColors.Red
        failed -> FathomColors.Amber
        kind == LogKind.Error -> FathomColors.Red
        kind == LogKind.Warn -> FathomColors.Amber
        else -> FathomColors.FgSoft
    }
    val stamp = parseStamp(instant)
    return LogStyle(
        dayKey = stamp.dayKey,
        clock = stamp.clock,
        tag = tag,
        tagColor = tagColor,
        kind = kind,
        viaLabel = viaLabel,
        viaColor = viaColor,
        message = message,
        messageColor = messageColor,
        status = status,
        method = method,
    )
}

private data class Stamp(val dayKey: String, val clock: String)

private val DAY_FMT = SimpleDateFormat("yyyy-MM-dd", Locale.US)
private val CLOCK_FMT = SimpleDateFormat("HH:mm:ss", Locale.US)

private fun parseStamp(value: String?): Stamp {
    if (value.isNullOrBlank()) return Stamp("", "—")
    return try {
        val date = if (value.endsWith("Z")) {
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSX", Locale.US)
            parser.timeZone = TimeZone.getTimeZone("UTC")
            try {
                parser.parse(value)
            } catch (_: Exception) {
                val fallback = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssX", Locale.US)
                fallback.timeZone = TimeZone.getTimeZone("UTC")
                fallback.parse(value)
            }
        } else {
            val norm = value.replace('T', ' ')
            try {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).parse(norm)
            } catch (_: Exception) {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(norm)
            }
        }
        if (date == null) {
            Stamp("", value.take(19).replace('T', ' '))
        } else {
            Stamp(DAY_FMT.format(date), CLOCK_FMT.format(date))
        }
    } catch (_: Exception) {
        Stamp("", value.take(19).replace('T', ' '))
    }
}

/** 日期头文案：今天 / 昨天 带星期，其余月份+日；拿不到时间戳的归到「更早」。 */
private fun dayLabel(dayKey: String): String {
    if (dayKey.isBlank()) return "更早"
    return try {
        val now = Calendar.getInstance()
        val today = DAY_FMT.format(now.time)
        now.add(Calendar.DAY_OF_YEAR, -1)
        val yesterday = DAY_FMT.format(now.time)
        val week = SimpleDateFormat("EEE", Locale.CHINA).format(DAY_FMT.parse(dayKey) ?: Date())
        when (dayKey) {
            today -> "今天 · $week"
            yesterday -> "昨天 · $week"
            else -> {
                val md = SimpleDateFormat("M月d日", Locale.CHINA).format(DAY_FMT.parse(dayKey) ?: Date())
                "$md · $week"
            }
        }
    } catch (_: Exception) {
        dayKey
    }
}

// ---- 接口名词典（/help 自描述，App 不硬编码） ----

private val DEFAULT_SKIP = setOf("public", "vendor", "dist", "node_modules")

private data class PathDict(
    val paths: Map<String, String> = emptyMap(),
    val segments: Map<String, String> = emptyMap(),
    val skip: Set<String> = DEFAULT_SKIP,
)

private val STATIC_EXT = setOf(
    "html", "htm", "css", "js", "mjs", "map", "png", "jpg", "jpeg", "gif", "svg", "ico",
    "webp", "woff", "woff2", "ttf", "txt", "json", "xml", "zst", "wasm", "mp4",
)

private fun JSONObject?.strMap(): Map<String, String> {
    if (this == null) return emptyMap()
    val out = LinkedHashMap<String, String>()
    val it = keys()
    while (it.hasNext()) {
        val key = it.next()
        out[key] = optString(key)
    }
    return out
}

/** 接口路径 → 中文：整路径优先，逐段其次；静态资源段统一「静态文件」，版本段略过。 */
private fun translatePath(path: String, dict: PathDict): String {
    dict.paths[path]?.let { return it }
    val parts = path.split('/').filter { it.isNotBlank() }.mapNotNull { seg ->
        when {
            seg == "v1" || seg == "api" || seg in dict.skip -> null
            seg.toLongOrNull() != null -> ":$seg"
            dict.segments[seg] != null -> dict.segments[seg]
            seg.substringAfterLast('.', "").lowercase() in STATIC_EXT -> "静态文件"
            else -> seg
        }
    }
    return parts.joinToString(" · ").ifBlank { path }
}

// ---- 页内状态 ----

private sealed class DetailFetch {
    object Loading : DetailFetch()
    class Failed(val message: String) : DetailFetch()
    class Loaded(val detail: JSONObject) : DetailFetch()
}

/** 一行日志；展开态、详情回包与解析缓存挂在条目上，滚出屏幕再滚回来不丢。 */
private class LogEntry(
    val key: String,
    val raw: String,
    val lineNo: Int,
    val detail: JSONObject?,
) {
    var expanded by mutableStateOf(false)
    var fetch by mutableStateOf<DetailFetch?>(null)

    private var cachedDict: PathDict? = null
    private var cachedStyle: LogStyle? = null

    fun style(dict: PathDict): LogStyle {
        val hit = cachedStyle
        if (hit != null && cachedDict === dict) return hit
        return decodeLog(raw, detail, dict).also {
            cachedStyle = it
            cachedDict = dict
        }
    }
}

/** 页内日志缓冲：去重口径与分页指针照抄旧页（有行号按行号、老日志按原文）。 */
private class LogBuffer {
    val entries = mutableStateListOf<LogEntry>()
    private val lineNos = HashSet<Int>()
    private val legacy = HashSet<String>()
    private var seq = 0
    var before by mutableStateOf(Int.MAX_VALUE)
    var earlier by mutableStateOf(true)

    /** 返回 true 表示真的插入了新行。 */
    fun add(raw: String, detail: JSONObject?, lineNo: Int, atTop: Boolean = false): Boolean {
        if (lineNo >= 0 && !lineNos.add(lineNo)) return false
        if (lineNo < 0 && !legacy.add(raw)) return false
        put(LogEntry(nextKey(), raw, lineNo, detail), atTop)
        return true
    }

    /** 失败/解析提示：旧页直接 addView，不去重，重复出现也要看得见。 */
    fun addNotice(raw: String, atTop: Boolean = false) {
        put(LogEntry(nextKey(), raw, -1, null), atTop)
    }

    private fun nextKey(): String = "l${seq++}"

    private fun put(entry: LogEntry, atTop: Boolean) {
        if (atTop) entries.add(0, entry) else entries.add(entry)
    }
}