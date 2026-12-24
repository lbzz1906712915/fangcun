package com.lbzz.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.browser.data.DownloadTask
import com.lbzz.browser.data.H5Apps
import com.lbzz.browser.data.PhoneDownload
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.FathomBarIndeterminate
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics

/**
 * 下载列表的公共零件：主页「下载」折叠框与下载管理页共用一套行、选择态与删除确认。
 *
 * 文件已经落在这台手机的「下载」目录（[com.lbzz.browser.data.PhoneDownloads]），
 * 所以这里的动作只有三个：点开（交给系统按类型打开）、长按进多选、删除（连文件一起删）。
 */

/** 行外观：未选中时点开文件；选择态下点一下切换勾选，长按进选择态。 */
@Composable
fun DownloadRow(
    item: PhoneDownload,
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val view = LocalView.current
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
        Box(
            Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(FathomRadius.row))
                .background(FathomColors.PanelDark),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = item.name.trim().take(1).ifBlank { "文" },
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.FgSoft,
            )
        }
        Column(Modifier.weight(1f).padding(start = FathomSpace.md)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    if (item.bytes > 0) append(H5Apps.fmtBytes(item.bytes)) else append("已存到手机")
                    if (item.createdAt.isNotBlank()) {
                        if (isNotEmpty()) append(" · ")
                        append(item.createdAt)
                    }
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

/**
 * 正在下载的一行：和已下完的行同一套外观，只是右侧换成进度。
 * 平时点一下暂停、再点一下继续；长按进多选，多选态里点一下切换勾选，和已下完的行一样可选中删除。
 * 总量未知（对方没报 Content-Length）时画不定量进度条，只报已下体积。
 */
@Composable
fun DownloadProgressRow(
    item: DownloadTask,
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val view = LocalView.current
    val fraction = if (item.total > 0) (item.read.toFloat() / item.total).coerceIn(0f, 1f) else null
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
        Box(
            Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(FathomRadius.row))
                .background(FathomColors.PanelDark),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = item.name.trim().take(1).ifBlank { "文" },
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.FgSoft,
            )
        }
        Column(Modifier.weight(1f).padding(start = FathomSpace.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (fraction != null) {
                    Text(
                        text = "${(fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = FathomColors.Accent,
                        maxLines = 1,
                        modifier = Modifier.padding(start = FathomSpace.sm),
                    )
                }
            }
            if (fraction != null) {
                FathomBar(
                    progress = fraction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = FathomSpace.xs)
                        // 暂停的下载整条压暗：进度没在走，不该和正在下的一个亮度
                        .alpha(if (item.paused) 0.45f else 1f),
                    thickness = 3.dp,
                )
            } else if (!item.paused) {
                FathomBarIndeterminate(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = FathomSpace.xs),
                    thickness = 3.dp,
                )
            }
            Text(
                text = when {
                    item.paused -> "${H5Apps.fmtBytes(item.read)} · 已暂停，点一下继续"
                    item.total > 0 ->
                        "${H5Apps.fmtBytes(item.read)} / ${H5Apps.fmtBytes(item.total)} · 正在下载，点一下暂停"
                    else -> "已下载 ${H5Apps.fmtBytes(item.read)} · 正在下载，点一下暂停"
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

/** 选择条：数量 + 全选 + 删除 + 取消；主页折叠框与下载页位置不同，样式同一份。 */
@Composable
fun DownloadSelectBar(
    count: Int,
    allSelected: Boolean,
    busy: Boolean,
    onSelectAll: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.PanelDark)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "已选 $count 项",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = FathomColors.FgSoft,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        FathomButton(
            text = if (allSelected) "取消全选" else "全选",
            onClick = onSelectAll,
            tone = FathomButtonTone.Ghost,
            size = FathomButtonSize.Small,
            modifier = Modifier.padding(end = FathomSpace.sm),
        )
        FathomButton(
            text = "取消",
            onClick = onCancel,
            tone = FathomButtonTone.Ghost,
            size = FathomButtonSize.Small,
            modifier = Modifier.padding(end = FathomSpace.sm),
        )
        FathomButton(
            text = if (busy) "删除中" else "删除",
            onClick = onDelete,
            tone = FathomButtonTone.Danger,
            size = FathomButtonSize.Small,
            enabled = !busy,
        )
    }
}

/** 删除确认：正在下的会取消并清掉半截文件，已下完的连手机里的文件一起删。 */
@Composable
fun DownloadDeleteDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    FathomDialog(
        onDismiss = onDismiss,
        title = if (count == 1) "删除这一项？" else "删除这 $count 项？",
        message = "正在下载的会取消并清掉半截文件；已下完的手机「下载」目录里的文件会一起删掉，不能恢复。",
        confirm = FathomDialogAction("删除", tone = FathomButtonTone.Danger, onClick = onConfirm),
        cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent, onClick = onDismiss),
    )
}

/** 勾选方块（与方寸文件页同一观感：18dp、选中填强调色加对勾）。 */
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

/** 一行小字：列表为空/出错时的说明，主页折叠框里用（下载页走 [SubPageHint]）。 */
@Composable
fun DownloadHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = FathomColors.MutedDim,
        modifier = Modifier.padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
    )
}

/** 折叠框标题右侧的窄提示（下载中这类临时状态）。 */
@Composable
fun DownloadInlineStatus(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = FathomColors.Accent,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
