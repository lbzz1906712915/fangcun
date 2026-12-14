package com.lbzz.servicemanager.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.AnimatedNumber
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerToggle
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomMenu
import com.lbzz.guard.components.FathomMenuAlign
import com.lbzz.guard.components.FathomMenuItem
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSwipeRow
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.Motion
import com.lbzz.guard.components.pressFeedback
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.parseTools
import com.lbzz.servicemanager.ui.feature.chat.ChatSessionMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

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
    onRules: () -> Unit,
    onSkills: () -> Unit,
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
                onRules = onRules,
                onSkills = onSkills,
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
    onRules: () -> Unit,
    onSkills: () -> Unit,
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
                onRules = onRules,
                onSkills = onSkills,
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

    /** 有在排班的定时任务上次跑失败：定时任务入口的数字位换成感叹号。 */
    var scheduleFailed by mutableStateOf(false)

    /** 规则条数：/api/v1/rules 现算（各层 AGENTS.md 的条目总数），不在端上重复解析。 */
    var rules by mutableStateOf<Int?>(null)

    /** 技能个数：/api/v1/skills 现算（自带 + 资产合计），不在端上另拼。 */
    var skills by mutableStateOf<Int?>(null)

    private var loading = false

    suspend fun load() {
        if (loading) return
        loading = true
        runCatching { withContext(Dispatchers.IO) { parseTools(GuardApi.json("/api/v1/tools")) } }
            .onSuccess { tools ->
                schedule = tools.firstOrNull { it.id == "schedule" }?.count
            }
        runCatching { anyTaskFailed(GuardApi.json("/api/v1/units?kind=task")) }
            .onSuccess { scheduleFailed = it }
        runCatching { GuardApi.json("/api/v1/rules").optInt("count") }
            .onSuccess { rules = it }
        runCatching { GuardApi.json("/api/v1/skills").optInt("count") }
            .onSuccess { skills = it }
        loading = false
    }
}

/**
 * 是否有定时任务上次跑失败（口径同定时任务页：跑过、但没成）。
 *
 * 只看在排班、未删除、未停用的：停用的任务不会再有下一班，标着感叹号也没人来消。
 * 网络失败时调用方保留上一次结果，不把已有的感叹号抹掉。
 */
private fun anyTaskFailed(root: JSONObject): Boolean {
    val units = root.optJSONArray("units") ?: return false
    for (i in 0 until units.length()) {
        val unit = units.optJSONObject(i) ?: continue
        if (unit.optBoolean("hidden") || unit.optBoolean("removed")) continue
        val detail = unit.optJSONObject("detail") ?: continue
        if (!detail.optBoolean("enabled")) continue
        if (detail.isNull("lastRunAt")) continue
        if (detail.optLong("lastRunAt") > 0L && !detail.optBoolean("lastOk")) return true
    }
    return false
}

/** 会话行右滑的距离档：跟手最多推这么远，松手一律弹回原位（行本身不留在右边）。 */
private val SessionLockTravel = 52.dp

/**
 * 判定「滑到位」的距离：走过它就切锁定（2026-11-30 用户定：再短一点，好触发）。
 *
 * 早前 40dp 要推过小半行才生效；现在 24dp 就够，轻推一下就能锁。
 */
private val SessionLockTrigger = 24.dp

/** 认成横向滑动的门槛：走到 12dp 且横向明显大于纵向才谈方向。 */
private val SessionLockSlop = 12.dp

/** 距离不够但甩得快（700dp/s 以上）也算锁定。 */
private val SessionLockFling = 700.dp

/**
 * 左滑删除（2026-11-30 用户定）：在行上**任意位置**按下，往左拖到行首就算删，
 * 不必先从最右边起手（上一版要求推满整行宽，等于非得按在最右侧才够得到，用户报「太死」）。
 *
 * 判据是"手指走到行首附近了没有"，不是"行被推了多远"：
 * 按在中段往左一拖就到位，按在行首附近则要先走满 [SessionDeleteMinTravel]，
 * 免得在行首轻轻一蹭就删。
 */
private val SessionDeleteTolerance = 28.dp

/** 至少往左走这么多才算真在拖（不够只是蹭了一下，不删）。 */
private val SessionDeleteMinTravel = 72.dp

/** 垃圾桶提示的淡入距离：往左走这么多就完全显出来。 */
private val SessionDeleteHint = 40.dp

