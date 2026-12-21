package com.lbzz.servicemanager.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.lbzz.guard.components.FathomSubPage

/**
 * 子页面是不是装在底部抽屉里（由 [com.lbzz.servicemanager.ui.shell.GuardNavHost] 提供）。
 *
 * 抽屉里的子页面不铺页面底色、也不让状态栏：抽屉只占屏高 70%、不到屏幕顶，
 * 面板本身是玻璃，底色由抽屉给；让一次状态栏反而在面板里空出一条。
 */
val LocalGuardSubPageInDrawer = staticCompositionLocalOf { false }

/**
 * 方寸的子页入口：底子在组件库 [FathomSubPage]，这里只把抽屉状态接过去。
 *
 * 页面只传标题、动作与内容，不要复制页头、返回钮、状态栏让位与下拉刷新。
 */
@Composable
fun GuardSubPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** 是否自己让开状态栏：在 Compose 外壳里为 true；嵌在旧外壳内容区时为 false（那层已经让过了）。 */
    insetTop: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    subHeader: (@Composable () -> Unit)? = null,
    /** 页头标题位换成这个（文件页要摆「19项 隐6项」而不是标题）：给了就不画 [title] 文本。 */
    titleContent: (@Composable () -> Unit)? = null,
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
        inDrawer = LocalGuardSubPageInDrawer.current,
        actions = actions,
        subHeader = subHeader,
        titleContent = titleContent,
        refreshing = refreshing,
        onRefresh = onRefresh,
        content = content,
    )
}
