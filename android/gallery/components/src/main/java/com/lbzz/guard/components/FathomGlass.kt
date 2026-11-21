package com.lbzz.guard.components

import android.app.ActivityManager
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * 玻璃材质：系统原生 backdrop 模糊 + 着色 + 断光边，不是渐隐、也不是半透明实底。
 *
 * 1. **不录不重放**：模糊由 `RenderNode.setBackdropRenderEffect` 交给合成器，
 *    让系统把这块后面的真实画面糊掉（[FathomNativeBackdrop]）。之前"录一帧再重放"
 *    的路线在 Compose 里实测画出来是空的，已废弃。
 * 2. **块自己负责坐标**：节点画在玻璃自己的 `drawBehind` 里，坐标系原点就是玻璃左上角，
 *    不需要按窗口坐标对位，也没有跨层采样。
 * 3. **叠加层**：着色、语义 wash、断光边都由调用点在模糊之上叠，玻璃本体不带色。
 * 4. **降级**：Android 16（API 36）以前、或低内存机，退回调用点给的实底色，
 *    版式、尺寸、交互一律不变，只是少了那层光学。
 *
 * 口径：玻璃只该压在**有内容的区域**上（列表、图片、视频）。压在纯色页面上看不到任何
 * 玻璃感，那就用普通按钮，别为了效果硬套。
 */
object FathomGlass {
    /**
     * 面板类的模糊半径。玻璃的"厚"靠模糊把下面的文字糊成色块，
     * 6dp 在手机上几乎看不出（用户 2026-11-21 指出"只看到容器透明"），面板给到可感知的一档。
     * 圆形小钮用 [iconBlurRadius]，同一个半径糊 40dp 的圆就成了一坨。
     */
    val blurRadius: Dp = 14.dp

    /** 圆形小件（图标钮）的模糊半径：尺寸小，模糊给大就只剩一团色块。 */
    val iconBlurRadius: Dp = 8.dp

    /** 抽屉这类整块大面板：底下的内容离得远，要更厚的磨砂才压得住白字。 */
    val sheetBlurRadius: Dp = 22.dp

    /**
     * 这台机器给不给真模糊：系统要支持原生 backdrop（Android 16 / API 36 起），
     * 且不是低内存机（低内存机上模糊会把合成器拖死）。
     */
    fun canBlur(context: Context): Boolean {
        if (!FathomNativeBackdrop.isSupported) return false
        val am = context.getSystemService(ActivityManager::class.java) ?: return true
        return !am.isLowRamDevice
    }
}

/**
 * 一块"页面录制区"。原生 backdrop 生效以后不再需要录制，这里只保留位置与尺寸，
 * 供旧调用点继续传递（签名兼容），不再产生每帧重录的开销。
 */
@Stable
class FathomBackdrop internal constructor() {
    internal var sourcePosition by mutableStateOf(Offset.Zero)
    internal var sourceSize by mutableStateOf(IntSize.Zero)
}

/**
 * 当前页面录区。页根 `CompositionLocalProvider(LocalFathomBackdrop provides backdrop)` 挂一次，
 * 之后页面里所有玻璃组件（[FathomGlassSurface]、[FathomGlassIconButton]）都不用逐个传 `backdrop`。
 */
val LocalFathomBackdrop = compositionLocalOf<FathomBackdrop?> { null }

/** 建一块录区。和持有它的页面同生命周期，不额外起布局/动画/逐帧任务。 */
@Composable
fun rememberFathomBackdrop(): FathomBackdrop = remember { FathomBackdrop() }

/**
 * 标出这一层是"玻璃背后的内容"。
 *
 * 原生 backdrop 由系统直接取真实背景，所以这里**不再录制**，只记位置尺寸；
 * 保留这个入口是为了让旧调用点不用改，新代码不必再挂——挂了也没有额外开销。
 */
