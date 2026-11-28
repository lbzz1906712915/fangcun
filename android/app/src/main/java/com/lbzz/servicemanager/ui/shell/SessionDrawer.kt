package com.lbzz.servicemanager.ui.shell

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerToggle
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomMenu
import com.lbzz.guard.components.FathomMenuAlign
import com.lbzz.guard.components.FathomMenuItem
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.parseTools
import com.lbzz.servicemanager.ui.feature.chat.ChatSessionMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 会话抽屉（手机）：挂在 [GuardApp] 上，聊天页与子页面共用。
 *
 * 与平板常驻栏同一份面板：最上面「新建会话」独占一整排（2026-11-25 用户定，从聊天页右上角
 * 挪进来）＋ 定时任务一排 ＋ 会话列表（点开即切过去）＋ 左下角设置。
 * 聊天页顶栏最右那颗钮改成了思考构建切换（执行／规划）。
 * 会话行的长按菜单保留压缩/分支/删除三条入口，动作回到聊天页执行。
 */
@Composable
fun SessionDrawer(
    visible: Boolean,
    width: Dp,
    onDismiss: () -> Unit,
    onToggle: () -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onSchedule: () -> Unit,
    onSettings: () -> Unit,
) {
    // 手机档用「把手」形态：开关就是贴在侧栏外沿的那一小块，跟着侧栏一起滑进滑出，
    // 页头不再放抽屉按钮（2026-11-17 用户定）
    FathomDrawer(
        visible = visible,
        onDismiss = onDismiss,
        side = FathomDrawerSide.Start,
        width = width,
        toggle = FathomDrawerToggle.Handle,
        onToggle = onToggle,
        content = {
            SessionList(
                onOpen = onOpen,
                onNew = onNew,
                onSchedule = onSchedule,
                modifier = Modifier.fillMaxSize(),
            )
        },
        onSettings = onSettings,
    )
}

/**
 * 平板常驻会话栏：挂在 [GuardApp] 窗口最左侧，与抽屉同一份面板。
 *
 * 默认展开，也能收起——开合入口与手机同一套把手（挂在面板外沿，三横线展开／三竖线收起），
 * 收起后只剩一条把手宽，正文自己占满。顶部不留标题占位；设置贴左下角，跟侧边栏同底色，
 * 只有图标本身可点（2026-11-17 用户定）。
 */
@Composable
fun SessionSidebar(
    width: Dp,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onSchedule: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FathomDrawer(
        visible = expanded,
        onDismiss = onToggle,
        side = FathomDrawerSide.Start,
        width = width,
        modifier = modifier,
        docked = true,
        toggle = FathomDrawerToggle.Handle,
        onToggle = onToggle,
        content = {
            SessionList(
                onOpen = onOpen,
                onNew = onNew,
                onSchedule = onSchedule,
                modifier = Modifier.fillMaxSize(),
            )
        },
        onSettings = onSettings,
    )
}

/**
 * 侧栏底部那个固定入口的数量：来自 `/api/v1/tools` 的 core 条目（定时任务=在排班数）。
 * 与原来首页 2×2 汇总卡同一份数字，不在端上另算。
 */
internal object SidebarDock {
    var schedule by mutableStateOf<Int?>(null)

    private var loading = false

    suspend fun load() {
        if (loading) return
        loading = true
        runCatching { withContext(Dispatchers.IO) { parseTools(GuardApi.json("/api/v1/tools")) } }
            .onSuccess { tools ->
                schedule = tools.firstOrNull { it.id == "schedule" }?.count
            }
        loading = false
    }
}

/** 会话清单本体：抽屉与平板常驻栏共用。 */
@Composable
private fun SessionList(
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onSchedule: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val list = ChatAgenda.sessions
    val error = ChatAgenda.error
    Column(modifier.fillMaxWidth()) {
        // 新建会话独占最上面一整排（2026-11-25 用户定：从聊天页右上角挪进来）：
        // 行尾不给进入箭头，点了就是新开一条会话，与抽屉点空 id 同一条路。
        DrawerShortcutRow(
            icon = R.drawable.ic_plus,
            label = "新建会话",
            count = null,
            showChevron = false,
            onClick = onNew,
        )
        // 固定入口：定时任务；数量取 `/api/v1/tools` 的 core 条目，不在端上另算。
        DrawerShortcutRow(
            icon = R.drawable.ic_tools_schedule,
            label = "定时任务",
            count = SidebarDock.schedule,
            onClick = onSchedule,
        )
        if (list.isEmpty()) {
            Text(
                text = if (error != null) "会话读取失败：$error" else "暂无会话",
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null) FathomColors.Red else FathomColors.MutedDim,
                modifier = Modifier.padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
            )
            Spacer(Modifier.weight(1f))
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = FathomSpace.sm,
                    end = FathomSpace.sm,
                    top = FathomSpace.xs,
                    bottom = FathomSpace.md,
                ),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
            ) {
                items(list, key = { it.id }) { meta ->
                    SessionDrawerRow(
                        meta = meta,
                        active = meta.id == ChatAgenda.currentId,
                        running = meta.id in ChatAgenda.running,
                        waiting = ChatAgenda.waiting[meta.id]?.isNotEmpty() == true,
                        compacting = meta.id in ChatAgenda.compacting,
                        onOpen = { onOpen(meta.id) },
                    )
                }
            }
        }
    }
}

