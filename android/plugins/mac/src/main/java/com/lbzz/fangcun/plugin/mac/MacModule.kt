package com.lbzz.fangcun.plugin.mac

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDangerAt
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSlider
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.FathomWarnAt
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
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt


class MacModule : FangcunModule, FangcunToolCard {
    @Composable
    override fun Content(host: ModuleHost, onBack: () -> Unit) {
        MacScreen(onBack)
    }

    @Composable
    override fun ToolCard(host: ModuleHost): ToolCardSpec {
        val spec by produceState(
            initialValue = ToolCardSpec("Mac", "Mac 状态", icon = "desktop"),
            host,
        ) {
            value = try {
                val m = parseSnapshot(host.json("/api/v1/mac/overview")).mac
                if (m == null) {
                    ToolCardSpec("Mac", "读取失败", value = "--", warn = true, icon = "desktop")
                } else {
                    ToolCardSpec(
                        title = "Mac",
                        description = "内存 ${m.memory?.let { "${it.toInt()}%" } ?: "--"} · 磁盘 ${m.disk?.let { "${it.toInt()}%" } ?: "--"}",
                        value = m.cpu?.let { it.toInt().toString() } ?: "--",
                        unit = "%",
                        icon = "desktop",
                    )
                }
            } catch (e: Exception) {
                ToolCardSpec("Mac", "读取失败", value = "--", warn = true, icon = "desktop")
            }
        }
        return spec
    }
}

@Composable
internal fun MacScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val host = LocalModuleHost.current
    var snapshot by remember { mutableStateOf<DashSnapshot?>(null) }
    var snapshotError by remember { mutableStateOf<String?>(null) }
    var procs by remember { mutableStateOf<List<DashProc>?>(null) }
    var procsError by remember { mutableStateOf<String?>(null) }
    var procsLoading by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var closingProc by remember { mutableStateOf<DashProc?>(null) }
    var volume by remember { mutableStateOf<DashVolume?>(null) }
    var volumeDraft by remember { mutableStateOf<Float?>(null) }
    var volumeBusy by remember { mutableStateOf(false) }
    val notice = rememberFathomNotice()
    val scope = rememberCoroutineScope()

    suspend fun loadMetrics() {
        runCatchingCancellable { parseSnapshot(host.json("/api/v1/mac/overview")) }
            .onSuccess { snapshot = it; snapshotError = null }
            .onFailure { snapshotError = it.message ?: "读取失败" }
    }
    suspend fun loadProcs() {
        procsLoading = true
        runCatchingCancellable { parseProcesses(host.json("/api/v1/mac/processes")) }
            .onSuccess { procs = it; procsError = null }
            .onFailure { procsError = it.message ?: "读取失败" }
        procsLoading = false
    }
    suspend fun loadVolume() {
        runCatchingCancellable { parseVolume(host.json("/api/v1/mac/volume")) }
            .onSuccess { volume = it; volumeDraft = null }
    }
    fun commitVolume(level: Float) {
        if (volumeBusy) return
        volumeBusy = true
        scope.launch {
            val want = level.roundToInt().coerceIn(0, 100)
            val body = JSONObject().put("volume", want)
            if (volume?.muted == true) body.put("muted", false)
            val ok = runCatchingCancellable {
                parseVolume(host.json("/api/v1/mac/volume", "POST", body.toString()))
            }.onSuccess { volume = it }.isSuccess
            volumeBusy = false
            volumeDraft = null
            if (!ok) notice.show("音量设置失败：守护没确认", isError = true)
        }
    }
    LaunchedEffect(Unit) {
        loadMetrics()
        loadProcs()
        loadVolume()
    }

    Box(modifier.fillMaxSize()) {
        FathomSubPage(
            title = "Mac",
            onBack = onBack,
            actions = {
                FathomButton(
                    text = if (procsLoading || refreshing) "刷新中…" else "刷新",
                    onClick = {
                        refreshing = true
                        scope.launch {
                            try {
                                loadMetrics()
                                loadProcs()
                                loadVolume()
                            } finally {
                                refreshing = false
                            }
                        }
                    },
                    size = FathomButtonSize.Small,
                    tone = FathomButtonTone.Ghost,
                    enabled = !procsLoading && !refreshing,
                )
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
                item(key = "metrics") {
                    val mac = snapshot?.mac
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
                        Row(Modifier.fillMaxWidth()) {
                            MetricBox("CPU", "cpu", mac?.cpu, Modifier.weight(1f))
                            Spacer(Modifier.width(FathomSpace.sm))
                            MetricBox("内存", "memory", mac?.memory, Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth()) {
                            MetricBox("磁盘", "disk", mac?.disk, Modifier.weight(1f))
                            Spacer(Modifier.width(FathomSpace.sm))
                            MetricBox(
                                "电量",
                                "battery",
                                mac?.battery,
                                Modifier.weight(1f),
                                lowerIsWorse = true,
                            )
                        }
                        if (snapshot == null && snapshotError != null) {
                            Text(
                                text = "设备读取失败：$snapshotError",
                                style = MaterialTheme.typography.labelSmall,
                                color = FathomColors.MutedDim,
                            )
                        }
                    }
                }
                item(key = "volume") {
                    VolumeRow(
                        volume = volume,
                        draft = volumeDraft,
                        busy = volumeBusy,
                        onChange = { volumeDraft = it },
                        onCommit = ::commitVolume,
                    )
                }
                when {
                    procsError != null -> item(key = "error") {
                        Text(
                            text = "读取失败：$procsError",
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.Amber,
                            modifier = Modifier.padding(vertical = FathomSpace.md),
                        )
                    }
                    procs == null -> item(key = "loading") {
                        Text(
                            text = "正在读取 Mac 进程…",
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.MutedDim,
                            modifier = Modifier.padding(vertical = FathomSpace.md),
                        )
                    }
                }
                val list = procs.orEmpty()
                items(list, key = { it.pid }) { proc ->
                    FathomListCard(
                        title = proc.name,
                        subtitle = "pid ${proc.pid}",
                        subtitleColor = FathomColors.MutedDim,
                        trailing = {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "CPU ${proc.cpu.toInt()}%",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = FathomColors.Accent,
                                )
                                Text(
                                    text = "内存 ${proc.memory.toInt()}%",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = FathomColors.Muted,
                                )
                            }
                            Spacer(Modifier.width(FathomSpace.md))
                            FathomButton(
                                text = "关闭",
                                onClick = { closingProc = proc },
                                size = FathomButtonSize.Small,
                                tone = FathomButtonTone.Danger,
                            )
                        },
                    )
                }
                if (procs != null && list.isEmpty() && procsError == null) {
                    item(key = "empty") {
                        Text(
                            text = "没有占用超过 1% 的进程",
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.MutedDim,
                            modifier = Modifier.padding(vertical = FathomSpace.md),
                        )
                    }
                }
            }
        }
        FathomNoticeHost(state = notice, modifier = Modifier.align(Alignment.BottomCenter))
    }

    val target = closingProc
    if (target != null) {
        FathomDialog(
            onDismiss = { closingProc = null },
            title = "关闭这个进程？",
            message = "关闭「${target.name}」可能导致未保存内容丢失。",
            confirm = FathomDialogAction("确认关闭", tone = FathomButtonTone.Danger) {
                closingProc = null
                scope.launch {
                    runCatchingCancellable {
                        host.json(
                            "/api/v1/mac/processes/close",
                            "POST",
                            JSONObject().put("pid", target.pid).toString(),
                        )
                    }
                    loadProcs()
                }
            },
            cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent) {
                closingProc = null
            },
        )
    }
}

