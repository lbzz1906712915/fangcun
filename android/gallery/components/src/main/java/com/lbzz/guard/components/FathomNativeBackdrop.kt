package com.lbzz.guard.components

import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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

    private fun effect(radiusPx: Int): RenderEffect? {
        if (radiusPx <= 0) return null
        return effects.getOrPut(radiusPx) {
            RenderEffect.createBlurEffect(
                radiusPx.toFloat(),
                radiusPx.toFloat(),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }
    }

    /** 一块可复用的空节点：每帧重设尺寸与效果，不逐帧 new。 */
    private var node: RenderNode? = null

    private fun node(): RenderNode = node ?: RenderNode("FathomBackdrop").also { node = it }

    /**
     * 在节点自己的矩形范围内糊掉真实背景。调用点的画布原点必须是这块玻璃的左上角，
     * 这样节点坐标 (0,0,w,h) 就等于玻璃在窗口里的那块区域。
     */
    fun draw(scope: androidx.compose.ui.graphics.drawscope.DrawScope, radiusPx: Float) {
        val setter = backdropSetter ?: return
        val effect = effect(radiusPx.roundToInt()) ?: return
        val w = scope.size.width.roundToInt()
        val h = scope.size.height.roundToInt()
        if (w <= 0 || h <= 0) return

        val node = node()
        node.setPosition(0, 0, w, h)
        node.setAlpha(1f)
        runCatching { setter.invoke(node, effect) }.getOrNull() ?: return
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
 * 系统不支持时什么都不画（调用点自己退实底）。
 */
fun Modifier.fathomBackdropBlur(radiusPx: Float): Modifier = this.drawBehind {
    FathomNativeBackdrop.draw(this, radiusPx)
}
