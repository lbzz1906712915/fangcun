package com.lbzz.guard.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 玻璃选项面板的状态：页面根挂一次 [FathomGlassMenuHost]，行里的锚点调 [show] 弹出。
 *
 * 面板不放在独立窗口里（Popup 窗口采不到宿主画面，只能整块窗口糊身后），
 * 而是画在页面这一层，由 [FathomGlassSurface] 采真实背景：糊只糊面板底下那一小块。
 */
@Stable
class FathomGlassMenuState {

    internal data class Request(
        val items: List<FathomMenuItem>,
        val anchor: Rect,
        val side: FathomMenuSide,
        val align: FathomMenuAlign,
        val gap: Dp,
    )

    internal var request: Request? by mutableStateOf(null)
        private set

    /**
     * 在 [anchor]（窗口坐标）边上弹出选项面板。[anchor] 用 `boundsInWindow()` 量。
     * 尺寸为零的锚点（还没布局）直接忽略，免得面板弹到左上角。
     */
    fun show(
        items: List<FathomMenuItem>,
        anchor: Rect,
        side: FathomMenuSide = FathomMenuSide.Below,
        align: FathomMenuAlign = FathomMenuAlign.End,
        gap: Dp = MenuGap,
    ) {
        if (items.isEmpty() || anchor.width <= 0f || anchor.height <= 0f) return
        request = Request(items, anchor, side, align, gap)
    }

    fun dismiss() {
        request = null
    }
}

/** 把状态传给行里的锚点，省得一层层往下传参；页面根没挂 host 时为 null。 */
val LocalFathomGlassMenu = compositionLocalOf<FathomGlassMenuState?> { null }

/**
 * 玻璃选项面板的宿主：铺在页面根一次，面板画在这一层。
 *
 * 与 [FathomMenu] 的分工：那个是独立窗口里的 Popup 菜单，裁不出"只糊面板底下"的效果
 * （窗口级模糊会把身后整片一起糊）；这个把面板放进页面自己的绘制树，原生 backdrop 只采
 * 面板形状那一块，面板是玻璃、周围画面保持原样。
 *
 * 进出场、点外部收起沿用 [FathomGlassPopover]；行高、宽度、选中/危险样式沿用 [FathomMenu]
 * 那一套，所以两种菜单的尺寸观感一致。锚点位置由调用点量好传进来，宿主只负责摆位。
 */
@Composable
fun FathomGlassMenuHost(
    state: FathomGlassMenuState,
    modifier: Modifier = Modifier,
) {
    val request = state.request
    // 收起动画要在组合里跑完，request 清空后这一帧仍拿上一份内容画
    var last by remember { mutableStateOf<FathomGlassMenuState.Request?>(null) }
    LaunchedEffect(request) {
        if (request != null) last = request
    }
    val panel = request ?: last ?: return

    var origin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val panelWidth = fathomMenuWidth(panel.items.map { it.label })
    val contentHeight = MenuItemHeight * panel.items.size +
        1.dp * panel.items.count { it.separatorBefore }
    val panelHeight = contentHeight.coerceAtMost(MenuMaxHeight)
    val offset = remember(panel, panelWidth, panelHeight, origin, size, density) {
        val widthPx = with(density) { panelWidth.roundToPx() }
        val heightPx = with(density) { panelHeight.roundToPx() }
        val gapPx = with(density) { panel.gap.roundToPx() }
        val rawX = when (panel.align) {
            FathomMenuAlign.Start -> panel.anchor.left
            FathomMenuAlign.End -> panel.anchor.right - widthPx
        }
        val x = rawX.coerceIn(0f, (size.width - widthPx).coerceAtLeast(0).toFloat())
        val rawY = when (panel.side) {
            FathomMenuSide.Below -> panel.anchor.bottom + gapPx
            FathomMenuSide.Above -> panel.anchor.top - heightPx - gapPx
        }
        val y = rawY.coerceIn(0f, (size.height - heightPx).coerceAtLeast(0).toFloat())
        IntOffset((x - origin.x).roundToInt(), (y - origin.y).roundToInt())
    }

    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned {
                origin = it.positionInWindow()
                size = it.size
            },
    ) {
        FathomGlassPopover(
            open = request != null,
            onDismiss = state::dismiss,
            offset = offset,
            modifier = Modifier
                .width(panelWidth)
                .heightIn(max = MenuMaxHeight),
            shape = RoundedCornerShape(MenuCorner),
            // 与 FathomMenu 的面板同一套玻璃：模糊半径、雾浓度都取菜单那一档
            blurRadius = FathomGlass.sheetBlurRadius,
            mistAlpha = FathomGlass.panelMistAlpha(),
            // 触觉归触发钮：点开面板那一下已经震过，面板不再补一次
            openHaptic = false,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                panel.items.forEach { item ->
                    if (item.separatorBefore) MenuSeparator()
                    MenuItemRow(item) {
                        state.dismiss()
                        item.onClick()
                    }
                }
            }
        }
    }
}
