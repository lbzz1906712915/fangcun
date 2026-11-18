package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace

/**
 * 「字体」模块：先看效果（预览），再换字族，最后是怎么在代码里调用。
 *
 * 为什么要有这一页：全 App 只有一套字号档位、一套字族来源，页面自己不写字面量——
 * 谁要加新字号、新字族，都在这一页对应的位置改，不散落在各个页面里。
 * 字族切换即刻生效并存在本机，字号不跟着变（字号仍由设置里的四档整体缩放）。
 */
@Composable
fun DocsFontScreen(onMenu: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scroll = rememberScrollState()

    // 页头与正文同一条左栏（[DocsPageColumn]），副标题紧贴标题，正文从 [DocsLayout.headerToBody] 起
    DocsPageColumn(modifier) {
        DevTopBar(title = "字体", onMenu = onMenu)
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .fathomOverflowFade(scroll)
                .verticalScroll(scroll)
                .padding(top = DocsLayout.headerToBody, bottom = FathomSpace.xxl),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            Label("预览")
            FathomCard {
                Column(
                    Modifier.fillMaxWidth().padding(FathomSpace.lg),
                    verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
                ) {
                    PreviewRow("标题 17", "AI资产 · 接口与规范", MaterialTheme.typography.titleLarge, FathomColors.White)
                    PreviewRow("页面 15", "接口列表与模块分组", MaterialTheme.typography.titleMedium, FathomColors.White)
                    PreviewRow(
                        "正文 13.5",
                        "正文：接口返回 JSON，失败时给出原因。",
                        MaterialTheme.typography.bodyMedium,
                        FathomColors.FgSoft,
                    )
                    PreviewRow(
                        "次要 12",
                        "/api/v1/documents · 13:40 · 12 条",
                        MaterialTheme.typography.bodySmall,
                        FathomColors.Muted,
                    )
                    PreviewRow(
                        "角标 11",
                        "管理面 / 工具面",
                        MaterialTheme.typography.labelSmall,
                        FathomColors.MutedDim,
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "等宽",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                            color = FathomColors.MutedDim,
                            modifier = Modifier.width(64.dp),
                        )
                        Text(
                            text = "GET /v1/documents · sha256 4f2a…",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FathomFonts.Mono),
                            color = FathomColors.FgSoft,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Label("字体族")
            FathomCard {
                Column(Modifier.fillMaxWidth()) {
                    DocsFamily.entries.forEach { fam ->
                        FamilyRow(
                            family = fam,
                            selected = DocsUiState.family == fam,
                            onClick = { DocsUiState.setFamily(context, fam) },
                        )
                    }
                }
            }

            Label("使用方式")
            FathomCard {
                Column(
                    Modifier.fillMaxWidth().padding(FathomSpace.lg),
                    verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
                ) {
                    Text(
                        text = "页面只管用 MaterialTheme.typography 的档位，不写字号、字重、字族；" +
                            "换字族与缩放字号都在主题层生效，页面一行都不用改。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = FathomColors.FgSoft,
                    )
                }
            }

            Label("常规文本")
            CodeBlock(
                """
                Text(
                    text = "正文与说明",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.FgSoft,
                )
                Text(
                    text = "卡片标题",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = FathomColors.White,
                )
                """.trimIndent(),
            )

            Label("代码、路径、端口")
            CodeBlock(
                """
                Text(
                    text = "GET /v1/documents",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FathomFonts.Mono,
                    ),
                    color = FathomColors.Muted,
                )
                """.trimIndent(),
            )

            Label("加一套新字族")
            FathomCard {
                Column(
                    Modifier.fillMaxWidth().padding(FathomSpace.lg),
                    verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
                ) {
                    Rule("把 ttf 放进 components/src/main/res/font/，文件名小写加下划线。")
                    Rule("在 FathomFonts 里按字重声明一个 FontFamily。")
                    Rule("在 DocsFamily 里加一项，写清 key、标签与说明。")
                    Rule("字体随安装包内置，不用走接口取；只换本机字族不重启生效。")
                }
            }

            Text(
                text = "字体文件不打接口：随 APK 一起装进来，离线可用、开屏不闪。",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
            )
            Text(
                text = "这一页与「组件库」文档的字体一节同源：文档里的字号表从主题源码生成，换字号只改主题。",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
            )
        }
    }
}

/** 字体族一行：左边名字与说明，右边「使用中」。整行可点。 */
@Composable
private fun FamilyRow(family: DocsFamily, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = family.label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = family.family,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (selected) FathomColors.AccentHi else FathomColors.White,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Text(
                    text = "使用中",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.Accent,
                )
            }
        }
        Text(
            text = family.note,
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Muted,
        )
    }
}

/** 预览一行：左边标出档位，右边用这一档的真实样式渲染示例。 */
@Composable
private fun PreviewRow(label: String, sample: String, style: TextStyle, color: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.MutedDim,
            modifier = Modifier.width(64.dp),
        )
        Text(
            text = sample,
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 代码块：等宽、内凹底色、横滑，不换行（换行会把缩进弄乱）。 */
@Composable
private fun CodeBlock(code: String) {
    Text(
        text = code,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FathomFonts.Mono),
        color = FathomColors.FgSoft,
        softWrap = false,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .horizontalScroll(rememberScrollState())
            .padding(FathomSpace.md),
    )
}

/** 卡上方的小标题，与设置页同一档（12 半粗、压暗）。 */
@Composable
private fun Label(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = FathomColors.MutedDim,
        modifier = Modifier.padding(start = FathomSpace.xs),
    )
}

/** 一条规则：前置圆点，多行悬挂缩进。 */
@Composable
private fun Rule(text: String) {
    Row(Modifier.fillMaxWidth()) {
        Text("·", style = MaterialTheme.typography.bodyMedium, color = FathomColors.Accent)
        Spacer(Modifier.width(FathomSpace.sm))
        Text(text = text, style = MaterialTheme.typography.bodyMedium, color = FathomColors.FgSoft)
    }
}
