package com.lbzz.guard.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 全 App 统一的动效参数。页面里不要各写 spring(…) 数字，改这里一处生效。
 *
 * 三档：
 * - [spatial]   位移/尺寸这类"看得见路径"的变化，弹簧驱动，阻尼略低于 1 让末尾有一点点回弹手感；
 * - [spatialFast] 按压反馈、开关这类高频小动作，快而不能拖泥带水；
 * - [fade]      只做透明度/颜色时用短 tween，避免弹簧在颜色上抖。
 */
object Motion {
    /** 位移/尺寸变化的主弹簧（约 260ms 稳定）。 */
    val spatial = spring<Float>(dampingRatio = 0.86f, stiffness = 620f)

    /** 高频小动作：按下缩放、开关滑块。 */
    val spatialFast = spring<Float>(dampingRatio = 0.9f, stiffness = 1400f)

    /** 尺寸（展开/收起）用的同一组弹簧参数，单位是尺寸不是 Float。 */
    val spatialSize = spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 0.86f, stiffness = 620f)

    /**
     * 高度收到 0 这类"收起就再也看不见"的尺寸变化，单位是尺寸。
     *
     * 阻尼取临界值 1：0.86 那档会回弹成负高度，收起的最后一帧会把内容裁掉或闪一下；
     * 刚度与 [SIZE_STIFFNESS] 同档，和 View 层 [AnimatedHeightLayout] 的观感一致。
     */
    val spatialSizeStrict =
        spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 1f, stiffness = SIZE_STIFFNESS)

    /** 单个尺寸值（Dp）变化，如开关滑块位移；与 [spatial] 同参数。 */
    val spatialDp = spring<androidx.compose.ui.unit.Dp>(dampingRatio = 0.86f, stiffness = 620f)

    /** 透明度/颜色这类没有"路径"的变化。 */
    val fade = tween<Float>(durationMillis = 160)

    /**
     * 加载遮罩撤掉后内容露脸：比 [fade] 长一档，160ms 那种几乎看不出是淡进来的。
     * 只用在"整块内容从无到有"的地方，别拿它做普通显隐。
     */
    val reveal = tween<Float>(durationMillis = 320, easing = FastOutSlowInEasing)

    /** 页面进退场：横向位移 + 淡入，时长与内容弹簧对齐。 */
    const val PAGE_MS = 260

    /** 页面退场略快一档：返回时不该让人等满进场时长。 */
    const val PAGE_EXIT_MS = 220

    /** 一次手势里，按下到判定的位移阈值（与旧 View 层 SWIPE_CLICK_BLOCK_MS 同一口径）。 */
    const val SWIPE_CLICK_BLOCK_MS = 350L

    /** 按住时的视觉缩放，别再深，深了在 1/3 栏宽卡片上像抖。 */
    const val PRESS_SCALE = 0.972f

    /**
     * 编辑态卡片抖动的半程时长（毫秒）与最大角度。
     * 一个来回是它的两倍；角度过 1.5° 看着像散架，时长过 200ms 就只是慢慢摇。
     */
    const val SHAKE_MS = 120
    const val SHAKE_DEGREE = 1.2f

    /**
     * View 层尺寸变化（骨架换真值这类高度跳变）的弹簧，供 [AnimatedHeightLayout] 用。
     * 与 [spatial] 同一档刚度；阻尼取临界值 1：高度回弹会把底部内容裁掉一帧，这里宁可慢一点也不弹过头。
     */
    const val SIZE_STIFFNESS = 520f
    const val SIZE_DAMPING = 1f
}

/** 触觉反馈的唯一入口：页面不直接拿 view.performHapticFeedback 乱调。 */
object Haptics {
    fun tap(view: View) = view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

    /** 比 [tap] 轻一档：次要动作（次要按钮一类）。 */
    fun softTap(view: View) = view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

    /** 最轻一档：几乎无感的辅助动作（幽灵按钮一类）。 */
    fun tick(view: View) = view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)

    fun confirm(view: View) = view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    fun reject(view: View) = view.performHapticFeedback(HapticFeedbackConstants.REJECT)
    fun longPress(view: View) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }

    /** 卡片进编辑态/落位这类"抓起来"的反馈，弱一点的一下。 */
    fun grab(view: View) = view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
}

/**
 * 按压缩放：跟随 [interactionSource] 的按下/抬起做弹簧缩放。
 *
 * 只改 graphicsLayer（GPU 层），不触发重新布局；列表滚动时不会因为缩放掉帧。
 * 用 pointerInput 自己的 press 判定而不是 clickable 的，是为了让"滑动经过"不算按下。
 */
fun Modifier.pressFeedback(
    interactionSource: InteractionSource,
    scaleDown: Float = Motion.PRESS_SCALE,
): Modifier = composed {
    val pressed = remember { Animatable(1f) }
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> pressed.animateTo(scaleDown, Motion.spatialFast)
                is PressInteraction.Release, is PressInteraction.Cancel ->
                    pressed.animateTo(1f, Motion.spatial)
            }
        }
    }
    graphicsLayer {
        scaleX = pressed.value
        scaleY = pressed.value
    }
}
