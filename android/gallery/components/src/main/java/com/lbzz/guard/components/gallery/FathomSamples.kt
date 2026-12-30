package com.lbzz.guard.components.gallery

import com.lbzz.guard.components.FathomTheme
import com.lbzz.guard.components.SelectableRow
import com.lbzz.guard.components.PaletteBackground
import com.lbzz.guard.components.ListGate
import com.lbzz.guard.components.HeatFlame
import com.lbzz.guard.components.CoverImage
import com.lbzz.guard.components.CoverBlurBackground
import com.lbzz.guard.components.CoverAuraBackground
import com.lbzz.guard.components.CheckMark
import com.lbzz.guard.components.BarsLoading
import com.lbzz.guard.components.AvatarImage
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lbzz.guard.components.AnimatedHeightLayout
import com.lbzz.guard.components.AnimatedNumber
import com.lbzz.guard.components.Composer
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.DocArticle
import com.lbzz.guard.components.DocBlock
import com.lbzz.guard.components.DocKeyValue
import com.lbzz.guard.components.EmptyHint
import com.lbzz.guard.components.ExpandableCard
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.FathomBarIndeterminate
import com.lbzz.guard.components.FathomSeekBar
import com.lbzz.guard.components.fathomLevelOf
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipPadding
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomDivider
import com.lbzz.guard.components.FathomVerticalDivider
import com.lbzz.guard.components.FathomSegmented
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomGridSlot
import com.lbzz.guard.components.FathomReorderGrid
import com.lbzz.guard.components.FathomResize
import com.lbzz.guard.components.fathomResize
import com.lbzz.guard.components.FathomDrawerActionIconSize
import com.lbzz.guard.components.FathomDrawerActionSize
import com.lbzz.guard.components.FathomDrawerItem
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerToggle
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomSideNav
import com.lbzz.guard.components.FathomFontSizeRow
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomIconToggleButton
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomPageStack
import com.lbzz.guard.components.FathomOverflowFade
import com.lbzz.guard.components.FathomPopupAction
import com.lbzz.guard.components.FathomPopupActions
import com.lbzz.guard.components.FathomMenu
import com.lbzz.guard.components.FathomMenuSide
import com.lbzz.guard.components.FathomMenuItem
import com.lbzz.guard.components.FathomPopupSide
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomRow
import com.lbzz.guard.components.FathomSlider
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSwitchRow
import com.lbzz.guard.components.FathomToggleSwitch
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.MarkdownView
import com.lbzz.guard.components.MessageBubble
import com.lbzz.guard.components.R
import com.lbzz.guard.components.SectionLabel
import com.lbzz.guard.components.ToolLine
import com.lbzz.guard.components.WorkingOrb
import com.lbzz.guard.components.FoldLightField
import com.lbzz.guard.components.FathomFade
import com.lbzz.guard.components.FathomFullScreenLoading
import com.lbzz.guard.components.springIn
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.guard.components.FathomBackToBottom
import com.lbzz.guard.components.FathomBottomDrawer
import com.lbzz.guard.components.FathomCardGroup
import com.lbzz.guard.components.FathomGlassIconButton
import com.lbzz.guard.components.FathomGlassPopover
import com.lbzz.guard.components.FathomGlassSurface
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomSubPageHint
import com.lbzz.guard.components.FathomTopBar
import com.lbzz.guard.components.SheetTable
import com.lbzz.guard.components.fathomHorizontalSwipe
import com.lbzz.guard.components.fathomScrollEdgeFade
import com.lbzz.guard.components.fathomSidebarSwipe
import com.lbzz.guard.components.rememberFathomBackdrop
import com.lbzz.guard.components.LocalFathomBackdrop
import com.lbzz.guard.components.fathomBackdropSource
import kotlinx.coroutines.launch

/**
 * 文档里嵌真组件用的样品表：md 里写一行 `@@组件名`，渲染器就从这里取对应样品摆进去。
 *
 * 只有登记在这里的组件能在文档里出 UI；key 一律等于登记表里的组件名，一个组件一份样品，
 * 样品只摆形态（各种 tone / 状态），不涉及业务数据。
 *
 * 公开给组件库 App 用：文档里的 `@@组件名` 与组件页的「展示」段读的是同一张表，
 * 样品只有一份，不会出现「文档里长这样、组件页里长那样」。
 */
val FathomSamples: Map<String, @Composable () -> Unit> = mapOf(
    "FathomButton" to { FathomButtonSample() },
    "FathomIconButton" to { FathomIconButtonSample() },
    "FathomIconToggleButton" to { FathomIconToggleButtonSample() },
    "FathomCard" to { FathomCardSample() },
    "SectionLabel" to { SectionLabelSample() },
    "FathomRow" to { FathomRowSample() },
    "FathomSwitchRow" to { FathomSwitchRowSample() },
    "FathomToggleSwitch" to { FathomToggleSwitchSample() },
    "ExpandableCard" to { ExpandableCardSample() },
    "FathomBar" to { FathomBarSample() },
    "FathomBarIndeterminate" to { FathomBarIndeterminateSample() },
    "FathomSeekBar" to { FathomSeekBarSample() },
    "FathomSlider" to { FathomSliderSample() },
    "FathomFontSizeRow" to { FathomFontSizeRowSample() },
    "FathomPageLayer" to { FathomPageLayerSample() },
    "FathomPageStack" to { FathomPageStackSample() },
    "AnimatedHeightLayout" to { AnimatedHeightLayoutSample() },
    "WorkingOrb" to { WorkingOrbSample() },
    "FoldLightField" to { FoldLightFieldSample() },
    "FathomFullScreenLoading" to { FullScreenLoadingSample() },
    "FathomFade" to { FathomFadeSample() },
    "springIn" to { SpringInSample() },
    "MessageBubble" to { MessageBubbleSample() },
    "ToolLine" to { ToolLineSample() },
    "Composer" to { ComposerSample() },
    "FathomInput" to { FathomInputSample() },
    "FathomOverflowFade" to { FathomOverflowFadeSample() },
    "FathomPopupActions" to { FathomPopupActionsSample() },
    "FathomMenu" to { FathomMenuSample() },
    "FathomDialog" to { FathomDialogSample() },
    "FathomResize" to { FathomResizeSample() },
    "FathomChip" to { FathomChipSample() },
    "FathomDivider" to { FathomDividerSample() },
    "FathomVerticalDivider" to { FathomVerticalDividerSample() },
    "FathomSegmented" to { FathomSegmentedSample() },
    "EmptyHint" to { EmptyHintSample() },
    "LoadingHint" to { LoadingHintSample() },
    "LoadingBlock" to { LoadingBlockSample() },
    "FathomPullRefresh" to { FathomPullRefreshSample() },
    "FathomNoticeHost" to { NoticeSample() },
    "rememberFathomNotice" to { NoticeSample() },
    "MarkdownView" to { MarkdownViewSample() },
    "DocArticle" to { DocArticleSample() },
    "AnimatedNumber" to { AnimatedNumberSample() },
    "FathomDrawer" to { FathomDrawerSample() },
    "FathomDrawerItem" to { FathomDrawerItemSample() },
    "FathomSideNav" to { FathomSideNavSample() },
    "FathomReorderGrid" to { FathomReorderGridSample() },
    "FathomIconButtonSlot" to { FathomIconButtonSlotSample() },
    "FathomCardGroup" to { FathomCardGroupSample() },
    "FathomSubPageList" to { FathomSubPageListSample() },
    "FathomListCard" to { FathomListCardSample() },
    "FathomSubPage" to { FathomSubPageSample() },
    "FathomSubPageHint" to { FathomSubPageHintSample() },
    "FathomTopBar" to { FathomTopBarSample() },
    "SheetTable" to { SheetTableSample() },
    "FathomBackToBottom" to { FathomBackToBottomSample() },
    "fathomHorizontalSwipe" to { FathomHorizontalSwipeSample() },
    "fathomSidebarSwipe" to { FathomSidebarSwipeSample() },
    "FathomBottomDrawer" to { FathomBottomDrawerSample() },
    "FathomGlassPopover" to { FathomGlassPopoverSample() },
    "FathomGlassIconButton" to { FathomGlassIconButtonSample() },
    "rememberFathomBackdrop" to { FathomBackdropSample() },
    "FathomGlassSurface" to { FathomGlassSurfaceSample() },
    "fathomScrollEdgeFade" to { FathomScrollEdgeFadeSample() },
    "FathomTheme" to { FathomThemeSample() },
    "SelectableRow" to { SelectableRowSample() },
    "CheckMark" to { CheckMarkSample() },
    "BarsLoading" to { BarsLoadingSample() },
    "ListGate" to { ListGateSample() },
    "CoverImage" to { CoverImageSample() },
    "AvatarImage" to { AvatarImageSample() },
    "CoverBlurBackground" to { CoverBlurBackgroundSample() },
    "CoverAuraBackground" to { CoverAuraBackgroundSample() },
    "PaletteBackground" to { PaletteBackgroundSample() },
    "HeatFlame" to { HeatFlameSample() },
)

