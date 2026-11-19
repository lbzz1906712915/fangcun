package com.lbzz.servicemanager.ui.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomMenu
import com.lbzz.guard.components.FathomMenuItem
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.SubPageHint
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 环境管理：运行时版本的查看、检查、更新、回滚与通道切换。
 *
 * 入口在工具主页宫格（`/api/v1/tools` 的 client=env），不占设置页。
 *
 * 口径（2026-11-19 资产面）：
 * - 清单来自 `GET /api/v1/units?kind=runtime`，版本真相在 `assets/runtime/runtime.json`；
 * - 动作走 `POST /api/v1/units/{id}/actions/{check|update|rollback|channel}`，
 *   更新必须先确认（守护侧硬性要求 `{"confirm": true}`），这里先检查拿到目标版本再弹确认；
 * - 没有回滚点的运行时（`rollbackTo` 为 null）不画"回滚"按钮，不给点了必然失败的入口；
 * - pinned 通道的更新要显式指定版本，卡片上如实提示，不在 App 里替用户猜。
 *
 * 排布：手机单列；平板 ≥600dp 两列、≥750dp 三列（每列至少 250dp），按实际宽度算。
 */
@Composable
fun EnvScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    var units by remember { mutableStateOf<List<RuntimeUnit>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val notice = rememberFathomNotice()
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    val checks = remember { mutableStateMapOf<String, CheckInfo>() }
    var pendingUpdate by remember { mutableStateOf<PendingUpdate?>(null) }
    var pendingRollback by remember { mutableStateOf<RuntimeUnit?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        runCatching { parseRuntimes(GuardApi.json("/api/v1/units?kind=runtime")) }
            .onSuccess { units = it; error = null }
            .onFailure { error = it.message ?: "读取失败" }
    }

    LaunchedEffect(Unit) { load() }

    fun act(id: String, verb: String) {
        if (busy[id] == true) return
        busy[id] = true
        scope.launch {
            try {
                when (verb) {
                    "check" -> {
                        val out = postAction(id, "check", null, 30_000)
                        checks[id] = CheckInfo(
                            latest = out.optString("latest").takeIf { it.isNotBlank() && it != "null" },
                            updateAvailable = out.optBoolean("updateAvailable"),
                            note = out.optString("note").takeIf { it.isNotBlank() },
                        )
                    }
                    "update" -> {
                        val info = checks[id] ?: run {
                            val out = postAction(id, "check", null, 30_000)
                            CheckInfo(
                                latest = out.optString("latest").takeIf { it.isNotBlank() && it != "null" },
                                updateAvailable = out.optBoolean("updateAvailable"),
                                note = out.optString("note").takeIf { it.isNotBlank() },
                            )
                        }.also { checks[id] = it }
                        pendingUpdate = PendingUpdate(
                            unit = units?.firstOrNull { it.id == id } ?: return@launch,
                            target = info.latest,
                        )
                    }
                    "rollback" -> pendingRollback = units?.firstOrNull { it.id == id }
                }
            } catch (e: Exception) {
                notice.show(e.message ?: "操作失败")
            } finally {
                busy[id] = false
            }
        }
    }

    fun doUpdate(pending: PendingUpdate) {
        pendingUpdate = null
        busy[pending.unit.id] = true
        scope.launch {
            try {
                val body = JSONObject()
                    .put("confirm", true)
                    .apply { if (pending.target != null) put("version", pending.target) }
                val out = postAction(pending.unit.id, "update", body.toString(), 300_000)
                val to = out.optString("to").ifBlank { pending.target ?: "" }
                notice.show(if (to.isNotBlank()) "已切到 $to" else out.optString("message").ifBlank { "已更新" })
                checks.remove(pending.unit.id)
                load()
            } catch (e: Exception) {
                notice.show(e.message ?: "更新失败")
            } finally {
                busy[pending.unit.id] = false
            }
        }
    }

    fun doRollback(unit: RuntimeUnit) {
        pendingRollback = null
        busy[unit.id] = true
        scope.launch {
            try {
                val out = postAction(unit.id, "rollback", null, 120_000)
                val to = out.optString("to").ifBlank { unit.rollbackTo.orEmpty() }
                notice.show(if (to.isNotBlank()) "已回滚到 $to" else "已回滚")
                checks.remove(unit.id)
                load()
            } catch (e: Exception) {
                notice.show(e.message ?: "回滚失败")
            } finally {
                busy[unit.id] = false
            }
        }
    }

    fun setChannel(unit: RuntimeUnit, channel: String) {
        if (channel == unit.channel || busy[unit.id] == true) return
        busy[unit.id] = true
        scope.launch {
            try {
                postAction(unit.id, "channel", JSONObject().put("channel", channel).toString(), 15_000)
                notice.show("${unit.label} 通道改为${channelLabel(channel)}")
                checks.remove(unit.id)
                load()
            } catch (e: Exception) {
                notice.show(e.message ?: "切换通道失败")
            } finally {
                busy[unit.id] = false
            }
        }
    }

    GuardSubPage(
        title = "环境管理",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = { refreshing = true; scope.launch { load() } },
    ) {
        Box(Modifier.fillMaxSize()) {
            val list = units
            if (list == null) {
                if (error == null) LoadingBlock("正在读取运行时…") else SubPageHint("环境清单加载失败：$error")
            } else {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val columns = when {
                        maxWidth >= FathomBreakpoint.threeColumn -> 3
                        maxWidth >= FathomBreakpoint.tablet -> 2
                        else -> 1
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = FathomSpace.pageEdge,
                            top = FathomSpace.xs,
                            end = FathomSpace.pageEdge,
                            bottom = FathomSpace.xxxl,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
                    ) {
                        items(list, key = { it.id }) { unit ->
                            RuntimeCard(
                                unit = unit,
                                check = checks[unit.id],
                                busy = busy[unit.id] == true,
                                onCheck = { act(unit.id, "check") },
                                onUpdate = { act(unit.id, "update") },
                                onRollback = { pendingRollback = unit },
                                onChannel = { setChannel(unit, it) },
                            )
                        }
                        item {
                            Text(
                                "更新从上游下载、校验后原子切换；失败自动还原旧版本。",
                                style = MaterialTheme.typography.labelSmall,
                                color = FathomColors.MutedDim,
                                modifier = Modifier.padding(top = FathomSpace.sm),
                            )
                        }
                    }
                }
            }
            FathomNoticeHost(
                state = notice,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    pendingUpdate?.let { pending ->
        AlertDialog(
            onDismissRequest = { pendingUpdate = null },
            containerColor = FathomColors.Panel,
            title = {
                Text(
                    "更新 ${pending.unit.label}",
                    style = MaterialTheme.typography.titleLarge,
                    color = FathomColors.White,
                )
            },
            text = {
                Text(
                    if (pending.target != null) {
                        "从 ${pending.unit.version} 切到 ${pending.target}。下载校验通过后原子切换，失败自动还原旧版本。"
                    } else {
                        "按 ${channelLabel(pending.unit.channel)} 通道更新到上游最新版；下载校验通过后原子切换，失败自动还原。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = { doUpdate(pending) }) {
                    Text("更新", color = FathomColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUpdate = null }) {
                    Text("取消", color = FathomColors.Muted)
                }
            },
        )
    }

    pendingRollback?.let { unit ->
        AlertDialog(
            onDismissRequest = { pendingRollback = null },
            containerColor = FathomColors.Panel,
            title = {
                Text(
                    "回滚 ${unit.label}",
                    style = MaterialTheme.typography.titleLarge,
                    color = FathomColors.White,
                )
            },
            text = {
                Text(
                    "从 ${unit.version} 回滚到上一版${unit.rollbackTo?.let { " $it" } ?: ""}。回滚后旧版目录会被就地还原。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = { doRollback(unit) }) {
                    Text("回滚", color = FathomColors.Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRollback = null }) {
                    Text("取消", color = FathomColors.Muted)
                }
            },
        )
    }
}

/**
 * 一张运行时卡：一行读完（名字＋版本、状态提示），动作贴在右边，检查永远在最右。
 * 「更新」只在检查到新版本后出现；没有回滚点不画回滚；通道胶囊点了换通道。
 */
@Composable
private fun RuntimeCard(
    unit: RuntimeUnit,
    check: CheckInfo?,
    busy: Boolean,
    onCheck: () -> Unit,
    onUpdate: () -> Unit,
    onRollback: () -> Unit,
    onChannel: (String) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val canUpdate = check?.updateAvailable == true && check.latest != null
    FathomCard {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        unit.label,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FathomColors.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(FathomSpace.sm))
                    Text(
                        unit.missing?.let { "未安装" } ?: unit.version,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (unit.missing != null) FathomColors.Amber else FathomColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val hint = cardHint(unit, check)
                if (hint != null) {
                    Text(
                        hint.text,
                        style = MaterialTheme.typography.labelSmall,
                        color = hint.color,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FathomMenu(
                    open = menu,
                    onDismiss = { menu = false },
                    items = CHANNELS.map { ch ->
                        FathomMenuItem(
                            label = channelLabel(ch),
                            selected = ch == unit.channel,
                            enabled = !busy,
                        ) { menu = false; onChannel(ch) }
                    },
                    align = com.lbzz.guard.components.FathomMenuAlign.End,
                    anchor = {
                        FathomChip(
                            text = channelLabel(unit.channel),
                            tone = if (unit.channel == "pinned") FathomChipTone.Amber else FathomChipTone.Accent,
                            onClick = { if (!busy) menu = true },
                            onClickLabel = "切换通道",
                            role = Role.Button,
                        )
                    },
                )
                if (unit.rollbackTo != null) {
                    FathomButton(
                        text = "回滚",
                        onClick = onRollback,
                        size = FathomButtonSize.Small,
                        tone = FathomButtonTone.Outline,
                        enabled = !busy,
                    )
                }
                if (canUpdate) {
                    FathomButton(
                        text = "更新",
                        onClick = onUpdate,
                        size = FathomButtonSize.Small,
                        tone = FathomButtonTone.Secondary,
                        enabled = !busy,
                    )
                }
                FathomButton(
                    text = if (busy) "处理中…" else "检查",
                    onClick = onCheck,
                    size = FathomButtonSize.Small,
                    tone = FathomButtonTone.Ghost,
                    enabled = !busy && unit.missing == null,
                )
            }
        }
    }
}

private val CHANNELS = listOf("stable", "beta", "pinned")

private fun channelLabel(channel: String): String = when (channel) {
    "stable" -> "稳定"
    "beta" -> "尝鲜"
    "pinned" -> "锁定"
    else -> channel
}

private val friendlyNames = mapOf(
    "python" to "Python",
    "node" to "Node.js",
    "jdk" to "JDK",
    "gradle" to "Gradle",
    "android-sdk" to "Android SDK",
    "ffmpeg" to "FFmpeg",
    "frpc" to "frpc",
    "uv" to "uv",
    "zstd" to "zstd",
    "opencode" to "OpenCode",
)

private data class RuntimeUnit(
    val id: String,
    val label: String,
    val version: String,
    val channel: String,
    val provider: String,
    /** 台账里有、本机没装（换机或 Windows 首次引导）：版本为空，标"未安装"。 */
    val missing: String?,
    /** 上一版版本号；null 表示没有回滚点，不画回滚按钮。 */
    val rollbackTo: String?,
)

private data class CheckInfo(
    val latest: String?,
    val updateAvailable: Boolean,
    val note: String?,
)

private data class PendingUpdate(val unit: RuntimeUnit, val target: String?)

private data class CardHint(val text: String, val color: androidx.compose.ui.graphics.Color)

/** 卡片第二行的口径：检查结果优先，其次回滚点，再次 pinned 的说明。 */
private fun cardHint(unit: RuntimeUnit, check: CheckInfo?): CardHint? {
    if (unit.missing != null) return CardHint("目录里还没有这个运行时，先按 pinned 手工安装", FathomColors.Amber)
    if (check != null) {
        if (check.updateAvailable && check.latest != null) {
            return CardHint("可更新到 ${check.latest}", FathomColors.AccentHi)
        }
        if (check.note != null) return CardHint(check.note, FathomColors.Amber)
        if (check.latest != null) return CardHint("已是最新 ${check.latest}", FathomColors.Green)
        return CardHint("上游没有返回可用版本", FathomColors.Amber)
    }
    if (unit.rollbackTo != null) return CardHint("可回滚到 ${unit.rollbackTo}", FathomColors.Muted)
    if (unit.channel == "pinned") return CardHint("锁定通道：更新需手工指定版本", FathomColors.MutedDim)
    return CardHint(unit.provider, FathomColors.MutedDim)
}

private fun parseRuntimes(root: JSONObject): List<RuntimeUnit> {
    val arr = root.optJSONArray("units") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        if (o.optString("kind") != "runtime") return@mapNotNull null
        val id = o.optString("id")
        val status = o.optString("status")
        val version = o.optString("version").ifBlank { status }
        val missing = if (status == "missing") "missing" else null
        RuntimeUnit(
            id = id,
            label = friendlyNames[id] ?: id,
            version = if (missing != null) "-" else version,
            channel = o.optString("channel").ifBlank { "stable" },
            provider = o.optString("provider").ifBlank { "manual" },
            missing = missing,
            rollbackTo = o.optString("rollbackTo").takeIf { it.isNotBlank() && it != "null" },
        )
    }
}

private suspend fun postAction(
    id: String,
    verb: String,
    body: String? = null,
    timeoutMs: Int = 15_000,
): JSONObject = GuardApi.json(
    "/api/v1/units/$id/actions/$verb",
    "POST",
    body,
    timeoutMs,
)
