package com.lbzz.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomFontSizeRow
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSwitchRow

/**
 * 浏览器设置页（侧边栏底部「设置」进入）。
 *
 * 两项与方寸设置页完全一致：主题三档（跟随 / 浅色 / 深色）与字体大小四档滑条；
 * 配色、档位都取自组件库（[FathomColors] / [FathomFontScale]），页面不自己写百分比。
 * 两项都要重建 Activity 才落地，重建前先登记「回到设置页」，免得每次改完被弹回书签首页。
 */
@Composable
fun BrowserSettingsPage(
    onBack: () -> Unit,
    insetTop: Boolean = true,
) {
    val theme = BrowserTheme.themeMode
    val scale = BrowserTheme.fontScale
    val context = LocalContext.current

    fun pick(value: ThemeMode) {
        if (value == theme) return
        BrowserTheme.updateThemeMode(value)
        BrowserTheme.requestReopenSettings()
        context.findActivity()?.recreate()
    }

    fun pickScale(value: Float) {
        if (value == scale) return
        BrowserTheme.updateFontScale(value)
        BrowserTheme.requestReopenSettings()
        context.findActivity()?.recreate()
    }

    GuardSubPage(title = "设置", onBack = onBack, insetTop = insetTop) {
        val scroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxSize()
                // 设置页正文同样按公共口径：上下还有内容时边缘渐隐
                .fathomOverflowFade(scroll)
                .verticalScroll(scroll)
                .padding(horizontal = FathomSpace.pageEdge),
        ) {
            Spacer(Modifier.height(FathomSpace.md))
            FathomCard {
                ThemeRow(selected = theme, onSelect = ::pick)
                RowDivider()
                // 四档刻度与方寸、组件库同源：小 / 标准 / 大 / 特大
                FathomFontSizeRow(value = scale, onCommit = ::pickScale)
                RowDivider()
                IncognitoRow()
            }
            Spacer(Modifier.height(FathomSpace.xxxl))
        }
    }
}

/** 卡片内两项之间的细分割线，与方寸设置页同一条画法。 */
@Composable
private fun RowDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.lg)
            .height(1.dp)
            .background(FathomColors.Border),
    )
}

/**
 * 无痕模式开关行。
 *
 * 只一条口径：开着的时候点页头房子回书签首页，标签全关（默认是收起来、留在抽屉里）。
 * 退出 App 一律清标签，与这个开关无关。改它不需要重建 Activity。
 */
@Composable
private fun IncognitoRow() {
    FathomSwitchRow(
        title = "无痕模式",
        subtitle = "回首页时清空标签页",
        checked = BrowserTheme.incognito,
        onCheckedChange = { BrowserTheme.updateIncognito(it) },
        modifier = Modifier.padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
        titleStyle = MaterialTheme.typography.bodyMedium,
    )
}

/** 主题三档：跟随系统 / 浅色 / 深色，一排等宽；选中项用强调浅底（与方寸设置页同一套画法）。 */
@Composable
private fun ThemeRow(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
    ) {
        Text(
            "主题",
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
        )
        Spacer(Modifier.height(FathomSpace.sm))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        ) {
            ThemeMode.entries.forEach { mode ->
                val active = mode == selected
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (active) FathomColors.AccentHi else FathomColors.FgSoft,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(FathomRadius.row))
                        .background(if (active) FathomColors.AccentSoft else FathomColors.CardInner)
                        .clickable { onSelect(mode) }
                        .padding(vertical = FathomSpace.sm),
                )
            }
        }
    }
}
