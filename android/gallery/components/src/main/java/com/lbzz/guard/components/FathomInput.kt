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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 输入框默认最多显示行数：再多就在框内自己滚，上下边缘渐隐提示那边还有内容。 */
private const val INPUT_MAX_LINES = 2

/** 渐隐浓度：输入框面积小，压到九成——六成在深浅两套卡面底色上几乎看不出边缘糊掉。 */
private const val INPUT_FADE_STRENGTH = 0.9f

/**
 * 判断"还有内容"的余量：只留一像素级的舍入余地。
 *
 * 高度已经按实测行数卡死（两行时滚动范围就是 0），余量再给到 4dp 会把"第三行露头"
 * 这种真正的溢出也一起吞掉，于是上下永远不出现渐隐。
 */
private val INPUT_OVERFLOW_SLACK = 1.dp

/**
 * 胶囊输入框（唯一口径）：聊天输入、页面内单行长文本都套这一个，不再各页自己拼
 * `Box + clip + background + BasicTextField`。
 *
 * 行数上限不是"行数 × 行高"推算的：字体上下留白与中文回退字体的额外行高会让推算偏小，
 * 正好差出"两行文字还能上下滚"这一截。这里用同一套样式量一段 N 行样例，量到的就是
 * 肉眼看到的真实高度；超过上限就在框内滚，不把整块布局顶高。
 *
 * [fade] 控制上下边缘渐隐的开关（默认打开）：内容真的溢出那一侧才画遮罩，
 * 关闭后框内照样能滚，只是边缘不做淡出。
 *
 * [glass] 是否做成玻璃面。输入框面积小、压在正文上，玻璃在那上面只剩一层白雾，
 * 看着像"框自己发亮"而不是透出下层，所以方寸聊天输入框明确不要这层玻璃，
 * 退回与卡面同色的实底（[FathomColors.Card]）；需要玻璃的页面仍然传 true。
 */
@Composable
fun FathomInput(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    maxLines: Int = INPUT_MAX_LINES,
    fade: Boolean = true,
    glass: Boolean = true,
    fill: Color? = null,
    /** 上下内边距。默认 12dp（单行输入框的高度参考）；装进外框卡片、上下需要收紧时传小一档。 */
    verticalPadding: Dp = FathomSpace.lg,
    onImeSend: (() -> Unit)? = null,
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
    val shape = RoundedCornerShape(FathomRadius.pill)
    val body: @Composable () -> Unit = {
        Box(
            Modifier
                .padding(horizontal = FathomSpace.lg, vertical = verticalPadding),
        ) {
            Box(
                Modifier.fathomOverflowFade(
                    moreAbove = scroll.value > slackPx,
                    moreBelow = scroll.value < scroll.maxValue - slackPx,
                    enabled = fade,
                    // 渐隐要压在输入框自己的底上：玻璃面取主题那层薄纱，实底面取调用点给的底色
                    color = if (glass) FathomColors.GlassFallback else (fill ?: FathomColors.Card),
                    // 渐隐带必须越过 12dp 内边距压到第一行字上：只铺在内边距里就是卡面叠卡面，
                    // 画的等于没有，用户看到的就是「看不出溢出」
                    fadeHeight = FathomSpace.xl,
                    strength = INPUT_FADE_STRENGTH,
                ),
            ) {
                if (state.text.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        text = placeholder,
                        style = textStyle,
                        color = FathomColors.MutedDim,
                    )
                }
                BasicTextField(
                    state = state,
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
        // 胶囊本体是玻璃面：贴着下层的对话/封面做原生 backdrop 模糊，不支持时退回原来的 Card 底。
        FathomGlassSurface(
            modifier = modifier.fathomResize(),
            shape = shape,
            blurRadius = FathomGlass.iconBlurRadius,
            fallback = FathomColors.Card,
        ) {
            body()
        }
    } else {
        // 不要玻璃的调用点：默认铺与卡面同色的实底，不给底色就只是一颗圆角框；
        // 给了 [fill] 就按调用点自己的透明度来（聆的搜索框要透出封面，铺一层淡白）
        Box(
            modifier
                .fathomResize()
                .clip(shape)
                .background(fill ?: FathomColors.Card, shape),
        ) {
            body()
        }
    }
}
