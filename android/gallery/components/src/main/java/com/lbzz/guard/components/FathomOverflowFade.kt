package com.lbzz.guard.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 滚到头之后还剩几像素不算「还有内容」：内容内边距、动画余量常留下几像素差。 */
private val OverflowFadeSlack = 1.dp

/**
 * 溢出渐隐（唯一口径）：内容装不下、上面或下面还有东西时，在那一侧压一道向上/向下淡出的遮罩。
 *
 * 不是某一类控件专用：信息流、文本输入框（超过两行后框内自己滚）、限高卡片里塞了长内容，
 * 只要是"可视区被裁掉一块"，都套这一层，用户一眼能看出那边还有内容。
 * 用 [enabled] 一个开关整体开关；[strength] 调浓淡（输入框这类带底色的胶囊用 0.9，
 * 六成在卡面底色上几乎看不出；整块信息流用 1），[color] 填容器自己的底色（卡片内部用 Card，输入框用 Card，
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

/**
 * 按滚动位置自动判上下边缘（[androidx.compose.foundation.verticalScroll] 用）。
 *
 * 页面正文一律在滚动容器上挂这一版，不要再自己算布尔值：滚到顶不画上边缘、
 * 滚到底不画下边缘，中间上下一起画，与方寸消息流同一套口径。
 */
@Composable
fun Modifier.fathomOverflowFade(
    state: ScrollState,
    color: Color = FathomColors.Bg,
    fadeHeight: Dp = FathomSpace.xxxl,
    strength: Float = 1f,
): Modifier {
    val slackPx = with(LocalDensity.current) { OverflowFadeSlack.roundToPx() }
    val hasAbove by remember(state, slackPx) { derivedStateOf { state.value > slackPx } }
    val hasBelow by remember(state, slackPx) {
        derivedStateOf { state.value < state.maxValue - slackPx }
    }
    return fathomOverflowFade(
        moreAbove = hasAbove,
        moreBelow = hasBelow,
        color = color,
        fadeHeight = fadeHeight,
        strength = strength,
    )
}

/**
 * 滚动列表的边缘渐隐，**透明版**（唯一口径）：内容滚出上/下边缘那一侧把内容本身淡成透明。
 *
 * 跟 [fathomOverflowFade] 的分工：那条要填容器底色，适合底色单一的页面与卡片；
 * 这一条用 DstIn 把内容化开、不填任何底色，给**底面是封面光晕/壁纸**的宿主用——
 * 那种页面没有单一底色可填，盖实色会在画面上留一条色带。
 *
 * 判据同源：量首/末一项真的越出视口多少（留 1dp 余量），不用 `canScrollForward/Backward`。
 *
 * 注意：列表里的玻璃卡片要关掉模糊（`blurBackground = false`）——
 * 那种模糊由合成器直接取真实背景，不是普通画布内容，会跑出这里的渐隐图层。
 */
fun Modifier.fathomScrollEdgeFade(
    state: LazyListState,
    enabled: Boolean = true,
    topFraction: Float = 0.06f,
    bottomFraction: Float = 0.06f,
): Modifier = composed {
    if (!enabled) return@composed this

    val slackPx = with(LocalDensity.current) { OverflowFadeSlack.roundToPx() }
    val canScrollUp by remember(state, slackPx) {
        derivedStateOf {
            val info = state.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull() ?: return@derivedStateOf false
            first.offset < info.viewportStartOffset - slackPx
        }
    }
    val canScrollDown by remember(state, slackPx) {
        derivedStateOf {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            last.offset + last.size > info.viewportEndOffset - info.afterContentPadding + slackPx
        }
    }

    val stops: Array<Pair<Float, Color>>? = when {
        canScrollUp && canScrollDown -> arrayOf(
            0f to Color.Transparent,
            topFraction to Color.Black,
            (1f - bottomFraction) to Color.Black,
            1f to Color.Transparent,
        )
        canScrollUp -> arrayOf(
            0f to Color.Transparent,
            topFraction to Color.Black,
            1f to Color.Black,
        )
        canScrollDown -> arrayOf(
            0f to Color.Black,
            (1f - bottomFraction) to Color.Black,
            1f to Color.Transparent,
        )
        // 两侧都没有截断内容：整块清晰，不做渐隐
        else -> null
    }

    if (stops == null) {
        this
    } else {
        this
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(colorStops = stops),
                    blendMode = BlendMode.DstIn,
                )
            }
    }
}

/**
 * 按滚动位置自动判上下边缘（[androidx.compose.foundation.lazy.LazyColumn] 用）。
 *
 * 判据量首/末一项真的越出视口多少，不用 `canScrollForward/canScrollBackward`：
 * 它们把内容内边距和动画余量也算成「还有」，底边会一直糊着。
 */
@Composable
fun Modifier.fathomOverflowFade(
    state: LazyListState,
    color: Color = FathomColors.Bg,
    fadeHeight: Dp = FathomSpace.xxxl,
    strength: Float = 1f,
): Modifier {
    val slackPx = with(LocalDensity.current) { OverflowFadeSlack.roundToPx() }
    val hasAbove by remember(state, slackPx) {
        derivedStateOf {
            val info = state.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull() ?: return@derivedStateOf false
            first.offset < info.viewportStartOffset - slackPx
        }
    }
    val hasBelow by remember(state, slackPx) {
        derivedStateOf {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            last.offset + last.size > info.viewportEndOffset - info.afterContentPadding + slackPx
        }
    }
    return fathomOverflowFade(
        moreAbove = hasAbove,
        moreBelow = hasBelow,
        color = color,
        fadeHeight = fadeHeight,
        strength = strength,
    )
}
