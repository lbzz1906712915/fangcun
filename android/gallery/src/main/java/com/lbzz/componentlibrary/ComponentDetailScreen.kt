package com.lbzz.componentlibrary

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.docs.DevHeaderRow
import com.lbzz.componentlibrary.docs.DocsLayout
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.componentlibrary.docs.DocsPageColumn
import com.lbzz.componentlibrary.docs.DocsSubtitle
import com.lbzz.componentlibrary.docs.LocalDocsChrome
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomComponentEntry
import com.lbzz.guard.components.FathomDrawerHandleHeight
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomParam
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Motion
import com.lbzz.guard.components.gallery.FathomSamples

/**
 * 组件页：从上到下一段一段固定顺序，不编号。
 *
 * 展示（真样品，指下就能试，普通卡片）、调用方法（折叠）、注意事项（折叠）、
 * 说明（默认展开的一句话）。后三段都是折叠栏，标题就是标头，点标头直接展开。
 *
 * 数据全部来自 [FathomComponentEntry] 与 [FathomSamples]，页面不写组件知识，
 * 少登记一条就在页面上显示缺字段的提示。
 */
@Composable
fun ComponentDetailScreen(
    entry: FathomComponentEntry,
    onBack: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    key(entry.name) {
        var callOpen by rememberSaveable { mutableStateOf(false) }
        var notesOpen by rememberSaveable { mutableStateOf(false) }
        var descOpen by rememberSaveable { mutableStateOf(true) }

        // 页头、副标题、正文同一条左栏；正文从标题（或副标题）下 [DocsLayout.headerToBody] 起
        DocsPageColumn(modifier) {
            PageHeader(
                // 与清单页同口径：中文名当标题，英文名作次要标题跟在下面
                title = entry.zh.ifEmpty { entry.name },
                subtitle = entry.name.takeIf { entry.zh.isNotEmpty() },
                onBack = onBack,
                onMenu = onMenu,
            )
            val scroll = rememberScrollState()
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .fathomOverflowFade(scroll)
                    .verticalScroll(scroll)
                    .padding(top = DocsLayout.headerToBody),
            ) {
                val sample = FathomSamples[entry.name]
                if (sample != null) {
                    // 样品直接摆在页面上，不套卡片：卡片会把按钮衬出一圈多余的底色
                    sample()
                } else {
                    Missing("这个组件还没登记样品，先在 FathomSamples 里补一份")
                }

                FoldSection(title = "调用方法", expanded = callOpen, onToggle = { callOpen = !callOpen }) {
                    if (entry.usage.isEmpty()) {
                        Missing("还没登记调用示例")
                    } else {
                        CodeBlock(entry.usage)
                    }
                    Spacer(Modifier.height(FathomSpace.lg))
                    Text(
                        text = "参数",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FathomColors.Muted,
                    )
                    Spacer(Modifier.height(FathomSpace.sm))
                    if (entry.arguments.isEmpty()) {
                        Missing("还没登记参数")
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
                            entry.arguments.forEach { ArgumentRow(it) }
                        }
                    }
                    Spacer(Modifier.height(FathomSpace.lg))
                    Text(
                        text = "接口地址",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FathomColors.Muted,
                    )
                    Spacer(Modifier.height(FathomSpace.xs))
                    Text(
                        text = entry.source,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FathomFonts.Mono),
                        color = FathomColors.FgSoft,
                    )
                    Spacer(Modifier.height(FathomSpace.xs))
                    Text(
                        text = "Kotlin 组件，import 后直接调用，不走 HTTP；上面这个文件就是唯一实现。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = FathomColors.Muted,
                    )
                }

                FoldSection(title = "注意事项", expanded = notesOpen, onToggle = { notesOpen = !notesOpen }) {
                    if (entry.notes.isEmpty()) {
                        Missing("暂时没有额外注意事项")
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
                            entry.notes.forEach { note -> NoteRow(note) }
                        }
                    }
                }

                FoldSection(title = "说明", expanded = descOpen, onToggle = { descOpen = !descOpen }) {
                    Text(
                        text = entry.purpose,
                        style = MaterialTheme.typography.bodyMedium,
                        color = FathomColors.FgSoft,
                    )
                    Spacer(Modifier.height(FathomSpace.sm))
                    Text(
                        text = "关键参数：${entry.params}",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Muted,
                    )
                }
                Spacer(Modifier.height(FathomSpace.huge))
            }
        }
    }
}

