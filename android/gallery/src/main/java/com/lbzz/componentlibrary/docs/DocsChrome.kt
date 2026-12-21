package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.R
import com.lbzz.guard.components.FathomBackdrop
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerHandleHeight
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.LocalFathomBackdrop
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomTopBar
import com.lbzz.guard.components.rememberFathomBackdrop
import kotlinx.coroutines.delay

/** 正文最大阅读宽度：文档、记忆、接口各页同一档，超宽居中限宽。 */
internal val DocsTextMax = 880.dp

/**
 * 文档页版式（唯一口径，2026-11-18 用户定）：
 *
 * 1. **标题位只有页头一处**：文档名在 [DevTopBar]，正文里与页名重复的一级标题不再渲染；
 * 2. **副标题紧贴标题**：类型、来源、更新时间这类一行元信息放在标题正下方 [titleToSubtitle]，
 *    与正文同一条左栏，没有内容就不占位；
 * 3. **正文从标题下 [headerToBody] 起**：页头与正文之间必须有这一档空白，不许首行顶到标题；
 * 4. **页头与正文同一条左栏**：左端都从 [FathomSpace.pageEdge] 起，页头行高按
 *    [FathomDrawerHandleHeight] 撑开。
 */
internal object DocsLayout {
    /** 页头标题到底下那行副标题。 */
    val titleToSubtitle = FathomSpace.xxs

    /** 页头（或副标题）到正文首行。 */
    val headerToBody = FathomSpace.xl
}

/**
 * 正文的横向栏：只让开 `pageEdge`，超宽居中限宽。
 *
 * 页面自己只负责纵向滚动与上下间距，不再写 `pageEdge` 或 `widthIn`。
 *
 * 系统栏由这一层让开：外壳整棵不让位，页面正文自己让开状态栏与手势条。
 *
 * [edge] 是正文左右边距，默认 `pageEdge`；文件阅读页这类「正文卡片直接铺满两边」的页传 0，
 * 页头自己补回 `pageEdge`，免得返回键贴到屏幕边（2026-11-27 用户定：文档查看左右太空）。
 *
 * [topInset] 默认让开状态栏；外层已经用 [com.lbzz.guard.components.FathomPullRefresh]
 * 让过一次的页面传 false，不然状态栏让两遍、内容白空一截。
 *
 * [maxWidth] 是正文最大阅读宽，默认 [DocsTextMax]（文档类页面超宽居中）；
 * 卡片宫格这类本来就按列铺开的页面传 null，直接铺满可用宽度，不在平板两侧留大片空白。
 */
@Composable
internal fun DocsPageColumn(
    modifier: Modifier = Modifier,
    edge: Dp = FathomSpace.pageEdge,
    topInset: Boolean = true,
    maxWidth: Dp? = DocsTextMax,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier
            .fillMaxSize()
            .then(if (topInset) Modifier.statusBarsPadding() else Modifier)
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .then(
                    if (maxWidth != null) Modifier.widthIn(max = maxWidth + edge * 2)
                    else Modifier.fillMaxWidth(),
                )
                .fillMaxSize()
                .padding(start = edge, end = edge),
            content = content,
        )
    }
}

/**
 * 带标准顶栏的页面骨架：顶栏是通栏玻璃、浮在整屏内容之上，内容层拿顶栏实测高度与录区，
 * 自己挂录区并给滚动内容留上内边距，正文才会从玻璃底下滚过去。
 */
@Composable
internal fun DocsPageScaffold(
    modifier: Modifier = Modifier,
    edge: Dp = FathomSpace.pageEdge,
    maxWidth: Dp? = DocsTextMax,
    topBar: @Composable (FathomBackdrop, (Dp) -> Unit) -> Unit,
    content: @Composable (Dp, FathomBackdrop) -> Unit,
) {
    // 优先用 App 根的共享录区，侧栏/抽屉等叠层和正文玻璃才采同一份 source
    val inheritedBackdrop = LocalFathomBackdrop.current
    val ownBackdrop = rememberFathomBackdrop()
    val backdrop = inheritedBackdrop ?: ownBackdrop
    var topBarHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    // 状态栏内不画内容：顶栏玻璃贴着窗口上沿，录区伸进状态栏会被窗口边界钳住，
    // 滚动时最上方跟着跳色；正文视口从状态栏下沿开始，钳边只采到恒定底色。
    val statusBarInset = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
    Box(
        modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            Modifier
                .then(
                    if (maxWidth != null) Modifier.widthIn(max = maxWidth + edge * 2)
                    else Modifier.fillMaxWidth(),
                )
                .fillMaxSize()
                .padding(top = statusBarInset)
                .padding(start = edge, end = edge),
        ) {
            content((topBarHeight - statusBarInset).coerceAtLeast(0.dp), backdrop)
        }
        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
            topBar(backdrop) { topBarHeight = it }
        }
    }
}

