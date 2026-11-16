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
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerFooterAlign
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.feature.chat.ChatSessionMeta

/**
 * 会话抽屉：聊天页与工具页共用，挂在 [GuardApp] 上。
 *
 * 只做三件事：列全部会话（点开即切过去）、新建会话、底部进设置。
 * 会话行的长按菜单保留压缩/分支/删除三条入口，动作回到聊天页执行。
 */
@Composable
fun SessionDrawer(
    visible: Boolean,
    width: Dp,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
    onNewChat: () -> Unit,
    onSettings: () -> Unit,
) {
    FathomDrawer(
        visible = visible,
        onDismiss = onDismiss,
        side = FathomDrawerSide.Start,
        width = width,
        footerAlign = FathomDrawerFooterAlign.Center,
        onFooterClick = onSettings,
        content = {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = FathomSpace.lg,
                            top = FathomSpace.lg,
                            end = FathomSpace.sm,
                            bottom = FathomSpace.xs,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "会话",
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                        modifier = Modifier.weight(1f),
                    )
                    DrawerIconButton(
                        painter = painterResource(R.drawable.ic_plus),
                        label = "新对话",
                        onClick = onNewChat,
                    )
                }
                val list = ChatAgenda.sessions
                val error = ChatAgenda.error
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
        },
        footer = {
            // 点击区在整条脚栏上（FathomDrawer.onFooterClick），这里只摆图标
            Box(
                Modifier
                    .size(38.dp)
                    .semantics { contentDescription = "设置" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_settings),
                    contentDescription = null,
                    tint = FathomColors.FgSoft,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
    )
}

@Composable
private fun DrawerIconButton(painter: Painter, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painter,
            contentDescription = label,
            tint = FathomColors.Muted,
            modifier = Modifier.size(18.dp),
        )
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
                style = MaterialTheme.typography.bodySmall.copy(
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
