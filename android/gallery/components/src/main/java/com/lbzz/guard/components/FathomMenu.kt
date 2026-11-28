package com.lbzz.guard.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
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

/** 菜单往锚点的哪一侧长：下方贴锚点下沿，或上方贴锚点上沿。 */
enum class FathomMenuSide { Below, Above }

/** 菜单与锚点横向怎么对：Start 左沿对齐，End 右沿对齐（贴屏幕右边时用）。 */
enum class FathomMenuAlign { Start, End }

/** 菜单行高：紧凑档，只有常规按钮的一半出头。 */
private val MenuItemHeight = 30.dp

/** 行内左右留白：文字加两侧 12dp 就是自然宽度，不写死整块宽度。 */
private val MenuEdge = 12.dp

/** 圆角、投影与锚点间距：和「聆」的紧凑菜单同一档。 */
private val MenuCorner = 8.dp
private val MenuShadow = 4.dp
private val MenuGap = 6.dp

/** 菜单最长高度：超了就框内滚动，不把浮层顶出屏幕。 */
private val MenuMaxHeight = 280.dp

/** 自然宽度的上下限：太窄不好点，太宽长标签会顶到屏幕边。 */
private val MenuMinWidth = 72.dp
private val MenuMaxWidth = 240.dp

/**
 * 文字菜单里的一条。[selected] 用强调色标出当前项，[danger] 用于删除这类破坏性动作，
 * [separatorBefore] 在它上方压一道分隔线（删除单拎出来时用）。
 */
