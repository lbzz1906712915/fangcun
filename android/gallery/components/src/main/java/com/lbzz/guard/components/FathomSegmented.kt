package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/**
 * 分段选择：一排等宽的小格，选中项用强调浅底，其余用内嵌底色。
 *
 * 给「主题 跟随 / 浅色 / 深色」这类三选一：格数与文案都由调用方给，组件只负责等高、
 * 等宽、选中态与点按语义，页面不再各写一遍 `weight(1f) + clip + background(if active)`。
 *
 * [label] 默认取 `toString()`；值域是枚举时直接传 `ThemeMode.entries` 即可。
 *
 * [track] 给了就整排铺一层胶囊底（未选中格不再铺实底、底面由这层透上来），
 * 用来跟同一块区域里的输入框/卡片用同一种半透底，不做成玻璃。
 */
@Composable
fun <T> FathomSegmented(
    items: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: (T) -> String = { it.toString() },
    track: Color? = null,
    compact: Boolean = false,
    enabled: (T) -> Boolean = { true },
    /** 选项字号档：null 用组件默认档；宿主字号整体放大时传自己的档。 */
    labelStyle: TextStyle? = null,
) {
    // 玻璃面板里不铺不透明轨道/格子底，只留选中项的强调浅底。
    val insideGlass = LocalFathomInsideGlass.current
    val showTrack = track != null && !insideGlass
    val cells: @Composable (Modifier) -> Unit = { rowModifier ->
        Row(
            rowModifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(if (compact) FathomSpace.xxs else FathomSpace.sm),
        ) {
            items.forEach { item ->
                val active = item == selected
                val usable = enabled(item)
                Text(
                    text = label(item),
                    style = (labelStyle ?: MaterialTheme.typography.labelMedium)
                        .copy(fontWeight = FontWeight.SemiBold),
                    color = when {
                        !usable -> FathomColors.MutedDim
                        active -> FathomColors.AccentHi
                        else -> FathomColors.FgSoft
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(if (showTrack) FathomRadius.pill else FathomRadius.row))
                        .background(
                            when {
                                active && usable -> FathomColors.AccentSoft
                                // 整排已经有底，或在玻璃面板里：未选中的格子不再铺实底
                                showTrack || insideGlass -> Color.Transparent
                                else -> FathomColors.CardInner
                            }
                        )
                        .clickable(enabled = usable, role = Role.Tab) { onSelect(item) }
                        .padding(vertical = if (compact) FathomSpace.xs else FathomSpace.sm),
                )
            }
        }
    }
    if (showTrack) {
        Row(
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(FathomRadius.pill))
                .background(track)
                .padding(FathomSpace.xxs),
        ) {
            cells(Modifier)
        }
    } else {
        cells(modifier)
    }
}
