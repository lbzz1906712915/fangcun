package com.lbzz.servicemanager.ui.feature.services

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDivider
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomToggleSwitch
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.GuardService
import com.lbzz.servicemanager.ui.data.GuardSnapshot
import com.lbzz.servicemanager.ui.data.TunnelUsage
import com.lbzz.servicemanager.ui.data.parseSnapshot
import com.lbzz.servicemanager.ui.data.parseTunnel
import com.lbzz.servicemanager.ui.shell.LocalGuardNav
import com.lbzz.servicemanager.ui.shell.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 服务清单页（首页「服务 / 环境」卡左半点这里进来）。
 *
 * 首页只留一张 2×2 汇总卡，逐条服务（守护行、隧道、启停、日志入口）都在这一页：
 * 数据来自 `GET /api/v1/snapshot` 与 `GET /api/v1/tunnel/overview`，下拉刷新重取。
 *
 * 启停口径与首页旧实现一致：排班支撑的服务（taskId 非空，如无线设备保活）落到任务单元
 * 的 enable/disable，其余服务走 start/stop；总开关 autoRelaunch 开着时服务由守护托管，
 * 行上不给单独开关。
 */
@Composable
fun ServicesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val nav = LocalGuardNav.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<GuardSnapshot?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tunnel by remember { mutableStateOf<TunnelUsage?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var autoRelaunchBusy by remember { mutableStateOf(false) }

    suspend fun load() {
        runCatching { withContext(Dispatchers.IO) { parseSnapshot(GuardApi.json("/api/v1/snapshot")) } }
            .onSuccess { snapshot = it; error = null }
            .onFailure { error = it.message ?: "读取失败" }
        runCatching { withContext(Dispatchers.IO) { parseTunnel(GuardApi.json("/api/v1/tunnel/overview")) } }
            .onSuccess { tunnel = it }
    }

    LaunchedEffect(Unit) { load() }

    fun toggleAutoRelaunch(want: Boolean) {
        if (autoRelaunchBusy) return
        autoRelaunchBusy = true
        scope.launch {
            val ok = runCatching {
                GuardApi.json(
                    "/api/v1/settings",
                    "POST",
                    JSONObject().put("autoRelaunch", want).toString(),
                )
            }.isSuccess
            autoRelaunchBusy = false
            if (ok) load() else error = "切换总开关失败：无响应"
        }
    }

    fun toggleService(service: GuardService, want: Boolean) {
        if (service.id in busy) return
        busy = busy + service.id
        scope.launch {
            val ok = runCatching {
                if (service.taskId.isNotBlank()) {
                    GuardApi.json(
                        "/api/v1/units/${service.taskId}/actions/${if (want) "enable" else "disable"}",
                        "POST",
                        "{}",
                    ).optBoolean("ok", true)
                } else {
                    GuardApi.json(
                        "/api/v1/units/${service.id}/actions/${if (want) "start" else "stop"}",
                        "POST",
                        "{}",
                    ).optBoolean("ok", true)
                }
            }.getOrDefault(false)
            busy = busy - service.id
            if (ok) load() else error = "操作失败：后端未确认状态"
        }
    }

    fun openLogs(service: GuardService) {
        nav.push(
            Route(
                "logs:${service.id}",
                "${service.name} 日志",
                extra = "${service.id}|${service.name}|${service.port}|${service.running}",
            ),
        )
    }

    val services = snapshot?.services.orEmpty()
    val running = services.count { it.running }

    GuardSubPage(
        title = "服务",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch {
                load()
                refreshing = false
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = FathomSpace.pageEdge,
                    top = FathomSpace.xs,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.xxxl,
                ),
        ) {
            Text(
                when {
                    snapshot == null && error == null -> "正在读取服务…"
                    snapshot == null -> "读取失败：$error"
                    else -> "$running/${services.size} 正常 · 守护 v${snapshot!!.version}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Muted,
            )
            Spacer(Modifier.height(FathomSpace.md))
            FathomCard {
                Column(Modifier.padding(bottom = 4.dp)) {
                    val snap = snapshot
                    if (snap == null) {
                        Text(
                            if (error == null) "正在读取 /status" else "读取失败：$error",
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.MutedDim,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                        )
                    } else {
                        DaemonRow(
                            snapshot = snap,
                            autoRelaunchBusy = autoRelaunchBusy,
                            onLogs = {
                                nav.push(
                                    Route(
                                        "logs:daemon",
                                        "守护程序 日志",
                                        extra = "daemon|守护程序|8888|true",
                                    ),
                                )
                            },
                            onAutoRelaunch = ::toggleAutoRelaunch,
                        )
                        services.forEach { service ->
                            FathomDivider(Modifier.padding(top = 2.dp))
                            ServiceRow(
                                service = service,
                                autoRelaunch = snap.autoRelaunch,
                                busy = service.id in busy,
                                tunnelDetail = if (service.id == "tunnel") tunnelDetailText(tunnel) else null,
                                onLogs = { openLogs(service) },
                                onToggle = { toggleService(service, it) },
                                onTunnel = { nav.push(Route("tunnel", "88FRP 隧道")) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DaemonRow(
    snapshot: GuardSnapshot,
    autoRelaunchBusy: Boolean,
    onLogs: () -> Unit,
    onAutoRelaunch: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onLogs() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(FathomColors.Green),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("守护", style = MaterialTheme.typography.titleSmall, color = FathomColors.White)
                Text(
                    "8888",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(start = 6.dp),
                )
                FathomChip("运行中", tone = FathomChipTone.Green, modifier = Modifier.padding(start = 6.dp))
            }
            Text(
                "v${snapshot.version} · 点这一行看守护日志",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        when (val auto = snapshot.autoRelaunch) {
            null -> Text("读取中…", style = MaterialTheme.typography.labelSmall, color = FathomColors.MutedDim)
            else -> FathomToggleSwitch(
                checked = auto,
                onCheckedChange = onAutoRelaunch,
                enabled = !autoRelaunchBusy,
            )
        }
    }
}

@Composable
private fun ServiceRow(
    service: GuardService,
    autoRelaunch: Boolean?,
    busy: Boolean,
    tunnelDetail: String?,
    onLogs: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onTunnel: () -> Unit,
) {
    val isTunnel = service.id == "tunnel"
    val statusText = if (service.running) "运行中" else "已停止"
    val canOpen = isTunnel || service.hasLogs
    val baseDetail = tunnelDetail ?: serviceDetail(service)
    val detail = if (!canOpen) "$baseDetail · 无日志" else baseDetail
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (canOpen) {
                    Modifier.clickable { if (isTunnel) onTunnel() else onLogs() }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (service.running) FathomColors.Green else FathomColors.Red),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    service.name.ifBlank { service.id },
                    style = MaterialTheme.typography.titleSmall,
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (isTunnel) "88FRP" else serviceTag(service),
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1,
                )
            }
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        FathomChip(
            statusText,
            tone = if (service.running) FathomChipTone.Green else FathomChipTone.Red,
        )
        val showSwitch = !isTunnel && autoRelaunch == false
        if (showSwitch) {
            Spacer(Modifier.width(6.dp))
            FathomToggleSwitch(
                checked = service.running,
                onCheckedChange = onToggle,
                enabled = !busy,
            )
        } else if (!isTunnel && autoRelaunch == null) {
            Spacer(Modifier.width(6.dp))
            Text("读取中…", style = MaterialTheme.typography.labelSmall, color = FathomColors.MutedDim)
        }
    }
}

/** 服务副行只报这个服务用什么写的（python3/node/frpc…），不塞巡检、说明类长句。 */
private fun serviceDetail(service: GuardService): String =
    when (service.process.lowercase()) {
        "python3", "python", "guard" -> "Python3"
        "node", "nodejs" -> "Node"
        "frpc" -> "Go"
        "opencode" -> "TypeScript"
        "" -> "—"
        else -> service.process
    }

/** 服务名旁的短标签：有 tag 用 tag，否则报端口，没端口报「进程」。 */
private fun serviceTag(service: GuardService): String =
    service.tag.ifBlank { if (service.port > 0) service.port.toString() else "进程" }

/** 隧道行副行：已用 / 总量，总量未知就写 -- 而不是编一个数。 */
private fun tunnelDetailText(tunnel: TunnelUsage?): String {
    if (tunnel == null) return "读取流量中…"
    if (!tunnel.ok && tunnel.message.isNotBlank()) return tunnel.message
    val used = String.format("%.3f", tunnel.usedGb)
    val limit = if (tunnel.limitGb > 0) String.format("%.0f", tunnel.limitGb) else "--"
    return "已用 $used / $limit GB"
}
