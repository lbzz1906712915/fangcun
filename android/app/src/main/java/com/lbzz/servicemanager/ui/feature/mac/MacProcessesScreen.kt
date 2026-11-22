package com.lbzz.servicemanager.ui.feature.mac

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.SubPageHint
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Mac 快照页（原 page_mac_processes）。
 *
 * 只有一个视角（2026-11-22 用户定）：进程级，一个 PID 一条。
 * 原来的「程序 / 进程」分组去掉了——程序级按 App 合并、进程级按 PID，两边口径不同、
 * 显示上几乎不重合，切来切去看不出关系。
 *
 * 过滤：`closable=false` 的系统/守护进程不列（也就没有关闭入口）；
 * CPU+内存合计不到 1% 的不列，列表只留真正在吃资源的。
 * CPU+内存合计降序。
 */
@Composable
fun MacProcessesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    var procs by remember { mutableStateOf<List<MacProc>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingClose by remember { mutableStateOf<MacProc?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        runCatching { GuardApi.json("/api/v1/mac/processes") }
            .onSuccess { root ->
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
    ) {
        val caption = if (error != null) {
            "读取失败：$error"
        } else {
            "${procs.size} 个进程 · CPU+内存合计降序"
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
                if (procs.isEmpty()) {
                    item { SubPageHint(if (error != null) "读取失败" else "没有占用超过 1% 的进程") }
                }
                items(procs, key = { it.pid }) { proc ->
                    ProcessRow(proc, onClose = { pendingClose = proc })
                }
            }
        }
    }

    val target = pendingClose
    if (target != null) {
        FathomDialog(
            onDismiss = { pendingClose = null },
            title = "关闭这个进程？",
            message = "关闭「${target.name}」可能导致未保存内容丢失。",
            confirm = FathomDialogAction("确认关闭", tone = FathomButtonTone.Danger) {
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
            },
            cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent) {
                pendingClose = null
            },
        )
    }
}

data class MacProc(
    val name: String,
    val pid: Int,
    val detail: String,
    val cpu: Double,
    val memory: Double,
    val usage: Double = 0.0,
)

/** 数组 → 可关闭条目：`closable=false` 或 CPU+内存合计不到 1% 的整行不列；按合计降序。 */
private fun org.json.JSONArray?.toProcList(
    decorate: (JSONObject, MacProc) -> MacProc,
): List<MacProc> {
    if (this == null) return emptyList()
    val out = ArrayList<MacProc>(length())
    for (i in 0 until length()) {
        val p = optJSONObject(i) ?: continue
        if (!p.optBoolean("closable", false)) continue
        val cpu = p.optDouble("cpuPercent", 0.0)
        val memory = p.optDouble("memoryPercent", 0.0)
        // 不到 1% 的不显示（2026-11-22 用户定）：列表只留真正在吃资源的进程
        if (cpu + memory < 1.0) continue
        val base = MacProc(
            name = p.optString("name").ifBlank { "未知进程" },
            pid = p.optInt("pid"),
            detail = "",
            cpu = cpu,
            memory = memory,
        )
        out.add(decorate(p, base))
    }
    return out.sortedByDescending { it.cpu + it.memory + it.usage }
}

@Composable
private fun ProcessRow(proc: MacProc, onClose: () -> Unit) {
    FathomListCard(
        title = proc.name,
        subtitle = proc.detail,
        subtitleColor = FathomColors.MutedDim,
        trailing = {
            // 两行占用贴在动作左边，右端是关闭按钮：数字与按钮各自成列，不混在一行里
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
            FathomButton(text = "关闭", onClick = onClose, tone = FathomButtonTone.Danger)
        },
    )
}