/** 按钮：三档尺寸 × 六种观感 × 三种形态（胶囊 / 圆角方 / 正圆）。 */
@Composable
private fun FathomButtonSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(text = "小", onClick = {}, size = FathomButtonSize.Small)
            FathomButton(text = "中", onClick = {}, size = FathomButtonSize.Medium)
            FathomButton(text = "大", onClick = {}, size = FathomButtonSize.Large)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(text = "主要", onClick = {}, tone = FathomButtonTone.Primary)
            FathomButton(text = "次要", onClick = {}, tone = FathomButtonTone.Secondary)
            FathomButton(text = "危险", onClick = {}, tone = FathomButtonTone.Danger)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(text = "幽灵", onClick = {}, tone = FathomButtonTone.Ghost)
            FathomButton(text = "描边", onClick = {}, tone = FathomButtonTone.Outline)
            FathomButton(text = "透明", onClick = {}, tone = FathomButtonTone.Transparent)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FathomButton(text = "胶囊", onClick = {})
            FathomButton(text = "方形", onClick = {}, shape = FathomButtonShape.Square)
            FathomIconButton(
                icon = painterResource(R.drawable.ic_list),
                contentDescription = "圆形",
                onClick = {},
                shape = FathomButtonShape.Circle,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FathomButton(text = "禁用", onClick = {}, enabled = false)
            FathomButton(text = "禁用描边", onClick = {}, tone = FathomButtonTone.Outline, enabled = false)
        }
    }
}

/** 图标按钮：三档尺寸 + 常态 / 展开态 / 禁用。 */
@Composable
private fun FathomIconButtonSample() {
    Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        FathomIconButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = "小",
            onClick = {},
            size = FathomButtonSize.Small,
        )
        FathomIconButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = "中",
            onClick = {},
        )
        FathomIconButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = "大",
            onClick = {},
            size = FathomButtonSize.Large,
        )
        FathomIconButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = "展开态",
            onClick = {},
            active = true,
        )
        FathomIconButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = "禁用",
            onClick = {},
            enabled = false,
        )
    }
}

/** 两态图标按钮：一颗钮在编辑与保存之间切换，点一下看过渡。 */
@Composable
private fun FathomIconToggleButtonSample() {
    var editing by remember { mutableStateOf(false) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FathomIconToggleButton(
            offIcon = painterResource(R.drawable.ic_list),
            onIcon = painterResource(R.drawable.ic_settings),
            checked = editing,
            contentDescription = if (editing) "保存" else "编辑",
            onClick = { editing = !editing },
            size = FathomButtonSize.Small,
        )
        FathomIconToggleButton(
            offIcon = painterResource(R.drawable.ic_list),
            onIcon = painterResource(R.drawable.ic_settings),
            checked = editing,
            contentDescription = if (editing) "保存" else "编辑",
            onClick = { editing = !editing },
        )
        FathomIconToggleButton(
            offIcon = painterResource(R.drawable.ic_list),
            onIcon = painterResource(R.drawable.ic_settings),
            checked = editing,
            contentDescription = if (editing) "保存" else "编辑",
            onClick = { editing = !editing },
            enabled = false,
        )
    }
}

/** 卡片：纯展示与可点两种，内边距由内容自己补。 */
@Composable
private fun FathomCardSample() {
    FathomCard {
        Column(
            Modifier.fillMaxWidth().padding(FathomSpace.lg),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.xs),
        ) {
            Text("卡片标题", style = MaterialTheme.typography.titleMedium, color = FathomColors.White)
            Text(
                "18dp 圆角，无描边；内容自己补内边距",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        }
    }
}

/** 分组小标题：贴在卡片上方，一行灰字。 */
@Composable
private fun SectionLabelSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
        SectionLabel("最近使用")
        FathomCard {
            FathomRow(title = "文件传输", subtitle = "刚刚", status = "进行中")
        }
    }
}

/** 列表行：带说明、带状态、纯展示。 */
@Composable
private fun FathomRowSample() {
    FathomCard {
        Column(Modifier.padding(FathomSpace.xs)) {
            FathomRow(
                title = "文件传输",
                subtitle = "192.168.1.8 · 刚刚",
                status = "已连接",
                statusColor = FathomColors.Green,
                onClick = {},
            )
            FathomRow(
                title = "系统更新",
                subtitle = "三天前体检",
                status = "正常",
                statusColor = FathomColors.Green,
            )
            FathomRow(title = "日志", subtitle = "只读，不可点")
        }
    }
}

/** 开关行：整行点按切态，一个开一个关。 */
@Composable
private fun FathomSwitchRowSample() {
    var dark by remember { mutableStateOf(true) }
    var autoStart by remember { mutableStateOf(false) }
    FathomCard {
        Column(Modifier.padding(FathomSpace.xs)) {
            FathomSwitchRow(
                title = "深色主题",
                checked = dark,
                onCheckedChange = { dark = it },
                subtitle = "切换后页面重建",
            )
            FathomSwitchRow(
                title = "开机自启",
                checked = autoStart,
                onCheckedChange = { autoStart = it },
            )
        }
    }
}

/** 开关本体：开 / 关 / 禁用三种。 */
@Composable
private fun FathomToggleSwitchSample() {
    var on by remember { mutableStateOf(true) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.xl),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FathomToggleSwitch(checked = on, onCheckedChange = { on = it })
        FathomToggleSwitch(checked = !on, onCheckedChange = { on = !it })
        FathomToggleSwitch(checked = true, onCheckedChange = null, enabled = false)
    }
}

