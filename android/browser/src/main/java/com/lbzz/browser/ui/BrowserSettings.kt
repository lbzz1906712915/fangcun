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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lbzz.guard.update.FathomUpdateCard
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

    // 不画页头与返回容器：返回走系统返回（页面层已有预测性返回与 BackHandler）
    Box(
        Modifier
            .fillMaxSize()
            .background(FathomColors.Bg)
            .let { if (insetTop) it.statusBarsPadding() else it },
    ) {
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
                SearchEngineRow(selected = engine, onSelect = { BrowserTheme.updateSearchEngine(it) })
                RowDivider()
                ThemeRow(selected = theme, onSelect = ::pick)
                RowDivider()
                // 四档刻度与方寸、组件库同源：小 / 标准 / 大 / 特大
                FathomFontSizeRow(value = scale, onCommit = ::pickScale)
                RowDivider()
                IncognitoRow()
                RowDivider()
                DesktopModeRow(onChange = onDesktopModeChange)
            }
            Spacer(Modifier.height(FathomSpace.sm))
            // 版本 / 检查更新：与方寸同一条口径，整卡点一下，结果走底部提示条
            UpdateRow(onNotice = onNotice)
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

/**
 * 手机 / 电脑模式开关（2026-12-01 用户定）：换 UA 去要页面，网站回桌面宽屏那一版。
 *
 * 不重建 Activity：只换 UA 并重载当前页，当场见效（主题/字号那两项要重建是因为
 * 原生 View 与状态栏取的是创建时那档）。开着时重新载入的是当前地址，不是首页。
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

/** 主题三档：跟随系统 / 浅色 / 深色，一排等宽；选中项用强调浅底（与方寸设置页同一套画法）。 */@Composable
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

/**
 * 搜索引擎：三等宽、自动换行（现在六家正好两行）。
 *
 * 2026-11-23 用户定：要能选 Google 和必应，但不加百度。实测国内网络下必应 / 搜狗 / 360 /
 * 头条 / 夸克都能直连出结果，Google 不通但保留成可选项（有梯子的人要用），选中时补一句提示。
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
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            ) {
                chunk.forEach { engine ->
                    val active = engine == selected
                    Text(
                        text = engine.label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (active) FathomColors.AccentHi else FathomColors.FgSoft,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(FathomRadius.row))
                            .background(if (active) FathomColors.AccentSoft else FathomColors.CardInner)
                            .clickable { onSelect(engine) }
                            .padding(vertical = FathomSpace.sm),
                    )
                }
                // 末行没排满时补空位，格子宽度与上面几行对齐
                repeat(3 - chunk.size) { Spacer(Modifier.weight(1f)) }
            }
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

/**
 * 「版本 + 检查更新」：卡片、状态机、下载服务全部来自组件库（`guard.update`），
 * 这里只把结果转成页面下侧的提示条（用户 2026-12-15 定：更新功能全 App 统一）。
 */
@Composable
private fun UpdateRow(onNotice: (String) -> Unit) {
    FathomUpdateCard(onNotice = onNotice)
}
