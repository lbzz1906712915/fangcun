package com.lbzz.componentlibrary.docs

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.R
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFontSizeRow
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace

/**
 * 设置首页：只摆三件事——接口地址（点进去改）、主题、字体大小。
 *
 * 接口地址单独一页（[DocsAddressScreen]），因为那里要输入、校验、试连；
 * 主题与字号就地选，选完立刻见效（字号由根页面缩放 `LocalDensity.fontScale`）。
 */
@Composable
fun DocsSettingsScreen(
    configured: String?,
    effective: String,
    theme: DocsTheme,
    font: DocsFont,
    onBack: () -> Unit,
    onOpenAddress: () -> Unit,
    onTheme: (DocsTheme) -> Unit,
    onFont: (DocsFont) -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsScaffold(title = "设置", onBack = onBack, modifier = modifier) {
        SettingLabel("接口")
        FathomCard {
            SettingRow(
                title = "接口地址",
                value = configured ?: "自动（$effective）",
                onClick = onOpenAddress,
            )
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
    }
}

/**
 * 接口地址页：文档里的地址与取数都走这个基址。
 *
 * 留空＝自动（先局域网、失败退隧道），填了就以填的为准；保存后立刻生效，各页正文重新取一遍。
 */
@Composable
fun DocsAddressScreen(
    configured: String?,
    effective: String,
    onBack: () -> Unit,
    onSaved: (configured: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(configured ?: effective) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun save(raw: String?) {
        runCatching { DocsApi.saveBase(context, raw) }
            .onSuccess { value ->
                error = null
                notice = if (value.isBlank()) "已恢复自动，文档会按当前地址重新读取" else "已保存"
                onSaved(value.takeUnless { it.isBlank() })
            }
            .onFailure { error = it.message ?: "地址格式不对" }
    }

    SettingsScaffold(title = "接口地址", onBack = onBack, modifier = modifier) {
        Text(
            text = "接口文档里的调用地址、以及文档数据本身都走这个基址。以后守护换了域名或端口，" +
                "在这里改就行，不用重装 App；留空则恢复自动（先局域网、失败退隧道）。",
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.FgSoft,
        )
        FathomCard {
            BasicTextField(
                value = text,
                onValueChange = {
                    text = it
                    error = null
                    notice = null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = FathomColors.White,
                    fontFamily = FathomFonts.Mono,
                ),
                singleLine = true,
                cursorBrush = SolidColor(FathomColors.Accent),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
                decorationBox = { inner ->
                    if (text.isEmpty()) {
                        Text(
                            text = "http://192.168.1.65:8888",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FathomFonts.Mono),
                            color = FathomColors.MutedDim,
                        )
                    }
                    inner()
                },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "当前生效：$effective",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.Muted,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (configured == null) "自动" else "手动",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Accent,
            )
        }
        if (error != null) {
            Text(text = error.orEmpty(), style = MaterialTheme.typography.bodySmall, color = FathomColors.Red)
        }
        if (notice != null) {
            Text(text = notice.orEmpty(), style = MaterialTheme.typography.bodySmall, color = FathomColors.Green)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(
                text = "保存",
                onClick = { save(text) },
                tone = FathomButtonTone.Primary,
                size = FathomButtonSize.Small,
                shape = FathomButtonShape.Pill,
            )
            FathomButton(
                text = "恢复自动",
                onClick = {
                    text = ""
                    save(null)
                },
                tone = FathomButtonTone.Ghost,
                size = FathomButtonSize.Small,
                shape = FathomButtonShape.Pill,
            )
        }
        Text(
            text = "改了地址后如果文档一直读不出来，先确认这台设备和守护在同一网段，" +
                "或者隧道还通；这里的地址只影响本 App。",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.MutedDim,
        )
    }
}

/** 设置页共用的外框：返回 + 标题 + 可滚动的正文列。 */
@Composable
private fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        val chrome = LocalDocsChrome.current
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = FathomSpace.sm + chrome.startInset, top = FathomSpace.sm, end = FathomSpace.pageEdge, bottom = FathomSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.md),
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

/** 一行可点的设置项：左边标题、右边当前值 + 箭头，整行都能点。 */
@Composable
private fun SettingRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
        )
        Spacer(Modifier.width(FathomSpace.md))
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(FathomSpace.xs))
        Text(text = "›", style = MaterialTheme.typography.bodyMedium, color = FathomColors.Muted)
    }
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