data class FathomMenuItem(
    val label: String,
    val selected: Boolean = false,
    val danger: Boolean = false,
    val enabled: Boolean = true,
    val separatorBefore: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 文字悬浮菜单（组件库唯一口径）：长按/点按后在锚点边上弹出的一列紧凑文字条目。
 *
 * 与 [FathomPopupActions] 的分工：那个是图标按钮竖排（工具栏语境），这个是文字菜单
 * （列表行长按、下拉选择语境），两者都是浮层，但观感不同，别互相替代。
 *
 * 尺寸照「聆」的 [TrackMenu] 定：行高 30dp、左右留白 12dp、12sp 文字、8dp 圆角、4dp 投影、
 * 上下留 6dp 间距；宽度按「最长一条文字实测 + 两侧留白」逐次算出来，夹进 [minWidth]～[maxWidth]，
 * 不跟随锚点宽度（锚点常常是整行，跟着走就又变成一大块板）。
 * 也不套 Material `DropdownMenu`（那是 48dp 行高 + 最小 112dp 宽，弹出来一大坨）。
 *
 * 位置按锚点真实窗口坐标算，放在列表行、滚动区里都对；越界自动夹回屏幕内。
 * 进场和收起都用 [Motion.spatial]：从锚点那一角长出来，收起沿原路缩回去，动画跑完才摘浮层。
 * 条目超长时限高 280dp、框内滚动。
 */
@Composable
fun FathomMenu(
    open: Boolean,
    onDismiss: () -> Unit,
    items: List<FathomMenuItem>,
    modifier: Modifier = Modifier,
    side: FathomMenuSide = FathomMenuSide.Below,
    align: FathomMenuAlign = FathomMenuAlign.Start,
    gap: Dp = MenuGap,
    /** 宽度的下限：内容再短也不小于这一档，免得变成一条抓不住的小条。 */
    minWidth: Dp = MenuMinWidth,
    /** 宽度的上限：最长那条文字超过它就省略号，不把浮层顶出屏幕。 */
    maxWidth: Dp = MenuMaxWidth,
    /**
     * 展开那一下要不要震。默认震：菜单是被长按/点按拽出来的，手里得有一点"开了"的回执
     * （2026-11-28 用户定）。纯程序化打开时传 false。
     */
    openHaptic: Boolean = true,
    /** 锚点：触发菜单的那一行/那个按钮，尺寸随意。 */
    anchor: @Composable BoxScope.() -> Unit,
) {
    var anchorBounds by remember { mutableStateOf(IntRect.Zero) }
    // 收起要先把动画跑完再摘 Popup，不能瞬间消失
    var mounted by remember { mutableStateOf(open) }
    val reveal = remember { Animatable(0f) }
    val gapPx = with(LocalDensity.current) { gap.roundToPx() }
    val view = LocalView.current
    // 只在"由收起到展开"这一下震；首次组合就是开的（常驻菜单）不震
    var announced by remember { mutableStateOf(open) }

    // 宽度由内容决定：按同一套 12sp 样式量每一条文字，取最宽的一条加两侧留白，
    // 再夹进 [minWidth, maxWidth]。不写死整块宽度，也不跟随锚点宽度（锚点常常是整行）。
    val labels = items.map { it.label }
    val textStyle = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val menuWidth = remember(labels, textStyle, measurer, density, minWidth, maxWidth) {
        val widestPx = labels.maxOfOrNull { label ->
            measurer.measure(text = AnnotatedString(label), style = textStyle).size.width
        } ?: 0
        with(density) { (widestPx.toDp() + MenuEdge * 2).coerceIn(minWidth, maxWidth) }
    }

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
        if (mounted && items.isNotEmpty()) {
            Popup(
                popupPositionProvider = remember(side, align, gapPx) {
                    MenuPositionProvider(side = side, align = align, gapPx = gapPx)
                },
                onDismissRequest = onDismiss,
                properties = PopupProperties(focusable = true),
            ) {
                // 菜单自己是一个窗口：原生 backdrop 只能在同一个窗口内取到下层画面，
                // Popup 里通常取不到宿主页面，所以这里保留 Sheet 面做底色，玻璃只负责叠一层模糊。
                FathomGlassSurface(
                    modifier = Modifier
                        .graphicsLayer {
                            alpha = reveal.value
                            val grow = 0.94f + 0.06f * reveal.value
                            scaleX = grow
                            scaleY = grow
                            translationY = (1f - reveal.value) * when (side) {
                                FathomMenuSide.Below -> -6.dp.toPx()
                                FathomMenuSide.Above -> 6.dp.toPx()
                            }
                            transformOrigin = TransformOrigin(
                                if (align == FathomMenuAlign.Start) 0f else 1f,
                                if (side == FathomMenuSide.Below) 0f else 1f,
                            )
                        }
                        .shadow(MenuShadow, RoundedCornerShape(MenuCorner))
                        .width(menuWidth)
                        .heightIn(max = MenuMaxHeight),
                    shape = RoundedCornerShape(MenuCorner),
                    blurRadius = FathomGlass.sheetBlurRadius,
                    // 独立窗口里已经有近不透明的 Sheet 底，再叠雾只会更黑，所以把雾关掉
                    mistAlpha = 0f,
                    tint = FathomColors.Sheet,
                    tintAlpha = 0.72f,
                    fallback = FathomColors.Sheet,
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        items.forEach { item ->
                            if (item.separatorBefore) MenuSeparator()
                            MenuItemRow(item) {
                                onDismiss()
                                item.onClick()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 菜单里的一条：行高 30dp、左右留白 12dp，12sp 文字，宽度跟着文字走。 */
@Composable
private fun MenuItemRow(item: FathomMenuItem, onClick: () -> Unit) {
    Box(
        Modifier
            .height(MenuItemHeight)
            .clickable(enabled = item.enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = MenuEdge),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = item.label,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                !item.enabled -> FathomColors.MutedDim
                item.danger -> FathomColors.Red
                item.selected -> FathomColors.Accent
                else -> FathomColors.White
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 条目之间的分隔线：整宽一条细线，左右各缩 12dp，不贴到圆角上。 */
@Composable
private fun ColumnScope.MenuSeparator() {
    Box(
        Modifier
            .padding(horizontal = MenuEdge)
            .fillMaxWidth()
            .height(1.dp)
            .background(FathomColors.BorderSoft),
    )
}

/**
 * 按锚点真实坐标摆菜单：横向 [align] 对齐，纵向按 [side] 留 [gapPx]；越界时夹回屏幕内。
 */
private class MenuPositionProvider(
    private val side: FathomMenuSide,
    private val align: FathomMenuAlign,
    private val gapPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val rawX = when (align) {
            FathomMenuAlign.Start -> anchorBounds.left
            FathomMenuAlign.End -> anchorBounds.right - popupContentSize.width
        }
        val x = rawX.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val rawY = when (side) {
            FathomMenuSide.Below -> anchorBounds.bottom + gapPx
            FathomMenuSide.Above -> anchorBounds.top - popupContentSize.height - gapPx
        }
        val y = rawY.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0))
        return IntOffset(x, y)
    }
}
