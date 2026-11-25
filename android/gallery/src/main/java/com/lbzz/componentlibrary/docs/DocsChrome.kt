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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.R
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerHandleHeight
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import kotlinx.coroutines.delay

/**
 * 页头口径：侧栏换成把手（`FathomDrawerToggle.Handle`）之后，左上角那个菜单按钮不再出现；
 * 手机上把手浮在页头最左，标题要从它右边开始。
 *
 * 由根页面 `DevDocsApp` 统一提供，各页面的 `onMenu` 参数原样留着——按钮出不出现、
 * 左边让不让位只在这里说一次，不在每个页面各写一遍（2026-11-18 用户定）。
 */
internal data class DocsChrome(
    val showMenu: Boolean = true,
    val startInset: Dp = 0.dp,
    /**
     * 页内二级页回报口：页面自己再压一层（服务日志、隧道明细、文件阅读器……）时调它，
     * 根页面据此收掉侧栏与把手——子页面首行是返回键，把手浮上去就正好压在返回键的位置
     * （2026-11-25 用户定：子页面一律不显示把手）。
     *
     * 离开这一层时记得回报 false（`DisposableEffect` 的 `onDispose`）。
     */
    val onSubPage: (Boolean) -> Unit = {},
)

internal val LocalDocsChrome = compositionLocalOf { DocsChrome() }

/** 正文最大阅读宽度：文档、记忆、接口、字体各页同一档，超宽居中限宽。 */
internal val DocsTextMax = 880.dp

/**
 * 文档页版式（唯一口径，2026-11-18 用户定）：
 *
 * 1. **标题位只有页头一处**：文档名在 [DevTopBar]，正文里与页名重复的一级标题不再渲染；
 * 2. **副标题紧贴标题**：类型、来源、更新时间这类一行元信息放在标题正下方 [titleToSubtitle]，
 *    与正文同一条左栏，没有内容就不占位；
 * 3. **正文从标题下 [headerToBody] 起**：页头与正文之间必须有这一档空白，不许首行顶到标题；
 * 4. **正文不让位，只有标题行让位**：把手是悬浮的、不占列宽，正文左端只留 [FathomSpace.pageEdge]，
 *    不被推到把手右边；页头在标题前补 [DocsChrome.startInset]，让标题落在把手右侧，行高按
 *    [FathomDrawerHandleHeight] 撑开，标题中线与把手中线重合（方寸同款，2026-11-18 用户定）。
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
 * 侧栏把手是悬浮层、不参与布局，所以正文不被它推右；让位只在页头标题行做（见 [DevTopBar]）。
 * 页面自己只负责纵向滚动与上下间距，不再写 `pageEdge` 或 `widthIn`。
 *
 * 系统栏由这一层让开：外壳整棵不再让位（否则侧栏、页面层都缩在状态栏下面），
 * 页面正文自己让开状态栏与手势条，侧栏这类浮层照旧通到屏幕边（2026-11-22 用户定）。
 */
@Composable
internal fun DocsPageColumn(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = DocsTextMax + FathomSpace.pageEdge * 2)
                .fillMaxSize()
                .padding(start = FathomSpace.pageEdge, end = FathomSpace.pageEdge),
            content = content,
        )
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
 * - 上边距 [FathomSpace.sm] ＋ 最小行高 [FathomDrawerHandleHeight]，标题垂直居中后
 *   中线正好落在把手中线（把手顶边距 sm + 半高 19dp）上，横着也不会被把手压住；
 * - 左侧先让出 [DocsChrome.startInset]：这是把手占的横向位置，正文不让、只有这一行让；
 * - `showMenu` 形态（老页面顶栏放菜单按钮）由调用方自己塞按钮，这里不管。
 */
@Composable
internal fun DevHeaderRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val chrome = LocalDocsChrome.current
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = FathomSpace.sm)
            .heightIn(min = FathomDrawerHandleHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (chrome.startInset > 0.dp) Spacer(Modifier.width(chrome.startInset))
        content()
    }
}

/**
 * AI资产各页共用的页头条：左上角是侧边栏入口（把手形态下不出现），右边放当前页自己的动作。
 * 页面标题只在这里出现一次，正文里不再重复。
 *
 * 横向边距由 [DocsPageColumn] 给（pageEdge），标题额外让开 [DocsChrome.startInset]，
 * 让标题左沿落在把手右沿之外；正文不跟着让位。子页面不挂把手，根页面把 startInset 给 0，
 * 标题就从 pageEdge 起（2026-11-22 用户定）。
 * 行高由 [DevHeaderRow] 撑开，标题中线与把手中线重合（方寸同款，2026-11-18 用户定）。
 */
@Composable
internal fun DevTopBar(
    title: String,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val chrome = LocalDocsChrome.current
    DevHeaderRow(modifier) {
        if (chrome.showMenu) {
            FathomIconButton(
                icon = painterResource(R.drawable.ic_menu),
                contentDescription = "打开侧边栏",
                onClick = onMenu,
                size = FathomButtonSize.Small,
                shape = FathomButtonShape.Square,
            )
            Spacer(Modifier.width(FathomSpace.sm))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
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

/**
 * 搜索框：面板底色 + 细边，空的时候不显示任何提示语（用户要求），有内容时右侧给一个清除。
 * 全 App 只有首页一个搜索，别处不要再写第二个输入框。
 */
@Composable
internal fun DocsSearchField(
    query: String,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.Panel)
            .border(1.dp, FathomColors.Border, RoundedCornerShape(FathomRadius.pill))
            .padding(start = FathomSpace.lg, end = FathomSpace.md, top = FathomSpace.md, bottom = FathomSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = FathomColors.White),
            cursorBrush = SolidColor(FathomColors.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.weight(1f),
        )
        if (query.isNotEmpty()) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(FathomRadius.full))
                    .clickable(role = Role.Button) { onQuery("") }
                    .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xxs),
            ) {
                Text(
                    text = "✕",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.Muted,
                )
            }
        }
    }
}
