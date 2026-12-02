package com.lbzz.guard.components

import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.os.Build
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.roundToInt

/**
 * 系统原生的"背景模糊"：不清屏、不重放、不截屏，直接让合成器把这块后面的画面糊掉。
 *
 * 这是参考实现（BiliPai 的 miuix / Haze）在新系统上走的唯一一条路：建一个空的 [RenderNode]，
 * 给它挂 `setBackdropRenderEffect`，再把这个节点画到画布上。节点自己不画任何东西，
 * 只让合成器在它的矩形范围内把下层内容过一次模糊——所以它天然采的是"真实背景"，
 * 不存在录制层重放为空、坐标对不上的问题。
 *
 * 手写的"录一帧再重放"在 Compose 里不可靠（实测重放层画出来是空的），不再走那条路。
 *
 * 能力口径：Android 16（API 36）起系统才有 backdrop 效果；更低的系统退回实底/染色。
 */
internal object FathomNativeBackdrop {

    /** API 36 起才有；用反射取，避免编译期依赖新 SDK 的隐藏方法。 */
    private val backdropSetter: java.lang.reflect.Method? by lazy {
        if (Build.VERSION.SDK_INT < 36) {
            null
        } else {
            runCatching {
                RenderNode::class.java.getMethod("setBackdropRenderEffect", RenderEffect::class.java)
            }.getOrNull()
        }
    }

    val isSupported: Boolean get() = backdropSetter != null

    /** 半径 → 模糊效果，全 App 共用，别在 draw 里现建。 */
    private val effects = HashMap<Int, RenderEffect>()

    internal fun effect(radiusPx: Int): RenderEffect? {
        if (radiusPx <= 0) return null
        return effects.getOrPut(radiusPx) {
            RenderEffect.createBlurEffect(
                radiusPx.toFloat(),
                radiusPx.toFloat(),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }
    }

    internal fun setBackdrop(node: RenderNode, effect: RenderEffect): Boolean =
        runCatching { backdropSetter?.invoke(node, effect) }.getOrNull() != null
}

/**
 * 一块玻璃自己的 backdrop 节点。
 *
 * **不能全 App 共用一个 [RenderNode]**：同一个节点一帧里被画到多个位置时，只有其中一处
 * 能拿到 backdrop 模糊，其余几处是空白——设置抽屉里卡片多，表现就是"整块面板完全没有模糊"。
 * 所以每个玻璃自己持有一个节点，随 Composable 一起存活，逐帧复用。
 */
internal class FathomBackdropNode {
    private var node: RenderNode? = null

    private fun node(): RenderNode = node ?: RenderNode("FathomBackdrop").also { node = it }

    /**
     * 在节点自己的矩形范围内糊掉真实背景。调用点的画布原点必须是这块玻璃的左上角，
     * 这样节点坐标 (0,0,w,h) 就等于玻璃在窗口里的那块区域。
     *
     * [intensity] 0..1 是这块玻璃"有多存在"：淡入淡出只能靠它，不能靠 Compose 的整层
     * `alpha`。层透明度不会作用到系统合成器画的 backdrop 糊底上，压到一半就剩一块方角糊底
     * （2026-11-26 用户报两次）。所以强度就是模糊半径本身——0 时什么都不画，1 时满档。
     */
    fun draw(scope: DrawScope, radiusPx: Float, intensity: Float) {
        if (!FathomNativeBackdrop.isSupported) return
        val scaled = radiusPx * intensity.coerceIn(0f, 1f)
        // 半径小到看不见就别建节点：1px 以下没有观感，只剩一层等于背景的方角拷贝
        if (scaled < 1f) return
        val effect = FathomNativeBackdrop.effect(scaled.roundToInt()) ?: return
        val w = scope.size.width.roundToInt()
        val h = scope.size.height.roundToInt()
        if (w <= 0 || h <= 0) return

        val node = node()
        node.setPosition(0, 0, w, h)
        node.setAlpha(1f)
        if (!FathomNativeBackdrop.setBackdrop(node, effect)) return
        // 只留一个透明绘制指令：节点本身看不见，但 backdrop 滤镜会被合成。
        // 用 CLEAR 反而会在部分版本上把滤镜丢掉，所以显式画一层全透明。
        node.beginRecording(w, h).drawColor(android.graphics.Color.TRANSPARENT)
        node.endRecording()

        scope.drawIntoCanvas { canvas -> canvas.nativeCanvas.drawRenderNode(node) }
    }
}

/**
 * 给任意块挂"真·背景模糊"。块不需要自己的底色，下层画面会被系统糊在这块里；
 * 想压深/压亮由调用点在它上面再叠一层 tint。
 *
 * [strength] 0..1 是模糊的强度，用来做淡入淡出：让半径从 0 长到满档，而不是把整层
 * `alpha` 压下去——层透明度不作用于系统合成器的 backdrop 糊底，压一半就剩一块方角底。
 *
 * 系统不支持时什么都不画（调用点自己退实底）。
 *
 * 节点按调用点各建一个（`composed` 里的 `remember`）：同一个 RenderNode 一帧画多处时，
 * 除了一处以外都拿不到 backdrop，抽屉里一堆玻璃叠在一起就会像没开模糊。
 */
fun Modifier.fathomBackdropBlur(
    radiusPx: Float,
    strength: () -> Float = { 1f },
    shape: Shape? = null,
): Modifier = composed {
    val backdrop = remember { FathomBackdropNode() }
    drawBehind {
        // 圆角要在这里用画布裁一次，不能只靠外层的 `Modifier.clip`：
        // 外层的 clip 是"图层裁剪"，而 backdrop 糊底由系统合成器在图层之外画，
        // 展开/淡入的那几帧不认那层裁剪，会先露出一块方角再变圆
        // （2026-12-02 用户报"所有玻璃面板展开时没有圆角，然后恢复成圆角"）。
        // 画布上的 clipPath 是真正作用在这次绘制上的裁剪，不会被图层吃掉。
        val outline = shape?.createOutline(size, layoutDirection, this)
        val path = outline?.let { Path().apply { addOutline(it) } }
        if (path == null) {
            backdrop.draw(this, radiusPx, strength())
        } else {
            clipPath(path) { backdrop.draw(this, radiusPx, strength()) }
        }
    }
}
