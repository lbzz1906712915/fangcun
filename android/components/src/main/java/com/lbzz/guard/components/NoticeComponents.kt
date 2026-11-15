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

private val NoticeShape = RoundedCornerShape(GuardRadius.pill)

/** 一条提示停留多久：够读完一句短话，又不挡着人干下一件事。 */
private const val NOTICE_MILLIS = 2600L

/**
 * 底部提示条的状态：调一次 [show] 弹一句，到点自己退场。
 *
 * 与旧 [android.widget.Toast] 的区别：提示是 Compose 的一部分，跟着暗色主题走，
 * 也不会盖住系统手势区外的地方。同一条消息再弹一次也会重新计时（用序号判重，不靠字符串）。
 */
class GuardNoticeState internal constructor() {
    internal var message by mutableStateOf<String?>(null)
    internal var seq by mutableIntStateOf(0)

    fun show(text: String) {
        if (text.isBlank()) return
        message = text
        seq++
    }
}

/** 建一个提示状态，交给 [GuardNoticeHost] 渲染。 */
@Composable
fun rememberGuardNotice(): GuardNoticeState = remember { GuardNoticeState() }

/**
 * 底部提示条的唯一出口：页面自己在最外层 Box 里 `align(Alignment.BottomCenter)` 摆它。
 *
 * 不用页面各写一个 `notice` 变量 + 定时器——那样每页停留时长、圆角、颜色都会各自漂移。
 */
@Composable
fun GuardNoticeHost(state: GuardNoticeState, modifier: Modifier = Modifier) {
    val seq = state.seq
    LaunchedEffect(seq) {
        if (state.message == null) return@LaunchedEffect
        delay(NOTICE_MILLIS)
        state.message = null
    }
    val text = state.message
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        Box(
            Modifier
                .padding(horizontal = GuardSpace.pageEdge, vertical = GuardSpace.lg)
                .clip(NoticeShape)
                .background(GuardColors.Panel)
                .padding(horizontal = GuardSpace.xl, vertical = GuardSpace.md),
        ) {
            Text(
                text = text.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.FgSoft,
            )
        }
    }
}

/** 只读展示用的提示条（没有定时逻辑，由调用方决定显示与否）。 */
@Composable
fun GuardNoticeBar(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(NoticeShape)
            .background(GuardColors.Panel)
            .padding(horizontal = GuardSpace.xl, vertical = GuardSpace.md),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = GuardColors.FgSoft)
    }
}
