package com.lbzz.guard.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 子页面层（全 App 唯一的页面转场入口）。
 *
 * 口径（2026-11-17 用户提「设置页点返回现在是完全跳出去」后统一）：
 * - 进子页从右侧滑入，返回时向右滑出，时长走 [Motion.PAGE_MS] / [Motion.PAGE_EXIT_MS]；
 * - 底层页面原地不动、不参与转场——设置页盖在书签首页/网页上时，WebView 不会被拆掉重挂；
 * - 自带不透明底色，滑入过程中不会透出底下的内容；
 * - [visible] 变 false 的那一下不要立刻把数据清空，让页面滑完再走（退出动画期间内容还在）。
 *
 * 用法：底层内容照常铺满，子页面包一层这个组件挂在同一层即可：
 * ```
 * Box(Modifier.fillMaxSize()) {
 *     主页()
 *     FathomPageLayer(visible = settingsOpen) { 设置页() }
 * }
 * ```
 */
@Composable
fun FathomPageLayer(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier.fillMaxSize(),
        enter = slideInHorizontally(animationSpec = tween(Motion.PAGE_MS)) { it } +
            fadeIn(animationSpec = tween(Motion.PAGE_MS)),
        exit = slideOutHorizontally(animationSpec = tween(Motion.PAGE_EXIT_MS)) { it } +
            fadeOut(animationSpec = tween(Motion.PAGE_EXIT_MS)),
    ) {
        Box(Modifier.fillMaxSize().background(FathomColors.Bg)) {
            content()
        }
    }
}
