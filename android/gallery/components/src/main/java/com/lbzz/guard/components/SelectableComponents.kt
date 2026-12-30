package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 可选择行：列表进入多选态后逐行勾选的外壳。
 * 点一下进选择态后切勾选，长按进选择态；选中底色与触觉调用只留这一份。
 */
@Composable
fun SelectableRow(
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val view = LocalView.current
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(if (checked) FathomColors.Track else FathomColors.Card)
            .combinedClickable(
                onClick = {
                    Haptics.tap(view)
                    onClick()
                },
                onLongClick = {
                    Haptics.longPress(view)
                    onLongClick()
                },
            )
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm + FathomSpace.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            CheckMark(checked)
            Spacer(Modifier.width(FathomSpace.md))
        }
        content()
    }
}

/** 勾选方块：18dp，选中填强调色加对勾。 */
@Composable
fun CheckMark(checked: Boolean) {
    Box(
        Modifier
            .size(18.dp)
            .clip(RoundedCornerShape(FathomSpace.xs))
            .background(if (checked) FathomColors.Accent else FathomColors.Track)
            .semantics { contentDescription = if (checked) "已选中" else "未选中" },
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Text(
                text = "✓",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = FathomColors.AccentInk,
            )
        }
    }
}
