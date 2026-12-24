package com.lbzz.guard.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 右滑跟手最多推这么远，松手一律弹回原位（行本身不留在右边）。 */
private val SwipeLockTravel = 52.dp

/** 走过它就切锁定（2026-11-30 用户定：再短一点，好触发）。 */
private val SwipeLockTrigger = 24.dp

/** 认成横向滑动的门槛：走到 12dp 且横向明显大于纵向才谈方向。 */
private val SwipeSlop = 12.dp

/** 距离不够但甩得快（700dp/s 以上）也算锁定。 */
private val SwipeFling = 700.dp

/**
 * 左滑动作（默认删除）：在行上**任意位置**按下，往左拖到行首就算触发，不必先从最右边起手。
 *
 * 判据是"手指走到行首附近了没有"，不是"行被推了多远"：按在中段往左一拖就到位，
 * 按在行首附近则要先走满 [SwipeActionMinTravel]，免得在行首轻轻一蹭就触发。
 */
private val SwipeActionTolerance = 28.dp

/** 至少往左走这么多才算真在拖（不够只是蹭了一下，不触发）。 */
private val SwipeActionMinTravel = 72.dp

/** 动作图标的淡入距离：往左走这么多就完全显出来。 */
private val SwipeActionHint = 40.dp

/**
 * 侧栏里一行可横滑的条目（2026-11-30 方寸定，2026-12-14 收进组件库统一口径）。
 *
 * - 向右：跟手推开，过线就切锁定/解锁，行首露一个锁图标（不写字），松手一律弹回原位；
 * - 向左：跟手推开，手指走到行首就触发 [onAction]（锁着的行照常能拖，末尾那步动作跳过）。
 *
 * 纵向不吃（列表滚动），只有「横向为主」才算。行本身只有 [content]，锁标 / 状态点 /
 * 标题 / 读数都放进去；右侧不再挂关闭钮，左滑就是动作。
 *
 * @param locked 这一条是否已锁定；锁着的行左滑到底也不触发动作
 * @param onLockToggle 右滑过线：切锁定/解锁（组件不自己管状态）
 * @param onAction 左滑到行首：触发这一条的动作（异步完成后可以从清单里移走，行的退场动画由这里放）
 * @param actionIcon 左滑露出的动作图标，默认垃圾桶
 * @param actionTint 动作图标着色，默认红色
 * @param actionDescription 动作图标的无障碍描述，默认「删除」
 * @param actionEnabled 是否允许左滑触发动作；已归档等不可重复动作的行传 false
 * @param active 当前条高亮（选中态底色）
 * @param onClick 点整行；不需要点击就传 null
 * @param onLongClick 长按整行（弹菜单用）；触觉由菜单自己发，这里不再震
 */