@Composable
private fun VolumeRow(
    volume: DashVolume?,
    draft: Float?,
    busy: Boolean,
    onChange: (Float) -> Unit,
    onCommit: (Float) -> Unit,
) {
    val host = LocalModuleHost.current
    val volumeIcon = host.iconPainter("volume")
    val actual = (volume?.volume ?: 0).toFloat()
    val shown = draft ?: actual
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.sm),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (volumeIcon != null) {
                Image(
                    painter = volumeIcon,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    colorFilter = ColorFilter.tint(FathomColors.MutedDim),
                )
            }
            Text(
                text = "音量",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                modifier = Modifier.padding(start = 5.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = when {
                    volume == null -> "--"
                    busy -> "${shown.roundToInt()}% · 设置中"
                    volume.muted -> "${shown.roundToInt()}% · 静音"
                    else -> "${shown.roundToInt()}%"
                },
                style = MaterialTheme.typography.titleSmall,
                color = if (volume?.muted == true) FathomColors.Muted else FathomColors.White,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(FathomSpace.xs))
        FathomSlider(
            value = shown,
            onValueChange = onChange,
            valueRange = 0f..100f,
            steps = 0,
            onValueChangeFinished = { onCommit(shown) },
            enabled = volume != null && !busy,
        )
    }
}

private const val BatteryWarnBelow = 25.0
private const val BatteryDangerBelow = 10.0

@Composable
private fun MetricBox(
    label: String,
    iconName: String,
    value: Double?,
    modifier: Modifier = Modifier,
    lowerIsWorse: Boolean = false,
) {
    val host = LocalModuleHost.current
    val icon = host.iconPainter(iconName)
    val level = fathomLevelOf(
        percent = value,
        warnAt = if (lowerIsWorse) BatteryWarnBelow else FathomWarnAt,
        dangerAt = if (lowerIsWorse) BatteryDangerBelow else FathomDangerAt,
        lowerIsWorse = lowerIsWorse,
    )
    Column(
        modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Image(
                    painter = icon,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    colorFilter = ColorFilter.tint(FathomColors.MutedDim),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                modifier = Modifier.padding(start = 5.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = value?.let { "${it.toInt()}%" } ?: "--",
                style = MaterialTheme.typography.titleSmall,
                color = level.tone,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(FathomSpace.xs))
        FathomBar(((value ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f), level = level)
    }
}

