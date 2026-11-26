package com.lbzz.guard.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * 整页级的「滑一下」：横向划出足够距离（或足够快）就回调，不跟手、不改布局。
 *
 * 只认横向为主的滑动：子层已经在用这次手势（列表上下滚、代码块横滚、文字选择）就直接放手，
 * 不会把别人的手势抢过来。方向按手指走的方向算——往左滑走 [onSwipeLeft]，往右滑走 [onSwipeRight]。
 *
 * 这是底层方向回调，页面接侧栏请直接用 [fathomSidebarSwipe]（开合规则已经定死，不必各写一遍）。
 * 拖动跟手那种面板位移仍由 [FathomDrawer] 自己管，这里只管一次性的开合触发。
 */
@Composable
fun Modifier.fathomHorizontalSwipe(
    onSwipeLeft: (() -> Unit)? = null,
    onSwipeRight: (() -> Unit)? = null,
    enabled: Boolean = true,
): Modifier {
    if (!enabled || (onSwipeLeft == null && onSwipeRight == null)) return this
    // 回调用最新值：手势进行中页面重组不会把一次滑动打断（pointerInput 只认 enabled 作 key）
    val left = rememberUpdatedState(onSwipeLeft)
    val right = rememberUpdatedState(onSwipeRight)
    return pointerInput(enabled) {
        // 认成横向滑动的门槛：先走 20dp 且横向明显大于纵向，再谈方向
        val slop = 20.dp.toPx()
        // 触发距离：走过 64dp 就算；距离不够但甩得快（600dp/s 以上）也算
        val trigger = 64.dp.toPx()
        val flingVelocity = 600.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var totalX = 0f
            var totalY = 0f
            var claimed = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                // 子层（列表横滚、文字选择）已经吃掉这次拖动：不抢
                if (change.isConsumed) break
                totalX += change.position.x - change.previousPosition.x
                totalY += change.position.y - change.previousPosition.y
                if (!claimed) {
                    if (abs(totalX) < slop) continue
                    // 纵向为主说明是在滚消息，不是滑侧栏
                    if (abs(totalX) <= abs(totalY) * 1.5f) break
                    // 这个方向没人接就不认这次手势：不消费，留给外层那个容器
                    // （文档页右侧目录挂在内层，右划该交给外层拉出主侧栏）
                    if ((if (totalX < 0f) left.value else right.value) == null) return@awaitEachGesture
                    claimed = true
                }
                tracker.addPosition(change.uptimeMillis, change.position)
                change.consume()
            }
            if (!claimed) return@awaitEachGesture
            val vx = tracker.calculateVelocity().x
            if (abs(totalX) < trigger && abs(vx) < flingVelocity) return@awaitEachGesture
            if (totalX < 0f) left.value?.invoke() else right.value?.invoke()
        }
    }
}

/**
 * 侧栏滑动手势（全 App 统一口径，2026-11-26 用户定）：
 *
 * - **往右划 = 展开左侧栏**，往左划 = 收起左侧栏；
 * - **往左划 = 展开右侧栏**，往右划 = 收起右侧栏。
 *
 * 也就是说「往哪边划就拉出哪边的栏」，推回去就收。两侧都没开时右划开左、左划开右；
 * 某一侧开着时，反方向划就是关它。方向本身由 [fathomHorizontalSwipe] 按手指走的字面方向给，
 * 这里只把「哪一侧开着」换算成开还是关，页面不再各写一份判断。
 *
 * 页面没有的那一侧传 `null`（默认就是 `null`）：这一下不消费，交给外层容器。
 * 文档页右侧目录挂在内层、外层还有主侧栏，右划才能落到外层去拉出左栏。
 *
 * 挂在正文容器上（带 weight 的那层），不挂整屏最外层；侧栏浮层自己盖住正文时，手势本来就
 * 落不到正文，收起仍可点遮罩或把手，两处入口不冲突。平板常驻栏、子页面在前时传 `enabled = false`。
 *
 * @param startOpen 左侧栏此刻是否展开
 * @param endOpen 右侧栏此刻是否展开
 * @param onOpenStart 右划展开左侧栏；这页没有左栏就传 null
 * @param onOpenEnd 左划展开右侧栏；这页没有右栏就传 null
 * @param onClose 朝开着的那一侧的反方向划：收掉它
 */
@Composable
fun Modifier.fathomSidebarSwipe(
    startOpen: Boolean,
    endOpen: Boolean,
    onOpenStart: (() -> Unit)? = null,
    onOpenEnd: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    enabled: Boolean = true,
): Modifier = fathomHorizontalSwipe(
    // 往右：左栏已开就不动（推也推不开更多），右栏开着就是推回去，都没开就拉出左栏
    onSwipeRight = when {
        startOpen -> null
        endOpen -> onClose
        else -> onOpenStart
    },
    // 往左：对称——右栏已开不动，左栏开着推回去，都没开就拉出右栏
    onSwipeLeft = when {
        endOpen -> null
        startOpen -> onClose
        else -> onOpenEnd
    },
    enabled = enabled,
)
