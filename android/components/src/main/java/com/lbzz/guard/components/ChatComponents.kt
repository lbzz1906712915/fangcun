package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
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

/** 一条对话内容：mine=true 走实底气泡，false 平铺正文。 */
@Composable
fun MessageBubble(text: String, mine: Boolean, modifier: Modifier = Modifier) {
    if (!mine) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = GuardColors.FgSoft,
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
                    .background(GuardColors.Card, RoundedCornerShape(GuardRadius.card))
                    .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.md),
            ) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = GuardColors.White)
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
        modifier.fillMaxWidth().padding(vertical = GuardSpace.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (running) {
            WorkingOrb(Modifier.size(GuardSpace.xl), running = true)
        } else {
            Box(
                Modifier
                    .size(GuardSpace.sm)
                    .background(
                        if (error) GuardColors.Red else GuardColors.MutedDim,
                        RoundedCornerShape(GuardRadius.full),
                    ),
            )
        }
        Spacer(Modifier.width(GuardSpace.md))
        Text(
            if (detail.isBlank()) title else "$title · $detail",
            style = MaterialTheme.typography.bodySmall,
            color = if (error) GuardColors.Red else GuardColors.Muted,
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
        color = GuardColors.MutedDim,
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
    Row(
        modifier.fillMaxWidth().padding(horizontal = GuardSpace.pageEdge, vertical = GuardSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .background(GuardColors.Card, RoundedCornerShape(GuardRadius.pill))
                .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.lg),
        ) {
            if (text.isEmpty()) {
                Text(
                    placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = GuardColors.MutedDim,
                )
            }
            BasicTextField(
                value = text,
                onValueChange = onText,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = GuardColors.White),
                cursorBrush = SolidColor(GuardColors.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.width(GuardSpace.md))
        if (busy) {
            PillButton("打断", onClick = onStop, tone = PillTone.Danger)
        } else {
            PillButton("发送", onClick = onSend, tone = PillTone.Primary)
        }
    }
}
