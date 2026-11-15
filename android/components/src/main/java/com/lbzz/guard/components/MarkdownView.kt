package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 精简 Markdown 渲染（Compose 侧唯一入口）。
 *
 * 只支持文档页真用到的语法：标题 / 段落 / 列表 / 引用 / 代码块 / 表格，行内 `**粗体**`、`` `代码` ``、
 * `[文字](链接)`（只显示文字并染色，不跳转——文档里的 file:// 路径在手机上没有目标）。
 * 不做通用解析器：需要新语法先看文档里有没有，没有就改文档，别让渲染器长成第二个 Markwon。
 */
@Composable
fun MarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
    /**
     * 标题定位回调（2026-11-15）：文档站的左栏导航要「点标题滚到那一段」，
     * 排版时把每个标题在滚动内容里的纵向位置报给调用方（key 是标题原文，与解析出的 block.text 一致）。
     * 只报位置、不做滚动；滚动归宿主页，它自己拿 ScrollState。
     */
    onHeadingOffset: ((text: String, y: Int) -> Unit)? = null,
) {
    val blocks = incrementalBlocks(markdown)
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(GuardSpace.md),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val report = onHeadingOffset
                    Text(
                        text = MdCache.inlineOf(block.text),
                        style = when (block.level) {
                            1 -> MaterialTheme.typography.titleLarge
                            2 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        },
                        color = if (block.level <= 2) GuardColors.White else GuardColors.FgSoft,
                        modifier = Modifier
                            .padding(top = if (block.level == 1) GuardSpace.xs else GuardSpace.sm)
                            .then(
                                if (report == null) Modifier
                                else Modifier.onGloballyPositioned {
                                    report(block.text, it.positionInParent().y.toInt())
                                },
                            ),
                    )
                }

                is MdBlock.Paragraph -> Text(
                    text = MdCache.inlineOf(block.text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = GuardColors.FgSoft,
                )

                is MdBlock.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(GuardSpace.xs)) {
                    block.items.forEach { item ->
                        Row(Modifier.fillMaxWidth()) {
                            Text("·", style = MaterialTheme.typography.bodyMedium, color = GuardColors.MutedDim)
                            Spacer(Modifier.width(GuardSpace.sm))
                            Text(
                                text = MdCache.inlineOf(item),
                                style = MaterialTheme.typography.bodyMedium,
                                color = GuardColors.FgSoft,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                is MdBlock.Quote -> Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(GuardSpace.md),
                ) {
                    Box(
                        Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(GuardColors.Border),
                    )
                    Text(
                        text = MdCache.inlineOf(block.text),
                        style = MaterialTheme.typography.bodySmall,
                        color = GuardColors.Muted,
                        modifier = Modifier.weight(1f),
                    )
                }

                is MdBlock.Code -> MdCodeBlock(block.code)

                is MdBlock.Table -> MdTable(block)
            }
        }
    }
}

/** 代码块：等宽、横向可滑、可长按选字复制。md 正文与数据块共用这一份，不各写一套。 */
@Composable
internal fun MdCodeBlock(code: String) {
    val hScroll = rememberScrollState()
    SelectionContainer {
        Text(
            text = code,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = GuardFonts.Mono),
            color = GuardColors.AccentHi,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(GuardRadius.row))
                .background(GuardColors.PanelDark)
                .horizontalScroll(hScroll)
                .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.md),
        )
    }
}

/** 表格：整块可横滑，列按内容粗估宽度；表头一档灰、正文白，与聊天表格同一套观感。 */
@Composable
internal fun MdTable(table: MdBlock.Table) {
    val scroll = rememberScrollState()
    Box(
        Modifier
            .fillMaxWidth()
            .background(GuardColors.PanelDark, RoundedCornerShape(GuardRadius.row))
            .horizontalScroll(scroll),
    ) {
        Column(Modifier.padding(vertical = GuardSpace.xs)) {
            Row(Modifier.padding(horizontal = GuardSpace.md)) {
                table.header.forEach { cell -> MdCell(cell, header = true) }
            }
            table.rows.forEach { row ->
                Row(Modifier.padding(horizontal = GuardSpace.md)) {
                    row.forEach { cell -> MdCell(cell, header = false) }
                }
            }
        }
    }
}

