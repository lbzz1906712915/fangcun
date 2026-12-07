package com.lbzz.servicemanager.ui.feature.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Motion
import com.lbzz.servicemanager.R

/** 气泡在根坐标系里的矩形：长按那一刻量下来，按钮按它摆到气泡正上方。 */
internal data class BubbleAnchor(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** 与输入框左侧工具抽屉同档的小圆钮：边长 32dp、图标 18dp、间距 8dp。 */
private val BubbleIconEdge = FathomSpace.huge
private val BubbleIconSize = 18.dp

/**
 * 长按自己气泡后浮在它上方的一排玻璃圆钮（撤回 / 引用），只有图标。
 *
 * 尺寸与观感照输入框左侧工具抽屉（[ComposerToolTray]）那一列：同一颗圆钮、同一套玻璃，
 * 只把竖排改成横排。画在页面层：玻璃要采页面真实画面，独立窗口糊不出东西，
 * 塞进列表某一行又只能糊到行高那一小块。
 */
@Composable
internal fun BubbleActionOverlay(
    open: Boolean,
    line: Line?,
    anchor: BubbleAnchor?,
    pageLeftPx: Int,
    pageTopPx: Int,
    pageWidthPx: Int,
    onDismiss: () -> Unit,
    onRevert: (Line) -> Unit,
    onQuote: (Line) -> Unit,
) {
    val enter by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = Motion.spatial,
        label = "bubbleMenuInOut",
    )
    val target = line
    val spot = anchor
    // 收完就整排不参与布局与命中，收起时不会留一块透明区域吃掉点击
    if (enter <= 0f || target == null || spot == null) return

    val canRevert = target.msgId.isNotBlank()
    val canQuote = ChatExtras.splitAttachTags(target.text).first.isNotBlank()
    val cells = (if (canRevert) 1 else 0) + (if (canQuote) 1 else 0)
    if (cells == 0) return

    val density = LocalDensity.current
    val gapPx = with(density) { FathomSpace.sm.roundToPx() }
    val edgePx = with(density) { BubbleIconEdge.roundToPx() }
    val spacePx = with(density) { FathomSpace.md.roundToPx() }
    val insetPx = with(density) { FathomSpace.md.roundToPx() }
    val widthPx = edgePx * cells + spacePx * (cells - 1)

    val left = (spot.right - pageLeftPx - widthPx)
        .coerceIn(insetPx, (pageWidthPx - widthPx - insetPx).coerceAtLeast(insetPx))
    // 气泡贴着顶栏放不下时改放它下面
    val above = spot.top - pageTopPx - gapPx - edgePx
    val top = if (above >= insetPx) above else spot.bottom - pageTopPx + gapPx

    Box(Modifier.fillMaxSize()) {
        // 垫层只接点击、不着色：点外面收起
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        Row(
            // 从气泡那一角长出来：只做位移＋缩放，透明度交给每颗钮自己的玻璃
            //（套整排 alpha 会成离屏图层，玻璃糊底丢圆角）
            Modifier
                .align(Alignment.TopStart)
                .offset { IntOffset(left, top) }
                .graphicsLayer {
                    translationY = (1f - enter) * 8.dp.toPx()
                    val scale = 0.88f + 0.12f * enter
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(1f, 1f)
                },
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            if (canRevert) {
                BubbleActionButton(R.drawable.ic_undo, "撤回", enter) { onRevert(target) }
            }
            if (canQuote) {
                BubbleActionButton(R.drawable.ic_quote, "引用", enter) { onQuote(target) }
            }
        }
    }
}

/** 一颗小玻璃圆钮：尺寸、图标、玻璃与工具抽屉那颗一致。 */
@Composable
private fun BubbleActionButton(icon: Int, label: String, fade: Float, onClick: () -> Unit) {
    FathomIconButtonSlot(
        contentDescription = label,
        onClick = onClick,
        edge = BubbleIconEdge,
        tint = FathomColors.Accent,
        fade = { fade },
    ) { tint, _ ->
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(BubbleIconSize),
        )
    }
}
