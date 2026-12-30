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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** 菜单往锚点的哪一侧长：下方贴锚点下沿，或上方贴锚点上沿。 */
enum class FathomMenuSide { Below, Above }

/** 菜单与锚点横向怎么对：Start 左沿对齐，End 右沿对齐（贴屏幕右边时用）。 */
enum class FathomMenuAlign { Start, End }

/** 菜单行高：紧凑档，只有常规按钮的一半出头。 */
internal val MenuItemHeight = 30.dp

/** 行内左右留白：文字加两侧 12dp 就是自然宽度，不写死整块宽度。 */
internal val MenuEdge = 12.dp

/** 圆角、投影与锚点间距：和「聆」的紧凑菜单同一档。 */
internal val MenuCorner = 8.dp
internal val MenuShadow = 4.dp
internal val MenuGap = 6.dp

/** 菜单最长高度：超了就框内滚动，不把浮层顶出屏幕。 */
internal val MenuMaxHeight = 280.dp

/** 进出场那一下的位移：8dp，多了就成了"飞进来"（与 FathomGlassPopover 同一档）。 */
private val MenuSlide = 8.dp

/** 自然宽度的上下限：太窄不好点，太宽长标签会顶到屏幕边。 */
internal val MenuMinWidth = 72.dp
internal val MenuMaxWidth = 240.dp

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
 * 面板是**真玻璃**：菜单在独立窗口里，同窗 Haze 采不到宿主页面，
 * 所以走 Android 12+ 的窗口级「模糊身后」把菜单后面的画面糊掉（[FathomPopupWindowBlur]），
 * 雾与边光照组件库口径跟主题走；这台机器不支持窗口模糊时退回不透明的 Sheet 面。
 * 进出场是**淡入淡出＋8dp 位移**：透明度走 [Motion.fade]、位移走 [Motion.spatial]，
 * 模糊半径跟着淡入进度一起收——不缩放、不弹簧改高度（2026-11-27 用户定）。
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
    /**
     * 弹出来时要不要把菜单窗口后面的画面糊掉。
     *
     * 默认糊（窗口级真玻璃）。要"面板本身是玻璃、周围画面完全不糊"时不要用这个开关，
     * 改用 [FathomGlassMenuHost] 的页面层玻璃选项面板；这里传 false 只会退回一块不透明实底。
     */
    blurBehind: Boolean = true,
    /** 锚点：触发菜单的那一行/那个按钮，尺寸随意。 */
    anchor: @Composable BoxScope.() -> Unit,
) {
    var anchorBounds by remember { mutableStateOf(IntRect.Zero) }
    // 收起要先把动画跑完再摘 Popup，不能瞬间消失
    var mounted by remember { mutableStateOf(open) }
    // 两个进度分开：透明度走短 tween，位移走弹簧（合成一个弹簧会让透明度带回弹）
    val fade = remember { Animatable(if (open) 1f else 0f) }
    val slide = remember { Animatable(if (open) 0f else 1f) }
    val gapPx = with(LocalDensity.current) { gap.roundToPx() }
    // 这台机器给不给窗口级模糊：给就把窗口后面的真实画面糊掉，玻璃只负责雾与边光；
    // 不给（Android 12 以下、厂商关了跨窗口模糊）就退回原来那块不透明 Sheet 面。
    val context = LocalContext.current
    val windowBlur = remember(context, blurBehind) { blurBehind && FathomWindowBlur.canBlur(context) }
    val view = LocalView.current
    // 只在"由收起到展开"这一下震；首次组合就是开的（常驻菜单）不震
    var announced by remember { mutableStateOf(open) }

    // 宽度由内容决定：按同一套 12sp 样式量每一条文字，取最宽的一条加两侧留白，
    // 再夹进 [minWidth, maxWidth]。不写死整块宽度，也不跟随锚点宽度（锚点常常是整行）。
    val menuWidth = fathomMenuWidth(items.map { it.label }, minWidth, maxWidth)

    LaunchedEffect(open) {
        if (open) {
            if (openHaptic && !announced) Haptics.tap(view)
            announced = true
            mounted = true
            // 两段并行：透明度和位移各自独立，串起来会变成「先亮完再滑」
            coroutineScope {
                launch { fade.animateTo(1f, Motion.fade) }
                launch { slide.animateTo(0f, Motion.spatial) }
            }
        } else if (mounted) {
            announced = false
            coroutineScope {
                launch { fade.animateTo(0f, Motion.fade) }
                launch { slide.animateTo(1f, Motion.spatial) }
            }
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
                // 浮层是独立一层玻璃：即使从玻璃面板里的行弹出，也重新作为外层玻璃渲染。
                CompositionLocalProvider(LocalFathomInsideGlass provides false) {
                    // 菜单自己是一个窗口：先让系统把这整块窗口后面的画面糊掉（窗口级模糊），
                    // 玻璃只负责雾、边光与投影——这才是真玻璃。返回值是「真糊上了没有」：
                    // 这台机器不给窗口模糊（厂商关了、系统太旧、视图还没挂上）就铺回实色面。
                    val blurred = if (windowBlur) {
                        FathomPopupWindowBlur(FathomGlass.sheetBlurRadius) { fade.value }
                    } else {
                        false
                    }
                    FathomGlassSurface(
                        modifier = Modifier
                            .graphicsLayer {
                                alpha = fade.value
                                translationY = MenuSlide.toPx() * slide.value *
                                    if (side == FathomMenuSide.Below) -1f else 1f
                            }
                            .shadow(MenuShadow, RoundedCornerShape(MenuCorner))
                            .width(menuWidth)
                            .heightIn(max = MenuMaxHeight),
                        shape = RoundedCornerShape(MenuCorner),
                        // 雾跟主题：深色黑雾、浅色白雾，浓度走组件库默认档；没糊上时不叠雾
                        mistAlpha = if (blurred) null else 0f,
                        // 独立窗口的糊底由窗口级模糊负责，同窗 Haze 采不到宿主；
                        // 窗口没糊上时退回不透明 Sheet 实底托字
                        blurBackground = false,
                        tint = FathomColors.Sheet,
                        tintAlpha = if (blurred) 0f else 0.72f,
                        fallback = if (blurred) Color.Transparent else FathomColors.Sheet,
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
}

/** 菜单里的一条：行高 30dp、左右留白 12dp，12sp 文字，宽度跟着文字走。 */
@Composable
internal fun MenuItemRow(item: FathomMenuItem, onClick: () -> Unit) {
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
internal fun ColumnScope.MenuSeparator() {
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

/**
 * 菜单面板的宽度：按 12sp 文字实测最宽一条，加两侧留白后夹进 [minWidth]～[maxWidth]。
 *
 * 玻璃选项面板与独立窗口菜单共用这一把尺子，两处行宽、字号、留白才不会各走各的。
 */
@Composable
internal fun fathomMenuWidth(
    labels: List<String>,
    minWidth: Dp = MenuMinWidth,
    maxWidth: Dp = MenuMaxWidth,
): Dp {
    val textStyle = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(labels, textStyle, measurer, density, minWidth, maxWidth) {
        val widestPx = labels.maxOfOrNull { label ->
            measurer.measure(text = AnnotatedString(label), style = textStyle).size.width
        } ?: 0
        with(density) { (widestPx.toDp() + MenuEdge * 2).coerceIn(minWidth, maxWidth) }
    }
}