fun Modifier.fathomBackdropSource(backdrop: FathomBackdrop): Modifier = this
    .onGloballyPositioned { coords ->
        backdrop.sourcePosition = coords.positionInRoot()
        backdrop.sourceSize = IntSize(coords.size.width, coords.size.height)
    }

/**
 * 玻璃面板：任意形状（卡片圆角、胶囊、底部抽屉顶弧）的一层"液态玻璃"，
 * 与 [FathomGlassIconButton] 同一套光学——系统原生 backdrop 模糊 + 着色 + 断光边。
 *
 * 透明主题（[FathomThemeState.applyTransparent]）下的卡片、工具条、浮层都用它：
 * 页面自己画的背景（封面光晕、壁纸、视频）从这里透上来，面板只表示"这里有块玻璃"。
 *
 * **玻璃本身不带色**：默认 `tint` 透明、`tintAlpha = 0`，面板上你看到的颜色全部来自下层
 * 被模糊的内容，只有边光那圈高光是画上去的。要压深或压亮由调用点自己给 `tint` / `wash`。
 *
 * @param backdrop 旧口径的录区参数，仅为调用点兼容保留；原生 backdrop 不再需要它。
 * @param blurBackground 是否做真模糊。列表里成片的卡片关掉它，用半透明底省合成开销。
 * @param tint 玻璃本身的着色，默认不着色（真玻璃无颜色）。
 * @param wash 整块的语义着色（危险态淡红底这类），叠在玻璃之上、内容之下。
 * @param fallback 设备不支持模糊（Android 16 以下、低内存机）时铺的实心底；
 *                传调用点原本的底色，降级后的观感就和改造前一致，不会变成一块看不清的纱。
 */
@Composable
fun FathomGlassSurface(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") backdrop: FathomBackdrop? = LocalFathomBackdrop.current,
    blurBackground: Boolean = true,
    blurRadius: Dp = FathomGlass.blurRadius,
    shape: Shape = RoundedCornerShape(FathomRadius.card),
    tint: Color = Color.Transparent,
    tintAlpha: Float = 0f,
    wash: Color = Color.Transparent,
    fallback: Color = FathomColors.GlassFallback,
    content: @Composable BoxScope.() -> Unit,
) {
    val context = LocalContext.current
    val blurAllowed = remember(context) { FathomGlass.canBlur(context) }

    Box(
        modifier
            .clip(shape),
    ) {
        // 装饰层一律 matchParentSize：铺满面板但不参与尺寸测量。
        // 用 fillMaxSize 会反过来把 Box 撑到父容器的最大高度——面板里只有内容和定尺寸的垫层时，
        // 整块玻璃会变成整屏大，自带的手势（clickable）就把整页的滑动吃掉了。
        GlassPanelFill(
            modifier = Modifier.matchParentSize(),
            blurAllowed = blurAllowed && blurBackground,
            blurRadius = blurRadius,
            fallback = fallback,
        )
        if (tintAlpha > 0f) {
            Box(Modifier.matchParentSize().background(tint.copy(alpha = tintAlpha)))
        }
        if (wash != Color.Transparent) {
            Box(Modifier.matchParentSize().background(wash))
        }
        // 边光：与圆钮同一套布光（上亮、中暗、下微亮），面板的"厚度"就靠这一圈
        Box(
            Modifier
                .matchParentSize()
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        0f to FathomColors.White.copy(alpha = 0.28f),
                        0.45f to FathomColors.White.copy(alpha = 0.05f),
                        1f to FathomColors.White.copy(alpha = 0.14f),
                    ),
                    shape = shape,
                ),
        )
        content()
    }
}

/**
 * 面板的玻璃底：一块铺满面板的系统原生 backdrop 模糊，形状由外层 `clip` 裁。
 */
