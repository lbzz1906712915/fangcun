package com.lbzz.guard.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val NoticeShape = RoundedCornerShape(FathomRadius.pill)

/** 一条提示停留多久：够读完一句短话，又不挡着人干下一件事。 */
private const val NOTICE_MILLIS = 2600L

/**
 * 提示条进出场的那一段位移（相对自身高度的一半）：上滑出现、下滑退场。
 * 位移与透明度各自独立，不合成一个弹簧，避免透明度跟着回弹。
 */
private const val NOTICE_SLIDE_FRACTION = 0.5f

/**
 * 提示条距屏幕底部的基准距离（不含页面自己的常驻底栏）。
 *
 * 12dp 贴着系统手势条，手指上滑回桌面时先蹭到提示；60dp 在手势条与输入区之上，
 * 全 App 只认这一个位置（2026-11-18 用户定，先定 40dp、当天再抬到 60dp）。
 */
val FathomNoticeBottomGap = 60.dp

/**
 * 底部提示条的状态：调一次 [show] 弹一句，到点自己退场。
 *
 * 与旧 [android.widget.Toast] 的区别：提示是 Compose 的一部分，跟着暗色主题走，
 * 也不会盖住系统手势区外的地方。同一条消息再弹一次也会重新计时（用序号判重，不靠字符串）。
 */
class FathomNoticeState internal constructor() {
    internal var message by mutableStateOf<String?>(null)
    internal var isError by mutableStateOf(false)
    internal var seq by mutableIntStateOf(0)

    /**
     * 弹一句提示；[isError] 为 true 时用警示色（保存失败这类），默认中性色。
     * 同一条消息再弹一次也会重新计时（用序号判重，不靠字符串）。
     */
    fun show(text: String, isError: Boolean = false) {
        if (text.isBlank()) return
        message = text
        this.isError = isError
        seq++
    }
}

/** 建一个提示状态，交给 [FathomNoticeHost] 渲染。 */
@Composable
fun rememberFathomNotice(): FathomNoticeState = remember { FathomNoticeState() }

/**
 * 提示条的唯一出口：页面在最外层 Box 里 `align(Alignment.BottomCenter)` 摆它，
 * 位置、离底距离、圆角、进出场动画都由这里定，页面不再各写一套。
 *
 * 有状态对象（[rememberFathomNotice]）时用这个重载；页面只留一句 `String?` 时用下面的重载。
 */
@Composable
fun FathomNoticeHost(
    state: FathomNoticeState,
    modifier: Modifier = Modifier,
    durationMillis: Long = NOTICE_MILLIS,
    extraBottom: Dp = 0.dp,
) {
    val seq = state.seq
    LaunchedEffect(seq) {
        if (state.message == null) return@LaunchedEffect
        delay(durationMillis)
        state.message = null
    }
    NoticeShell(
        text = state.message,
        isError = state.isError,
        modifier = modifier,
        extraBottom = extraBottom,
    )
}

/**
 * 同一个出口的无状态版：页面自己留着 `String?`（很多页拿它当「刚才那步的结果」），
 * 只把清空交给 [onDismiss]，不再各页各写一个 `delay(...) + notice = null`。
 */
@Composable
fun FathomNoticeHost(
    text: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    durationMillis: Long = NOTICE_MILLIS,
    extraBottom: Dp = 0.dp,
) {
    LaunchedEffect(text) {
        if (text == null) return@LaunchedEffect
        delay(durationMillis)
        onDismiss()
    }
    NoticeShell(text = text, isError = isError, modifier = modifier, extraBottom = extraBottom)
}

/**
 * 提示条本体：底部居中、距底 [FathomNoticeBottomGap]（加页面自己的底栏高度）、淡入淡出带轻微上滑。
 *
 * 进出场**不能套 `AnimatedVisibility` / 整层 `alpha`**：那会给整块玻璃（含系统合成器画的
 * backdrop 糊底）建一个离屏图层，图层透明度管不到糊底、图层裁剪也会被丢掉，退场那几帧
 * 就剩一块方角玻璃板再消失（2026-12-06 用户报「消失时变成正方形的玻璃面板」）。
 * 所以自己记挂起状态：淡与位移分别走 [Motion.fade] 与 [Motion.spatial]，
 * 玻璃只收模糊强度（[FathomGlassSurface.blurStrength]）和 [FathomGlassSurface.fade]，
 * 文字那层单独压 alpha——糊底在玻璃自己的绘制里，不在文字图层里，裁不到。
 *
 * 退场时文字已经清空，得留着最后一次的文案与色档，否则最后 160ms 会先变成空白胶囊。
 */
@Composable
private fun NoticeShell(
    text: String?,
    isError: Boolean,
    modifier: Modifier,
    extraBottom: Dp,
) {
    var mounted by remember { mutableStateOf(text != null) }
    var shownText by remember { mutableStateOf(text.orEmpty()) }
    var shownError by remember { mutableStateOf(isError) }
    val fade = remember { Animatable(if (text != null) 1f else 0f) }
    val slide = remember { Animatable(if (text != null) 0f else 1f) }

    LaunchedEffect(text) {
        if (text != null) {
            shownText = text
            shownError = isError
            mounted = true
            coroutineScope {
                launch { fade.animateTo(1f, Motion.fade) }
                launch { slide.animateTo(0f, Motion.spatial) }
            }
        } else if (mounted) {
            coroutineScope {
                launch { fade.animateTo(0f, Motion.fade) }
                launch { slide.animateTo(1f, Motion.spatial) }
            }
            mounted = false
        }
    }

    if (!mounted) return

    Box(
        modifier
            .padding(bottom = FathomNoticeBottomGap + extraBottom)
            .padding(horizontal = FathomSpace.pageEdge)
            // 位移只动位置，不压透明度：整块套 alpha 会把糊底裁成方角
            .graphicsLayer { translationY = slide.value * size.height * NOTICE_SLIDE_FRACTION },
    ) {
        // 玻璃和文字分成两层兄弟：玻璃这层不带层透明度，只收模糊强度与自带 fade
        // 提示条是独立浮层，即使宿主在某块玻璃面板里也仍按外层玻璃渲染。
        CompositionLocalProvider(LocalFathomInsideGlass provides false) {
            FathomGlassSurface(
                modifier = Modifier.matchParentSize(),
                shape = NoticeShape,
                blurStrength = { fade.value },
                fade = { fade.value },
                // 有可用录区时走 Haze 真玻璃；没有或系统不支持时退回原来的实心底
                fallback = FathomColors.Panel,
                content = {},
            )
        }
        // 文字那层可以放心压 alpha：它不在玻璃那层的绘制里，裁不到糊底
        Box(
            Modifier
                .graphicsLayer { alpha = fade.value }
                .padding(horizontal = FathomSpace.xl, vertical = FathomSpace.md),
        ) {
            Text(
                text = shownText,
                style = MaterialTheme.typography.labelSmall,
                color = if (shownError) FathomColors.Red else FathomColors.FgSoft,
                textAlign = TextAlign.Center,
            )
        }
    }
}
