package com.lbzz.servicemanager.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerActionIconSize
import com.lbzz.guard.components.FathomDrawerActionSize
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerToggle
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.Motion
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.feature.chat.ChatSessionMeta

/**
 * 会话抽屉（手机）：挂在 [GuardApp] 上，聊天页与工具页共用。
 *
 * 与平板常驻栏同一份面板：只列会话（点开即切过去）＋ 左下角设置、右端模式切换；
 * 新建会话在聊天页右上角，不再放在抽屉里（2026-11-17 用户定）。
 * 会话行的长按菜单保留压缩/分支/删除三条入口，动作回到聊天页执行。
 */
@Composable
fun SessionDrawer(
    visible: Boolean,
    width: Dp,
    onDismiss: () -> Unit,
    onToggle: () -> Unit,
    onOpen: (String) -> Unit,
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
        content = { SessionList(onOpen = onOpen, modifier = Modifier.fillMaxSize()) },
        onSettings = onSettings,
        footerActions = { AgentModeIcon() },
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
        content = { SessionList(onOpen = onOpen, modifier = Modifier.fillMaxSize()) },
        onSettings = onSettings,
        // 底部动作行只有「设置 + 右侧扩展」一种形态；模式切换是方寸自己的扩展
        footerActions = { AgentModeIcon() },
    )
}

/** 模式切换：单击即在执行／规划之间切，图标从当前形态过渡到另一形态。 */
@Composable
private fun AgentModeIcon() {
    val planning = GuardSettings.agentMode == AgentMode.Plan
    val view = LocalView.current
    Box(
        Modifier
            .size(FathomDrawerActionSize)
            .clip(CircleShape)
            .clickable(role = Role.Button) {
                GuardSettings.updateAgentMode(
                    if (planning) AgentMode.Build else AgentMode.Plan,
                )
                Haptics.tap(view)
            }
            .semantics {
                contentDescription = if (planning) "切换到执行模式" else "切换到规划模式"
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = planning,
            transitionSpec = {
                // 旧图标缩着淡出，新图标从偏移角度拧回正位：看着像同一个图标在变形
                (
                    scaleIn(initialScale = 0.45f, animationSpec = Motion.spatial) +
                        fadeIn(animationSpec = Motion.fade)
                    ).togetherWith(
                    scaleOut(targetScale = 0.45f, animationSpec = Motion.spatialFast) +
                        fadeOut(animationSpec = Motion.fade),
                )
            },
            label = "agentMode",
        ) { plan ->
            val spin = remember(plan) { Animatable(if (plan) -90f else 90f) }
            LaunchedEffect(spin) { spin.animateTo(0f, Motion.spatial) }
            Icon(
                painter = painterResource(
                    if (plan) R.drawable.ic_mode_plan else R.drawable.ic_wrench,
                ),
                contentDescription = null,
                tint = FathomColors.FgSoft,
                modifier = Modifier
                    .size(FathomDrawerActionIconSize)
                    .graphicsLayer { rotationZ = spin.value },
            )
        }
    }
}

/** 会话清单本体：抽屉与平板常驻栏共用。 */
@Composable
private fun SessionList(onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val list = ChatAgenda.sessions
    val error = ChatAgenda.error
    Column(modifier.fillMaxWidth()) {
        if (list.isEmpty()) {
            Text(
                text = if (error != null) "会话读取失败：$error" else "暂无会话",
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null) FathomColors.Red else FathomColors.MutedDim,
                modifier = Modifier.padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
            )
            return@Column
        }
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

    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(FathomRadius.row))
                .background(if (active) FathomColors.AccentSoft else Color.Transparent)
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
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
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (canCompact) {
                DropdownMenuItem(
                    text = { MenuText("压缩($pct%)") },
                    onClick = {
                        menu = false
                        ChatAgenda.compact(meta)
                    },
                )
            }
            DropdownMenuItem(
                text = { MenuText("创建分支") },
                onClick = {
                    menu = false
                    ChatAgenda.fork(meta)
                },
            )
            DropdownMenuItem(
                text = { MenuText("删除") },
                onClick = {
                    menu = false
                    ChatAgenda.remove(meta)
                },
            )
        }
    }
}

@Composable
private fun MenuText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = FathomColors.White)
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