/** 可展开卡片：默认收起，点标头展开。 */
@Composable
private fun ExpandableCardSample() {
    var open by remember { mutableStateOf(false) }
    ExpandableCard(
        title = "更多设置",
        expanded = open,
        onToggle = { open = !open },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            Text("展开区内容", style = MaterialTheme.typography.bodyMedium, color = FathomColors.FgSoft)
            Text(
                "高度走同一组弹簧，收起时不占位",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        }
    }
}

/** 细进度条：三档占比 + 三档额度色（正常 / 警告 / 危险）。 */
@Composable
private fun FathomBarSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        listOf(
            0.18f to "内存 18%",
            0.62f to "磁盘 62%",
            0.94f to "电量 94%",
        ).forEach { (value, label) ->
            Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
                FathomBar(progress = value)
            }
        }
        Text("额度分档：正常 / 警告 / 危险", style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
        listOf(52.0 to "CPU 52%", 82.0 to "内存 82%", 94.0 to "磁盘 94%").forEach { (percent, label) ->
            Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
                FathomBar(progress = (percent / 100.0).toFloat(), level = fathomLevelOf(percent))
            }
        }
    }
}

/** 不定长进度条：总量未知时的一扫。 */
@Composable
private fun FathomBarIndeterminateSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        Text("总量未知（刚开始下载）", style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
        FathomBarIndeterminate()
        Text("页面加载细线", style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
        FathomBarIndeterminate(thickness = 3.dp, trackColor = Color.Transparent)
    }
}

/** 可跳转进度条：点哪儿滑到哪儿，拖动跟手。 */
@Composable
private fun FathomSeekBarSample() {
    var fraction by remember { mutableFloatStateOf(0.2f) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
        Text(
            "位置 ${(fraction * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Muted,
        )
        FathomSeekBar(
            progress = { fraction },
            onSeek = { fraction = it },
        )
    }
}

/** 连续滑条：拖动只改显示，松手才提交。 */
@Composable
private fun FathomSliderSample() {
    var scale by remember { mutableFloatStateOf(1f) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
        Text(
            "字号 ${(scale * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Muted,
        )
        FathomSlider(
            value = scale,
            onValueChange = { scale = it },
            valueRange = 0.85f..1.3f,
            onValueChangeFinished = {},
        )
    }
}

/** 字号一行：四档刻度，拖动只改预览，松手才提交（设置页用的就是这个）。 */
@Composable
private fun FathomFontSizeRowSample() {
    var scale by remember { mutableFloatStateOf(1f) }
    FathomFontSizeRow(value = scale, onCommit = { scale = it })
}

/** 页面转场：点开滑入一层子页，点关闭向右滑出，底层不动；按住返回可看到纸卡预览。 */
@Composable
private fun FathomPageLayerSample() {
    var open by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(200.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.Bg),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            FathomButton(text = "打开子页", onClick = { open = true })
        }
        FathomPageLayer(visible = open, predictiveBack = { open = false }) {
            Column(
                Modifier.fillMaxSize().padding(FathomSpace.lg),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
            ) {
                Text(
                    "这是滑进来的子页，底层按钮没被拆掉",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.FgSoft,
                )
                FathomButton(text = "返回", onClick = { open = false }, tone = FathomButtonTone.Ghost)
            }
        }
    }
}
/** 多级子页面栈：两级子页叠放，按住返回只缩当前层，露出上一级子页面。 */
@Composable
private fun FathomPageStackSample() {
    var pages by remember { mutableStateOf(listOf("一级", "二级")) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.Bg),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            FathomButton(
                text = if (pages.isEmpty()) "重置演示" else "底层主页",
                onClick = { if (pages.isEmpty()) pages = listOf("一级", "二级") },
                tone = FathomButtonTone.Ghost,
            )
        }
        FathomPageStack(
            pages = pages,
            pageId = { it },
            onBack = { pages = pages.dropLast(1) },
        ) { page ->
            Column(
                Modifier.fillMaxSize().padding(FathomSpace.lg),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
            ) {
                Text(
                    text = page,
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.White,
                )
                Text(
                    text = if (page == "一级") "第一级；按住返回缩成纸卡露出主页" else "第二级；按住返回缩成纸卡露出第一级",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.FgSoft,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
                    if (page == "一级") {
                        FathomButton(
                            text = "进入二级",
                            onClick = { pages = listOf("一级", "二级") },
                            size = FathomButtonSize.Small,
                        )
                    }
                    FathomButton(
                        text = "返回",
                        onClick = { pages = pages.dropLast(1) },
                        tone = FathomButtonTone.Ghost,
                        size = FathomButtonSize.Small,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimatedHeightLayoutSample() {
    var expanded by remember { mutableStateOf(true) }
    val holder = remember { mutableStateOf<AnimatedHeightLayout?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        FathomButton(
            text = if (expanded) "收起" else "展开",
            tone = FathomButtonTone.Ghost,
            onClick = {
                val next = !expanded
                expanded = next
                holder.value?.animateFold(next)
            },
        )
        AndroidView(
            factory = { ctx ->
                AnimatedHeightLayout(ctx).apply {
                    addView(
                        TextView(ctx).apply {
                            text = "换块时高度从旧值弹簧过渡到新值，父容器跟着重排。"
                            setTextColor(FathomColors.FgSoft.toArgb())
                        },
                    )
                    holder.value = this
                }
            },
        )
    }
}

/** 进行中的点阵球：只在跑的过程中摆。 */
@Composable
private fun WorkingOrbSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WorkingOrb(Modifier.size(18.dp), running = true)
            Text("正在读取服务状态", style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WorkingOrb(Modifier.size(18.dp), running = false)
            Text("停住的样子", style = MaterialTheme.typography.bodySmall, color = FathomColors.MutedDim)
        }
    }
}

/** 折光整屏动画：加载中折面一直翻浪，点「加载完成」看它整屏淡掉。 */
@Composable
private fun FoldLightFieldSample() {
    var loading by remember { mutableStateOf(true) }
    var shown by remember { mutableStateOf(true) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(260.dp)
                .background(FathomColors.Bg),
        ) {
            if (shown) FoldLightField(loading = loading, onGone = { shown = false })
        }
        FathomButton(
            text = if (loading) "加载完成" else "重新加载",
            onClick = {
                if (loading) {
                    loading = false
                } else {
                    shown = true
                    loading = true
                }
            },
            size = FathomButtonSize.Small,
        )
    }
}

/** 整屏加载遮罩：加载中折面一直翻浪，点「加载完成」看它整屏淡掉并自己撤掉。 */
@Composable
private fun FullScreenLoadingSample() {
    var loading by remember { mutableStateOf(true) }
    var round by remember { mutableStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(260.dp)
                .background(FathomColors.Bg),
        ) {
            key(round) { FathomFullScreenLoading(loading = loading) }
        }
        FathomButton(
            text = if (loading) "加载完成" else "重新加载",
            onClick = {
                if (loading) {
                    loading = false
                } else {
                    round++
                    loading = true
                }
            },
            size = FathomButtonSize.Small,
        )
    }
}

