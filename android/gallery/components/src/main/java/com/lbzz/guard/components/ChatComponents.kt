package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow

/**
 * 聊天域组件（跨端同一套形态）。
 *
 * 口径：
 * - 用户消息用实底气泡，AI 正文平铺（不套第二层卡片，也不加边框）；
 * - 过程只显示"动作名 + 一句话目标"，进行中摆点阵球，完成只留一个小圆点；
 * - 输入栏是胶囊输入 + 一个主按钮，忙碌时该按钮变"打断"，不做双按钮并排。
 */

/** 输入框最多显示行数：再多就在框内自己滚，顶部渐隐提示上面还有内容。 */
private const val COMPOSER_MAX_LINES = 2

/** 输入框渐隐浓度：面积小，满浓度像一块脏斑，统一压到约六成。 */
private const val COMPOSER_FADE_STRENGTH = 0.55f

/** 一条对话内容：mine=true 走实底气泡，false 平铺正文。 */
@Composable
fun MessageBubble(text: String, mine: Boolean, modifier: Modifier = Modifier) {
    if (!mine) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.FgSoft,
            modifier = modifier.fillMaxWidth(),
        )
        return
    }
    // 气泡宽度跟着内容走：短句就一小块，长句最宽到可用宽度的 88% 后换行。
    // 旧版是固定 fillMaxWidth(0.88f)，发两个字也撑成一整条（2026-11-14 用户指出）。
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val maxBubbleWidth = maxWidth * 0.88f
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Box(
                Modifier
                    .widthIn(max = maxBubbleWidth)
                    .background(FathomColors.Card, RoundedCornerShape(FathomRadius.card))
                    .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
            ) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = FathomColors.White)
            }
        }
    }
}

/** 工具过程一行：进行中摆点阵球，完成/出错只留一个点，不写状态词。 */
@Composable
fun ToolLine(
    title: String,
    detail: String,
    state: String,
    modifier: Modifier = Modifier,
) {
    val running = state == "running"
    val error = state == "error"
    Row(
        modifier.fillMaxWidth().padding(vertical = FathomSpace.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (running) {
            WorkingOrb(Modifier.size(FathomSpace.xl), running = true)
        } else {
            Box(
                Modifier
                    .size(FathomSpace.sm)
                    .background(
                        if (error) FathomColors.Red else FathomColors.MutedDim,
                        RoundedCornerShape(FathomRadius.full),
                    ),
            )
        }
        Spacer(Modifier.width(FathomSpace.md))
        Text(
            if (detail.isBlank()) title else "$title · $detail",
            style = MaterialTheme.typography.bodySmall,
            color = if (error) FathomColors.Red else FathomColors.Muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 居中提示行（空态、中断标记）。 */
@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = FathomColors.MutedDim,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth(),
    )
}

/** 输入栏：胶囊输入框 + 主按钮；忙碌时按钮变"打断"。 */
@Composable
fun Composer(
    text: String,
    onText: (String) -> Unit,
    busy: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "发消息…",
) {
    // 输入框用带 scrollState 的 BasicTextField：滚动位置是真实的，
    // 上面/下面是否还有内容直接看 scrollState，不再靠光标位置猜。
    val state = rememberTextFieldState(text)
    val scroll = rememberScrollState()
    LaunchedEffect(text) {
        if (state.text.toString() != text) state.setTextAndPlaceCursorAtEnd(text)
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { if (it != text) onText(it) }
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 渐隐带只压文字区（padding 以内），否则会盖到胶囊边和底色上
        Box(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(FathomRadius.pill))
                .background(FathomColors.Card, RoundedCornerShape(FathomRadius.pill))
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.lg),
        ) {
            val textStyle = MaterialTheme.typography.bodyMedium
            // 两行高度按实测走：Compose 按行数推算的高度会少算字体留白，正好差出"两行还能滚"。
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val twoLineHeight = remember(measurer, textStyle, density) {
                val sample = List(COMPOSER_MAX_LINES) { "测测" }.joinToString("\n")
                with(density) {
                    measurer.measure(
                        text = AnnotatedString(sample),
                        style = textStyle,
                    ).size.height.toDp()
                }
            }
            Box(
                Modifier.fathomOverflowFade(
                    // 滚到顶就没有上方内容，滚到底就没有下方内容——两侧各归各的
                    moreAbove = scroll.value > 0,
                    moreBelow = scroll.value < scroll.maxValue,
                    color = FathomColors.Card,
                    fadeHeight = FathomSpace.md,
                    // 输入框面积小，满浓度会像一块脏斑：统一压到约六成
                    strength = COMPOSER_FADE_STRENGTH,
                ),
            ) {
                if (state.text.isEmpty()) {
                    Text(
                        placeholder,
                        style = textStyle,
                        color = FathomColors.MutedDim,
                    )
                }
                BasicTextField(
                    state = state,
                    textStyle = textStyle.copy(color = FathomColors.White),
                    cursorBrush = SolidColor(FathomColors.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    onKeyboardAction = { onSend() },
                    // 行数上限交给高度约束：放开行数、用实测两行高度卡住，两行恰好放下（不滚），
                    // 第三行往上才在框内滚、才出上下渐隐；输入区不跟着一直长高挤掉消息流
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1),
                    scrollState = scroll,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = twoLineHeight + FathomSpace.xxs),
                )
            }
        }
        Spacer(Modifier.width(FathomSpace.md))
        if (busy) {
            FathomButton("打断", onClick = onStop, tone = FathomButtonTone.Danger)
        } else {
            FathomButton("发送", onClick = onSend, tone = FathomButtonTone.Primary)
        }
    }
}
