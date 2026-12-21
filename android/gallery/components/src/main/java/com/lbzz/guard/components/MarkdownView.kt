package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.lbzz.guard.components.gallery.FathomSamples
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 精简 Markdown 渲染（Compose 侧唯一入口）。
 *
 * 只支持文档页真用到的语法：标题 / 段落 / 列表 / 引用 / 代码块 / 表格，行内 `**粗体**`、`` `代码` ``、
 * `[文字](链接)`、裸写的 `https://…` / `file:///…` / `~/…`，以及裸写的十六进制 `#83C9F4`（配色表要直接看见颜色，不是读一串编码）。链接染色；宿主传了 [onLink] 就能点（聊天页与阅读页传法见各自调用处），
 * 不传则只显示文字——渲染器不认识"文件在哪里"，落点归宿主。
 * 不做通用解析器：需要新语法先看文档里有没有，没有就改文档，别让渲染器长成第二个 Markwon。
 */
@Composable
fun MarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
    /**
     * 链接点击回调：参数是链接原文（`file:///…`、`https://…`、接口路径都可能是）。
     * 为空时链接不可点，与文档页里"只是引用文字"的用法一致。
     */
    onLink: ((String) -> Unit)? = null,
    /**
     * 标题定位回调：文档页的导航栏要「点标题滚到那一段」，
     * 排版时把每个标题在滚动内容里的纵向位置报给调用方（key 是标题原文，与解析出的 block.text 一致）。
     * 只报位置、不做滚动；滚动归宿主页，它自己拿 ScrollState。
     */
    onHeadingOffset: ((text: String, y: Int) -> Unit)? = null,
) {
    val blocks = incrementalBlocks(markdown)
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
    ) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is MdBlock.Heading -> {
                    val report = onHeadingOffset
                    MdText(
                        markdown = block.text,
                        // 三级标题一律半粗：md 标题本身就是分段，字重比字号更能拉开层次
                        style = when (block.level) {
                            1 -> MaterialTheme.typography.titleLarge
                            2 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        }.copy(fontWeight = FontWeight.SemiBold),
                        color = if (block.level <= 2) FathomColors.White else FathomColors.FgSoft,
                        onLink = onLink,
                        modifier = Modifier
                            // 段前留白按层级分档，首块不留（页头已经给过标题到正文的间距）
                            .padding(
                                top = when {
                                    index == 0 -> 0.dp
                                    block.level == 1 -> FathomSpace.xl
                                    else -> FathomSpace.lg
                                },
                            )
                            .then(
                                if (report == null) Modifier
                                else Modifier.onGloballyPositioned {
                                    report(block.text, it.positionInParent().y.toInt())
                                },
                            ),
                    )
                }

                is MdBlock.Paragraph -> MdText(
                    markdown = block.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.FgSoft,
                    onLink = onLink,
                )

                is MdBlock.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
                    block.items.forEach { item ->
                        Row(Modifier.fillMaxWidth()) {
                            Text("·", style = MaterialTheme.typography.bodyMedium, color = FathomColors.MutedDim)
                            Spacer(Modifier.width(FathomSpace.sm))
                            MdText(
                                markdown = item,
                                style = MaterialTheme.typography.bodyMedium,
                                color = FathomColors.FgSoft,
                                onLink = onLink,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                is MdBlock.Quote -> Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
                ) {
                    Box(
                        Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(FathomColors.Border),
                    )
                    MdText(
                        markdown = block.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Muted,
                        onLink = onLink,
                        modifier = Modifier.weight(1f),
                    )
                }

                is MdBlock.Code -> MdCodeBlock(block.code)

                is MdBlock.Table -> MdTable(block)

                is MdBlock.Sample -> {
                    val sample = FathomSamples[block.key]
                    if (sample != null) sample()
                    else Text(
                        text = "@@${block.key}",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Muted,
                    )
                }
            }
        }
    }
}

/**
 * 一段行内正文：宿主给了 [onLink] 就把链接挂成可点，否则就是普通 [Text]。
 *
 * 可点版本是从缓存好的 [MdInline] 拷一份再补 LinkAnnotation——不重跑行内解析，
 * 流式正文每帧只多一次线性拷贝。链接外观沿用原来的强调色，不另加下划线（与桌面端一致）。
 */
