package com.lbzz.guard.components

import android.os.Build
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * Haze 的模糊从 Android 12（API 31）起是真糊；更低的系统只铺一层半透明纱，
 * 当不了玻璃，所以那一档继续走调用点的实底。
 */
internal val HazeBlurSupported: Boolean get() = Build.VERSION.SDK_INT >= 31

/**
 * 玻璃底走 Haze：糊的是 [backdrop] 里登记过的 source（[Modifier.fathomBackdropSource]）。
 *
 * 和原生 backdrop 的区别：原生由合成器直接取窗口里已经画好的像素；Haze 把 source 重放一遍、
 * 按降采样档位糊。官方实测原生 backdrop 的 CPU 帧耗时 P90 比 source 方式高 23–46%，所以这里
 * 一律走 [HazeInput.Sources]，不启用 Haze 的实验性原生 backdrop。
 *
 * [strength] 0..1 仍是"这块玻璃有多存在"：半径按它收，效果整体透明度也按它收，
 * 0 时什么都不画——只收半径的话，淡出最后一帧会剩一层没糊的清玻璃。
 *
 * 性能档位固定 [HazePerformanceMode.Performance]：聊天页一块 source 上叠着输入卡、顶栏、
 * 抽屉多层玻璃，滚动时每一帧都要重放 source，降采样换来的余量比那点细节重要。
 * 采样外扩交给 Haze 的 `expandLayerBounds`（默认开），它按解析出的半径外扩，
 * 顶替原来手写的 [FathomGlass.blurExpand]。
 */
internal fun Modifier.fathomHazeBlur(
    backdrop: FathomBackdrop,
    radius: Dp,
    strength: () -> Float = { 1f },
    shape: Shape? = null,
): Modifier = composed {
    val strengthState = rememberUpdatedState(strength)
    // Style 每次解析都在快照观察下重跑：strength() 里读的动画值一变，节点下一帧就重画，
    // 不用等重组。雾、染色、边光仍由调用点自己叠，这里不写 tint。
    val style = remember(radius) {
        HazeBlurStyle {
            val amount = strengthState.value().coerceIn(0f, 1f)
            blurEnabled(true)
            blurRadius(radius * amount)
            noiseFactor(0f)
            colorEffects(emptyList())
            alpha(amount)
        }
    }
    val shaped = if (shape != null) this.clip(shape) else this
    shaped.hazeBlur(
        input = HazeInput.Sources(backdrop.hazeState),
        style = style,
        performanceMode = HazePerformanceMode.Performance,
    )
}