/** 侧栏最上面的固定入口一格：图标 + 名称 + 右侧数量/箭头，整排可点。 */
@Composable
private fun DrawerShortcutRow(
    icon: Int,
    label: String,
    count: Int?,
    showChevron: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            colorFilter = ColorFilter.tint(FathomColors.Muted),
        )
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
        )
        Spacer(Modifier.weight(1f))
        if (count != null) {
            Text(
                text = "$count",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
            )
            Spacer(Modifier.width(FathomSpace.xs))
        }
        if (showChevron) {
            Image(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                colorFilter = ColorFilter.tint(FathomColors.MutedDim),
            )
        }
    }
}

/** 抽屉里的一行会话：标题一行省略，前面按运行/等待挂状态点，长按出压缩/分支/删除。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionDrawerRow(
    meta: ChatSessionMeta,
    active: Boolean,
    running: Boolean,
    waiting: Boolean,
    compacting: Boolean,
    onOpen: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val pct = meta.contextPct
    val canCompact = pct != null && pct >= GuardSettings.autoCompact && !compacting
    val title = (if (meta.sub) "SUB·" else "") + meta.title.ifBlank { meta.id }

    // 长按行弹文字菜单：紧凑档由组件库统一（行高 30dp、宽度随文字、8dp 圆角），
    // 不再用 Material DropdownMenu 那套 48dp 行高、最小 112dp 宽的板
    val items = buildList {
        if (canCompact) {
            add(FathomMenuItem("压缩($pct%)") { ChatAgenda.compact(meta) })
        }
        add(FathomMenuItem("创建分支") { ChatAgenda.fork(meta) })
        add(FathomMenuItem("删除", danger = true, separatorBefore = true) { ChatAgenda.remove(meta) })
    }

    FathomMenu(
        open = menu,
        onDismiss = { menu = false },
        items = items,
        align = FathomMenuAlign.Start,
        anchor = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(if (active) FathomColors.AccentSoft else Color.Transparent)
                    // 长按的触觉由 FathomMenu 展开那一下发（openHaptic），这里关掉
                    // combinedClickable 自带的那次，否则长按会连震两下（2026-11-28）
                    .combinedClickable(
                        hapticFeedbackEnabled = false,
                        onClick = onOpen,
                        onLongClick = { menu = true },
                    )
                    .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (waiting || running) {
                    SessionDot(
                        color = if (waiting) FathomColors.Amber else FathomColors.Accent,
                        breathing = running && !waiting,
                    )
                    Spacer(Modifier.width(FathomSpace.xs))
                }
                Text(
                    text = if (compacting) "压缩中…$title" else title,
                    // 与聊天页正文同字号（bodyMedium 13.5sp），抽屉里不再是更小一档
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (active) FathomColors.AccentHi else FathomColors.FgSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // 给右侧时间留位：名字占满剩余宽度后省略，时间始终贴右不被挤走
                    modifier = Modifier.weight(1f),
                )
                val stamp = sessionStamp(meta.updatedAt)
                if (stamp.isNotBlank()) {
                    Spacer(Modifier.width(FathomSpace.xs))
                    Text(
                        text = stamp,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                        maxLines = 1,
                    )
                }
            }
        },
    )
}

/**
 * 会话行右侧的更新时间：五分钟内「刚刚」，其余一律显示时分；不是今天就在前面带上
 * 昨天／月日／年月日，免得只看「14:32」分不清是哪天。
 *
 * 守护给的是本地时刻 `yyyy-MM-dd'T'HH:mm:ss`（`_fmt_time` 按本机时区格式化），
 * 按同一时区解析；空串或解析不了就整段不显示，不写占位的假时间。
 */
private fun sessionStamp(updatedAt: String): String {
    if (updatedAt.isBlank()) return ""
    val at = runCatching {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).parse(updatedAt)
    }.getOrNull() ?: return ""
    val now = System.currentTimeMillis()
    if (now - at.time < 5 * 60_000L) return "刚刚"
    val clock = SimpleDateFormat("HH:mm", Locale.getDefault()).format(at)
    val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    val today = dayFmt.format(Date(now))
    val thatDay = dayFmt.format(at)
    if (thatDay == today) return clock
    if (thatDay == dayFmt.format(Date(now - 86_400_000L))) return "昨天 $clock"
    val yearFmt = SimpleDateFormat("yyyy", Locale.getDefault())
    val day = if (yearFmt.format(at) == yearFmt.format(Date(now))) {
        SimpleDateFormat("M月d日", Locale.getDefault()).format(at)
    } else {
        SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(at)
    }
    return "$day $clock"
}

/** 会话状态点：等待中常亮琥珀，运行中做呼吸（与过程窗口那行同一档节奏）。 */
@Composable
private fun SessionDot(color: Color, breathing: Boolean) {
    if (!breathing) {
        Box(Modifier.size(FathomSpace.sm).background(color, CircleShape))
        return
    }
    val pulse = rememberInfiniteTransition(label = "sessionDot").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(FathomDuration.breath, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "sessionDotPulse",
    )
    Box(
        Modifier
            .size(FathomSpace.sm)
            .graphicsLayer {
                val p = pulse.value
                val scale = 0.72f + 0.28f * p
                scaleX = scale
                scaleY = scale
                alpha = 0.45f + 0.55f * p
            }
            .background(color, CircleShape),
    )
}