@Composable
private fun MdText(
    markdown: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    onLink: ((String) -> Unit)? = null,
) {
    val parsed = MdCache.inlineOf(markdown)
    // 主题是渲染输入的一部分：同一段正文在浅色/深色下的强调色不同，而缓存里只有结构。
    // 键带上当前档，切主题后重新叠色；正文没变、主题没变时仍是同一个实例，照样跳过测量。
    val mode = FathomThemeState.mode
    val shown = remember(parsed, onLink, mode) {
        val boldColor = FathomColors.White
        val codeColor = FathomColors.AccentHi
        val linkStyle = TextLinkStyles(style = SpanStyle(color = FathomColors.Accent))
        AnnotatedString.Builder(parsed.text).apply {
            parsed.boldRanges.forEach { range ->
                if (!range.isEmpty()) addStyle(SpanStyle(color = boldColor), range.first, range.last + 1)
            }
            parsed.codeRanges.forEach { range ->
                if (!range.isEmpty()) addStyle(SpanStyle(color = codeColor), range.first, range.last + 1)
            }
            if (onLink != null) {
                parsed.links.forEach { link ->
                    addLink(
                        LinkAnnotation.Clickable(
                            tag = link.url,
                            styles = linkStyle,
                            linkInteractionListener = LinkInteractionListener { onLink(link.url) },
                        ),
                        link.start,
                        link.end,
                    )
                }
            }
        }.toAnnotatedString()
    }
    if (parsed.swatches.isEmpty()) {
        Text(text = shown, style = style, color = color, modifier = modifier)
        return
    }
    Text(
        text = shown,
        style = style,
        color = color,
        modifier = modifier,
        inlineContent = remember(parsed) {
            buildMap {
                parsed.swatches.forEachIndexed { i, hex -> put("sw$i", swatchContent(hex)) }
            }
        },
    )
}

/** 色块占位：14sp 见方、圆角、细边——浅色底上也要看得出边界。 */
private fun swatchContent(hex: String): InlineTextContent = InlineTextContent(
    Placeholder(width = 14.sp, height = 14.sp, placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter),
) { SwatchDot(Color(0xFF000000L or hex.toLong(16))) }

@Composable
private fun SwatchDot(color: Color) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(vertical = 1.5.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(color)
            .border(1.dp, FathomColors.Border, RoundedCornerShape(3.dp)),
    )
}

/** 代码块：等宽、横向可滑、可长按选字复制。md 正文与数据块共用这一份，不各写一套。 */
@Composable
internal fun MdCodeBlock(code: String) {
    val hScroll = rememberScrollState()
    SelectionContainer {
        Text(
            text = code,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.AccentHi,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(FathomRadius.row))
                .background(FathomColors.PanelDark)
                .horizontalScroll(hScroll)
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        )
    }
}

/** 表格：整块可横滑，列按内容粗估宽度；表头一档灰、正文白，与聊天表格同一套观感。 */
@Composable
internal fun MdTable(table: MdBlock.Table) {
    val scroll = rememberScrollState()
    val widths = remember(table) { columnWidths(table) }
    val shape = RoundedCornerShape(FathomRadius.row)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(FathomColors.PanelDark)
            .border(1.dp, FathomColors.Border, shape)
            .horizontalScroll(scroll),
    ) {
        Column {
            // 列宽取这一列所有单元格的最大值：同一列各行列宽一致，表格才成格
            MdRow(table.header, widths, header = true, last = table.rows.isEmpty())
            table.rows.forEachIndexed { index, row ->
                MdRow(row, widths, header = false, last = index == table.rows.lastIndex)
            }
        }
    }
}

@Composable
private fun MdRow(cells: List<String>, widths: List<Dp>, header: Boolean, last: Boolean) {
    // 格线画在整行容器上，不画在单元格上：格子里内容换行时同一行各格高度不等，
    // 线跟着格子走就会一段高一段低、竖线断在格子底边——表格看起来就散了。
    // 画在行上按行高拉通，竖线位置由列宽累加得到，行高再由最高的那格决定。
    val line = FathomColors.Border
    Row(
        Modifier.drawBehind {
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
            MdCell(text = cells.getOrNull(index).orEmpty(), width = width, header = header)
        }
    }
}

