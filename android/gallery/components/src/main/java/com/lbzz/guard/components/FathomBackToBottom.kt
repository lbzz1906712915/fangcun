package com.lbzz.guard.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 回到最新（唯一口径）：列表滑离底部时，右下角浮出一枚强调色圆钮，点一下回到底并恢复跟随。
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
) {
    val slackPx = with(LocalDensity.current) { slack.roundToPx() }
    val hiddenBelow by remember(state, slackPx) {
        derivedStateOf {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            last.offset + last.size > info.viewportEndOffset + slackPx
        }
    }
    AnimatedVisibility(
        visible = hiddenBelow,
        enter = fadeIn(Motion.fade) + scaleIn(Motion.spatialFast, initialScale = 0.9f),
        exit = fadeOut(Motion.fade) + scaleOut(Motion.spatialFast, targetScale = 0.9f),
        modifier = modifier,
    ) {
        FathomIconButtonSlot(
            contentDescription = contentDescription,
            onClick = onClick,
            edge = FathomSpace.huge,
            tint = FathomColors.Accent,
        ) { tint, iconEdge ->
            Canvas(Modifier.size(iconEdge * 0.5f)) {
                val w = size.width
                val h = size.height
                val stroke = w * 0.14f
                drawLine(tint, Offset(w * 0.16f, h * 0.34f), Offset(w * 0.5f, h * 0.68f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.84f, h * 0.34f), Offset(w * 0.5f, h * 0.68f), stroke, StrokeCap.Round)
            }
        }
    }
}
