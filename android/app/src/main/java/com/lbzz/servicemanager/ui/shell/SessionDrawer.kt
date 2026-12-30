package com.lbzz.servicemanager.ui.shell

import android.content.Context
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipPadding
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.AnimatedNumber
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerToggle
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomMenu
import com.lbzz.guard.components.FathomMenuAlign
import com.lbzz.guard.components.FathomMenuItem
import com.lbzz.guard.components.FathomMenuSide
import com.lbzz.guard.components.LocalFathomGlassMenu
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSwipeRow
import com.lbzz.guard.components.FathomText
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.Motion
import com.lbzz.guard.components.pressFeedback
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.body
import com.lbzz.servicemanager.ui.data.parseChatSnapshot
import com.lbzz.servicemanager.ui.feature.chat.ChatSessionMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** 侧栏字号比通用档大 1 号（2026-12-27 从大 2 号降一档）。 */
private const val SidebarFontLift = 1f

private fun TextStyle.sidebarLifted(): TextStyle = copy(
    fontSize = (fontSize.value + SidebarFontLift).sp,
    lineHeight = (lineHeight.value + SidebarFontLift).sp,
)

/** 设备标签：比侧栏正文再小一档，行高收紧，文字在胶囊里上下居中。 */
private fun TextStyle.deviceTag(): TextStyle = copy(
    fontSize = (FathomText.micro - 1f).sp,
    lineHeight = (FathomText.micro + 1f).sp,
)

/**
 * 会话抽屉（手机）：挂在 [GuardApp] 上，聊天页与子页面共用。
 *
 * 与平板常驻栏同一份面板：最上面「新建会话」独占一整排（2026-11-25 用户定，从聊天页右上角
 * 挪进来），右侧切「会话 / 功能」；功能里每个工具各占一排，会话列表点开即切过去，左下角设置。
 * 聊天页顶栏最右那颗钮改成了思考构建切换（执行／规划）。
 * 会话行的长按菜单保留分支/删除两条入口，动作回到聊天页执行。
 */
@Composable
fun SessionDrawer(
    visible: Boolean,
    width: Dp,
    onDismiss: () -> Unit,
    onToggle: () -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onTools: () -> Unit,
    onSettings: () -> Unit,
    footerActions: (@Composable RowScope.() -> Unit)? = null,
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
                open = visible,
                onOpen = onOpen,
                onNew = onNew,
                onTools = onTools,
                modifier = Modifier.fillMaxSize(),
            )
        },
        onSettings = onSettings,
        footerActions = footerActions,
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
    onTools: () -> Unit,
    onSettings: () -> Unit,
    footerActions: (@Composable RowScope.() -> Unit)? = null,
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
                open = expanded,
                onOpen = onOpen,
                onNew = onNew,
                onTools = onTools,
                modifier = Modifier.fillMaxSize(),
            )
        },
        onSettings = onSettings,
        footerActions = footerActions,
    )
}