@Composable
fun FathomSwipeRow(
    locked: Boolean,
    onLockToggle: () -> Unit,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    actionIcon: Int = R.drawable.ic_trash,
    actionTint: Color = FathomColors.Red,
    actionDescription: String = "删除",
    actionEnabled: Boolean = true,
    active: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val density = LocalDensity.current
    val travelPx = with(density) { SwipeLockTravel.toPx() }
    val triggerPx = with(density) { SwipeLockTrigger.toPx() }
    val slopPx = with(density) { SwipeSlop.toPx() }
    val flingPx = with(density) { SwipeFling.toPx() }
    val actionTolerancePx = with(density) { SwipeActionTolerance.toPx() }
    val actionMinPx = with(density) { SwipeActionMinTravel.toPx() }
    val actionHintPx = with(density) { SwipeActionHint.toPx() }
    // 行宽布局后才知道：行首在面板里的横坐标就是它；手指换算到这个坐标系再判「到没到行首」。
    var rowWidthPx by remember { mutableFloatStateOf(0f) }
    // 拖动期间用普通状态跟手（手势块是受限挂起作用域，调不了 Animatable）；
    // 松手动画交给这个 Animatable，回弹/回执都复用组件库的弹簧。
    val shift = remember { Animatable(0f) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val offsetX = if (dragging) dragX else shift.value
    // 手指已经走到行首那一段：动作图标放大一点，给个"到位了"的确认
    var actionArmed by remember { mutableStateOf(false) }
    val atAction = actionArmed
    val scope = rememberCoroutineScope()
    // 上一次松手的回弹还在跑时又按下：先掐掉，别两个动画抢同一个位移
    var settleJob by remember { mutableStateOf<Job?>(null) }
    val view = LocalView.current
    // 手势协程只建一次，回调从这里取最新那份，免得锁态变了还按旧值切
    val onLock = rememberUpdatedState(onLockToggle)
    // 拖到底触发动作：先震一下再走回调，完成后这一条可从清单里消失
    val onActionNow = rememberUpdatedState(onAction)
    // 锁态/是否可动作给手势协程用最新那份：锁着的行照常能往左拖，只是到末尾不触发
    val lockedNow = rememberUpdatedState(locked)
    val actionEnabledNow = rememberUpdatedState(actionEnabled)

    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { rowWidthPx = it.width.toFloat() },
    ) {
        // 右滑时露出来的那一格：只有锁图标，不写字——锁开时右滑是"锁上"，
        // 锁着时右滑是"解锁"，图标本身就是结果
        Row(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = FathomSpace.sm)
                .graphicsLayer {
                    val p = (offsetX / travelPx).coerceIn(0f, 1f)
                    alpha = p
                    translationX = (1f - p) * -8.dp.toPx()
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_lock),
                contentDescription = if (locked) "解锁" else "锁定",
                modifier = Modifier.size(14.dp),
                colorFilter = ColorFilter.tint(FathomColors.Accent),
            )
        }
        // 左滑时露出来的那一格：默认垃圾桶，可换成归档等动作图标。行被推走后整条右端露出的就是它
        Row(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = FathomSpace.md)
                .graphicsLayer {
                    // 往左只要推开一点点就显出来：它是"这一下能动作"的提示
                    val p = (-offsetX / (actionHintPx * 0.6f)).coerceIn(0f, 1f)
                    alpha = p
                    translationX = (1f - p) * 8.dp.toPx()
                    // 拖到底再放大一点：手不动也知道"到这儿就是动作"
                    val zoom = if (atAction) 1.2f else 1f
                    scaleX = zoom
                    scaleY = zoom
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(actionIcon),
                contentDescription = actionDescription,
                modifier = Modifier.size(16.dp),
                colorFilter = ColorFilter.tint(actionTint),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = offsetX }
                .clip(RoundedCornerShape(FathomRadius.row))
                // 往左推得越多，行本体越透（底下露出的那格才透得出来）
                .graphicsLayer {
                    val gone = (-offsetX / actionHintPx / 3f).coerceIn(0f, 1f)
                    alpha = 1f - gone * 0.35f
                }
                .background(if (active) FathomColors.AccentSoft else Color.Transparent)
                // 横滑：右滑锁；左滑把**手指**拖到行首就触发动作（按在哪儿都行）
                .pointerInput(travelPx, triggerPx, slopPx, flingPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // 手指在行内的起点（行局部坐标），拖动中随行一起换算到面板坐标
                        val startLocalX = down.position.x
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var totalX = 0f
                        var totalY = 0f
                        var claimed = false
                        // 认成拖动那一刻的起始位移：上一次回弹可能还没归零，
                        // 接着它的位置往下跟，才不会一按就跳回 0
                        var base = 0f
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            // 子层（列表、文字选择）已经吃掉这次拖动：不抢
                            if (change.isConsumed) break
                            totalX += change.position.x - change.previousPosition.x
                            totalY += change.position.y - change.previousPosition.y
                            if (!claimed) {
                                if (abs(totalX) < slopPx) continue
                                // 纵向是滚列表，不接
                                if (abs(totalX) <= abs(totalY) * 1.4f) break
                                claimed = true
                                settleJob?.cancel()
                                base = shift.value
                                dragX = base
                                dragging = true
                            }
                            tracker.addPosition(change.uptimeMillis, change.position)
                            change.consume()
                            // 行跟手走，最多推到整行出屏外一点（再远也没东西可看）
                            dragX = (base + totalX).coerceIn(-rowWidthPx, travelPx)
                            // 手指进到行首那段容错里就"上膛"：动作图标放大，松手即触发。
                            // 锁着的行或禁止动作的行不上膛：照样能一路拖到底，末尾那步动作跳过
                            actionArmed = !lockedNow.value && actionEnabledNow.value &&
                                totalX <= -actionMinPx && (startLocalX + totalX) <= actionTolerancePx
                        }
                        if (!claimed) return@awaitEachGesture
                        val from = dragX
                        val right = from >= triggerPx || tracker.calculateVelocity().x >= flingPx
                        // 左滑看**手指到没到行首**（拖动中每一帧算好的）
                        val trigger = actionArmed
                        actionArmed = false
                        // 松手才起协程：回弹/回执走组件库弹簧，手势块本身是受限作用域。
                        // 先把 dragX 交接给 Animatable 再撤跟手态，中间不会跳一帧到旧值。
                        settleJob = scope.launch {
                            shift.snapTo(from)
                            dragging = false
                            if (trigger) {
                                // 整行滑出屏幕再触发动作：看着是这一条被拉走，不是原地消失
                                shift.animateTo(-rowWidthPx, Motion.spatialFast)
                                Haptics.tap(view)
                                onActionNow.value()
                                // 动作是异步的：成功时这行会被移出清单/换组、整个组合销毁，
                                // 这个协程随之取消；没被取消说明还留在原地，把行收回来，
                                // 否则它会永远停在屏幕外，变成一条看不见的行
                                delay(1200)
                                shift.animateTo(0f, Motion.spatialFast)
                            } else {
                                if (right) {
                                    // 过线：推到满格给一次回执，再弹回原位
                                    shift.animateTo(travelPx, Motion.spatialFast)
                                    Haptics.tap(view)
                                    onLock.value()
                                }
                                shift.animateTo(0f, Motion.spatial)
                            }
                        }
                    }
                }
                .combinedClickable(
                    // 长按的触觉由弹出的菜单发，这里关掉，否则长按会连震两下
                    hapticFeedbackEnabled = false,
                    onClick = { onClick?.invoke() },
                    onLongClick = onLongClick,
                )
                .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}