@Composable
private fun GlassPanelFill(
    modifier: Modifier = Modifier,
    blurAllowed: Boolean,
    blurRadius: Dp,
    fallback: Color,
) {
    val density = LocalDensity.current
    val blurPx = with(density) { blurRadius.roundToPx() }
    // 系统不支持原生 backdrop（Android 16 以前）就铺调用点原本的实心底，观感退回改造前。
    if (!blurAllowed || !FathomNativeBackdrop.isSupported) {
        Box(modifier.background(fallback))
        return
    }
    // 模糊半径按像素传。面板这类大块给到 48px 左右最像磨砂，再大就成了糊墙，
    // 所以上限收在 64px；半径小时（卡片）按原值。
    val radiusPx = blurPx.toFloat().coerceIn(1f, 64f)
    Box(modifier.fathomBackdropBlur(radiusPx))
}

/**
 * 玻璃图标按钮：外观是"透出下层内容的一小块玻璃"，尺寸、按压、触觉、涟漪、读屏与
 * [FathomIconButtonSlot] 同一口径，图标仍然由调用方画。
 *
 * 设备不支持原生 backdrop 时自动退回半透明实底，调用点不用分两套写。
 *
 * @param wash 整块玻璃的着色（忙碌态的淡红底这类），默认不着色。
 */
@Composable
fun FathomGlassIconButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") backdrop: FathomBackdrop? = LocalFathomBackdrop.current,
    edge: Dp = 44.dp,
    tint: Color = FathomColors.Accent,
    wash: Color = Color.Transparent,
    enabled: Boolean = true,
    content: @Composable (tint: Color, iconEdge: Dp) -> Unit,
) {
    val view = LocalView.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val alpha by animateFloatAsState(if (enabled) 1f else 0.45f, label = "glassIconAlpha")

    val blurAllowed = remember(context) { FathomGlass.canBlur(context) }
    val sidePx = with(density) { edge.roundToPx() }

    Box(
        modifier
            .size(edge)
            .pressFeedback(interaction)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = tint),
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescription,
            ) {
                Haptics.tap(view)
                onClick()
            }
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        GlassFill(blurAllowed = blurAllowed, sidePx = sidePx)
        if (wash != Color.Transparent) {
            Box(Modifier.matchParentSize().background(wash))
        }
        // 玻璃本体：一层均匀的极淡底色，只负责让下层内容退后一点、文字看得清。
        // 不要做上亮下暗的竖向渐变——那层站在黑底上就是一圈灰影，跟参考的透明玻璃正好相反。
        Box(
            Modifier
                .matchParentSize()
                .background(FathomColors.Panel.copy(alpha = 0.26f)),
        )
        Box(
            Modifier
                .matchParentSize()
                .background(FathomColors.White.copy(alpha = 0.05f)),
        )
        // 边光：玻璃断面的反光，上亮、中暗、下微亮（上下各一个光峰，和参考同一套布光）
        Box(
            Modifier
                .matchParentSize()
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        0f to FathomColors.White.copy(alpha = 0.52f),
                        0.42f to FathomColors.White.copy(alpha = 0.07f),
                        0.78f to FathomColors.White.copy(alpha = 0.05f),
                        1f to FathomColors.White.copy(alpha = 0.22f),
                    ),
                    shape = CircleShape,
                ),
        )
        content(tint.copy(alpha = alpha), edge * 0.5f)
    }
}

/**
 * 圆形按钮的玻璃底：一小块系统原生 backdrop 模糊，四边由按钮的圆形裁掉。
 *
 * 半径给面板的一半左右：同一条半径糊 44dp 的圆会连边缘一起化成一坨色块。
 */
@Composable
private fun GlassFill(blurAllowed: Boolean, sidePx: Int) {
    val density = LocalDensity.current
    val blurPx = with(density) { FathomGlass.iconBlurRadius.roundToPx() }
    val sideDp = with(density) { sidePx.toDp() }

    val radiusPx = (blurPx.toFloat() * 2.5f).coerceIn(1f, 64f)
    if (!blurAllowed || !FathomNativeBackdrop.isSupported) {
        Box(Modifier.size(sideDp).background(FathomColors.GlassFallback))
        return
    }
    Box(Modifier.size(sideDp).fathomBackdropBlur(radiusPx))
}
