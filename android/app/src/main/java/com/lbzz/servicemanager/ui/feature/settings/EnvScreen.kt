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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.SubPageHint
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 环境：运行时版本的查看与检查（只读）。
 *
 * 入口在首页「服务 / 环境」卡的右半区（左半是服务正常比例，右半点这里进来）。
 *
 * 口径（2026-11-19 用户定）：App 只提供检查，不提供更新/回滚/通道切换；
 * 更新一律由 AI 在后台执行，避免离开页面就看不到进度、误以为任务中断。
 *
 * 清单来自 `GET /api/v1/units?kind=runtime`，检查走
 * `POST /api/v1/units/{id}/actions/check`；版本真相在 `assets/runtime/runtime.json`。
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
    var checkingAll by remember { mutableStateOf(false) }
    val notice = rememberFathomNotice()
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    val checks = remember { mutableStateMapOf<String, CheckInfo>() }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        runCatching { parseRuntimes(GuardApi.json("/api/v1/units?kind=runtime")) }
            .onSuccess { units = it; error = null }
            .onFailure { error = it.message ?: "读取失败" }
    }

    LaunchedEffect(Unit) { load() }

    /** 单个运行时的检查；并发安全：同一 id 已在跑就跳过。 */
    suspend fun checkOne(id: String) {
        if (busy[id] == true) return
        busy[id] = true
        try {
            val out = postAction(id, "check", null, 30_000)
            checks[id] = CheckInfo(
                latest = out.optString("latest").takeIf { it.isNotBlank() && it != "null" },
                updateAvailable = out.optBoolean("updateAvailable"),
                note = out.optString("note").takeIf { it.isNotBlank() },
            )
        } catch (e: Exception) {
            notice.show(e.message ?: "检查失败")
        } finally {
            busy[id] = false
        }
    }

    fun check(id: String) {
        scope.launch { checkOne(id) }
    }

    /** 检查全部：只查已安装的，全部并发发出，各自回流各自落卡，全部回来后放按钮。 */
    fun checkAll() {
        if (checkingAll) return
        val targets = units.orEmpty().filter { it.missing == null }
        if (targets.isEmpty()) return
        checkingAll = true
        scope.launch {
            try {
                targets.map { unit -> async { checkOne(unit.id) } }.awaitAll()
            } finally {
                checkingAll = false
            }
        }
    }

    GuardSubPage(
        title = "环境",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        actions = {
            val installed = units.orEmpty().count { it.missing == null }
            FathomButton(
                text = when {
                    checkingAll -> "检查中…"
                    else -> "检查全部"
                },
                onClick = ::checkAll,
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Ghost,
                enabled = !checkingAll && installed > 0,
            )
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
                                onCheck = { check(unit.id) },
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
}

/**
 * 一张运行时卡：一行读完（名字＋版本），状态提示在第二行，检查按钮贴右。
 * 只读：这里不画更新/回滚/通道，避免离开页面后进度看不见、误以为任务中断。
 */
@Composable
private fun RuntimeCard(
    unit: RuntimeUnit,
    check: CheckInfo?,
    busy: Boolean,
    onCheck: () -> Unit,
) {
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
            FathomButton(
                text = if (busy) "检查中…" else "检查",
                onClick = onCheck,
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Ghost,
                enabled = !busy && unit.missing == null,
            )
        }
    }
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

private data class CardHint(val text: String, val color: androidx.compose.ui.graphics.Color)

/** 卡片第二行的口径：检查结果优先；通道只作为静态说明显示。 */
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
    if (unit.channel == "pinned") return CardHint("锁定通道：${unit.provider}", FathomColors.MutedDim)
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
