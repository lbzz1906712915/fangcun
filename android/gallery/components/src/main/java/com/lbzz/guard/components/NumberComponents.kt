package com.lbzz.guard.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign

/**
 * 数字过渡（对标 OpenCode App 的读数切换）：数值变化不是硬切，
 * 旧值沿数值方向滑出并淡掉，新值从反方向顶上来。
 *
 * **只滚数字本身**：像「已使用 7 个工具」「余额 ¥12.34」这种带前后文的读数，
 * 把固定文字放 [prefix] / [suffix]，滚动的只有数字那一截（2026-11-14 用户定）。
 * 整串一起滚会连前后文一起晃，读起来像整行在跳。
 *
 * 只有"离散跳变"的读数该用它：余额、内存/CPU 占用、运行计数、额度用量。
 * 连续在变的量（倒计时秒数、进度条填充）不要套，那本来就在动，再叠一层只剩模糊。
 *
 * 方向按数值判定：变大向下滚（新值从下方进），变小向上滚；非数字文本（「--」「读取中…」）
 * 一律按"新内容从下方进"处理。时长取 [FathomDuration.fade]，和全局淡入同档，不做慢动作。
 */
@Composable
fun AnimatedNumber(
    value: String,
    modifier: Modifier = Modifier,
    prefix: String = "",
    suffix: String = "",
    style: TextStyle = MaterialTheme.typography.titleSmall,
    color: Color = FathomColors.White,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (prefix.isNotEmpty()) {
            Text(text = prefix, style = style, color = color, maxLines = maxLines)
        }
        AnimatedContent(
            targetState = value,
            transitionSpec = {
                val rising = isRising(initialState, targetState)
                val spec = tween<Float>(FathomDuration.fade)
                val offset = tween<androidx.compose.ui.unit.IntOffset>(FathomDuration.fade)
                (
                    slideInVertically(offset) { height -> if (rising) height else -height } +
                        fadeIn(spec)
                    ) togetherWith (
                    slideOutVertically(offset) { height -> if (rising) -height else height } +
                        fadeOut(spec)
                    )
            },
            contentAlignment = androidx.compose.ui.Alignment.CenterStart,
            label = "AnimatedNumber",
        ) { text ->
            Text(
                text = text,
                style = style,
                color = color,
                maxLines = maxLines,
                textAlign = textAlign,
            )
        }
        if (suffix.isNotEmpty()) {
            Text(text = suffix, style = style, color = color, maxLines = maxLines)
        }
    }
}

/** 新值是否比旧值大：只比数字部分，单位、货币符号、千分位不参与。两串里有一串不是数就按"变大"处理。 */
private fun isRising(from: String, to: String): Boolean {
    val a = from.filter { it.isDigit() || it == '.' }.toDoubleOrNull() ?: return true
    val b = to.filter { it.isDigit() || it == '.' }.toDoubleOrNull() ?: return true
    return b >= a
}