/** 会话清单本体：抽屉与平板常驻栏共用。 */@Composable
private fun SessionList(
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onSchedule: () -> Unit,
    onRules: () -> Unit,
    onSkills: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val list = ChatAgenda.sessions
    val error = ChatAgenda.error
    val locks = ChatAgenda.locks
    // 会话只留两天（2026-12-03 用户定）：今天的照常列，不是今天的收进「归档」折叠区；
    // 超过两天的由凌晨提炼班删掉，这里也不再摆（点开只会是一条已不存在的会话）。
    val today = dayKey(Date())
    var archiveOpen by remember { mutableStateOf(false) }
    val fresh = list.filter { sessionDay(it.updatedAt)?.let { it == today } != false }
    val archived = list.filter { sessionDay(it.updatedAt) != null && sessionDay(it.updatedAt) != today }
    val row: @Composable (ChatSessionMeta, Boolean) -> Unit = { meta, dimmed ->
        SessionDrawerRow(
            meta = meta,
            active = meta.id == ChatAgenda.currentId,
            running = meta.id in ChatAgenda.running,
            waiting = ChatAgenda.waiting[meta.id]?.isNotEmpty() == true,
            compacting = meta.id in ChatAgenda.compacting,
            locked = meta.id in locks,
            dimmed = dimmed,
            onOpen = { onOpen(meta.id) },
        )
    }
    Column(modifier.fillMaxWidth()) {
        // 新建会话独占最上面一整排（2026-12-05 用户定：放回 2×2 上方）。
        // 行尾不给进入箭头，点了就是新开一条会话，与抽屉点空 id 同一条路。
        DrawerShortcutRow(
            icon = R.drawable.ic_plus,
            label = "新建会话",
            count = null,
            showChevron = false,
            onClick = onNew,
        )
        // 固定入口排 2×2 宫格（2026-12-05 用户定，原来是竖着四行）：
        // 一屏放下四个常用入口，会话列表不用为此往下滚。
        // 数量取守护现算（定时任务=在排班数，规则=条目总数），不在端上另算。
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
                DrawerShortcutTile(
                    icon = R.drawable.ic_tools_schedule,
                    label = "定时任务",
                    count = SidebarDock.schedule,
                    failed = SidebarDock.scheduleFailed,
                    onClick = onSchedule,
                    modifier = Modifier.weight(1f),
                )
                DrawerShortcutTile(
                    icon = R.drawable.ic_tools_rules,
                    label = "规则",
                    count = SidebarDock.rules,
                    onClick = onRules,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
                DrawerShortcutTile(
                    icon = R.drawable.ic_tools_skills,
                    label = "技能",
                    count = SidebarDock.skills,
                    onClick = onSkills,
                    modifier = Modifier.weight(1f),
                )
                // 归档和技能并排（2026-12-05 用户定）：它是入口不是会话分组，
                // 之前沉在列表尾巴上，会话一多就要滑到底才找得到。
                if (archived.isNotEmpty()) {
                    DrawerShortcutTile(
                        icon = R.drawable.ic_archive,
                        label = "归档",
                        count = archived.size,
                        expanded = archiveOpen,
                        onClick = { archiveOpen = !archiveOpen },
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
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
                // 归档整组挂在同一个 item 里，展开/收起走 shrinkVertically + 淡入淡出：
                // 整块高度和透明度一起变，比一次性插进来一串行更看得出「打开了」。
                item(key = "archive-group") {
                    AnimatedVisibility(
                        visible = archiveOpen,
                        enter = expandVertically(animationSpec = Motion.spatialSizeStrict) +
                            fadeIn(animationSpec = Motion.fade),
                        exit = shrinkVertically(animationSpec = Motion.spatialSizeStrict) +
                            fadeOut(animationSpec = Motion.fade),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs)) {
                            archived.forEach { meta -> row(meta, true) }
                        }
                    }
                }
                items(fresh, key = { it.id }) { meta -> row(meta, false) }
            }
        }
    }
}

