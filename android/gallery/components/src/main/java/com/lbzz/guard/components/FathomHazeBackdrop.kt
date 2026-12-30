package com.lbzz.guard.components

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.hazeGlass

/**
 * Haze 的模糊从 Android 12（API 31）起是真糊；更低的系统只铺一层半透明纱，
 * 当不了玻璃，所以那一档继续走调用点的实底。
 */
internal val HazeBlurSupported: Boolean get() = Build.VERSION.SDK_INT >= 31

/**
 * 玻璃底走 Haze 2.3.0 官方 Glass 材质（`haze-glass`）：折射 + 模糊 + 厚度 + 高光，
 * 输入按官方口径用 [HazeInput.Backdrop]（当前窗口已画像素，不可用时回落到 source 采集）。
 *
 * 官方明确推荐普通内置表面用 `Backdrop`、模糊采样外扩保持默认开启；不再手写 `Sources`
 * 和按场景关外扩，避免同一块玻璃因边缘采样方式不同而长得不一样。
 *
 * 稳定性口径（2026-12-27 用户报面板里内容轻微闪烁后调）：
 * - 性能档用官方命名档 `HazePerformanceMode.Quality`：全分辨率模糊，不用 Balanced 的降采样
 *   中转层，内容滚动时不会因缩略拷贝产生轻微抖动；外扩仍保持默认开启。
 * - `contentNormalBlend(0f)`：不让底下的画面反推法线去改玻璃的 Fresnel/高光；内容在玻璃底
 *   滚动时，面板内部亮度与高光保持几何静态，不跟着内容闪。
 * - 所有玻璃默认磨砂模糊（`frosted = true`，唯一开关）：depth 拉满做全模糊；
 *   只有明确要透明玻璃的调用点才传 `frosted = false`。Quality + 关内容法线后模糊不会再闪。
 *
 * 组件库自己的约定仍由 [FathomGlass] 控制：
 * - 雾是 [mistColor] + [mistAlpha]，作为 Glass 的 tint 叠在折射后的画面上，不再另铺一层 Box；
 * - 边光由 `GlassRim` 按主题与 [FathomRim] 画，所以这里关掉 Glass 自带的 outline/rimHighlight；
 * - 色调不跟随系统深浅（应用内有自己的主题开关），统一用中性参数，雾跟主题走；
 * - [strength] 收模糊半径与深度，[fade] 收整块玻璃输出；两者都走 [GlassStyle] 的快照读取，
 *   动画期间不触发重组。
 *
 * Glass 只接受圆角形状；项目里的 `RectangleShape` 映射成 0dp 圆角，其他形状由外层 clip 裁。
 */
internal fun Modifier.fathomHazeGlass(
    backdrop: FathomBackdrop,
    radius: Dp,
    shape: Shape,
    mistColor: Color,
    mistAlpha: Float,
    frosted: Boolean = FathomGlass.frostedDefault,
    borderless: Boolean = false,
    strength: () -> Float = { 1f },
    fade: () -> Float = { 1f },
): Modifier = composed {
    val strengthState = rememberUpdatedState(strength)
    val fadeState = rememberUpdatedState(fade)
    val glassShape = remember(shape) {
        when (shape) {
            is RoundedCornerShape -> shape
            else -> RoundedCornerShape(0.dp)
        }
    }
    val style = remember(radius, glassShape, mistColor, mistAlpha, frosted, borderless) {
        GlassStyle {
            val rawStrength = strengthState.value()
            val amount = if (rawStrength.isFinite()) rawStrength.coerceIn(0f, 1f) else 0f
            val rawFade = fadeState.value()
            val show = if (rawFade.isFinite()) rawFade.coerceIn(0f, 1f) else 0f
            shape(glassShape)
            tint(mistColor.copy(alpha = mistAlpha.coerceIn(0f, 1f)))
            // 中性色调：深浅与雾由 FathomGlass 的 mist 控制，不叠 Haze 按系统外观给的对比/提亮
            contrast(0f)
            whitePoint(0f)
            chromaMultiplier(1f)
            // 不让画面反推法线：底下的内容滚动时，面板内部光照保持几何静态
            contentNormalBlend(0f)
            // 无边框档连 Haze 自带的边缘折射高光也关掉，只留模糊 + 雾，圆钮周围不出光圈
            ambientResponse(if (borderless) 0f else 0.15f * amount)
            specularIntensity(if (borderless) 0f else 0.48f * amount)
            // 边光统一由组件库 GlassRim 按 FathomRim 画；Haze 自带 edgeShadow 会绕整圈描一圈，
            // 贴屏幕边的侧栏会多出屏幕边缘的边框线（2026-12-27 用户报），这里关掉
            edgeShadow(Color.Transparent)
            edgeOutline(Color.Transparent, 0.dp)
            rimHighlight(0f, 0.dp, 0f)
            fallbackColor(Color.Transparent)
            alpha(show)
            val base = if (borderless) {
                GlassOptics.regular.copy(refractionStrength = 0f, refractionDetailIntensity = 0f)
            } else {
                GlassOptics.regular
            }
            optics(
                when {
                    // 顶栏、输入框：深度拉满成全模糊，不在背后混清晰底图（透明玻璃不传）
                    frosted -> base.copy(
                        blurRadius = OpticalSizeValue.Fixed(radius * amount),
                        depth = OpticalSizeValue.Fixed(amount.coerceAtMost(1f)),
                        refractionStrength = base.refractionStrength * amount,
                    )
                    amount >= 1f -> base.copy(blurRadius = OpticalSizeValue.Fixed(radius))
                    else -> base.copy(
                        blurRadius = OpticalSizeValue.Fixed(radius * amount),
                        depth = OpticalSizeValue.Fixed(amount.coerceAtMost(1f)),
                        refractionStrength = base.refractionStrength * amount,
                    )
                },
            )
        }
    }
    hazeGlass(
        input = HazeInput.Backdrop(backdrop.hazeState),
        style = style,
        performanceMode = HazePerformanceMode.Quality,
    )
}
