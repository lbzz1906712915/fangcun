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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/**
 * 分段选择：一排等宽的小格，选中项用强调浅底，其余用内嵌底色。
 *
 * 给「主题 跟随 / 浅色 / 深色」这类三选一：格数与文案都由调用方给，组件只负责等高、
 * 等宽、选中态与点按语义，页面不再各写一遍 `weight(1f) + clip + background(if active)`。
 *
 * [label] 默认取 `toString()`；值域是枚举时直接传 `ThemeMode.entries` 即可。
 */
@Composable
fun <T> FathomSegmented(
    items: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: (T) -> String = { it.toString() },
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
    ) {
        items.forEach { item ->
            val active = item == selected
            Text(
                text = label(item),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (active) FathomColors.AccentHi else FathomColors.FgSoft,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(if (active) FathomColors.AccentSoft else FathomColors.CardInner)
                    .clickable(role = Role.Tab) { onSelect(item) }
                    .padding(vertical = FathomSpace.sm),
            )
        }
    }
}
