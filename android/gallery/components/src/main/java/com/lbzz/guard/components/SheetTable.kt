package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 表格文件预览：CSV/TSV/XLSX 由守护解析成表头 + 行，端上只负责画。
 *
 * 观感跟 Markdown 表格一套：列宽按内容估算、格线画在整行上、整块横滑。
 * 区别是文件里的表可能上百行，所以正文走 [LazyColumn] 竖向滚，**表头固定在顶上**
 * 不跟着滚——一列一列对着看，才认得出这一列是什么。
 *
 * 调用方要给一个**高度有界**的容器（外层 `weight(1f)` 或固定高度）：
 * 横向滚动组件自己管，外层不要再包 horizontalScroll；竖向只有正文在滚。
 */
@Composable
fun SheetTable(
    header: List<String>,
    rows: List<List<String>>,
    modifier: Modifier = Modifier,
    emptyText: String = "这张表没有内容",
) {
    if (header.isEmpty() && rows.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        }
        return
    }

    val widths = remember(header, rows) { sheetColumnWidths(header, rows) }
    val total = remember(widths) { widths.fold(0.dp) { sum, width -> sum + width } }
    val shape = RoundedCornerShape(FathomRadius.row)

    Column(
        modifier
            .fillMaxSize()
            .clip(shape)
            .background(FathomColors.PanelDark)
            .border(1.dp, FathomColors.Border, shape)
            .horizontalScroll(rememberScrollState()),
    ) {
        // 表头跟着横滑一起走，竖滑不动：条目多的时候继续看得见列名
        SheetRow(header, widths, total, header = true, last = rows.isEmpty())
        LazyColumn(Modifier.width(total).weight(1f), state = rememberLazyListState()) {
            itemsIndexed(rows) { index, row ->
                SheetRow(row, widths, total, header = false, last = index == rows.lastIndex)
            }
        }
    }
}

@Composable
private fun SheetRow(
    cells: List<String>,
    widths: List<Dp>,
    total: Dp,
    header: Boolean,
    last: Boolean,
) {
    // 格线画在整行容器上（和 Markdown 表格同一做法）：格子内容换行时同一行各格高度不等，
    // 线跟着格子走会一段高一段低、竖线断在格子底边，表格看着就散了。
    val line = FathomColors.Border
    Row(
        Modifier
            .width(total)
            .then(if (header) Modifier.background(FathomColors.CardInner) else Modifier)
            .drawBehind {
                val stroke = 1.dp.toPx()
                val half = stroke / 2
                var x = 0f
                widths.forEachIndexed { index, width ->
                    x += width.toPx()
                    if (index < widths.lastIndex) {
                        drawLine(line, Offset(x - half, 0f), Offset(x - half, size.height), stroke)
                    }
                }
                if (!last) {
                    drawLine(line, Offset(0f, size.height - half), Offset(size.width, size.height - half), stroke)
                }
            },
    ) {
        widths.forEachIndexed { index, width ->
            Text(
                text = cells.getOrNull(index).orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = if (header) FathomColors.Muted else FathomColors.FgSoft,
                // 长文本在格里换行，最多 6 行；再长就省略——表格不该被一格撑成一条长卷轴
                maxLines = if (header) 2 else 6,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .width(width)
                    .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
            )
        }
    }
}

/** 每列宽度：表头与该列所有格子取最大估计宽度，上下限跟 [sheetCellWidth] 一致。 */
private fun sheetColumnWidths(header: List<String>, rows: List<List<String>>): List<Dp> {
    val columns = maxOf(header.size, rows.maxOfOrNull { it.size } ?: 0)
    return (0 until columns).map { index ->
        var widest = header.getOrNull(index)?.let { sheetCellWidth(it) } ?: 0.dp
        for (row in rows) {
            val width = sheetCellWidth(row.getOrNull(index).orEmpty())
            if (width > widest) widest = width
        }
        // 全空列也给一个能点选的宽度，否则那一列画出来是一条缝
        if (widest == 0.dp) 72.dp else widest
    }
}

/** 单元格宽度粗估：中文 13dp/字、西文 7dp/字，最短 72dp、最长 240dp，超宽换行不撑破表格。 */
private fun sheetCellWidth(cell: String): Dp {
    var total = 0
    for (ch in cell) total += if (ch.code > 127) 13 else 7
    return (total.dp + FathomSpace.sm * 2).coerceIn(72.dp, 240.dp)
}
