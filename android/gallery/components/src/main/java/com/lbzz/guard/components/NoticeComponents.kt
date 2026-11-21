package com.lbzz.guard.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val NoticeShape = RoundedCornerShape(FathomRadius.pill)

/** 一条提示停留多久：够读完一句短话，又不挡着人干下一件事。 */
private const val NOTICE_MILLIS = 2600L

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

/** 提示条本体：底部居中、距底 [FathomNoticeBottomGap]（加页面自己的底栏高度）、淡入淡出带轻微上滑。 */
@Composable
private fun NoticeShell(
    text: String?,
    isError: Boolean,
    modifier: Modifier,
    extraBottom: Dp,
) {
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier.padding(bottom = FathomNoticeBottomGap + extraBottom),
    ) {
        FathomGlassSurface(
            modifier = Modifier.padding(horizontal = FathomSpace.pageEdge),
            shape = NoticeShape,
            // 系统支持原生 backdrop 时是真玻璃；不支持（老设备、独立窗口）就退回原来的实心底
            fallback = FathomColors.Panel,
        ) {
            Box(Modifier.padding(horizontal = FathomSpace.xl, vertical = FathomSpace.md)) {
                Text(
                    text = text.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isError) FathomColors.Red else FathomColors.FgSoft,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