@Composable
private fun MdCell(text: String, width: Dp, header: Boolean) {
    // 单元格也走同一条行内渲染：配色表的格子要出真色块，不是一行十六进制文字。
    // 宽度定死、行内换行；内容短于同行最高格时顶部对齐，格线由所在行统一画。
    MdText(
        markdown = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (header) FathomColors.Muted else FathomColors.FgSoft,
        modifier = Modifier
            .width(width)
            .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
    )
}

/** 每列宽度：表头与各行的同一列取最大估计宽度（上下限与 [cellWidth] 一致）。 */
private fun columnWidths(table: MdBlock.Table): List<Dp> {
    val columns = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
    return (0 until columns).map { index ->
        val cells = buildList {
            table.header.getOrNull(index)?.let { add(it) }
            table.rows.forEach { row -> row.getOrNull(index)?.let { add(it) } }
        }
        cells.maxOfOrNull { cellWidth(it) } ?: 72.dp
    }
}

/** 单元格宽度粗估：中文按 12dp/字、西文按 7dp/字，最短 72dp、最长 260dp，超出换行不撑破表格。 */
private fun cellWidth(cell: String): Dp {
    var total = 0
    // 汉字按 13dp、西文按 7dp 估宽，再留两侧内边距：估窄了正文就会在格子里挤成细条。
    for (ch in cell.replace(SWATCH_TOKEN, "  ")) total += if (ch.code > 127) 13 else 7
    return (total.dp + FathomSpace.sm * 2).coerceIn(72.dp, 280.dp)
}

internal sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Bullets(val items: List<String>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val code: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock

    /** 一行 `@@组件名`：就地摆一个真组件样品，文档里因此能直接看见 UI。 */
    data class Sample(val key: String) : MdBlock
}

/**
 * 行内解析结果：拼好的正文 + 其中哪些区间是链接（区间按 [text] 的下标算，渲染时直接挂 LinkAnnotation）。
 *
 * **解析期不上颜色**（只带字重、等宽这类主题无关的属性）：这份结果进的是进程级缓存，
 * 一旦把颜色烤进去，切主题后缓存不失效，浅色档的近黑粗体就会留在深色底上（2026-11-25 用户报
 * 「DeepSeek V4 Pro / Qwen3.8-Flash 这几个字深色下看不清」）。颜色由 [MdText] 按当前主题补。
 */
internal class MdInline(
    val text: AnnotatedString,
    val links: List<MdLink>,
    /** 粗体区间：解析期只给字重，颜色（强调白/墨）渲染期按主题补。 */
    val boldRanges: List<IntRange> = emptyList(),
    /** 行内代码区间：解析期只给等宽字体，颜色（AccentHi）渲染期按主题补。 */
    val codeRanges: List<IntRange> = emptyList(),
    /** 正文里的色块，按出现顺序排：第 i 个占位符 id 是 `sw{i}`，值是不带 `#` 的六位十六进制。 */
    val swatches: List<String> = emptyList(),
)

