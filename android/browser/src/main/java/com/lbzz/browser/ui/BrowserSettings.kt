package com.lbzz.browser.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDivider
import com.lbzz.guard.components.FathomFontSizeRow
import com.lbzz.guard.components.FathomSegmented
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomSwitchRow
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomUpdateCard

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
    /** 切完手机/电脑模式后宿主把新 UA 落到所有标签并重载当前页。 */
    onDesktopModeChange: (Boolean) -> Unit = {},
    /** 检查更新的结果交给宿主那条统一提示条（设置页不自己再摆一个出口）。 */
    onNotice: (String) -> Unit = {},
) {
    val theme = BrowserTheme.themeMode
    val scale = BrowserTheme.fontScale
    val engine = BrowserTheme.searchEngine
    val context = LocalContext.current

    fun reopen() {
        BrowserTheme.requestReopenSettings()
        context.findActivity()?.recreate()
    }

    FathomSubPage(title = "设置", onBack = onBack, insetTop = insetTop) { topInset ->
        val scroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxSize()
                .fathomOverflowFade(scroll)
                .verticalScroll(scroll)
                .padding(horizontal = FathomSpace.pageEdge)
                .padding(top = topInset),
        ) {
            Spacer(Modifier.height(FathomSpace.md))
            FathomCard {
                SearchEngineRow(
                    selected = engine,
                    onSelect = { BrowserTheme.updateSearchEngine(it) },
                )
                FathomDivider(Modifier.padding(horizontal = FathomSpace.lg))
                ThemeRow(
                    selected = theme,
                    onSelect = { value ->
                        if (value != theme) {
                            BrowserTheme.updateThemeMode(value)
                            reopen()
                        }
                    },
                )
                FathomDivider(Modifier.padding(horizontal = FathomSpace.lg))
                // 四档刻度与方寸、组件库同源：小 / 标准 / 大 / 特大
                FathomFontSizeRow(
                    value = scale,
                    onCommit = { value ->
                        if (value != scale) {
                            BrowserTheme.updateFontScale(value)
                            reopen()
                        }
                    },
                )
                FathomDivider(Modifier.padding(horizontal = FathomSpace.lg))
                IncognitoRow()
                FathomDivider(Modifier.padding(horizontal = FathomSpace.lg))
                DesktopModeRow(onChange = onDesktopModeChange)
            }
            Spacer(Modifier.height(FathomSpace.sm))
            // 版本 / 检查更新：与方寸同一条口径，整卡点一下，结果走底部提示条
            FathomUpdateCard(onNotice = onNotice)
            Spacer(Modifier.height(FathomSpace.xxxl))
        }
    }
}

/** 无痕模式开关行：开着的时候回首页清空标签页。 */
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

/**
 * 手机 / 电脑模式开关（2026-12-01 用户定）：换 UA 去要页面，网站回桌面宽屏那一版。
 * 不重建 Activity：只换 UA 并重载当前页，当场见效。
 */
@Composable
private fun DesktopModeRow(onChange: (Boolean) -> Unit) {
    FathomSwitchRow(
        title = "电脑模式",
        subtitle = "按桌面版网页显示，重新载入立即生效",
        checked = BrowserTheme.desktopMode,
        onCheckedChange = { value ->
            BrowserTheme.updateDesktopMode(value)
            onChange(value)
        },
        modifier = Modifier.padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
        titleStyle = MaterialTheme.typography.bodyMedium,
    )
}

/** 主题三档：跟随系统 / 浅色 / 深色，一排等宽；走组件库分段控件。 */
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
        FathomSegmented(
            items = ThemeMode.entries,
            selected = selected,
            onSelect = onSelect,
            label = { it.label },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 搜索引擎：三等宽、自动换行（现在六家正好两行）。
 *
 * 2026-11-23 用户定：要能选 Google 和必应，但不加百度。选中时补一句提示。
 * 与主题不同，这一项只落盘不重建 Activity，选完下一次搜索就生效。
 */
@Composable
private fun SearchEngineRow(selected: SearchEngine, onSelect: (SearchEngine) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
    ) {
        Text(
            "搜索引擎",
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
        )
        Spacer(Modifier.height(FathomSpace.sm))
        SearchEngine.entries.chunked(3).forEachIndexed { index, chunk ->
            if (index > 0) Spacer(Modifier.height(FathomSpace.sm))
            // selected 不在本行时本行没有高亮格，只起单选格子的作用
            FathomSegmented(
                items = chunk,
                selected = selected,
                onSelect = onSelect,
                label = { it.label },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        selected.note?.let {
            Spacer(Modifier.height(FathomSpace.sm))
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Muted,
            )
        }
    }
}
