package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 输入框默认最多显示行数：再多就在框内自己滚，上下边缘渐隐提示那边还有内容。 */
private const val INPUT_MAX_LINES = 2

/** 边缘化开的厚度：约大半行字，第三行露头时能明显看出「上面还有」。 */
private val INPUT_FADE_EDGE = FathomSpace.lg

/**
 * 判断"还有内容"的余量：只留一像素级的舍入余地。
 *
 * 高度已经按实测行数卡死（两行时滚动范围就是 0），余量再给到 4dp 会把"第三行露头"
 * 这种真正的溢出也一起吞掉，于是上下永远不出现渐隐。
 */
private val INPUT_OVERFLOW_SLACK = 1.dp

/**
 * 输入框内部的上下边缘化开：字还在，只是靠近边沿那半行逐渐变成透明。
 *
 * 以前是压一层与卡面同色的渐隐遮罩，问题是输入框铺在卡上、卡又可能是玻璃/透明底，
 * 遮罩的颜色永远对不准底下那层，看上去就是一条实心色带盖住了字（2026-12-02 用户报）。
 * 现在改成擦内容本身：用 DstOut 把这一条带里的字擦成透明，露出的是卡面原样，
 * 深色卡、浅色卡、透明卡都一个效果，且不会盖住任何东西。
 */
private fun Modifier.inputOverflowDissolve(
    moreAbove: Boolean,
    moreBelow: Boolean,
    enabled: Boolean = true,
    bandHeight: Dp = INPUT_FADE_EDGE,
): Modifier {
    if (!enabled || (!moreAbove && !moreBelow)) return this
    // 先单独起一层离屏缓冲：DstOut 只擦这一层里的字，不会把背后的卡面一起擦掉
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            // 带子最多占一半高：两行字时上下各擦掉一小截，中间那截还看得清
            val band = bandHeight.toPx().coerceAtMost(size.height * 0.4f)
            if (band <= 0f) return@drawWithContent
            if (moreAbove) {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Black,
                        1f to Color.Transparent,
                        startY = 0f,
                        endY = band,
                    ),
                    topLeft = Offset.Zero,
                    size = Size(size.width, band),
                    blendMode = BlendMode.DstOut,
                )
            }
            if (moreBelow) {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        1f to Color.Black,
                        startY = size.height - band,
                        endY = size.height,
                    ),
                    topLeft = Offset(0f, size.height - band),
                    size = Size(size.width, band),
                    blendMode = BlendMode.DstOut,
                )
            }
        }
}

/**
 * 胶囊输入框（唯一口径）：聊天输入、页面内单行长文本都套这一个，不再各页自己拼
 * `Box + clip + background + BasicTextField`。
 *
 * 行数上限不是"行数 × 行高"推算的：字体上下留白与中文回退字体的额外行高会让推算偏小，
 * 正好差出"两行文字还能上下滚"这一截。这里用同一套样式量一段 N 行样例，量到的就是
 * 肉眼看到的真实高度；超过上限就在框内滚，不把整块布局顶高。
 *
 * [fade] 控制上下边缘化开的开关（默认打开）：内容真的溢出那一侧才把字化开成透明，
 * 关闭后框内照样能滚，只是边缘不做淡出。
 *
 * [glass] 是否做成玻璃面。输入框面积小、压在正文上，玻璃在那上面只剩一层白雾，
 * 看着像"框自己发亮"而不是透出下层，所以方寸聊天输入框明确不要这层玻璃，
 * 退回与卡面同色的实底（[FathomColors.Card]）；需要玻璃的页面仍然传 true。
 *
 * [enabled] 传 false 时整框不接输入：不拿焦点、不弹输入法、不吃点击。
 * 挡在框外面的手势层拦不住输入框——指针事件按 Initial 递给子节点，
 * 父层在 Main 阶段才收到、那时框已经把焦点拿走了（2026-12-06 用户报：转写点阵还在走时点一下照样弹键盘）。
 */