/** 一个可点区间：`[文字](链接)` 里的「文字」在正文中的范围，以及它的目标。 */
internal class MdLink(val url: String, val start: Int, val end: Int)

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

    private val inline = object : LinkedHashMap<String, MdInline>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MdInline>?): Boolean =
            size > MAX_INLINE
    }

    private val blocks = object : LinkedHashMap<String, List<MdBlock>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MdBlock>>?): Boolean =
            size > MAX_BLOCK
    }

    fun inlineOf(text: String): MdInline {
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
            is MdBlock.Sample -> Unit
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

            trimmed.startsWith(SAMPLE_PREFIX) -> {
                out.add(MdBlock.Sample(trimmed.removePrefix(SAMPLE_PREFIX).trim()))
                i++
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
                        t.startsWith("- ") || t.startsWith("* ") || t.startsWith(">") ||
                        t.startsWith(SAMPLE_PREFIX)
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

/** 行内语法：`**粗体**`、`` `代码` ``、`[文字](链接)`、裸写的网址/路径、裸 `#RRGGBB` 色块；链接的区间记下来给点击用。 */
private fun inlineMarkdown(text: String): MdInline {
    val links = ArrayList<MdLink>(2)
    val swatches = ArrayList<String>(2)
    val boldRanges = ArrayList<IntRange>(2)
    val codeRanges = ArrayList<IntRange>(2)
    val built = buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("**", i) -> {
                    val end = text.indexOf("**", i + 2)
                    if (end > 0) {
                        val start = length
                        // 只上字重：颜色（强调白/墨）由渲染期按主题补，不许烤进缓存
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                            append(text.substring(i + 2, end))
                        }
                        boldRanges.add(start until length)
                        i = end + 2
                    } else { append(text[i]); i++ }
                }

                text[i] == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > 0) {
                        val code = text.substring(i + 1, end)
                        val start = length
                        // 同上：只给等宽，颜色渲染期按主题补
                        withStyle(SpanStyle(fontFamily = FathomFonts.Mono)) {
                            append(code)
                        }
                        codeRanges.add(start until length)
                        // 反引号里的绝对路径/网址也当链接：回答里常把产物写成 `~/Project/output/x.md`，
                        // 用户点它就是"打开这份文件"，和 Markdown 链接同一个落点。
                        if (looksLikeLink(code)) {
                            links.add(MdLink(code, start, start + code.length))
                        }
                        i = end + 1
                    } else { append(text[i]); i++ }
                }

                bareTargetAt(text, i) != null -> {
                    // 裸写的链接（https://… / file:///… / ~/… / /Users/…）：没有 Markdown 语法也要能点
                    val target = bareTargetAt(text, i)!!
                    val start = length
                    append(target)
                    links.add(MdLink(target, start, start + target.length))
                    i += target.length
                }

                swatchHexAt(text, i) != null -> {
                    swatches.add(swatchHexAt(text, i)!!)
                    appendInlineContent(id = "sw${swatches.size - 1}", alternateText = "■")
                    i += 7
                }

                text[i] == '[' -> {
                    val mid = text.indexOf("](", i)
                    val end = if (mid > 0) text.indexOf(')', mid) else -1
                    if (mid > 0 && end > 0) {
                        val label = text.substring(i + 1, mid)
                        val url = text.substring(mid + 2, end).trim()
                        val start = length
                        append(label)
                        if (url.isNotEmpty()) links.add(MdLink(url, start, start + label.length))
                        i = end + 1
                    } else { append(text[i]); i++ }
                }

                else -> { append(text[i]); i++ }
            }
        }
    }
    return MdInline(built, links, boldRanges, codeRanges, swatches)
}

/** 组件样品标记：整行 `@@组件名`，名字得在 [FathomSamples] 里登记过，否则按原文显示。 */
private const val SAMPLE_PREFIX = "@@"

/** 色块：正文里裸写的 `#RRGGBB` 就地画成色块。只认六位十六进制、前后不沾字母数字，写错按原文显示。 */
private val HEX6 = Regex("^[0-9A-Fa-f]{6}$")


/** 位置 `index` 上是不是一个裸的 `#RRGGBB`；是就回六位十六进制本身。 */
private fun swatchHexAt(text: String, index: Int): String? {
    if (index + 7 > text.length) return null
    val hex = text.substring(index + 1, index + 7)
    if (!HEX6.matches(hex)) return null
    val before = text.getOrNull(index - 1)
    if (before != null && (before.isLetterOrDigit() || before == '#')) return null
    val after = text.getOrNull(index + 7)
    if (after != null && after.isLetterOrDigit()) return null
    return hex
}

/** 整个色块（`#RRGGBB`），量宽度时按两个西文字符算。 */
private val SWATCH_TOKEN = Regex("(?<![0-9A-Za-z#])#[0-9A-Fa-f]{6}(?![0-9A-Za-z])")

/**
 * 反引号里像不像一个文件路径：只认绝对路径（`/…`）与家目录路径（`~/…`）。
 *
 * 相对路径不认——回答里的 `components/.../X.kt` 是给人看的省略写法，落到哪台机器、哪个根目录
 * 说不准，点了只会打开一个不存在的文件。命令、URL、`/v1/…` 接口路径同样排除。
 */