/** 淡入淡出容器：点按钮看一段文字淡出再淡入。 */
@Composable
private fun FathomFadeSample() {
    var visible by remember { mutableStateOf(true) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        Box(Modifier.height(40.dp), contentAlignment = Alignment.CenterStart) {
            FathomFade(visible = visible) {
                Text("已保存", style = MaterialTheme.typography.bodyMedium, color = FathomColors.White)
            }
        }
        FathomButton(
            text = if (visible) "藏起来" else "露出来",
            onClick = { visible = !visible },
            size = FathomButtonSize.Small,
        )
    }
}

/** 弹进来：点按钮重播一次，看气泡从偏下、小一号弹到位。 */
@Composable
private fun SpringInSample() {
    var round by remember { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            key(round) {
                MessageBubble(
                    text = "刚发出去的一条",
                    mine = true,
                    modifier = Modifier.springIn(key = round, origin = TransformOrigin(1f, 1f)),
                )
            }
        }
        FathomButton(
            text = "再弹一次",
            onClick = { round++ },
            size = FathomButtonSize.Small,
        )
    }
}

/** 对话内容：用户气泡靠右，AI 正文平铺。 */@Composable
private fun MessageBubbleSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        // 气泡自己贴合宽度，靠右由调用列的 Alignment.End 负责（长按菜单按这个框量）
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            MessageBubble(text = "帮我看下这台机器", mine = true)
        }
        MessageBubble(text = "正在读取内存占用，稍等。", mine = false)
    }
}

/** 工具过程：进行中 / 完成 / 出错三态。 */
@Composable
private fun ToolLineSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        ToolLine(title = "读取文件", detail = "build.gradle", state = "running")
        ToolLine(title = "搜索代码", detail = "PillButton", state = "done")
        ToolLine(title = "执行命令", detail = "权限不足", state = "error")
    }
}

/** 输入栏：胶囊输入 + 主按钮，忙碌时同一位置变「打断」。 */
@Composable
private fun ComposerSample() {
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Composer(
        text = text,
        onText = { text = it },
        busy = busy,
        onSend = { text = "" },
        onStop = { busy = false },
        modifier = Modifier.padding(horizontal = FathomSpace.xs),
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        modifier = Modifier.padding(top = FathomSpace.sm),
    ) {
        FathomButton(
            text = if (busy) "回到空闲" else "切到忙碌",
            tone = FathomButtonTone.Ghost,
            size = FathomButtonSize.Small,
            onClick = { busy = !busy },
        )
    }
}

/** 输入框：默认开渐隐与关掉渐隐两个形态并排摆，看到的就是实际手感。 */
@Composable
private fun FathomInputSample() {
    val faded = rememberTextFieldState("框内写到第三行，上下边缘才渐隐")
    val plain = rememberTextFieldState("")
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        FathomInput(
            state = faded,
            placeholder = "发消息…",
            modifier = Modifier.fillMaxWidth(),
        )
        FathomInput(
            state = plain,
            placeholder = "fade = false：关掉上下渐隐",
            fade = false,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 溢出渐隐：列表、输入框、限高卡片共用一个容器；开关关掉就只剩干净裁切。 */
private const val SAMPLE_COMPOSER_MAX_LINES = 2

/** 输入框渐隐浓度：和组件库 Composer 一致，压到九成——底色是卡面灰，淡了就看不出来。 */
private const val SAMPLE_COMPOSER_FADE_STRENGTH = 0.9f

@Composable
private fun FathomOverflowFadeSample() {
    var enabled by remember { mutableStateOf(true) }
    val field = rememberTextFieldState(
        "第一行：把这次改动写进组件库\n第二行：输入框超过两行就在框内自己滚\n第三行：往下滑看下边缘",
    )
    val fieldScroll = rememberScrollState()
    var cardOverflow by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        FathomSwitchRow(
            title = "溢出渐隐",
            subtitle = "哪边还有内容就淡哪边，输入框浓度九成；关掉后只剩干净裁切",
            checked = enabled,
            onCheckedChange = { enabled = it },
        )
        // 输入框：只留两行，滚动位置直接读字段自己的 scrollState
        // 滚到顶没有上方内容、滚到底没有下方内容，两侧各归各的
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(FathomRadius.pill))
                .background(FathomColors.Card)
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.lg),
        ) {
            val inputStyle = MaterialTheme.typography.bodyMedium
            Box(
                Modifier.fathomOverflowFade(
                    moreAbove = fieldScroll.value > 0,
                    moreBelow = fieldScroll.value < fieldScroll.maxValue,
                    enabled = enabled,
                    color = FathomColors.Card,
                    fadeHeight = FathomSpace.lg,
                    strength = SAMPLE_COMPOSER_FADE_STRENGTH,
                ),
            ) {
                BasicTextField(
                    state = field,
                    textStyle = inputStyle.copy(color = FathomColors.White),
                    cursorBrush = SolidColor(FathomColors.Accent),
                    lineLimits = TextFieldLineLimits.MultiLine(
                        minHeightInLines = 1,
                        maxHeightInLines = SAMPLE_COMPOSER_MAX_LINES,
                    ),
                    scrollState = fieldScroll,
                )
            }
        }
        // 卡片内部限高：内容被裁在下方，底部渐隐提示还能继续看
        FathomCard {
            FathomOverflowFade(
                moreAbove = false,
                moreBelow = cardOverflow,
                enabled = enabled,
                color = FathomColors.Card,
                modifier = Modifier.padding(FathomSpace.lg),
            ) {
                Text(
                    "卡片里塞了一段比卡片高的内容：超过三行就裁掉，底边压一道渐隐，"
                        + "用户一眼知道下面还有，不用去猜是不是排版断了。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.FgSoft,
                    maxLines = 3,
                    overflow = TextOverflow.Clip,
                    onTextLayout = { cardOverflow = it.multiParagraph.didExceedMaxLines },
                )
            }
        }
    }
}

/** 弹出按钮：点锚点从边上竖着冒一列，方向可切；每颗自带投影，进出都有动画。 */
@Composable
private fun FathomPopupActionsSample() {
    var open by remember { mutableStateOf(false) }
    var above by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf("还没点过") }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        FathomSwitchRow(
            title = "向上弹出",
            subtitle = "锚点靠屏幕底部往上排、靠顶部往下排；默认往下，两颗按钮自带投影与进出动画",
            checked = above,
            onCheckedChange = { above = it },
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        ) {
            FathomPopupActions(
                open = open,
                onDismiss = { open = false },
                side = if (above) FathomPopupSide.Above else FathomPopupSide.Below,
                actions = listOf(
                    FathomPopupAction(R.drawable.ic_settings, "设置") { last = "点了设置" },
                    FathomPopupAction(R.drawable.ic_list, "列表") { last = "点了列表" },
                ),
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(FathomRadius.row))
                        .background(FathomColors.PanelDark)
                        .clickable(role = Role.Button) { open = !open },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_list),
                        contentDescription = if (open) "收起操作" else "展开操作",
                        tint = if (open) FathomColors.White else FathomColors.FgSoft,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Text(
                text = last,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
            )
        }
    }
}