/** 侧栏入口的按压反馈：组件库同一套弹簧缩放 + 强调色涟漪 + 轻触觉，不再裸 clickable。 */
@Composable
private fun Modifier.sidebarPress(onClick: () -> Unit): Modifier {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    return this
        .pressFeedback(interaction)
        .clickable(
            interactionSource = interaction,
            indication = ripple(color = FathomColors.Accent),
            role = Role.Button,
        ) {
            Haptics.tap(view)
            onClick()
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
            .sidebarPress(onClick)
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

/**
 * 2×2 宫格里的一格：一行「图标 + 名称 + 数量」，不上卡片底、不吃整排高度。
 *
 * 侧栏每多一层卡片，列表可用高度就少一截；固定入口只是入口，不是内容，
 * 所以这里只留图标与文字（2026-12-05 用户定：特别紧凑，别把每个子项包成卡）。
 */
@Composable
private fun DrawerShortcutTile(
    icon: Int,
    label: String,
    count: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
    failed: Boolean = false,
) {
    // 展开态给一层强调浅底：和 FathomSegmented 的选中项同一口径，
    // 颜色走 Motion.fade，收放的时候底色跟着淡出，不是硬切。
    val tint by animateColorAsState(
        targetValue = if (expanded) FathomColors.AccentSoft else Color.Transparent,
        animationSpec = tween<Color>(durationMillis = FathomDuration.fade),
        label = "archiveTint",
    )
    Row(
        modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(tint)
            .sidebarPress(onClick)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            colorFilter = ColorFilter.tint(if (expanded) FathomColors.AccentHi else FathomColors.Muted),
        )
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (expanded) FathomColors.AccentHi else FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (failed) {
            // 入口右侧的数字位让给失败标记（2026-12-14 用户定）：这里只报"有任务跑挂"，
            // 是哪一条、为什么挂的，点进定时任务页看。
            Text(
                text = "!",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = FathomColors.Red,
            )
        } else if (count != null) {
            // 数量用组件库的滚数字：归档条数变化时数字自己滚一格，不整行重排
            AnimatedNumber(
                value = "$count",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
        }
    }
}

/** 抽屉里的一行会话：标题一行省略，前面按运行/等待挂状态点；右滑切锁定、左滑删除，
 *  长按出压缩/分支/删除（横滑走组件库 [FathomSwipeRow]，2026-12-14 用户定）。
 *
 * 归档里的行（[dimmed]）整体压淡：它们在展开后和今天的会话同处一列，
 * 不压淡就看不出哪条是翻出来的旧会话（2026-12-05 用户定：归档的灰一点，别和正常的抢眼）。 */@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionDrawerRow(
    meta: ChatSessionMeta,
    active: Boolean,
    running: Boolean,
    waiting: Boolean,
    compacting: Boolean,
    locked: Boolean,
    dimmed: Boolean,
    onOpen: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val pct = meta.contextPct
    val canCompact = pct != null && pct >= GuardSettings.autoCompact && !compacting
    val title = (if (meta.sub) "SUB·" else "") + meta.title.ifBlank { meta.id }

    // 行内横滑（右滑锁、左滑删）统一走组件库 FathomSwipeRow（2026-12-14 用户定），
    // 页面里不再各写一份 pointerInput。
    // 长按行弹文字菜单：紧凑档由组件库统一（行高 30dp、宽度随文字、8dp 圆角），
    // 不再用 Material DropdownMenu 那套 48dp 行高、最小 112dp 宽的板
    val items = buildList {
        add(FathomMenuItem(if (locked) "解锁" else "锁定") { ChatAgenda.lock(meta, !locked) })
        if (canCompact) {
            add(FathomMenuItem("压缩($pct%)") { ChatAgenda.compact(meta) })
        }
        add(FathomMenuItem("创建分支") { ChatAgenda.fork(meta) })
        // 锁着的会话不给删：菜单项置灰，点不动，也不发提示（2026-12-03 用户定）
        add(
            FathomMenuItem(
                label = "删除",
                danger = true,
                enabled = !locked,
                separatorBefore = true,
            ) { ChatAgenda.remove(meta) },
        )
    }

    FathomMenu(
        open = menu,
        onDismiss = { menu = false },
        items = items,
        align = FathomMenuAlign.Start,
        anchor = {
            FathomSwipeRow(
                locked = locked,
                onLockToggle = { ChatAgenda.lock(meta, !locked) },
                onDelete = { ChatAgenda.remove(meta) },
                active = active,
                onClick = onOpen,
                onLongClick = { menu = true },
            ) {
                // 锁标贴在行首：锁住的会话夜里提炼不会被删
                if (locked) {
                    Image(
                        painter = painterResource(R.drawable.ic_lock),
                        contentDescription = "已锁定",
                        modifier = Modifier.size(12.dp),
                        colorFilter = ColorFilter.tint(FathomColors.Muted),
                    )
                    Spacer(Modifier.width(FathomSpace.xxs))
                }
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
                    color = when {
                        active -> FathomColors.AccentHi
                        dimmed -> FathomColors.MutedDim
                        else -> FathomColors.FgSoft
                    },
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
                        color = if (dimmed) FathomColors.MutedDim.copy(alpha = 0.55f) else FathomColors.MutedDim,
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
    val thatDay = dayKey(at)
    if (thatDay == dayKey(Date(now))) return clock
    if (thatDay == dayKey(Date(now - 86_400_000L))) return "昨天 $clock"
    val yearFmt = SimpleDateFormat("yyyy", Locale.getDefault())
    val day = if (yearFmt.format(at) == yearFmt.format(Date(now))) {
        SimpleDateFormat("M月d日", Locale.getDefault()).format(at)
    } else {
        SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(at)
    }
    return "$day $clock"
}

/** 某天对应的 `yyyy-MM-dd` 键：归档分组按本地自然日算，与端上显示的时间同一时区。 */
private fun dayKey(date: Date): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(date)

/** 会话归属哪一天（取最后更新时间，与守护的两天窗口同一字段）；解析不了回 null。 */
private fun sessionDay(updatedAt: String): String? {
    if (updatedAt.isBlank()) return null
    val at = runCatching {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).parse(updatedAt)
    }.getOrNull() ?: return null
    return dayKey(at)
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