/** 会话清单本体：抽屉与平板常驻栏共用。 */
@Composable
private fun SessionList(
    open: Boolean,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onTools: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val list = ChatAgenda.sessions
    val error = ChatAgenda.error
    val locks = ChatAgenda.locks
    // 订阅设备版本：切到 Windows 后入口要跟着变（那边没有定时任务与归档）
    GuardChannel.revision
    val context = LocalContext.current
    val hostIds = GuardChannel.devices(context)
        .filter { it.platform == "darwin" }
        .map { it.id }
        .toSet()
    val deviceTags = GuardChannel.devices(context).associate { device ->
        device.id to if (device.platform == "darwin") "" else GuardChannel.displayName(context, device)
    }
    // 手动归档的会话始终收进折叠栏；主机还会按日期把非今天的旧会话归进折叠栏，
    // 子机不按日期自动归档，但手动归档照样可收进折叠栏。
    val today = dayKey(Date())
    var archiveOpen by remember { mutableStateOf(false) }
    // 每次拉开侧栏都默认归档保持收起。
    LaunchedEffect(open) {
        if (open) archiveOpen = false
    }
    // 主机永远在线，主机会话始终直接显示；只有子机会话按主机维护的连接状态过滤。
    val sessionsVisible = open
    DeviceDock.online
    val activeDeviceId = GuardChannel.activeDevice(context).id
    val deviceOnline = GuardChannel.devices(context).associate {
        it.id to DeviceDock.isOnline(context, it)
    }
    val visibleList = list.filter { meta ->
        val ownerId = meta.deviceId.ifBlank { activeDeviceId }
        val host = meta.deviceId.isBlank() || ownerId in hostIds
        host || deviceOnline[ownerId] == true
    }
    fun belongsToArchive(meta: ChatSessionMeta): Boolean {
        if (meta.archived) return true
        val host = meta.deviceId.isBlank() || meta.deviceId in hostIds
        if (!host) return false
        val old = sessionDay(meta.updatedAt)?.let { it != today } == true
        return old && meta.id !in ChatAgenda.restored && !ChatAgenda.isRunning(meta)
    }
    val fresh = visibleList.filter { !belongsToArchive(it) }
    val archived = visibleList.filter { belongsToArchive(it) }
    // 会话清单合并了各台设备，运行态只有当前设备有事件流：抽屉/侧栏展开时补取一次另几台快照。
    LaunchedEffect(sessionsVisible, GuardChannel.revision) {
        if (!sessionsVisible) return@LaunchedEffect
        refreshPeerStatus(context)
    }
    val row: @Composable (ChatSessionMeta, Boolean) -> Unit = { meta, dimmed ->
        SessionDrawerRow(
            meta = meta,
            active = meta.id == ChatAgenda.currentId,
            running = ChatAgenda.isRunning(meta),
            waiting = ChatAgenda.isWaiting(meta),
            compacting = ChatAgenda.isCompacting(meta),
            locked = meta.id in locks,
            dimmed = dimmed,
            deviceTag = meta.deviceTag.ifBlank { deviceTags[meta.deviceId].orEmpty() },
            onOpen = { onOpen(meta.id) },
        )
    }
    Column(modifier.fillMaxWidth()) {
        // 顶排只留「新会话」，整排填满；工具入口挪到归档上方单独一行。
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NewSessionButton(onClick = onNew, modifier = Modifier.fillMaxWidth())
        }
        if (visibleList.isEmpty()) {
            Text(
                text = if (error != null) "会话读取失败：$error" else "暂无会话",
                style = MaterialTheme.typography.bodySmall.sidebarLifted(),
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
                // 工具入口独占一排，排在归档上方；归档展开后旧会话压灰列在下面。
                item(key = "tools-row") {
                    DrawerShortcutTile(
                        icon = R.drawable.ic_panel_tools,
                        label = "工具",
                        count = SidebarDock.toolCount,
                        onClick = onTools,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (archived.isNotEmpty()) {
                    item(key = "archive-row") {
                        DrawerShortcutTile(
                            icon = R.drawable.ic_archive,
                            label = "归档",
                            count = archived.size,
                            expanded = archiveOpen,
                            onClick = { archiveOpen = !archiveOpen },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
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
                }
                items(fresh, key = { it.id }) { meta -> row(meta, false) }
            }
        }
    }
}

/** 一台非当前设备的会话状态（只取列表呼吸灯/状态点需要的三样）。 */
private class PeerChatStatus(
    val running: Set<String>,
    val compacting: Set<String>,
    val waiting: Map<String, Set<String>>,
)

/** 并发取非当前设备的会话快照，更新 [ChatAgenda.peerRunning] 等；单台失败按离线清空。 */
private suspend fun refreshPeerStatus(context: Context) {
    val activeId = GuardChannel.activeId(context)
        .ifBlank { GuardChannel.activeDevice(context).id }
    val peers = GuardChannel.devices(context).filter {
        it.id != activeId && DeviceDock.isOnline(context, it)
    }
    val result = coroutineScope {
        peers.map { device ->
            async(Dispatchers.IO) {
                runCatching {
                    parseChatSnapshot(
                        GuardApi.jsonForDevice(
                            context = context,
                            device = device,
                            path = "/api/v1/chat/snapshot",
                            readTimeoutMs = 2500,
                        ).body(),
                    )
                }.getOrNull()?.let { snap ->
                    device.id to PeerChatStatus(
                        running = snap.sessions
                            .filter { it.status == "busy" || it.status == "retry" }
                            .map { it.sessionId }.toSet(),
                        compacting = snap.sessions
                            .filter { it.compacting }
                            .map { it.sessionId }.toSet(),
                        waiting = snap.pending
                            .filter { it.sessionId.isNotBlank() }
                            .groupBy { it.sessionId }
                            .mapValues { (_, list) -> list.map { it.requestId }.toSet() },
                    )
                }
            }
        }.awaitAll().filterNotNull().toMap()
    }
    ChatAgenda.peerRunning = result.mapValues { it.value.running }
    ChatAgenda.peerCompacting = result.mapValues { it.value.compacting }
    ChatAgenda.peerWaiting = result.mapValues { it.value.waiting }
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

/** 顶排「新会话」按钮：强调浅底 + 居中加号，按下去有弹簧反馈与涟漪。 */
@Composable
private fun NewSessionButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .height(36.dp)
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.AccentSoft)
            .pressFeedback(interaction)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = FathomColors.Accent),
                role = Role.Button,
            ) {
                Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = FathomSpace.md),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_plus),
            contentDescription = "新会话",
            modifier = Modifier.size(15.dp),
            colorFilter = ColorFilter.tint(FathomColors.AccentHi),
        )
    }
}