private fun looksLikePath(code: String): Boolean {
    if (code.length !in 3..220) return false
    if (code.any { it.isWhitespace() }) return false
    if (code.startsWith("/v1/") || code.startsWith("/api/")) return false
    if ('?' in code || '#' in code) return false
    return code.startsWith("/") || code.startsWith("~/")
}

/** 反引号里整段就是链接（网址、绝对路径、或带后缀的裸文件名）时也算可点。 */
private fun looksLikeLink(code: String): Boolean {
    if (code.length !in 3..300) return false
    if (code.any { it.isWhitespace() }) return false
    return bareTargetAt(code, 0) == code || looksLikePath(code) || looksLikeFileName(code)
}

/**
 * 裸文件名（`zh_male_x.mp3`、`报告.md`）：回答常把同一目录下的产物按名字列一串，
 * 名字本身不带目录，端上要靠同段正文里的目录补全（ChatMessage.resolveInlineTarget）。
 * 只认 [FILE_SUFFIXES] 里的后缀——不认的后缀按普通文字处理，免得把单词点成文件。
 */
private fun looksLikeFileName(code: String): Boolean {
    if (code.length !in 3..120) return false
    if (code.any { it.isWhitespace() } || '/' in code || '\\' in code) return false
    val dot = code.lastIndexOf('.')
    if (dot <= 0 || dot == code.lastIndex) return false
    return code.substring(dot + 1).lowercase() in FILE_SUFFIXES
}

/**
 * 判断一个词是不是「带后缀的裸文件名」（`zh_male_x.mp3`、`早听.mp3`）。
 * 组件库按它决定要不要把反引号里的词做成链接，宿主按它把这些词补成绝对路径，两边必须同一套判据。
 */
fun isBareFileName(word: String): Boolean = looksLikeFileName(word)

/** 可当文件打开的后缀，与阅读页分流/文件页识别的口径一致。 */
private val FILE_SUFFIXES = setOf(
    "mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "amr", "wma",
    "jpg", "jpeg", "png", "bmp", "gif", "webp", "ico", "heic", "heif", "avif", "tif", "tiff",
    "svg", "pdf", "xlsx", "xls", "csv", "tsv",
    "md", "markdown", "txt", "json", "jsonl", "yaml", "yml", "toml", "ini", "log",
    "html", "htm", "kt", "py", "js", "ts", "sh", "zip", "apk", "docx", "doc",
)

/**
 * 正文里没有 Markdown 语法的链接：`https://…`、`file:///…`、`~/Project/…`、`/Users/…`。
 *
 * 只在词首认（前面不是西文词的一部分），遇到空白或右引号/句读就截断，末尾的句点冒号不算网址。
 * 回答里大量链接是裸写的；不补这一条，用户点了只会看到"没反应"（2026-11-19 报聊天页链接不可点）。
 * 词首按「不是西文词」判：中文与标点都算分界，正文常写「草稿：/Users/…」「访问http://…」，
 * 中间没有空格，只放行空白的话整条路径被当成纯文本。
 */
/**
 * 链接前面那个字符是否把链接算成西文词的一部分：只有西文字母数字、`_`、`.`、`-` 才连词。
 * 中文、标点、空白、括号都算分界——正文写「草稿：/Users/…」时冒号后面就该能点。
 */
private fun joinsWord(c: Char): Boolean = c.isLetterOrDigit() && c.code < 0x2E80 || c == '_' || c == '.' || c == '-'

private fun bareTargetAt(text: String, i: Int): String? {
    if (text[i] !in "hf~/") return null
    val head = text.startsWith("http://", i, true) || text.startsWith("https://", i, true) ||
        text.startsWith("file://", i, true) || text.startsWith("~/", i) || text.startsWith("/Users/", i)
    if (!head) return null
    if (i > 0 && joinsWord(text[i - 1])) return null
    var end = i
    while (end < text.length && !text[end].isWhitespace() && text[end] !in ")]}）>」】,，。；;！!？?\"'") end++
    while (end > i && text[end - 1] in ".,:：") end--
    return if (end - i > 6) text.substring(i, end) else null
}
