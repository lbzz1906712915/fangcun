package com.lbzz.guard.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 回到最新（唯一口径）：列表滑离底部时，右下角浮出一枚玻璃箭头，点一下回到底并恢复跟随。
 *
 * 外观是一小块真玻璃（2026-11-20 用户定）：给 [backdrop] 时透出正下方的消息（真模糊、
 * 边缘折射、极淡着色与一道断光边，见 [FathomGlassIconButton]）；不给 backdrop 时退回
 * 透明圆 + 1dp 断光线 + 强调色箭头。按钮本来就压在消息上，是玻璃唯一能看出效果的位置——
 * 别把它挪到列表外的纯色区域。
 *
 * 聊天页消息流与日志页共用一个组件，外观与判定都在这里，页面只给列表状态和「落底」动作。
 *
 * 判据与 [fathomOverflowFade] 同源：量末一项真的越出视口多少，不用 `canScrollForward`——
 * 它把内容内边距、键盘动画余量也算成「还有」，底部明明露着也会一直挂着按钮。
 * 内容不满一屏时没有越界项，按钮自然不出现，不需要额外判断「有没有内容」。
 *
 * 不抢布局：按钮画在列表外层 Box 的一角（[modifier] 里传 `align`），不占行高、不顶内容。
 */
@Composable
fun FathomBackToBottom(
    state: LazyListState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "回到底部",
    slack: Dp = 1.dp,
    backdrop: FathomBackdrop? = LocalFathomBackdrop.current,
    /** 玻璃背后加背景磨砂（同 FathomGlassSurface.frosted），默认磨砂模糊。 */
    frosted: Boolean = FathomGlass.frostedDefault,
    /** 边框显示开关：默认 [FathomRim.None] 不带边框；传 FathomRim.All 才画边光。 */
    rim: FathomRim = FathomRim.None,
) {
    val slackPx = with(LocalDensity.current) { slack.roundToPx() }
    val hiddenBelow by remember(state, slackPx) {
        derivedStateOf {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            last.offset + last.size > info.viewportEndOffset - info.afterContentPadding + slackPx
        }
    }
    AnimatedVisibility(
        visible = hiddenBelow,
        enter = fadeIn(Motion.fade) + scaleIn(Motion.spatialFast, initialScale = 0.9f),
        exit = fadeOut(Motion.fade) + scaleOut(Motion.spatialFast, targetScale = 0.9f),
        modifier = modifier,
    ) {
        if (backdrop != null) {
            FathomGlassIconButton(
                contentDescription = contentDescription,
                onClick = onClick,
                backdrop = backdrop,
                edge = FathomSpace.huge,
                tint = FathomColors.Accent,
                frosted = frosted,
                rim = rim,
                content = ::BackToBottomChevron,
            )
        } else {
            // 不传录区的宿主（独立窗口、桌面端）别硬做玻璃：透明圆，要边框才加一圈 1dp、14% 白的断光线
            FathomIconButtonSlot(
                contentDescription = contentDescription,
                onClick = onClick,
                edge = FathomSpace.huge,
                background = Color.Transparent,
                tint = FathomColors.Accent,
                modifier = if (rim == FathomRim.None) {
                    Modifier
                } else {
                    Modifier.border(
                        width = 1.dp,
                        color = FathomColors.White.copy(alpha = 0.14f),
                        shape = CircleShape,
                    )
                },
                content = ::BackToBottomChevron,
            )
        }
    }
}

/** 下折箭头：两支等长线收在一个点上，粗细按画布宽算，放大字号也不走形。 */
@Composable
private fun BackToBottomChevron(tint: Color, iconEdge: Dp) {
    Canvas(Modifier.size(iconEdge * 0.5f)) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.14f
        drawLine(tint, Offset(w * 0.16f, h * 0.34f), Offset(w * 0.5f, h * 0.68f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.84f, h * 0.34f), Offset(w * 0.5f, h * 0.68f), stroke, StrokeCap.Round)
    }
}