@Composable
private fun MdCell(text: String, header: Boolean) {
    Text(
        text = MdCache.inlineOf(text),
        style = MaterialTheme.typography.bodySmall,
        color = if (header) GuardColors.Muted else GuardColors.FgSoft,
        modifier = Modifier
            .width(cellWidth(text))
            .padding(horizontal = GuardSpace.sm, vertical = GuardSpace.xs),
    )
}

/** 单元格宽度粗估：中文按 12dp/字、西文按 7dp/字，最短 72dp、最长 260dp，超出换行不撑破表格。 */
private fun cellWidth(cell: String): Dp {
    var total = 0
    for (ch in cell) total += if (ch.code > 127) 12 else 7
    return total.coerceIn(72, 260).dp
}

internal sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Bullets(val items: List<String>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val code: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
}

/**
 * 解析结果缓存：块级只解析一次，行内只拼装一次。
 *
 * 为什么要有：流式回答每 90ms 刷一次正文，每来一条工具行还会让可见项整体重组。
 * 如果每次重组都重跑行内正则，代价与消息长度成正比，长回答就是每帧几十毫秒。
 * 而 Compose 跳过重组的条件是**参数值相等**——只要返回同一个 [AnnotatedString] 实例，
 * 这段文字连测量都不会再做一次。上限按一屏聊天页的规模给，超了按最久未用淘汰。
 * （OpenCode 的做法是"已完成的 part 只渲染一次、只有尾巴变"，这里是同一思路的落地：
 * 已完成段落的产物是稳定实例，只有最后一段是每次新建。）
 */
private object MdCache {
    private const val MAX_INLINE = 240
    private const val MAX_BLOCK = 120

    private val inline = object : LinkedHashMap<String, AnnotatedString>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AnnotatedString>?): Boolean =
            size > MAX_INLINE
    }

    private val blocks = object : LinkedHashMap<String, List<MdBlock>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MdBlock>>?): Boolean =
            size > MAX_BLOCK
    }

    fun inlineOf(text: String): AnnotatedString {
        synchronized(inline) { inline[text] }?.let { return it }
        return inlineMarkdown(text).also { parsed -> synchronized(inline) { inline[text] = parsed } }
    }

    fun blocksOf(markdown: String): List<MdBlock> {
        synchronized(blocks) { blocks[markdown] }?.let { return it }
        return parseMarkdown(markdown).also { parsed -> synchronized(blocks) { blocks[markdown] = parsed } }
    }
}

/**
 * 流式正文的增量解析：把正文切成"已经定型的段落"和"最后一段还在长"，
 * 前者只在真正多出一个段落时才重解析，每次刷新只解析尾巴。
 *
 * 为什么值得：流式回答每 90ms 刷新一次正文，全量重解析的代价随长度线性增长，
 * 长回答（几千字）时 10 次/秒的重解析 + 整列重新测量就是掉帧来源。
 * 切点必须落在"空行且不在 ``` 围栏内"——围栏里的空行不是块边界，切在那里会把
 * 一段代码劈成两半，前后两半各自解析出错。
 */
@Composable
private fun incrementalBlocks(markdown: String): List<MdBlock> = remember(markdown) { blocksFor(markdown) }

/**
 * 切分 + 解析，全程走 [MdCache]：已完成段落只解析一次，只有最后一段随流式重解析。
 * 组合期与后台预热共用这一条路径，缓存键才对得上。
 */
private fun blocksFor(markdown: String): List<MdBlock> {
    val cut = stableCut(markdown)
    val head = MdCache.blocksOf(markdown.substring(0, cut))
    val tail = MdCache.blocksOf(markdown.substring(cut))
    return if (tail.isEmpty()) head else head + tail
}

/**
 * 后台预热：首屏历史是一次性整页出现的，解析留在主线程就是"加载完那一帧卡一下"。
 * 这里只做纯解析、不碰 Compose，调用方放 `Dispatchers.Default`；之后组合期全部命中缓存。
 */
