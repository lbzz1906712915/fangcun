package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 子页面骨架：所有子页共用这一个底子，只换内容。
 *
 * 形态是页头返回 + 标题 + 一整块内容区；页头动作、标题位替换、副横条、下拉刷新都是插槽。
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
    content: @Composable ColumnScope.() -> Unit,
) {
    val shell = modifier
        .fillMaxSize()
        .then(if (inDrawer) Modifier else Modifier.background(FathomColors.Bg))
        .let { if (insetTop && !inDrawer) it.statusBarsPadding() else it }
    if (onRefresh == null) {
        Column(shell) {
            SubPageBody(title, onBack, actions, subHeader, titleContent, inDrawer, content)
        }
    } else {
        FathomPullRefresh(refreshing = refreshing, onRefresh = onRefresh, modifier = shell) {
            Column(Modifier.fillMaxSize()) {
                SubPageBody(title, onBack, actions, subHeader, titleContent, inDrawer, content)
            }
        }
    }
}

/** 页头 + 副横条 + 内容区，与是否挂下拉刷新无关。 */
@Composable
private fun ColumnScope.SubPageBody(
    title: String,
    onBack: (() -> Unit)?,
    actions: (@Composable RowScope.() -> Unit)?,
    subHeader: (@Composable () -> Unit)?,
    titleContent: (@Composable () -> Unit)?,
    inDrawer: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!inDrawer) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = FathomSpace.pageEdge,
                    top = FathomSpace.xs,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.xxs,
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
    } else if (actions != null) {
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
    if (inDrawer) Spacer(Modifier.height(FathomSpace.lg))
    subHeader?.invoke()
    Column(Modifier.fillMaxWidth().weight(1f), content = content)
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