/** 文字菜单：长按锚点行弹出紧凑条目；删除单拎一条转红并加分隔线。 */
@Composable
private fun FathomMenuSample() {
    var open by remember { mutableStateOf(false) }
    var above by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf("长按下面这一行") }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        FathomSwitchRow(
            title = "向上弹出",
            subtitle = "锚点靠屏幕底部往上冒；默认往下，宽度随最长一条文字自然收窄",
            checked = above,
            onCheckedChange = { above = it },
        )
        FathomMenu(
            open = open,
            onDismiss = { open = false },
            side = if (above) FathomMenuSide.Above else FathomMenuSide.Below,
            items = listOf(
                FathomMenuItem("压缩(72%)") { last = "点了压缩" },
                FathomMenuItem("创建分支") { last = "点了创建分支" },
                FathomMenuItem("删除", danger = true, separatorBefore = true) { last = "点了删除" },
            ),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(FathomColors.PanelDark)
                    .combinedClickable(
                        onClick = { last = "短按行" },
                        onLongClick = { open = true },
                    )
                    .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
            ) {
                Text(
                    text = last,
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.FgSoft,
                )
            }
        }
    }
}

/** 弹窗：普通确认与破坏性动作两种形态，面板、字号、按钮全部由组件自己出。 */
@Composable
private fun FathomDialogSample() {
    var plain by remember { mutableStateOf(false) }
    var danger by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        FathomButton(text = "确认弹窗", onClick = { plain = true })
        FathomButton(text = "删除弹窗", onClick = { danger = true }, tone = FathomButtonTone.Danger)
    }
    if (plain) {
        FathomDialog(
            onDismiss = { plain = false },
            title = "保存这次修改？",
            message = "保存后立刻作用到这台守护，旧值不会留底。",
            confirm = FathomDialogAction("保存") { plain = false },
            cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent) { plain = false },
        )
    }
    if (danger) {
        FathomDialog(
            onDismiss = { danger = false },
            title = "删除这条记录？",
            message = "删除后不能从 App 里恢复。",
            confirm = FathomDialogAction("删除", tone = FathomButtonTone.Danger) { danger = false },
            cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent) { danger = false },
        )
    }
}

/** 状态胶囊：几档观感并排，行高与圆角一致；同一行只放一个。 */
@Composable
private fun FathomChipSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomChip("运行中", tone = FathomChipTone.Green)
            FathomChip("未连接", tone = FathomChipTone.Amber)
            FathomChip("已停止", tone = FathomChipTone.Red)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomChip("3 个", tone = FathomChipTone.Accent, padding = FathomChipPadding.Normal)
            FathomChip("默认", padding = FathomChipPadding.Normal)
            FathomChip("可点", tone = FathomChipTone.Green, onClick = {})
        }
    }
}

/** 分隔线：卡内分区用一条，行与行之间不画。 */
@Composable
private fun FathomDividerSample() {
    FathomCard {
        Column(Modifier.fillMaxWidth()) {
            Text(
                "上半区",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                modifier = Modifier.padding(FathomSpace.lg),
            )
            FathomDivider(Modifier.padding(horizontal = FathomSpace.lg))
            Text(
                "下半区",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.Muted,
                modifier = Modifier.padding(FathomSpace.lg),
            )
        }
    }
}

/** 竖分隔线：一卡两区，左右等宽。 */
@Composable
private fun FathomVerticalDividerSample() {
    FathomCard {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Text(
                "左栏",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                modifier = Modifier.weight(1f).padding(FathomSpace.lg),
            )
            FathomVerticalDivider()
            Text(
                "右栏",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.Muted,
                modifier = Modifier.weight(1f).padding(FathomSpace.lg),
            )
        }
    }
}

/** 分段选择：选中项强调浅底，等宽排开。 */
@Composable
private fun FathomSegmentedSample() {
    var picked by remember { mutableStateOf("跟随系统") }
    FathomSegmented(
        items = listOf("跟随系统", "浅色", "深色"),
        selected = picked,
        onSelect = { picked = it },
    )
}

/** 高度过渡：加载态换成三行真值时高度弹簧过去，不硬跳；点按钮来回切。 */
@Composable
private fun FathomResizeSample() {
    var loaded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        FathomCard(Modifier.fathomResize()) {
            Column(
                Modifier.fillMaxWidth().padding(FathomSpace.lg),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            ) {
                if (!loaded) {
                    LoadingHint("正在读取余额…")
                } else {
                    ResizeSampleRow("余额", "¥ 42.10")
                    ResizeSampleRow("本月消耗", "¥ 18.60")
                    ResizeSampleRow("到期时间", "12 月 31 日")
                }
            }
        }
        FathomButton(
            text = if (loaded) "回到加载态" else "读取完成",
            size = FathomButtonSize.Small,
            onClick = { loaded = !loaded },
        )
    }
}

@Composable
private fun ResizeSampleRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = FathomColors.MutedDim)
        Box(Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = FathomColors.White)
    }
}

/** 空态提示：一句灰字居中。 */@Composable
private fun EmptyHintSample() {
    EmptyHint("还没有对话")
}

