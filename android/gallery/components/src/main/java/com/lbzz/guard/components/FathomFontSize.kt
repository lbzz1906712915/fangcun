package com.lbzz.guard.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 字号四档（全 App 同一套刻度）：小 90% / 标准 100% / 大 115% / 特大 130%。
 *
 * 刻度只有这一份：方寸、浏览器、组件库文档 App 都从这里取，页面不许各写一套百分比。
 * 四档与组件库文档 App 原有的字体档位一致（2026-11-17 用户要求几个 App 保持对齐）。
 */
object FathomFontScale {
    data class Step(val label: String, val scale: Float)

    val steps = listOf(
        Step("小", 0.9f),
        Step("标准", 1f),
        Step("大", 1.15f),
        Step("特大", 1.3f),
    )

    val min: Float get() = steps.first().scale
    val max: Float get() = steps.last().scale

    /** 离得最近的一档下标：老版本存过 113% 这类连续值，读回来也能落到某一档上。 */
    fun nearestIndex(value: Float): Int =
        steps.indices.minByOrNull { abs(steps[it].scale - value) } ?: 0

    /** 离得最近的一档倍率。 */
    fun quantize(value: Float): Float = steps[nearestIndex(value)].scale
}

/**
 * 字体大小一行：标题 + 当前百分比 + 四档滑条 + 四档文字标签。
 *
 * 拖的时候只动预览（百分比与标签高亮跟着走），松手才 [onCommit]——
 * 字号是资源级配置，边拖边重建 Activity 会把手势打断。
 */
@Composable
fun FathomFontSizeRow(
    value: Float,
    onCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "字体大小",
) {
    var index by remember(value) { mutableIntStateOf(FathomFontScale.nearestIndex(value)) }
    val last = FathomFontScale.steps.lastIndex
    val current = FathomFontScale.steps[index]

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${(current.scale * 100).roundToInt()}%",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.AccentHi,
            )
        }
        FathomSlider(
            value = index.toFloat(),
            onValueChange = { index = it.roundToInt().coerceIn(0, last) },
            valueRange = 0f..last.toFloat(),
            steps = last - 1,
            onValueChangeFinished = { onCommit(FathomFontScale.steps[index].scale) },
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = FathomSpace.xs),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            FathomFontScale.steps.forEachIndexed { i, step ->
                Text(
                    text = step.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (i == index) FathomColors.AccentHi else FathomColors.MutedDim,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
