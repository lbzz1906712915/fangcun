package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 子页面骨架：所有子页共用这一个底子，只换内容。
 *
 * 形态是通栏玻璃顶栏（返回 + 标题 + 动作）浮在内容之上，正文按回传的 [topInset] 留出
 * 顶栏高度后可以从玻璃底下滚过去；页头动作、标题位替换、副横条、下拉刷新都是插槽。
 * 一个子页就写「标题 + 内容」，不要复制页头、返回钮与状态栏让位——这些口径只在这里改。
 *
 * [inDrawer] 为 true 时不画页头（抽屉里的子页没有标题、也没有返回），动作改成贴右的一条窄行；
 * 底色由抽屉给，这里也不再铺。
 */
@Composable
fun FathomSubPage(
    title: String,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** 是否自己让开状态栏；嵌在已经让过状态栏的外壳里时传 false。 */
    insetTop: Boolean = true,
    /** 装在底部抽屉里：不画页头、不铺页面底色。 */
    inDrawer: Boolean = false,
    /** 页头右端的动作；抽屉里同样保留，贴右排一条。 */
    actions: (@Composable RowScope.() -> Unit)? = null,
    /** 页头与内容区之间的横条（chips、分段控件这类）。 */
    subHeader: (@Composable () -> Unit)? = null,
    /** 页头标题位换成这个（文件页要摆项数/隐藏数）：给了就不画 [title] 文本。 */
    titleContent: (@Composable () -> Unit)? = null,
    /** 下拉刷新：true 时指示器常驻在页面顶部，直到数据回来。 */
    refreshing: Boolean = false,
    /** 传了就启用下拉刷新；不传的页面（如纯表单）不挂手势。 */
    onRefresh: (() -> Unit)? = null,
    /** 内容区；参数 [topInset] 是顶栏在状态栏以下占掉的高度，滚动内容按它留上内边距才会从玻璃底下滚过去。 */
    content: @Composable ColumnScope.(topInset: Dp) -> Unit,
) {
    if (inDrawer) {
        val shell = modifier.fillMaxSize()
        val body: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize()) {
                if (actions != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(
                                start = FathomSpace.pageEdge,
                                top = FathomSpace.lg,
                                end = FathomSpace.pageEdge,
                                bottom = FathomSpace.xs,
                            ),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) { actions() }
                }
                Spacer(Modifier.height(FathomSpace.lg))
                subHeader?.invoke()
                Column(Modifier.fillMaxWidth().weight(1f)) { content(0.dp) }
            }
        }
        if (onRefresh == null) {
            body()
        } else {
            FathomPullRefresh(refreshing = refreshing, onRefresh = onRefresh, modifier = shell) {
                body()
            }
        }
        return
    }

    // 优先用 App 根的共享录区，侧栏/抽屉等叠层和正文玻璃才采同一份 source
    val inheritedBackdrop = LocalFathomBackdrop.current
    val ownBackdrop = rememberFathomBackdrop()
    val backdrop = inheritedBackdrop ?: ownBackdrop
    var topBarHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    // 状态栏内不画内容：顶栏玻璃贴着窗口上沿，录区伸进状态栏会被窗口边界钳住，
    // 滚动时最上方跟着跳色；正文视口从状态栏下沿开始，钳边只采到恒定底色。
    val statusBarInset = with(density) {
        if (insetTop) WindowInsets.statusBars.getTop(density).toDp() else 0.dp
    }
    val topInset = (topBarHeight - statusBarInset).coerceAtLeast(0.dp)
    Box(modifier.fillMaxSize().background(FathomColors.Bg)) {
        val contentModifier = Modifier
            .fillMaxSize()
            .background(FathomColors.Bg)
            .fathomBackdropSource(backdrop)
        if (onRefresh == null) {
            Column(contentModifier.padding(top = statusBarInset)) { content(topInset) }
        } else {
            FathomPullRefresh(
                refreshing = refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize().padding(top = statusBarInset),
            ) {
                Column(contentModifier) { content(topInset) }
            }
        }
        FathomTopBar(
            modifier = Modifier.align(Alignment.TopCenter),
            backdrop = backdrop,
            statusBarInset = insetTop,
            onHeightChanged = { topBarHeight = it },
        ) {
            Row(
                Modifier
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
                    BackChip(onBack)
                    Spacer(Modifier.width(FathomSpace.md))
                }
                if (titleContent != null) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { titleContent() }
                } else {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = FathomText.page.sp,
                        ),
                        color = FathomColors.White,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (actions != null) Row(verticalAlignment = Alignment.CenterVertically) { actions() }
            }
            subHeader?.invoke()
        }
    }
}

@Composable
private fun BackChip(onBack: () -> Unit) {
    FathomIconButtonSlot(
        contentDescription = "返回",
        onClick = onBack,
        edge = 28.dp,
        shape = FathomButtonShape.Square,
        tint = FathomColors.FgSoft,
    ) { tint, _ ->
        Text(
            text = "‹",
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = tint,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

/** 子页里的空态/加载位：占满内容区、居中一行说明，不画假数据。 */
@Composable
fun FathomSubPageHint(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
    }
}