/** 行内加载：跟在一行后面。 */
@Composable
private fun LoadingHintSample() {
    FathomCard {
        Row(
            Modifier.fillMaxWidth().padding(FathomSpace.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("磁盘占用", style = MaterialTheme.typography.bodyMedium, color = FathomColors.White)
            Box(Modifier.weight(1f))
            LoadingHint()
        }
    }
}

/** 整块加载：内容区整块占位。 */
@Composable
private fun LoadingBlockSample() {
    Box(Modifier.fillMaxWidth().height(140.dp)) {
        LoadingBlock("正在读取服务状态…")
    }
}

/** 下拉刷新：包住整页，指示器从最上方滑出。 */
@Composable
private fun FathomPullRefreshSample() {
    FathomPullRefresh(
        refreshing = false,
        onRefresh = {},
        modifier = Modifier.fillMaxWidth().height(120.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
            Text("下拉试试", style = MaterialTheme.typography.bodySmall, color = FathomColors.MutedDim)
        }
    }
}

/** 提示条：点按钮弹一句，2.6 秒自己退场。 */
@Composable
private fun NoticeSample() {
    val notice = rememberFathomNotice()
    Box(Modifier.fillMaxWidth().height(140.dp)) {
        FathomButton(
            text = "弹一句提示",
            onClick = { notice.show("设置已保存") },
            modifier = Modifier.align(Alignment.TopStart),
        )
        FathomNoticeHost(notice, Modifier.align(Alignment.BottomCenter))
    }
}

/** Markdown 正文：标题、列表、行内代码与色块。 */
@Composable
private fun MarkdownViewSample() {
    MarkdownView(
        markdown = """
            ## 段落标题

            正文里可以嵌**粗体**、`行内代码` 和色块 @c(#C0392B)。

            - 列表第一项
            - 列表第二项
        """.trimIndent(),
    )
}

/** 文档容器：静态正文 + 标题行插槽 + 文末键值块。 */
@Composable
private fun DocArticleSample() {
    DocArticle(
        markdown = "## 接口说明\n\n静态正文写在这里，接口地址与入参都不变。",
        blocks = listOf(
            DocBlock.Keys(
                "调用情况",
                listOf(
                    DocKeyValue("今日调用", "12 次"),
                    DocKeyValue("最近一次", "2 分钟前"),
                ),
            ),
        ),
    )
}

/** 侧边栏：三种用法都在这儿试——外部按钮、把手、常驻可收起（平板侧栏）；
 *  底部动作行只有一种形态：设置钉在左下角，右侧放扩展动作。 */
@Composable
private fun FathomDrawerSample() {
    var open by remember { mutableStateOf(true) }
    var docked by remember { mutableStateOf(false) }
    var handle by remember { mutableStateOf(false) }
    var action by remember { mutableStateOf("点左下角设置试试") }
    val items: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxSize().padding(FathomSpace.sm),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
        ) {
            FathomDrawerItem("搜索", selected = false, onClick = {})
            FathomDrawerItem("组件库", selected = true, onClick = {})
            FathomDrawerItem("接口", selected = false, onClick = {})
        }
    }
    // 右侧扩展动作：和设置同一行、同一尺寸（38dp 触区 / 22dp 图标）
    val actions: @Composable RowScope.() -> Unit = {
        Box(
            Modifier
                .size(FathomDrawerActionSize)
                .clip(CircleShape)
                .clickable(role = Role.Button) { action = "点了右侧扩展动作" }
                .semantics { contentDescription = "扩展动作" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_list),
                contentDescription = null,
                tint = FathomColors.FgSoft,
                modifier = Modifier.size(FathomDrawerActionIconSize),
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(
                text = "外部按钮",
                size = FathomButtonSize.Small,
                tone = if (!docked && !handle) FathomButtonTone.Primary else FathomButtonTone.Ghost,
                onClick = { docked = false; handle = false; open = true },
            )
            FathomButton(
                text = "把手",
                size = FathomButtonSize.Small,
                tone = if (!docked && handle) FathomButtonTone.Primary else FathomButtonTone.Ghost,
                onClick = { docked = false; handle = true; open = true },
            )
            FathomButton(
                text = "常驻可收起",
                size = FathomButtonSize.Small,
                tone = if (docked) FathomButtonTone.Primary else FathomButtonTone.Ghost,
                onClick = { docked = true; handle = true; open = true },
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(320.dp)
                .clip(RoundedCornerShape(FathomRadius.card))
                .background(FathomColors.Bg),
        ) {
            if (docked) {
                // 平板那种：侧栏占真实布局宽度，收起后正文自己补上来
                Row(Modifier.fillMaxSize()) {
                    FathomDrawer(
                        visible = open,
                        onDismiss = { open = false },
                        side = FathomDrawerSide.Start,
                        width = 160.dp,
                        docked = true,
                        toggle = FathomDrawerToggle.Handle,
                        onToggle = { open = !open },
                        content = items,
                        onSettings = { action = "点了左下角设置" },
                        footerActions = actions,
                    )
                    Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("正文自己补满", style = MaterialTheme.typography.bodySmall, color = FathomColors.MutedDim)
                    }
                }
            } else {
                Text(
                    "遮罩部分点一下关闭",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.align(Alignment.Center),
                )
                FathomDrawer(
                    visible = open,
                    onDismiss = { open = false },
                    side = FathomDrawerSide.Start,
                    width = FathomDrawerWidth.of(LocalConfiguration.current.screenWidthDp.dp),
                    toggle = if (handle) FathomDrawerToggle.Handle else FathomDrawerToggle.External,
                    onToggle = { open = !open },
                    content = items,
                    onSettings = {
                        action = "点了左下角设置"
                        open = false
                    },
                    footerActions = actions,
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!docked) {
                FathomButton(
                    text = "打开侧边栏",
                    size = FathomButtonSize.Small,
                    tone = FathomButtonTone.Ghost,
                    onClick = { open = true },
                )
            }
            Text(action, style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
        }
    }
}

/** 抽屉行：选中态自带强调底色，长标题自动省略。 */
@Composable
private fun FathomDrawerItemSample() {
    FathomCard {
        Column(
            Modifier.padding(FathomSpace.sm),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
        ) {
            FathomDrawerItem("组件库", selected = true, onClick = {})
            FathomDrawerItem("接口", selected = false, onClick = {})
            FathomDrawerItem("很长很长的一条菜单标题，超出会自动省略", selected = false, onClick = {})
        }
    }
}

/** 侧边导航栏：默认在左，切到右侧时整栏与分隔线一起换到正文右边。 */
@Composable
private fun FathomSideNavSample() {
    var side by remember { mutableStateOf(FathomDrawerSide.Start) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(
                text = "左侧（默认）",
                size = FathomButtonSize.Small,
                tone = if (side == FathomDrawerSide.Start) FathomButtonTone.Primary else FathomButtonTone.Ghost,
                onClick = { side = FathomDrawerSide.Start },
            )
            FathomButton(
                text = "右侧",
                size = FathomButtonSize.Small,
                tone = if (side == FathomDrawerSide.End) FathomButtonTone.Primary else FathomButtonTone.Ghost,
                onClick = { side = FathomDrawerSide.End },
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(200.dp)
                .clip(RoundedCornerShape(FathomRadius.card))
                .background(FathomColors.Bg),
        ) {
            FathomSideNav(
                side = side,
                width = 120.dp,
                nav = {
                    Column(
                        Modifier.fillMaxSize().padding(FathomSpace.sm),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
                    ) {
                        FathomDrawerItem("概览", selected = true, onClick = {})
                        FathomDrawerItem("排布", selected = false, onClick = {})
                        FathomDrawerItem("组件", selected = false, onClick = {})
                    }
                },
                content = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("正文", style = MaterialTheme.typography.bodyMedium, color = FathomColors.FgSoft)
                    }
                },
            )
        }
    }
}

/** 数字过渡：只滚数字，前后缀原地不动。 */
@Composable
private fun AnimatedNumberSample() {
    var used by remember { mutableIntStateOf(128) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        AnimatedNumber(
            value = used.toString(),
            prefix = "已使用 ",
            suffix = " MB",
            style = MaterialTheme.typography.titleMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(
                text = "变大",
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Ghost,
                onClick = { used += 64 },
            )
            FathomButton(
                text = "变小",
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Ghost,
                onClick = { used -= 64 },
            )
        }
    }
}

/** 宫格拖动排序：长按任意卡片进编辑态，拖它换位（可跨列），点它退出。 */
@Composable
private fun FathomReorderGridSample() {
    var slots by remember {
        mutableStateOf(
            listOf(
                FathomGridSlot("设备", 1),
                FathomGridSlot("工具坞", 1),
                FathomGridSlot("模型余额", 2),
                FathomGridSlot("服务", 3),
            ),
        )
    }
    var editing by remember { mutableStateOf(false) }
    FathomReorderGrid(
        slots = slots,
        editing = editing,
        onEditingChange = { editing = it },
        onSlotsChange = { slots = it },
        modifier = Modifier.fillMaxWidth(),
    ) { id ->
        FathomCard {
            Text(
                text = id,
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                modifier = Modifier.padding(FathomSpace.md),
            )
        }
    }
}

