package com.lbzz.servicemanager.ui.feature.mac

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.SubPageHint
import com.lbzz.servicemanager.ui.components.SubPageStrip
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Mac 快照页（原 page_mac_processes）。
 *
 * 口径照旧（2026-10-07 用户定）：两种粒度并存——程序级（后台挂起也看得见）与进程级，
 * 都按占用降序；`closable=false` 的系统/守护进程不列出来，也就不给关闭入口。
 * 布局不动：页头 + 粒度切换 + 一行一条；只是从 View 换成 Compose。
 */
@Composable
fun MacProcessesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    var mode by remember { mutableStateOf(MacMode.Apps) }
    var apps by remember { mutableStateOf<List<MacProc>>(emptyList()) }
    var procs by remember { mutableStateOf<List<MacProc>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingClose by remember { mutableStateOf<MacProc?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        runCatching { GuardApi.json("/api/v1/mac/processes") }
            .onSuccess { root ->
                apps = root.optJSONArray("apps").toProcList { p, base ->
                    val sub = if (p.optBoolean("background")) "后台挂起" else "前台"
                    val extra = if (p.optInt("processCount", 1) > 1) " · ${p.optInt("processCount")} 进程" else ""
                    base.copy(detail = "pid ${p.optInt("pid")} · $sub$extra")
                }
                procs = root.optJSONArray("processes").toProcList { p, base ->
                    base.copy(detail = "pid ${p.optInt("pid")}", usage = p.optDouble("usagePercent", 0.0))
                }
                error = null
            }
            .onFailure { error = it.message ?: "读取失败" }
        loaded = true
        refreshing = false
    }

    LaunchedEffect(Unit) { load() }

    GuardSubPage(
        title = "Mac 进程",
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
        subHeader = {
            SubPageStrip {
                FathomButton(
                    text = "程序",
                    onClick = { mode = MacMode.Apps },
                    tone = if (mode == MacMode.Apps) FathomButtonTone.Secondary else FathomButtonTone.Ghost,
                )
                FathomButton(
                    text = "进程",
                    onClick = { mode = MacMode.Procs },
                    tone = if (mode == MacMode.Procs) FathomButtonTone.Secondary else FathomButtonTone.Ghost,
                )
            }
        },
    ) {
        val rows = if (mode == MacMode.Apps) apps else procs
        val caption = when {
            error != null -> "读取失败：$error"
            mode == MacMode.Apps -> "${apps.size} 个程序 · CPU+内存合计降序"
            else -> "${procs.size} 个进程 · CPU+内存合计降序"
        }
        if (!loaded) {
            LoadingBlock("正在读取 Mac 快照…")
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = FathomSpace.pageEdge,
                    top = FathomSpace.xs,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.xxl,
                ),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            ) {
                item {
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Muted,
                        modifier = Modifier.padding(bottom = FathomSpace.xs),
                    )
                }
                if (rows.isEmpty()) {
                    item { SubPageHint(if (error != null) "读取失败" else "没有可关闭的程序") }
                }
                items(rows, key = { "${mode.name}-${it.pid}" }) { proc ->
                    ProcessRow(proc, onClose = { pendingClose = proc })
                }
            }
        }
    }

    val target = pendingClose
    if (target != null) {
        AlertDialog(
            onDismissRequest = { pendingClose = null },
            title = { Text("关闭后台程序？", color = FathomColors.White) },
            text = { Text("关闭「${target.name}」可能导致未保存内容丢失。", color = FathomColors.FgSoft) },
            confirmButton = {
                TextButton(onClick = {
                    pendingClose = null
                    scope.launch {
                        runCatching {
                            GuardApi.json(
                                "/api/v1/mac/processes/close",
                                method = "POST",
                                body = JSONObject().put("pid", target.pid).toString(),
                            )
                        }
                        load()
                    }
                }) { Text("确认关闭", color = FathomColors.Red) }
            },
            dismissButton = {
                TextButton(onClick = { pendingClose = null }) { Text("取消", color = FathomColors.Muted) }
            },
            containerColor = FathomColors.Card,
        )
    }
}

private enum class MacMode { Apps, Procs }

data class MacProc(
    val name: String,
    val pid: Int,
    val detail: String,
    val cpu: Double,
    val memory: Double,
    val usage: Double = 0.0,
)

/** 数组 → 可关闭条目（`closable=false` 整行不列），按占用降序；两种粒度的排序口径各自固定。 */
private fun org.json.JSONArray?.toProcList(
    decorate: (JSONObject, MacProc) -> MacProc,
): List<MacProc> {
    if (this == null) return emptyList()
    val out = ArrayList<MacProc>(length())
    for (i in 0 until length()) {
        val p = optJSONObject(i) ?: continue
        if (!p.optBoolean("closable", false)) continue
        val base = MacProc(
            name = p.optString("name").ifBlank { "未知程序" },
            pid = p.optInt("pid"),
            detail = "",
            cpu = p.optDouble("cpuPercent", 0.0),
            memory = p.optDouble("memoryPercent", 0.0),
        )
        out.add(decorate(p, base))
    }
    return out.sortedByDescending { it.cpu + it.memory + it.usage }
}

@Composable
private fun ProcessRow(proc: MacProc, onClose: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(FathomColors.CardInner, RoundedCornerShape(FathomRadius.row))
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = proc.name,
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = proc.detail,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.MutedDim,
            )
        }
        Spacer(Modifier.width(FathomSpace.md))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = if (proc.usage > 0) "占用 ${proc.usage}%" else "CPU ${proc.cpu}%",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.Accent,
            )
            Text(
                text = "内存 ${proc.memory}%",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.Muted,
            )
        }
        Spacer(Modifier.width(FathomSpace.md))
        Box {
            FathomButton(text = "关闭", onClick = onClose, tone = FathomButtonTone.Danger)
        }
    }
}
