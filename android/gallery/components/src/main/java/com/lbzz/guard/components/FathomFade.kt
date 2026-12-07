package com.lbzz.guard.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 通用淡入淡出容器（全 App 唯一口径）。
 *
 * 页面里要"有就淡进来、没有就淡出去"的东西一律套它，不要自己写 alpha 动画：
 * - 普通显隐（提示条、折叠栏里的说明、菜单项）用默认档，时长取 [Motion.fade]；
 * - 整块内容从无到有（加载遮罩撤掉后内容露脸、流式输出完的整段）传 [reveal]，
 *   走 [Motion.reveal] 那档更长的淡入，160ms 那种几乎看不出是淡进来的。
 *
 * 只改透明度、不改尺寸：宽度高度由内容自己决定，页面不会因为显隐而跳版。
 * 淡出期间内容还留在树里（占位不变），播完才撤掉；需要"撤掉后让位"的场景
 * 用 [AnimatedHeightLayout] 或 Modifier.animateContentSize，别拿这个顶。
 */
@Composable
fun FathomFade(
    visible: Boolean,
    modifier: Modifier = Modifier,
    reveal: Boolean = false,
    content: @Composable () -> Unit,
) {
    val spec = if (reveal) Motion.reveal else Motion.fade
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(spec),
        exit = fadeOut(spec),
    ) {
        content()
    }
}
