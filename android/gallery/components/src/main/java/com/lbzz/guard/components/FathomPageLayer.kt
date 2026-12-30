package com.lbzz.guard.components

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect

/**
 * 子页面层（全 App 唯一的页面转场入口）。
 *
 * 口径（2026-11-17 用户提「设置页点返回现在是完全跳出去」后统一）：
 * - 进子页从右侧滑入，返回时向右滑出，时长走 [Motion.PAGE_MS] / [Motion.PAGE_EXIT_MS]；
 * - 底层页面原地不动、不参与转场——设置页盖在书签首页/网页上时，WebView 不会被拆掉重挂；
 * - 自带不透明底色，滑入过程中不会透出底下的内容；
 * - [visible] 变 false 的那一下不要立刻把数据清空，让页面滑完再走（退出动画期间内容还在）。
 *
 * 预测性返回（2026-12-02 用户定）：传了 [predictiveBack] 就顺手接管系统返回手势——
 * 按住往里拖时这一层跟着指尖缩成圆角纸卡、往右让开，露出底下的页面；松手才真的退，
 * 手指拖回去就弹回原样。**纸卡始终不透明**（用户 2026-12-02 明确要求）：只做缩放、
 * 位移、圆角，不淡出；看着发虚就不对了。单 Activity 的 App 光在清单里开
 * `enableOnBackInvokedCallback` 系统不会自己补预览，必须由这一层自己画。
 *
 * 用法：底层内容照常铺满，子页面包一层这个组件挂在同一层即可：
 * ```
 * Box(Modifier.fillMaxSize()) {
 *     主页()
 *     FathomPageLayer(visible = settingsOpen, predictiveBack = { settingsOpen = false }) { 设置页() }
 * }
 * ```
 */
@Composable
fun FathomPageLayer(
    visible: Boolean,
    modifier: Modifier = Modifier,
    predictiveBack: (() -> Unit)? = null,
    /** 页面垫底；传 null 给页面自己铺（整页玻璃要透出底下画面，不能垫实色）。 */
    background: Color? = FathomColors.Bg,
    content: @Composable () -> Unit,
) {
    val backProgress = remember { Animatable(0f) }
    if (predictiveBack != null) {
        PredictiveBackHandler(enabled = visible) { progress ->
            try {
                progress.collect { backProgress.snapTo(it.progress.coerceIn(0f, 1f)) }
                // 松手确认返回：顺着当前进度推到 1，再真的退（退场动画从纸卡状态接着滑）
                backProgress.animateTo(1f, tween(Motion.PAGE_EXIT_MS))
                predictiveBack()
            } catch (e: CancellationException) {
                // 手指拖回去了：弹回原样
                backProgress.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                throw e
            }
        }
    }
    // 退场动画播完再把预览进度清零：下一张页面不能带着上一张的缩放进来
    LaunchedEffect(visible) {
        if (!visible) {
            delay((Motion.PAGE_EXIT_MS + 60).toLong())
            backProgress.snapTo(0f)
        }
    }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier.fillMaxSize().fathomBackPreview { backProgress.value },
        enter = slideInHorizontally(animationSpec = tween(Motion.PAGE_MS)) { it } +
            fadeIn(animationSpec = tween(Motion.PAGE_MS)),
        exit = slideOutHorizontally(animationSpec = tween(Motion.PAGE_EXIT_MS)) { it } +
            fadeOut(animationSpec = tween(Motion.PAGE_EXIT_MS)),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .then(if (background != null) Modifier.background(background) else Modifier)
        ) {
            content()
        }
    }
}

/**
 * 返回预览的纸卡变形（2026-12-02 用户定，全 App 同一口径）。
 *
 * 按住返回拖到一半：缩到 0.9、往右让 10%、圆角 28dp 渐显；**不淡出、不加透明**，
 * 页面本身永远是实的，露出来的只是底下那一层。进度 0 时完全回到原样。
 */
fun Modifier.fathomBackPreview(progress: () -> Float): Modifier = graphicsLayer {
    val p = progress().coerceIn(0f, 1f)
    val shrink = 1f - 0.10f * p
    scaleX = shrink
    scaleY = shrink
    translationX = size.width * 0.10f * p
    shape = RoundedCornerShape(28.dp * p)
    clip = p > 0.001f
}