/** 图标按钮（自定义内容）：按钮壳照组件库，图标自己画；三档尺寸与平涂/玻璃两档。 */
@Composable
private fun FathomIconButtonSlotSample() {
    var count by remember { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FathomIconButtonSlot(
                contentDescription = "发送",
                onClick = { count++ },
                edge = 44.dp,
                background = FathomColors.AccentSoft,
                tint = FathomColors.Accent,
            ) { tint, _ ->
                Icon(
                    painterResource(R.drawable.ic_settings),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            }
            FathomIconButtonSlot(
                contentDescription = "平涂小钮",
                onClick = { count++ },
                edge = 32.dp,
                glass = false,
                background = FathomColors.CardInner,
            ) { tint, _ ->
                Icon(
                    painterResource(R.drawable.ic_list),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = "点了 $count 下",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
            )
        }
    }
}

/** 卡片组：同分区多张卡时由组件定间距，不会两张贴在一起。 */
@Composable
private fun FathomCardGroupSample() {
    FathomCardGroup {
        FathomCard {
            Text(
                "第一张卡",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                modifier = Modifier.padding(FathomSpace.lg),
            )
        }
        FathomCard {
            Text(
                "第二张卡：组内间距由 FathomCardGroup 统一给",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.FgSoft,
                modifier = Modifier.padding(FathomSpace.lg),
            )
        }
    }
}

/** 子页面列表：子页里一列条目的统一容器，项与项之间固定 10dp。 */
@Composable
private fun FathomSubPageListSample() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.Bg),
    ) {
        FathomSubPageList(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(FathomSpace.md),
        ) {
            items(3) { index ->
                FathomListCard(
                    title = "列表项 ${index + 1}",
                    subtitle = "与下一项固定隔 10dp",
                    onClick = {},
                )
            }
        }
    }
}

/** 列表项卡：一项一张卡，动作贴右端；整卡可点时动作不会串。 */
@Composable
private fun FathomListCardSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.groupGap)) {
        FathomListCard(
            title = "文件传输",
            subtitle = "端口 8080 · 刚刚",
            titleTrailing = { FathomChip("运行中", tone = FathomChipTone.Green) },
            trailing = { FathomToggleSwitch(checked = true, onCheckedChange = null) },
            onClick = {},
        )
        FathomListCard(
            title = "日志服务",
            subtitle = "已停止",
            subtitleColor = FathomColors.MutedDim,
            onClick = {},
        )
    }
}

/** 表格文件预览：表头冻结、整块横滑、正文竖滚。 */
@Composable
private fun SheetTableSample() {
    SheetTable(
        header = listOf("名称", "大小", "修改时间"),
        rows = listOf(
            listOf("build.gradle.kts", "2.1 KB", "刚刚"),
            listOf("settings.gradle.kts", "384 B", "昨天"),
            listOf("开始", "1.2 GB", "12-08 14:20"),
        ),
        modifier = Modifier.fillMaxWidth().height(180.dp),
    )
}

/** 回到最新：列表滑离底部时浮出，点一下回到底。 */
@Composable
private fun FathomBackToBottomSample() {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .fillMaxWidth()
            .height(180.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.Card),
    ) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(FathomSpace.md),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        ) {
            items(30) { index ->
                Text(
                    "第 ${index + 1} 条消息",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.FgSoft,
                )
            }
        }
        FathomBackToBottom(
            state = state,
            onClick = { scope.launch { state.animateScrollToItem(29) } },
            modifier = Modifier.align(Alignment.BottomEnd).padding(FathomSpace.md),
        )
    }
}

/** 整页横滑：划出足够距离回调一次，不跟手、不改布局。 */
@Composable
private fun FathomHorizontalSwipeSample() {
    var last by remember { mutableStateOf("左右划一下这块区域") }
    Box(
        Modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.Card)
            .fathomHorizontalSwipe(
                onSwipeLeft = { last = "向左划：切下一条" },
                onSwipeRight = { last = "向右划：切上一条" },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = last,
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.FgSoft,
        )
    }
}

/** 侧栏滑动开合：往右划开左栏、往左划开右栏，反方向收起。 */
@Composable
private fun FathomSidebarSwipeSample() {
    var startOpen by remember { mutableStateOf(false) }
    var endOpen by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.Card)
            .fathomSidebarSwipe(
                startOpen = startOpen,
                endOpen = endOpen,
                onOpenStart = { startOpen = true },
                onOpenEnd = { endOpen = true },
                onClose = {
                    if (startOpen) startOpen = false else endOpen = false
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "往右划展开左侧栏，往左划展开右侧栏",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
            Text(
                text = when {
                    startOpen -> "左侧栏开着"
                    endOpen -> "右侧栏开着"
                    else -> "两侧都收着"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                modifier = Modifier.padding(top = FathomSpace.sm),
            )
        }
    }
}

/** 底部抽屉：从底边滑上来的玻璃面板，点遮罩或返回退下。 */
@Composable
private fun FathomBottomDrawerSample() {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        FathomButton(text = "打开底部抽屉", onClick = { open = true })
        Box(
            Modifier
                .fillMaxWidth()
                .height(260.dp)
                .clip(RoundedCornerShape(FathomRadius.card))
                .background(FathomColors.Bg),
        ) {
            Text(
                "底下的页面内容",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.Muted,
                modifier = Modifier.align(Alignment.Center),
            )
            FathomBottomDrawer(
                visible = open,
                onDismiss = { open = false },
                predictiveBack = { open = false },
                heightFraction = 0.7f,
                blockGestures = true,
            ) {
                Column(
                    Modifier.padding(FathomSpace.lg),
                    verticalArrangement = Arrangement.spacedBy(FathomSpace.groupGap),
                ) {
                    FathomListCard(title = "列表项一", subtitle = "抽屉里只放列表", onClick = {})
                    FathomListCard(title = "列表项二", subtitle = "不带页头", onClick = {})
                }
            }
        }
    }
}

/** 就地浮层：位置由调用点算好，管进出场与点外收起。 */
@Composable
private fun FathomGlassPopoverSample() {
    var open by remember { mutableStateOf(false) }
    val offset = with(LocalDensity.current) { IntOffset(24.dp.roundToPx(), 72.dp.roundToPx()) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(260.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.Bg),
    ) {
        FathomButton(
            text = if (open) "收起浮层" else "打开浮层",
            onClick = { open = !open },
            modifier = Modifier.padding(FathomSpace.md),
        )
        FathomGlassPopover(
            open = open,
            onDismiss = { open = false },
            offset = offset,
            modifier = Modifier.width(200.dp),
        ) {
            Column(
                Modifier.padding(FathomSpace.lg),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            ) {
                Text("内容自定义", style = MaterialTheme.typography.bodyMedium, color = FathomColors.White)
                Text(
                    "位置由 offset 给，点面板外收起",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.FgSoft,
                )
            }
        }
    }
}