/** 页头副标题：与标题同一栏，紧贴其下 [DocsLayout.titleToSubtitle]；空串不要调用。 */
@Composable
internal fun DocsSubtitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = FathomColors.MutedDim,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = DocsLayout.titleToSubtitle),
    )
}

/**
 * 页面自己的侧栏（文档目录、记忆分类、功能模块树）：与 App 左侧侧栏同一套，浮在整页之上。
 *
 * 它是侧边栏，就按侧边栏的规矩来：通高、贴屏幕边，盖住页头顶栏（2026-11-22 用户定）。
 * 所以不能放进 [DocsPageColumn] 的正文区、也不能塞进页头下面那个 `weight` 盒子里——
 * 那里左右各让了 `pageEdge`，面板会缩进正文、右边空一截、上面被页头压着；
 * 必须作为整页的兄弟层挂在页面最外层（下拉刷新之外）。
 */
@Composable
internal fun DocsPageSidePanel(
    visible: Boolean,
    onDismiss: () -> Unit,
    panel: @Composable () -> Unit,
) {
    FathomDrawer(
        visible = visible,
        onDismiss = onDismiss,
        side = FathomDrawerSide.End,
        width = FathomDrawerWidth.of(LocalConfiguration.current.screenWidthDp.dp),
        content = panel,
    )
}

/**
 * 页头行：各页第一行统一走这里，别各自拼 `Row`。
 *
 * 上边距 [FathomSpace.sm] ＋ 最小行高 [FathomDrawerHandleHeight]，退回键与标题在这一行垂直居中。
 */
@Composable
internal fun DevHeaderRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = FathomSpace.sm)
            .heightIn(min = FathomDrawerHandleHeight),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * AI资产各页共用的页头条：左边（子页面）返回键或标题，右边放当前页自己的动作。
 * 页面标题只在这里出现一次，正文里不再重复。
 *
 * 横向边距由 [DocsPageColumn] 给（pageEdge），标题就从 pageEdge 起。
 * 行高由 [DevHeaderRow] 撑开。
 *
 * [onBack] 非空＝页内压下去的一层（同一页里点进去的层级）或从首页卡片进来的板块页，
 * 左上角摆返回键；点它回到上一层级，与系统返回键同一个动作。
 */
@Composable
internal fun DevTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    backdrop: FathomBackdrop? = LocalFathomBackdrop.current,
    onHeightChanged: (Dp) -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    FathomTopBar(
        modifier = modifier,
        backdrop = backdrop,
        onHeightChanged = onHeightChanged,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Row(
                Modifier
                    .widthIn(max = DocsTextMax + FathomSpace.pageEdge * 2)
                    .fillMaxWidth()
                    .padding(
                        start = FathomSpace.pageEdge,
                        top = FathomSpace.sm,
                        end = FathomSpace.pageEdge,
                        bottom = FathomSpace.md,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    FathomIconButton(
                        icon = painterResource(R.drawable.ic_back),
                        contentDescription = "返回上一层级",
                        onClick = onBack,
                        size = FathomButtonSize.Small,
                        shape = FathomButtonShape.Square,
                    )
                    Spacer(Modifier.width(FathomSpace.sm))
                }
                if (subtitle != null) {
                    Column(Modifier.weight(1f)) {
                        Box(
                            Modifier.heightIn(min = FathomDrawerHandleHeight),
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
                        DocsSubtitle(subtitle)
                    }
                } else {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FathomColors.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                actions()
            }
        }
    }
}

/**
 * 复制动作：点一下把文字放进剪贴板，并短暂变成蓝色「已复制」。
 * 只用端上一份实现，别处不要再写「复制完没反馈」的裸 Text。
 */
@Composable
internal fun CopyChip(text: String, modifier: Modifier = Modifier, label: String = "复制") {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Text(
        text = if (copied) "已复制" else label,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = if (copied) FathomColors.Accent else FathomColors.Muted,
        modifier = modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (copied) FathomColors.AccentSoft else Color.Transparent)
            .clickable {
                copyToClipboard(context, text)
                copied = true
            }
            .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
    )
}

/** 文档里的 `{{base}}` 换成设置页里的当前接口地址（没设置时是自动选中的那一档）。 */
internal fun withBase(markdown: String, base: String): String =
    if (markdown.contains(DocsApi.BASE_TOKEN)) markdown.replace(DocsApi.BASE_TOKEN, base) else markdown
