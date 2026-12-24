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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.TransformOrigin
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
     * 进度条追目标值：下载进度、播放位置、点击跳转都走这一档。
     *
     * 阻尼取临界值 1：进度条冲过终点或退成负数都是假的，所以不许回弹。
     * 用弹簧不用 tween：目标值会被频繁改写（下载每几百毫秒报一次、连点两下），
     * 弹簧被打断时从当前位置带着速度接着走，不会每次都从静止重新起步。
     */
    val progress = spring<Float>(dampingRatio = 1f, stiffness = 260f)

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
     * 一个来回是它的两倍；角度过 1.5° 看着像散架。
     * 网页端首页卡片拖动抖动按同一组参数实现（styles.css 的 --shake-ms / --shake-degree）。
     */
    const val SHAKE_MS = 80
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
 *
 * 只给按钮、圆钮这类小控件用。整幅大面（卡片）别用：缩下去四周会露出一圈面板底，
 * 浅色档看着就是一条白边，改用 [pressWash]。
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

/**
 * 按压缩暗/提亮：大面板（卡片）的按压反馈，轮廓整块不动，只把卡面压一层前景色。
 *
 * 卡片换成缩放会缩出一圈底下露出来的页面底（浅色档是一条白边），所以这里不改几何，
 * 只改明暗——弹簧还在，手感是"压下去"而不是"缩下去"。画在内容底下，字和图标不跟着变。
 *
 * @param strength 按住到底时的浓度，0.08 ≈ 一档可见的按压反馈
 */
fun Modifier.pressWash(
    interactionSource: InteractionSource,
    strength: Float = 0.08f,
): Modifier = composed {
    val pressed = remember { Animatable(0f) }
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> pressed.animateTo(1f, Motion.spatialFast)
                is PressInteraction.Release, is PressInteraction.Cancel ->
                    pressed.animateTo(0f, Motion.spatial)
            }
        }
    }
    drawBehind {
        val alpha = pressed.value * strength
        // 前景色跟主题反着走：浅色档压暗、深色档提亮，两档都看得见按压
        if (alpha > 0f) drawRect(FathomColors.White.copy(alpha = alpha))
    }
}

/**
 * 新出现的东西弹进来：从偏下一点、小一号、半透明，弹簧到位（[Motion.spatial]，末尾带一点回弹）。
 *
 * 给"现场长出来的东西"用：刚发出的消息气泡、刚冒出来的过程容器与助手正文、刚加的一项。
 * 历史回填、翻页前插、整表替换不要套——那些是"本来就在那儿"，弹一下反而假。
 *
 * 只改 graphicsLayer（GPU 层），不触发重新布局；[key] 变了才重播。
 * 播过一次就记住：列表里滚出屏幕被回收、再滚回来不会重播。
 *
 * @param enabled false 时完全不挂动画（同一处代码既能播也能不播）
 * @param origin 缩放原点：靠右贴底的气泡传右下角，看起来像从发送键那里弹出来
 */
fun Modifier.springIn(
    enabled: Boolean = true,
    key: Any? = null,
    origin: TransformOrigin = TransformOrigin.Center,
): Modifier = composed {
    if (!enabled) return@composed this
    // 播过一次就记住：列表里滚出屏幕被回收、再滚回来不重播
    var played by rememberSaveable(key) { mutableStateOf(false) }
    val progress = remember(key) { Animatable(if (played) 1f else 0f) }
    LaunchedEffect(key) {
        played = true
        progress.animateTo(1f, Motion.spatial)
    }
    graphicsLayer {
        val p = progress.value
        alpha = p.coerceIn(0f, 1f)
        val scale = 0.82f + 0.18f * p
        scaleX = scale
        scaleY = scale
        translationY = (1f - p) * FathomSpace.xl.toPx()
        transformOrigin = origin
    }
}
