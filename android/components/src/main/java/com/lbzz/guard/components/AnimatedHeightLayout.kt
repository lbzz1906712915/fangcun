package com.lbzz.guard.components

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * View 层的「内容换块，高度跟着弹」容器（Compose 侧对应 `Modifier.animateContentSize`）。
 *
 * 用途：骨架/占位 → 真值、某一块显隐、行里换一组子视图，这类"内容变高变矮"的换块。
 * 旧写法直接改 visibility，卡片高度是硬跳；这里把换块包进 [animateContentChange]，
 * 高度从旧值弹簧过渡到新值，父容器（GridLayout / LinearLayout / ScrollView 里的卡片流）跟着重排。
 *
 * 走的是 [Motion] 里那套尺寸弹簧参数（临界阻尼，不回弹——高度回弹会把底部内容裁一帧）。
 * 还没上屏（宽或高为 0）时不做动画：首次布局直接用目标高度，避免开场就弹一下。
 *
 * 用法（页面里只包"会改高度"的那几行，别把整页逻辑塞进来）：
 * ```
 * body.animateContentChange {
 *     skeleton.visibility = View.GONE
 *     content.visibility = View.VISIBLE
 * }
 * ```
 * 注意：本容器是竖直 LinearLayout，只用在 `wrap_content` 高度的位置上；
 * 高度写死（match_parent / 固定 dp）的容器用不上它。
 */
class AnimatedHeightLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private var runningSpring: SpringAnimation? = null

    init {
        orientation = VERTICAL
    }

    /**
     * 执行 [block]（改 visibility / 换文本 / 增删子视图），随后把自身高度弹到新内容高度。
     * [block] 里可以顺手把数值也填了——高度按 block 执行完的那一刻量。
     */
    fun animateContentChange(block: () -> Unit) {
        val lp = layoutParams
        val start = height
        cancelSpring()
        block()
        if (lp == null) return
        // 还没上屏：直接给最终高度，首帧不弹
        if (width <= 0 || start <= 0) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            requestLayout()
            return
        }
        forceLayout()
        measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val end = measuredHeight
        if (end <= 0 || end == start) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            requestLayout()
            return
        }
        // 从当前高度起跳：弹簧改的是自己的 layoutParams.height，父容器每帧跟着重排
        lp.height = start
        requestLayout()
        springTo(end.toFloat()) {
            layoutParams?.height = ViewGroup.LayoutParams.WRAP_CONTENT
            requestLayout()
        }
    }

    /** 起一根尺寸弹簧：参数统一取 [Motion]，结束（未被打断）才交回给 [onEnd]。 */
    private fun springTo(end: Float, onEnd: () -> Unit) {
        val anim = SpringAnimation(this, LAYOUT_HEIGHT)
        anim.spring = SpringForce(end).apply {
            stiffness = Motion.SIZE_STIFFNESS
            dampingRatio = Motion.SIZE_DAMPING
        }
        anim.addEndListener { _, canceled, _, _ ->
            runningSpring = null
            if (!canceled) onEnd()
        }
        runningSpring = anim
        anim.start()
    }

    /**
     * 折叠/展开：[expanded] 为目标可见性，高度从当前值弹簧过渡到内容高（或 0），不硬切。
     *
     * 收起时先留在布局里弹到 0，弹完才切 `GONE`——`GONE` 立刻就退出父容器布局，弹不了。
     * 展开时先按最终内容量出目标高度再起跳，所以调用前该塞进去的子视图要先塞好。
     * 还没上屏（宽为 0）时直接给最终状态，首帧不弹。
     */
    fun animateFold(expanded: Boolean, block: () -> Unit = {}) {
        val lp = layoutParams ?: return
        cancelSpring()
        block()
        if (width <= 0) {
            visibility = if (expanded) View.VISIBLE else View.GONE
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            requestLayout()
            return
        }
        val start = if (visibility == View.GONE) 0 else height
        if (expanded) {
            visibility = View.VISIBLE
            forceLayout()
            measure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            val end = measuredHeight
            if (end <= 0 || end == start) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                requestLayout()
                return
            }
            lp.height = start
            requestLayout()
            springTo(end.toFloat()) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                requestLayout()
            }
        } else {
            if (start <= 0) {
                visibility = View.GONE
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                requestLayout()
                return
            }
            // 动画期间保持可见并逐步收高，子视图超出部分被自身边界裁掉，看着是往上收
            visibility = View.VISIBLE
            lp.height = start
            requestLayout()
            springTo(0f) {
                visibility = View.GONE
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                requestLayout()
            }
        }
    }

    override fun onDetachedFromWindow() {
        cancelSpring()
        super.onDetachedFromWindow()
    }

    /** 取消在飞的弹簧并把高度交回内容高度，防止半途被打断后卡在中间值。 */
    private fun cancelSpring() {
        val anim = runningSpring ?: return
        runningSpring = null
        anim.cancel()
        layoutParams?.height = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private companion object {
        /** 弹簧直接改实际布局高度（px），不走 translationY 之类的视觉层。 */
        val LAYOUT_HEIGHT = object : FloatPropertyCompat<AnimatedHeightLayout>("layoutHeight") {
            override fun getValue(view: AnimatedHeightLayout): Float =
                (view.layoutParams?.height ?: 0).toFloat()

            override fun setValue(view: AnimatedHeightLayout, value: Float) {
                val params = view.layoutParams ?: return
                params.height = value.toInt()
                view.requestLayout()
            }
        }
    }
}
