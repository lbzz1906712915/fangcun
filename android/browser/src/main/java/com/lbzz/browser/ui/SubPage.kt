package com.lbzz.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomSpace

/**
 * 浏览器的子页入口：底子在组件库 [FathomSubPage]，这里只保留浏览器特有的顶条。
 *
 * 页面只传标题、动作与内容，不要复制页头、返回钮、状态栏让位与下拉刷新。
 */
@Composable
fun GuardSubPage(
    title: String,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** 是否自己让开状态栏：在 Compose 外壳里为 true；嵌在旧外壳内容区时为 false（那层已经让过了）。 */
    insetTop: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    subHeader: (@Composable () -> Unit)? = null,
    /** 下拉刷新：true 时指示器常驻在页面顶部，直到数据回来。 */
    refreshing: Boolean = false,
    /** 传了就启用下拉刷新；不传的页面（如纯表单）不挂手势。 */
    onRefresh: (() -> Unit)? = null,
    content: @Composable ColumnScope.(topInset: Dp) -> Unit,
) {
    FathomSubPage(
        title = title,
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        actions = actions,
        subHeader = subHeader,
        refreshing = refreshing,
        onRefresh = onRefresh,
        content = content,
    )
}

/** 页头下的横条容器（chips、分段控件等），边距与旧页一致：左右 16dp、底部 6dp。 */
@Composable
fun SubPageStrip(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = FathomSpace.xl, top = FathomSpace.xxs, end = FathomSpace.xl, bottom = FathomSpace.sm),
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