/**
 * 抽屉入口的行：一行「图标 + 名称 + 数量」，不上卡片底、不吃整排高度。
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
            style = MaterialTheme.typography.bodyMedium.sidebarLifted(),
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
                style = MaterialTheme.typography.labelSmall.sidebarLifted().copy(fontWeight = FontWeight.Bold),
                color = FathomColors.Red,
            )
        } else if (count != null) {
            // 数量用组件库的滚数字：归档条数变化时数字自己滚一格，不整行重排
            AnimatedNumber(
                value = "$count",
                style = MaterialTheme.typography.labelSmall.sidebarLifted(),
                color = FathomColors.MutedDim,
            )
        }
    }
}

@Composable
private fun SessionDrawerRow(
    meta: ChatSessionMeta,
    active: Boolean,
    running: Boolean,
    waiting: Boolean,
    compacting: Boolean,
    locked: Boolean,
    dimmed: Boolean,
    deviceTag: String,
    onOpen: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val title = (if (meta.sub) "SUB·" else "") + meta.title.ifBlank { meta.id }

    // 行内横滑（右滑锁、左滑归档）统一走组件库 FathomSwipeRow（2026-12-14 用户定），
    // 页面里不再各写一份 pointerInput；归档图标与组内不可重复归档由这里传。
    // 长按行弹文字菜单：紧凑档由组件库统一（行高 30dp、宽度随文字、8dp 圆角），
    // 不再用 Material DropdownMenu 那套 48dp 行高、最小 112dp 宽的板
    val items = buildList {
        add(FathomMenuItem(if (locked) "解锁" else "锁定") { ChatAgenda.lock(meta, !locked) })
        add(FathomMenuItem("创建分支") { ChatAgenda.fork(meta) })
        if (meta.archived || dimmed) {
            add(FathomMenuItem("取消归档") { ChatAgenda.archive(meta, false) })
        }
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

    val pane = LocalFathomGlassMenu.current
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val openMenu: () -> Unit = {
        if (pane != null) {
            pane.show(items, anchor, side = FathomMenuSide.Below, align = FathomMenuAlign.Start)
        } else {
            menu = true
        }
    }
    val row: @Composable () -> Unit = {
        FathomSwipeRow(
            locked = locked,
            onLockToggle = { ChatAgenda.lock(meta, !locked) },
            onAction = { ChatAgenda.archive(meta, !dimmed) },
            actionIcon = if (dimmed) R.drawable.ic_undo else R.drawable.ic_archive,
            actionTint = FathomColors.Accent,
            actionDescription = if (dimmed) "取消归档" else "归档",
            actionEnabled = true,
            active = active,
            onClick = onOpen,
            onLongClick = openMenu,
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
            if (waiting || running || compacting) {
                SessionDot(
                    color = when {
                        waiting -> FathomColors.Amber
                        compacting -> FathomColors.Red
                        else -> FathomColors.Accent
                    },
                    breathing = (running || compacting) && !waiting,
                )
                Spacer(Modifier.width(FathomSpace.xs))
            }
            if (deviceTag.isNotBlank()) {
                FathomChip(
                    text = deviceTag,
                    tone = FathomChipTone.Neutral,
                    padding = FathomChipPadding.Compact,
                    padH = FathomSpace.xs,
                    padV = 0.dp,
                    textStyle = MaterialTheme.typography.labelSmall.deviceTag(),
                    modifier = Modifier.widthIn(max = 72.dp).align(Alignment.CenterVertically),
                )
                Spacer(Modifier.width(FathomSpace.xs))
            }
            Text(
                text = if (compacting) "压缩中…$title" else title,
                style = MaterialTheme.typography.bodyMedium.sidebarLifted().copy(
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
                    style = MaterialTheme.typography.labelSmall.sidebarLifted(),
                    color = if (dimmed) FathomColors.MutedDim.copy(alpha = 0.55f) else FathomColors.MutedDim,
                    maxLines = 1,
                )
            }
        }
    }
    if (pane != null) {
        Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) { row() }
    } else {
        FathomMenu(
            open = menu,
            onDismiss = { menu = false },
            items = items,
            align = FathomMenuAlign.Start,
        ) { row() }
    }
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

/** 会话状态点：等待中常亮琥珀，运行中做呼吸，压缩中呼吸红点（与过程窗口那行同一档节奏）。 */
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
