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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val NoticeShape = RoundedCornerShape(FathomRadius.pill)

/** 一条提示停留多久：够读完一句短话，又不挡着人干下一件事。 */
private const val NOTICE_MILLIS = 2600L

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
 * 底部提示条的唯一出口：页面自己在最外层 Box 里 `align(Alignment.BottomCenter)` 摆它。
 *
 * 不用页面各写一个 `notice` 变量 + 定时器——那样每页停留时长、圆角、颜色都会各自漂移。
 */
@Composable
fun FathomNoticeHost(
    state: FathomNoticeState,
    modifier: Modifier = Modifier,
    durationMillis: Long = NOTICE_MILLIS,
) {
    val seq = state.seq
    LaunchedEffect(seq) {
        if (state.message == null) return@LaunchedEffect
        delay(durationMillis)
        state.message = null
    }
    val text = state.message
    val isError = state.isError
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        Box(
            Modifier
                .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.lg)
                .clip(NoticeShape)
                .background(FathomColors.Panel)
                .padding(horizontal = FathomSpace.xl, vertical = FathomSpace.md),
        ) {
            Text(
                text = text.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = if (isError) FathomColors.Red else FathomColors.FgSoft,
            )
        }
    }
}

/** 只读展示用的提示条（没有定时逻辑，由调用方决定显示与否）。 */
@Composable
fun FathomNoticeBar(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(NoticeShape)
            .background(FathomColors.Panel)
            .padding(horizontal = FathomSpace.xl, vertical = FathomSpace.md),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = FathomColors.FgSoft)
    }
}