fun prewarmMarkdown(markdown: String) {
    if (markdown.isEmpty()) return
    blocksFor(markdown).forEach { block ->
        when (block) {
            is MdBlock.Heading -> MdCache.inlineOf(block.text)
            is MdBlock.Paragraph -> MdCache.inlineOf(block.text)
            is MdBlock.Bullets -> block.items.forEach { MdCache.inlineOf(it) }
            is MdBlock.Quote -> MdCache.inlineOf(block.text)
            is MdBlock.Code -> Unit
            is MdBlock.Table -> {
                block.header.forEach { MdCache.inlineOf(it) }
                block.rows.forEach { row -> row.forEach { MdCache.inlineOf(it) } }
            }
        }
    }
}

/** 可以安全切开的最后一个位置：空行，且它前面的 ``` 数量是偶数（不在围栏里）。没有就 0。 */
private fun stableCut(markdown: String): Int {
    val fences = ArrayList<Int>(4)
    var at = markdown.indexOf("```")
    while (at >= 0) {
        fences.add(at)
        at = markdown.indexOf("```", at + 3)
    }
    var cut = markdown.lastIndexOf("\n\n")
    while (cut > 0) {
        if (fences.count { it < cut } % 2 == 0) return cut
        cut = markdown.lastIndexOf("\n\n", cut - 1)
    }
    return 0
}

private val TABLE_DIVIDER = Regex("^\\|?[\\s:|-]+\\|?$")

private fun parseMarkdown(src: String): List<MdBlock> {
    val lines = src.replace("\r\n", "\n").split("\n")
    val out = ArrayList<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val trimmed = lines[i].trim()
        when {
            trimmed.isEmpty() -> i++

            trimmed.startsWith("```") -> {
                val buf = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    buf.appendLine(lines[i]); i++
                }
                if (i < lines.size) i++
                out.add(MdBlock.Code(buf.toString().trimEnd()))
            }

            trimmed.startsWith("#") -> {
                val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 3)
                out.add(MdBlock.Heading(level, trimmed.drop(level).trim()))
                i++
            }

            trimmed.startsWith("|") && i + 1 < lines.size && TABLE_DIVIDER.matches(lines[i + 1].trim()) -> {
                val header = splitRow(trimmed)
                i += 2
                val rows = ArrayList<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    rows.add(splitRow(lines[i].trim())); i++
                }
                out.add(MdBlock.Table(header, rows))
            }

            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                val items = ArrayList<String>()
                while (i < lines.size) {
                    val t = lines[i].trim()
                    if (!(t.startsWith("- ") || t.startsWith("* "))) break
                    items.add(t.drop(2).trim()); i++
                }
                out.add(MdBlock.Bullets(items))
            }

            trimmed.startsWith(">") -> {
                val buf = StringBuilder()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    if (buf.isNotEmpty()) buf.append(' ')
                    buf.append(lines[i].trim().removePrefix(">").trim()); i++
                }
                out.add(MdBlock.Quote(buf.toString()))
            }

            else -> {
                val buf = StringBuilder()
                while (i < lines.size) {
                    val t = lines[i].trim()
                    if (t.isEmpty() || t.startsWith("#") || t.startsWith("|") || t.startsWith("```") ||
                        t.startsWith("- ") || t.startsWith("* ") || t.startsWith(">")
                    ) break
                    if (buf.isNotEmpty()) buf.append(' ')
                    buf.append(t); i++
                }
                if (buf.isNotEmpty()) out.add(MdBlock.Paragraph(buf.toString()))
                else i++
            }
        }
    }
    return out
}

private fun splitRow(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

/** 行内语法：`**粗体**`、`` `代码` ``、`[文字](链接)`。 */
private fun inlineMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > 0) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = GuardColors.White)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else { append(text[i]); i++ }
            }

            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > 0) {
                    withStyle(SpanStyle(fontFamily = GuardFonts.Mono, color = GuardColors.AccentHi)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else { append(text[i]); i++ }
            }

            text[i] == '[' -> {
                val mid = text.indexOf("](", i)
                val end = if (mid > 0) text.indexOf(')', mid) else -1
                if (mid > 0 && end > 0) {
                    withStyle(SpanStyle(color = GuardColors.Accent)) { append(text.substring(i + 1, mid)) }
                    i = end + 1
                } else { append(text[i]); i++ }
            }

            else -> { append(text[i]); i++ }
        }
    }
}
