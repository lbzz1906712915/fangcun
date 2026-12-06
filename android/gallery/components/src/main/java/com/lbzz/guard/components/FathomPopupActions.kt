package com.lbzz.guard.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/** 弹出按钮展开的那一侧：贴着锚点往下排，或者往上排。 */
enum class FathomPopupSide {
    /** 锚点下方，第一颗紧贴锚点下沿。 */
    Below,

    /** 锚点上方，最后一颗紧贴锚点上沿。 */
    Above,
}

/**
 * 弹出按钮里的一颗：[iconRes] 是图标资源，[label] 只做无障碍描述（不显示文字）。
 * 按下去连同收起一起发生，宿主不用自己记得关浮层。
 */
data class FathomPopupAction(
    val iconRes: Int,
    val label: String,
    val onClick: () -> Unit,
)

/**
 * 弹出按钮组（组件库唯一口径，2026-11-18 用户定）：点锚点后从它边上冒出一列图标按钮。
 *
 * - 竖着一颗颗排，间距 [FathomSpace.xs]，不套外层容器、不加整块底板；
 * - [side] 决定往上还是往下冒：锚点靠屏幕顶部就用 [FathomPopupSide.Below]，靠底部用
 *   [FathomPopupSide.Above]，与锚点同一条右沿（镜像到左边时宿主自己镜像锚点即可）；
 * - 每颗自带按钮底色、圆角与 6dp 投影，跟背景分得开；投影是组件库统一分层手段，
 *   不做 RenderEffect 真模糊（会把图标一起糊掉，Android 12 以下还不生效）；
 * - 展开和收起都用 [Motion] 的 `spatial`：收起沿展开原路缩回，动画跑完才把浮层摘掉，不会瞬没；
 * - 浮层不参与布局、不推挤正文，点外面收起。
 *
 * 位置按锚点的真实窗口坐标算，所以放在行里、卡片里、滚动区里都对，不要求锚点在屏幕角落。
 */
@Composable
fun FathomPopupActions(
    open: Boolean,
    onDismiss: () -> Unit,
    actions: List<FathomPopupAction>,
    modifier: Modifier = Modifier,
    side: FathomPopupSide = FathomPopupSide.Below,
    gap: Dp = FathomSpace.xs,
    /**
     * 展开那一下要不要震。默认震：浮层是被点开出来的，手里得有一点"开了"的回执
     * （2026-11-28 用户定）。纯程序化打开时传 false。
     */
    openHaptic: Boolean = true,
    /** 锚点：触发这一列按钮的按钮本身，尺寸随意。 */
    anchor: @Composable BoxScope.() -> Unit,
) {
    var anchorBounds by remember { mutableStateOf(IntRect.Zero) }
    // 浮层显隐进度：0 收起、1 展开；收起要先把动画跑完再摘 Popup
    var mounted by remember { mutableStateOf(open) }
    val reveal = remember { Animatable(0f) }
    val gapPx = with(LocalDensity.current) { gap.roundToPx() }
    val view = LocalView.current
    // 只在"由收起到展开"这一下震；首次组合就是开的（常驻浮层）不震
    var announced by remember { mutableStateOf(open) }

    LaunchedEffect(open) {
        if (open) {
            if (openHaptic && !announced) Haptics.tap(view)
            announced = true
            mounted = true
            reveal.animateTo(1f, Motion.spatial)
        } else if (mounted) {
            announced = false
            // 收起和展开同一组弹簧：沿原路缩回，不改成淡出
            reveal.animateTo(0f, Motion.spatial)
            mounted = false
        }
    }

    Box(modifier.onGloballyPositioned { anchorBounds = it.boundsInWindow().roundToIntRect() }) {
        anchor()
        if (mounted && actions.isNotEmpty()) {
            Popup(
                popupPositionProvider = remember(side, gapPx) {
                    PopupActionsPositionProvider(side = side, gapPx = gapPx)
                },
                onDismissRequest = onDismiss,
                properties = PopupProperties(focusable = true),
            ) {
                // 浮层是独立窗口：同窗 backdrop 采不到窗口外那层画面，只有窗口级模糊
                // 能真透出背景（同 FathomMenu）。糊不上就铺本来的实底，别给一块空板。
                val blurred = FathomPopupWindowBlur(FathomGlass.blurRadius) { reveal.value }
                // 出现＝从锚点那一角长出来：位移 + 缩放 + 淡入共用同一个进度，收起沿原路缩回
                FathomGlassSurface(
                    modifier = Modifier
                        .graphicsLayer {
                            alpha = reveal.value
                            val grow = 0.92f + 0.08f * reveal.value
                            scaleX = grow
                            scaleY = grow
                            translationY = (1f - reveal.value) * when (side) {
                                FathomPopupSide.Below -> -8.dp.toPx()
                                FathomPopupSide.Above -> 8.dp.toPx()
                            }
                            transformOrigin = TransformOrigin(
                                0.5f,
                                if (side == FathomPopupSide.Below) 0f else 1f,
                            )
                        }
                        .shadow(6.dp, RoundedCornerShape(FathomRadius.card)),
                    shape = RoundedCornerShape(FathomRadius.card),
                    blurRadius = FathomGlass.blurRadius,
                    // 糊底交给窗口级模糊；它没糊上时同窗 backdrop 也采不到宿主，只能靠实底托字
                    blurBackground = !blurred,
                    mistAlpha = if (blurred) FathomGlass.panelMistAlpha() else 0f,
                    tint = FathomColors.Sheet,
                    tintAlpha = if (blurred) 0f else 0.72f,
                    fallback = FathomColors.Sheet,
                ) {
                    Row(
                        Modifier.padding(FathomSpace.xs),
                        horizontalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
                    ) {
                        actions.forEach { action ->
                            FathomPopupActionButton(action) {
                                onDismiss()
                                action.onClick()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 操作条里的一颗图标按钮：触区撑满整条高度，图标 20dp；底与边光由整条玻璃负责，这里不再各垫一层。 */
@Composable
private fun FathomPopupActionButton(action: FathomPopupAction, onClick: () -> Unit) {
    Box(
        Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(FathomRadius.row))
            .clickable(role = Role.Button) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(action.iconRes),
            contentDescription = action.label,
            colorFilter = ColorFilter.tint(FathomColors.FgSoft),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 按锚点真实坐标摆浮层：右沿与锚点对齐（横排时整串贴住气泡右沿），往上/往下留 [gapPx]；越界时贴屏幕边。 */
private class PopupActionsPositionProvider(
    private val side: FathomPopupSide,
    private val gapPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = (anchorBounds.right - popupContentSize.width)
            .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val rawY = when (side) {
            FathomPopupSide.Below -> anchorBounds.bottom + gapPx
            FathomPopupSide.Above -> anchorBounds.top - popupContentSize.height - gapPx
        }
        val y = rawY.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0))
        return IntOffset(x, y)
    }
}