/** 玻璃图标按钮：压在彩色/会动的底上才看得出透光。 */
@Composable
private fun FathomGlassIconButtonSample() {
    var count by remember { mutableIntStateOf(0) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(120.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.AccentSoft),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FathomGlassIconButton(
                contentDescription = "设置",
                onClick = { count++ },
                tint = FathomColors.Accent,
            ) { tint, _ ->
                Icon(
                    painterResource(R.drawable.ic_settings),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            }
            FathomGlassIconButton(
                contentDescription = "列表",
                onClick = { count++ },
            ) { tint, _ ->
                Icon(
                    painterResource(R.drawable.ic_list),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                "点了 $count 下",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.FgSoft,
            )
        }
    }
}

/** 页面录区：挂了 source 的那层，玻璃按 Haze 糊；页面没给录区时退回实底。 */
@Composable
private fun FathomBackdropSample() {
    val backdrop = rememberFathomBackdrop()
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        Text(
            text = "下面这块玻璃压在挂了 source 的底上，走 Haze 模糊（Android 12 起）；页面没给录区或录区里没挂 source 时退回实底。",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Muted,
        )
        CompositionLocalProvider(LocalFathomBackdrop provides backdrop) {
            Box(Modifier.fillMaxWidth().height(120.dp)) {
                // source 与玻璃是兄弟：玻璃不能挂在 source 里面（Haze 不采祖先 source）
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(FathomRadius.card))
                        .background(FathomColors.GreenSoft)
                        .fathomBackdropSource(backdrop),
                )
                FathomGlassSurface(
                    modifier = Modifier.fillMaxWidth().height(96.dp).align(Alignment.Center),
                    shape = RoundedCornerShape(FathomRadius.card),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "这块玻璃走 Haze",
                            style = MaterialTheme.typography.bodyMedium,
                            color = FathomColors.White,
                        )
                    }
                }
            }
        }
    }
}

/** 玻璃面板：任意形状，压在页面背景上让底透上来。 */
@Composable
private fun FathomGlassSurfaceSample() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.AccentSoft),
    ) {
        FathomGlassSurface(
            modifier = Modifier.fillMaxWidth().height(112.dp).align(Alignment.Center),
            shape = RoundedCornerShape(FathomRadius.card),
            fallback = FathomColors.PanelDark,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "面板形状、圆角与边光都归组件，页面只放内容",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.White,
                )
            }
        }
    }
}

/** 滚动边缘渐隐（透明版）：内容滚出边缘时本身淡掉，不填底色。 */
@Composable
private fun FathomScrollEdgeFadeSample() {
    val state = rememberLazyListState()
    Box(
        Modifier
            .fillMaxWidth()
            .height(180.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.AccentSoft),
    ) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().fathomScrollEdgeFade(state),
            contentPadding = PaddingValues(vertical = FathomSpace.md),
        ) {
            items(24) { index ->
                Text(
                    text = "第 ${index + 1} 行滚出边缘时化开",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.White,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = FathomSpace.lg, vertical = FathomSpace.xs),
                )
            }
        }
    }
}

/** 子页面骨架：所有子页共用一个底子，只换标题、动作与内容。 */
@Composable
private fun FathomSubPageSample() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(300.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.Bg),
    ) {
        FathomSubPage(
            title = "子页面",
            onBack = {},
            insetTop = false,
            actions = { FathomChip("3 项", tone = FathomChipTone.Accent) },
            modifier = Modifier.fillMaxSize(),
        ) { topInset ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(top = topInset)
                    .padding(FathomSpace.pageEdge),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.groupGap),
            ) {
                FathomListCard(title = "列表项一", subtitle = "同一底子，只换内容", onClick = {})
                FathomListCard(title = "列表项二", subtitle = "页头与返回钮不用重写", onClick = {})
            }
        }
    }
}

/** 顶栏模板：通栏玻璃浮在滚动内容上，正文按实测高度让出顶栏并滚到玻璃底下。 */
@Composable
private fun FathomTopBarSample() {
    val backdrop = rememberFathomBackdrop()
    var topInset by remember { mutableStateOf(0.dp) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.AccentSoft),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().fathomBackdropSource(backdrop),
            contentPadding = PaddingValues(top = topInset + FathomSpace.md, bottom = FathomSpace.md),
        ) {
            items(24) { index ->
                Text(
                    text = "第 ${index + 1} 行从顶栏玻璃底下滚过去",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.White,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.xs),
                )
            }
        }
        FathomTopBar(
            backdrop = backdrop,
            onHeightChanged = { topInset = it },
            statusBarInset = false,
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("顶栏", style = MaterialTheme.typography.titleMedium, color = FathomColors.White)
                Spacer(Modifier.weight(1f))
                Text("标准模板", style = MaterialTheme.typography.labelSmall, color = FathomColors.Muted)
            }
        }
    }
}

/** 子页空态：占满内容区、居中一句说明。 */
@Composable
private fun FathomSubPageHintSample() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(96.dp)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.Bg),
    ) {
        FathomSubPageHint("这里还没有内容")
    }
}

/** 主题入口：包一层即接上组件库配色与字体。 */
@Composable
private fun FathomThemeSample() {
    FathomTheme {
        Text("主题内的正文", style = MaterialTheme.typography.bodyMedium, color = FathomColors.White)
    }
}

/** 可多选行：选择态出勾选框，长按/点按切换。 */
@Composable
private fun SelectableRowSample() {
    var selecting by remember { mutableStateOf(true) }
    var checked by remember { mutableStateOf(false) }
    SelectableRow(
        selecting = selecting,
        checked = checked,
        onClick = { checked = !checked },
        onLongClick = { selecting = !selecting },
    ) {
        Text("一条可多选的列表项", style = MaterialTheme.typography.bodyMedium, color = FathomColors.White)
    }
}

/** 勾选方块：选中与未选中两态。 */
@Composable
private fun CheckMarkSample() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckMark(true)
        CheckMark(false)
    }
}

/** 竖条加载动画：三根错相律动。 */
@Composable
private fun BarsLoadingSample() {
    BarsLoading()
}

/** 列表加载闸门：加载中只显示竖条，完成切内容。 */
@Composable
private fun ListGateSample() {
    var loading by remember { mutableStateOf(true) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        FathomButton(text = if (loading) "显示内容" else "切回加载", onClick = { loading = !loading })
        Box(Modifier.fillMaxWidth().height(120.dp)) {
            ListGate(loading = loading) {
                Text("列表内容已就位", style = MaterialTheme.typography.bodyMedium, color = FathomColors.White)
            }
        }
    }
}

/** 封面图：空地址显示占位渐变。 */
@Composable
private fun CoverImageSample() {
    Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        CoverImage(url = "", size = 64.dp, radius = 10.dp)
        CoverImage(url = "", size = 48.dp, radius = 8.dp)
    }
}

/** 头像：空地址显示深色底。 */
@Composable
private fun AvatarImageSample() {
    AvatarImage(url = "", size = 48.dp)
}

/** 封面模糊底：无封面时显示近黑占位。 */
@Composable
private fun CoverBlurBackgroundSample() {
    Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(FathomRadius.card))) {
        CoverBlurBackground(url = "", startColor = 0xFF2B2B3A, endColor = 0xFF0B0B0F)
    }
}

/** 封面光晕底：封面未到位时用调色板色斑兜底。 */
@Composable
private fun CoverAuraBackgroundSample() {
    Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(FathomRadius.card))) {
        CoverAuraBackground(url = "", colors = listOf(0xFF5B5BD6, 0xFFEC4141, 0xFF22C7D6, 0xFF1A1A24))
    }
}

/** 调色板背景：四色柔和色斑构图。 */
@Composable
private fun PaletteBackgroundSample() {
    Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(FathomRadius.card))) {
        PaletteBackground(colors = listOf(0xFF5B5BD6, 0xFFEC4141, 0xFF22C7D6, 0xFF1A1A24), animated = true)
    }
}

/** 热度火苗：四档热度形态。 */
@Composable
private fun HeatFlameSample() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(20, 65, 90, 100).forEach { HeatFlame(popularity = it) }
    }
}

