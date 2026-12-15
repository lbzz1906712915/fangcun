package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.componentlibrary.R
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomFontSizeRow
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.guard.update.FathomUpdateCard

/**
 * 设置首页：当前接口地址（只读）、主题、字体大小。
 *
 * 地址不再让用户填：与方寸、浏览器同一套地址表，由守护下发、局域网优先失败退隧道
 * （2026-12-15 用户定：「移除设置页的接口设置，使用统一隧道访问」）。
 * 主题与字号就地选，选完立刻见效（字号由根页面缩放 `LocalDensity.fontScale`）。
 */
@Composable
fun DocsSettingsScreen(
    effective: String,
    theme: DocsTheme,
    font: DocsFont,
    onBack: () -> Unit,
    onTheme: (DocsTheme) -> Unit,
    onFont: (DocsFont) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 检查更新的结果统一走屏下提示条，与方寸、浏览器同一句口径
    val notice = rememberFathomNotice()
    Box(modifier) {
        SettingsScaffold(title = "设置", onBack = onBack) {
            SettingLabel("接口")
            FathomCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "当前地址",
                        style = MaterialTheme.typography.bodyMedium,
                        color = FathomColors.White,
                    )
                    Spacer(Modifier.width(FathomSpace.md))
                    Text(
                        text = effective,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                        color = FathomColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            SettingLabel("外观")
            SettingGroup(title = "主题") {
                ChoicePills(
                    options = DocsTheme.entries,
                    selected = theme,
                    label = { it.label },
                    onSelect = onTheme,
                )
            }
            SettingGroup(title = "字体大小") {
                // 与方寸、浏览器同一行组件：四档刻度，拖动只改预览，松手才落生效
                FathomFontSizeRow(
                    value = font.scale,
                    onCommit = { scale -> onFont(DocsFont.entries.first { it.scale == scale }) },
                )
            }
            Text(
                text = "主题「跟随」按系统深色开关走；字体大小整页缩放，文档正文、表格与代码块一起变。",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
            )
            SettingLabel("版本")
            FathomUpdateCard(onNotice = { notice.show(it) })
        }
        FathomNoticeHost(
            state = notice,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/** 设置页共用的外框：返回 + 标题 + 可滚动的正文列，与文档页同一条左栏、同一套纵向间距。 */
@Composable
private fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    // 页头与正文一起放进 [DocsPageColumn]：标题行让开把手、中线对齐，正文从 pageEdge 起
    DocsPageColumn(modifier) {
        val scroll = rememberScrollState()
        DevHeaderRow {
            FathomIconButton(
                icon = painterResource(R.drawable.ic_back),
                contentDescription = "返回",
                onClick = onBack,
                size = FathomButtonSize.Small,
                shape = FathomButtonShape.Square,
            )
            Spacer(Modifier.width(FathomSpace.sm))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.White,
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .fathomOverflowFade(scroll)
                .verticalScroll(scroll)
                .padding(top = DocsLayout.headerToBody, bottom = FathomSpace.xxl),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            content()
        }
    }
}

/** 分组小标题（「接口」「外观」）。 */
@Composable
private fun SettingLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = FathomColors.MutedDim,
    )
}

/** 一张卡里放一组选择项，卡上方带一个小标题。 */
@Composable
private fun SettingGroup(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = FathomColors.MutedDim,
            modifier = Modifier.padding(start = FathomSpace.xs),
        )
        FathomCard {
            Box(Modifier.fillMaxWidth()) { content() }
        }
    }
}

/** 一排等宽选项，选中的用强调底色（主题 / 字号）。 */
@Composable
private fun <T> ChoicePills(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(FathomSpace.md),
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
    ) {
        options.forEach { option ->
            val active = option == selected
            Text(
                text = label(option),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (active) FathomColors.AccentHi else FathomColors.FgSoft,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(if (active) FathomColors.AccentSoft else FathomColors.CardInner)
                    .clickable { onSelect(option) }
                    .padding(vertical = FathomSpace.sm),
            )
        }
    }
}