@Composable
fun FathomInput(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    /** 占位描述的字色：默认次要色；页面要它跟正文同一海拔时传正文色（深色白、浅色黑）。 */
    placeholderColor: Color = FathomColors.MutedDim,
    maxLines: Int = INPUT_MAX_LINES,
    fade: Boolean = true,
    glass: Boolean = true,
    fill: Color? = null,
    enabled: Boolean = true,
    /** 上下内边距。默认 12dp（单行输入框的高度参考）；装进外框卡片、上下需要收紧时传小一档。 */
    verticalPadding: Dp = FathomSpace.lg,
    onImeSend: (() -> Unit)? = null,
    /** 光标在末尾时是否贴住末尾（语音回填这类「只关心最新一句」的场景用）；光标在中间时不动滚动位置。 */
    pinToEnd: Boolean = false,
) {
    val scroll = rememberScrollState()
    val textStyle = MaterialTheme.typography.bodyMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val maxHeight = remember(measurer, textStyle, density, maxLines) {
        val sample = List(maxLines.coerceAtLeast(1)) { "测测" }.joinToString("\n")
        with(density) {
            measurer.measure(text = AnnotatedString(sample), style = textStyle).size.height.toDp()
        }
    }
    // 溢出判定按实测量出来的滚动范围走，不猜光标位置
    val slackPx = with(density) { INPUT_OVERFLOW_SLACK.toPx() }
    // 只有光标在末尾才滚到底：在中间插字时跟着光标走，不强行拽到底部
    if (pinToEnd) {
        LaunchedEffect(state.text, state.selection, scroll.maxValue) {
            val atEnd = state.selection.collapsed && state.selection.end == state.text.length
            if (atEnd && scroll.maxValue > 0) scroll.scrollTo(scroll.maxValue)
        }
    }
    val shape = RoundedCornerShape(FathomRadius.pill)
    val body: @Composable () -> Unit = {
        Box(
            Modifier
                .padding(horizontal = FathomSpace.lg, vertical = verticalPadding),
        ) {
            Box(
                Modifier.inputOverflowDissolve(
                    moreAbove = scroll.value > slackPx,
                    moreBelow = scroll.value < scroll.maxValue - slackPx,
                    enabled = fade,
                ),
            ) {
                if (state.text.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        text = placeholder,
                        style = textStyle,
                        color = placeholderColor,
                    )
                }
                BasicTextField(
                    state = state,
                    enabled = enabled,
                    textStyle = textStyle.copy(color = FathomColors.White),
                    cursorBrush = SolidColor(FathomColors.Accent),
                    keyboardOptions = KeyboardOptions(
                        imeAction = if (onImeSend != null) ImeAction.Send else ImeAction.Default,
                    ),
                    onKeyboardAction = { onImeSend?.invoke() },
                    // 行数上限交给高度约束：放开行数、用实测高度卡住，超过才在框内滚
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1),
                    scrollState = scroll,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxHeight + FathomSpace.xxs),
                )
            }
        }
    }
    if (glass) {
        // 胶囊本体是玻璃面：走 Haze 模糊下层内容，没有可用录区时退回原来的 Card 底。
        FathomGlassSurface(
            modifier = modifier.fathomResize(),
            shape = shape,
            fallback = FathomColors.Card,
        ) {
            body()
        }
    } else {
        // 不要玻璃的调用点：默认铺与卡面同色的实底，不给底色就只是一颗圆角框；
        // 给了 [fill] 就按调用点自己的透明度来（聆的搜索框要透出封面，铺一层淡白）；
        // 画在玻璃面板里时不再铺不透明底，保持透明容器。
        val insideGlass = LocalFathomInsideGlass.current
        Box(
            modifier
                .fathomResize()
                .clip(shape)
                .background(fill ?: if (insideGlass) Color.Transparent else FathomColors.Card, shape),
        ) {
            body()
        }
    }
}
