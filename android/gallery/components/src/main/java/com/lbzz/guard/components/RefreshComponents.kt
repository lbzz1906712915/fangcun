package com.lbzz.guard.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 下拉刷新（全 App 唯一入口）。
 *
 * 位置口径（2026-11-14 用户定）：指示器必须从「页面的最上方」出来，不从某个内容容器的最上方出来。
 * 所以这一层要包住整页（含页头），而不是只包列表：包列表的话指示器会被页头挤到内容区顶部，
 * 看起来像从卡片/列表里长出来的。页头本身不滚，指示器以浮层形式盖在页头之上滑下来。
 *
 * 用法：
 * ```
 * FathomPullRefresh(refreshing, onRefresh, Modifier.fillMaxSize()) {
 *     Column(Modifier.fillMaxSize()) { 页头(); 内容() }
 * }
 * ```
 * 页面壳（GuardSubPage）已经把这一步收进 `refreshing` / `onRefresh` 参数，子页直接用参数，不再手写本组件。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FathomPullRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        content = content,
    )
}
