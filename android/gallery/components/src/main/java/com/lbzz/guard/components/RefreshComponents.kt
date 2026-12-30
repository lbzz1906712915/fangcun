package com.lbzz.guard.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/**
 * 下拉刷新（全 App 唯一入口）。
 *
 * 位置口径（2026-11-14 用户定）：指示器必须从「页面的最上方」出来，不从某个内容容器的最上方出来。
 * 所以这一层要包住整页（含页头），而不是只包列表：包列表的话指示器会被页头挤到内容区顶部，
 * 看起来像从卡片/列表里长出来的。页头本身不滚，指示器以浮层形式盖在页头之上滑下来。
 *
 * @param indicatorTopEdge 指示器从这一层顶边往下多少开始露面（一般是顶栏下沿）。
 *   传了指示器就整块下移到这一带，从顶栏背后滑出来，不压顶栏；不传就按系统默认从最上方出来。
 *   2026-12-30 用户定：顶栏里有地址框这种必须看得见的东西时，指示器从顶栏下方出现。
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
    indicatorTopEdge: Dp? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    // 进度封顶在 1：系统行程越过阈值后还会继续往下走（最多两倍），不封顶指示器会一路滑到页面中间
    val bounded = remember(state) { CappedPullState(state) }
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                // 指示器自带「只画自己这块盒子以下」的裁剪：整块下移后，未下拉时藏在顶栏背后，
                // 往下拉才从顶栏下沿露出来
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .then(if (indicatorTopEdge != null) Modifier.offset(y = indicatorTopEdge) else Modifier),
                isRefreshing = refreshing,
                state = bounded,
            )
        },
        content = content,
    )
}

/** 进度封顶在 1 的状态视图：只给指示器读，不参与手势。 */
private class CappedPullState(private val inner: PullToRefreshState) : PullToRefreshState {
    override val distanceFraction: Float get() = inner.distanceFraction.coerceAtMost(1f)
    override val isAnimating: Boolean get() = inner.isAnimating
    override suspend fun animateToThreshold() = inner.animateToThreshold()
    override suspend fun animateToHidden() = inner.animateToHidden()
    override suspend fun snapTo(targetValue: Float) = inner.snapTo(targetValue)
}
