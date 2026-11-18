package com.lbzz.guard.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

/**
 * 溢出渐隐（唯一口径）：内容装不下、上面或下面还有东西时，在那一侧压一道向上/向下淡出的遮罩。
 *
 * 不是某一类控件专用：信息流、文本输入框（超过两行后框内自己滚）、限高卡片里塞了长内容，
 * 只要是"可视区被裁掉一块"，都套这一层，用户一眼能看出那边还有内容。
 * 用 [enabled] 一个开关整体开关；[strength] 调浓淡（输入框这种小面积用 0.55 就够，
 * 整块信息流用 1），[color] 填容器自己的底色（卡片内部用 Card，输入框用 Card，
 * 页面信息流用 Bg），渐隐才能和底无缝接上。
 *
 * 实现走渐隐而不是 RenderEffect 模糊：模糊要整层重绘、还会把正在看的字一起糊掉，
 * Android 12 以下也不生效；多层透明停靠点已经足够像"边缘糊掉"。
 */
fun Modifier.fathomOverflowFade(
    moreAbove: Boolean,
    moreBelow: Boolean = false,
    enabled: Boolean = true,
    color: Color = FathomColors.Bg,
    fadeHeight: Dp = FathomSpace.xxxl,
    strength: Float = 1f,
): Modifier {
    if (!enabled || (!moreAbove && !moreBelow)) return this
    val power = strength.coerceIn(0f, 1f)
    return drawWithContent {
        drawContent()
        // 渐隐带最多占容器一半高：两行高的输入框不能用整条遮罩把内容吃掉
        val band = fadeHeight.toPx().coerceAtMost(size.height * 0.5f)
        if (band <= 0f) return@drawWithContent
        if (moreAbove) {
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(
                        color.copy(alpha = 0.95f * power),
                        color.copy(alpha = 0.72f * power),
                        color.copy(alpha = 0.40f * power),
                        color.copy(alpha = 0.12f * power),
                        Color.Transparent,
                    ),
                    startY = 0f,
                    endY = band,
                ),
                topLeft = Offset.Zero,
                size = Size(size.width, band),
            )
        }
        if (moreBelow) {
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(
                        Color.Transparent,
                        color.copy(alpha = 0.12f * power),
                        color.copy(alpha = 0.40f * power),
                        color.copy(alpha = 0.72f * power),
                        color.copy(alpha = 0.95f * power),
                    ),
                    startY = size.height - band,
                    endY = size.height,
                ),
                topLeft = Offset(0f, size.height - band),
                size = Size(size.width, band),
            )
        }
    }
}

/**
 * 溢出渐隐容器：[fathomOverflowFade] 的 Box 版本，已有现成 Box 时直接用修饰符更省一层。
 *
 * [moreAbove] / [moreBelow] 由调用方从滚动位置或文本布局推出来，本组件不猜：
 * 列表用 `listState.canScrollBackward / canScrollForward`，输入框自己用 `TextMeasurer`
 * 量一遍行数（超出上限就是"上面还有"），卡片自己滚就用它自己的 `ScrollState`。
 */
@Composable
fun FathomOverflowFade(
    moreAbove: Boolean,
    modifier: Modifier = Modifier,
    moreBelow: Boolean = false,
    enabled: Boolean = true,
    color: Color = FathomColors.Bg,
    fadeHeight: Dp = FathomSpace.xxxl,
    strength: Float = 1f,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier.fathomOverflowFade(
            moreAbove = moreAbove,
            moreBelow = moreBelow,
            enabled = enabled,
            color = color,
            fadeHeight = fadeHeight,
            strength = strength,
        ),
        content = content,
    )
}