/** 页头：返回 chip + 组件名（中文主标题、英文名作副标题）+ 侧边栏开关，横向栏由 [DocsPageColumn] 给；
 *  让位与中线对齐交给 [DevHeaderRow]，跟其余页头一致。 */
@Composable
private fun PageHeader(
    title: String,
    onBack: () -> Unit,
    onMenu: () -> Unit,
    subtitle: String? = null,
) {
    val chrome = LocalDocsChrome.current
    DevHeaderRow {
        BackChip(onBack)
        Spacer(Modifier.width(FathomSpace.md))
        Column(Modifier.weight(1f)) {
            // 标题单独占一行高，副标题另起一行：带副标题时标题中线仍与把手对齐
            Box(
                Modifier.height(FathomDrawerHandleHeight),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // 副标题紧贴标题下方，与正文同栏（[DocsLayout.titleToSubtitle]）
            if (subtitle != null) DocsSubtitle(subtitle)
        }
        Spacer(Modifier.width(FathomSpace.sm))
        if (chrome.showMenu) {
            FathomIconButton(
                icon = painterResource(R.drawable.ic_menu),
                contentDescription = "打开侧边栏",
                onClick = onMenu,
                size = FathomButtonSize.Small,
                shape = FathomButtonShape.Square,
            )
        }
    }
}

/**
 * 折叠段：标题就是折叠卡标头，收起态只留这一行，点整条横栏展开。
 *
 * 不复用 ExpandableCard 是因为这里的展开区要铺面板内底色、标头要占满整行；
 * 标题字号与样品卡上方的留白节奏一致。
 */
@Composable
private fun FoldSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    body: @Composable () -> Unit,
) {
    Spacer(Modifier.height(FathomSpace.xxl))
    FathomCard(
        modifier = Modifier.animateContentSize(animationSpec = Motion.spatialSize),
        onClick = onToggle,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (expanded) "收起" else "展开",
                style = MaterialTheme.typography.labelMedium,
                color = FathomColors.Accent,
            )
        }
        if (expanded) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(FathomColors.CardInner)
                    .padding(FathomSpace.lg),
            ) {
                body()
            }
        }
    }
}

/** 代码块：等宽字 + 面板内底色，行间不折行（调用示例本来就短）。 */
@Composable
private fun CodeBlock(lines: List<String>) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(FathomSpace.lg),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
    ) {
        lines.forEach { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.FgSoft,
            )
        }
    }
}

/** 一个参数：第一行名字 + 类型，第二行默认值和说明。 */
@Composable
private fun ArgumentRow(param: FathomParam) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = param.name,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = param.type,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.Accent,
            )
        }
        val detail = buildString {
            if (param.default.isNotEmpty()) append("默认 ").append(param.default)
            if (param.note.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append(param.note)
            }
        }
        if (detail.isNotEmpty()) {
            Spacer(Modifier.height(FathomSpace.xxs))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        }
    }
}

/** 一条注意事项：前置圆点，多行时悬挂缩进。 */
@Composable
private fun NoteRow(note: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            text = "·",
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.Accent,
        )
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            text = note,
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.FgSoft,
        )
    }
}

/** 登记表缺字段时的占位，用灰字说清楚缺什么，不装作有内容。 */
@Composable
private fun Missing(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = FathomColors.MutedDim,
    )
}

/** 返回 chip：与主 App 页头同款，不引矢量图，用「‹」画箭头。 */
@Composable
private fun BackChip(onBack: () -> Unit) {
    Box(
        Modifier
            .defaultMinSize(minWidth = 28.dp, minHeight = 28.dp)
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.Panel)
            .clickable(role = Role.Button) { onBack() }
            .semantics { contentDescription = "返回" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "‹",
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = FathomColors.FgSoft,
            modifier = Modifier.padding(horizontal = FathomSpace.xs, vertical = 1.dp),
        )
    }
}
