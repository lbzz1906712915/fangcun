package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.unit.dp

/**
 * 文末数据块：文档正文之外、由调用方现算的那部分内容（调用量、最近一次这类会变的数据）。
 *
 * 为什么单独成型：文档正文一律是静态 md（改内容不重装 App），但「累计调用」「近 7 天」这些
 * 数字每次调用都会变，写进 md 等于每次请求都要重写磁盘、diff 也全是噪音。于是正文走文件、
 * 这部分走接口；两者在页面上是同一篇文章，观感必须一致，所以数据块也由这里渲染，
 * 而不是让页面自己拼 Surface + 圆角。
 */
sealed interface DocBlock {
    val title: String

    /** 键值行：一行一个「名称 + 值」，值可点（如「最近调用记录 → 查看」）。 */
    data class Keys(override val title: String, val rows: List<DocKeyValue>) : DocBlock

    /** 结构化表格：与 md 表格同一套渲染，列多时整块横滑。 */
    data class Table(
        override val title: String,
        val header: List<String>,
        val rows: List<List<String>>,
    ) : DocBlock

    /** 代码块：等宽、可横滑、可长按选字。 */
    data class Code(override val title: String, val code: String) : DocBlock
}

/** 键值行的一项；[onClick] 非空时整行可点，值用强调色，读起来像入口。 */
data class DocKeyValue(val label: String, val value: String, val onClick: (() -> Unit)? = null)

/**
 * 文档正文的通用容器（文档站唯一入口）：静态 md 正文 + 可选标题行 + 可选文末数据块。
 *
 * 用法口径：
 * - 普通文档（开发规范、组件库…）：只给 [markdown]，标题由 md 自己带；
 * - 接口文档：md 是守护生成的静态正文（地址/入参/出参/示例/说明），[header] 放方法徽章、
 *   路径与右侧调用频率（频率会变，不能进 md），[blocks] 放「调用情况」；
 * - [onHeadingOffset] 只回报标题位置，点导航滚动由宿主页自己做，组件不碰滚动状态。
 */
@Composable
fun DocArticle(
    markdown: String,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    blocks: List<DocBlock> = emptyList(),
    onHeadingOffset: ((text: String, y: Int) -> Unit)? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        if (header != null) header()
        MarkdownView(markdown = markdown, onHeadingOffset = onHeadingOffset)
        blocks.forEach { block ->
            Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
                Text(
                    text = block.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = FathomColors.FgSoft,
                    modifier = Modifier.padding(top = FathomSpace.sm),
                )
                when (block) {
                    is DocBlock.Keys -> DocKeyRows(block.rows)
                    is DocBlock.Table -> MdTable(MdBlock.Table(block.header, block.rows))
                    is DocBlock.Code -> MdCodeBlock(block.code)
                }
            }
        }
    }
}

@Composable
private fun DocKeyRows(rows: List<DocKeyValue>) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.PanelDark)
            .padding(vertical = FathomSpace.xs),
    ) {
        rows.forEach { row ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(if (row.onClick == null) Modifier else Modifier.clickable(onClick = row.onClick))
                    .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = row.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.width(96.dp),
                )
                Spacer(Modifier.width(FathomSpace.sm))
                Text(
                    text = row.value,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                    color = if (row.onClick == null) FathomColors.FgSoft else FathomColors.Accent,
                    modifier = Modifier.weight(1f),
                )
                if (row.onClick != null) {
                    Spacer(Modifier.width(FathomSpace.xs))
                    Text("›", style = MaterialTheme.typography.labelSmall, color = FathomColors.Muted)
                }
            }
        }
    }
}
