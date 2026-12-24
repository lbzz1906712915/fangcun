package com.lbzz.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.browser.data.BrowserHistory
import com.lbzz.browser.data.HistoryEntry
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics

/**
 * 首页「历史」栏的一行：点一下回到那一页，长按进多选。
 *
 * 标题优先、网址垫底——网页很多没标题，那就退回显示域名，不把整条长网址铺满一行。
 */
@Composable
fun HistoryRow(
    item: HistoryEntry,
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val view = LocalView.current
    val host = runCatching { java.net.URL(item.url).host.removePrefix("www.") }.getOrNull()
        ?: item.url
    Row(
        Modifier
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
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title.ifBlank { host },
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (item.title.isBlank()) {
                    BrowserHistory.fmtAgo(item.visitedAt)
                } else {
                    "$host · ${BrowserHistory.fmtAgo(item.visitedAt)}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = FathomSpace.xxs),
            )
        }
    }
}

/** 历史删除确认：说清只清首页记录，不碰网页与书签。 */
@Composable
fun HistoryDeleteDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    FathomDialog(
        onDismiss = onDismiss,
        title = if (count == 1) "删掉这条记录？" else "删掉这 $count 条记录？",
        message = "只清首页的历史列表，网页和书签不受影响。",
        confirm = FathomDialogAction("删除", tone = FathomButtonTone.Danger, onClick = onConfirm),
        cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent, onClick = onDismiss),
    )
}
