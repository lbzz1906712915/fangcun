package com.lbzz.guard.components

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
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
import kotlin.math.roundToInt

/**
 * 玻璃材质：真采样 + 轻模糊 + 边缘折射，不是渐隐、也不是半透明实底。
 *
 * 1. **录一次**：[fathomBackdropSource] 挂在内容根上，把内容录进 `GraphicsLayer`，
 *    自己照常画一遍；玻璃只是把同一份显示列表再画一次，不是截图、也不产生第二份位图。
 * 2. **按坐标取像**：玻璃按自己在窗口里的真实坐标去录区取像，看到的是正下方那一块内容
 *    （模糊后的消息、图片、视频），滚动时跟着变。
 * 3. **折射**（Android 13 / API 33 起）：圆形边缘一圈用 AGSL 着色器把取样点往外推，
 *    越靠边推得越远，并在这个带上做一点点色散 —— 这才是"液态玻璃"的边，纯模糊没有这层。
 * 4. **缓存**：模糊、折射效果都按几何尺寸缓存，只在尺寸变化时重建一次，不逐帧 new。
 * 5. **降级**：Android 12（API 31）只有模糊；更低或低内存机退回半透明实底。
 *    版式、尺寸、交互一律不变，只是少了那层光学。
 *
 * 口径：玻璃只该压在**有内容的区域**上（列表、图片、视频）。压在纯色页面上看不到任何
 * 玻璃感，那就用普通按钮，别为了效果硬套。
 */
object FathomGlass {
    /** 真模糊的最低系统版本（RenderEffect）。 */
    const val MIN_SDK_FOR_BLUR = Build.VERSION_CODES.S

    /** 边缘折射的最低系统版本（RuntimeShader）。 */
    const val MIN_SDK_FOR_REFRACTION = Build.VERSION_CODES.TIRAMISU

    /**
     * 模糊半径：只做轻模糊。玻璃的"厚"靠边缘折射，模糊给太大就把下层文字糊成一片色块，
     * 看着像蒙了层灰。
     */
    val blurRadius: Dp = 6.dp

    /** 采样外扩：模糊尾巴与折射取样都要越过圆边，多取一圈，圆边上才不出现一圈发黑的硬边。 */
    val bleed: Dp = 28.dp

    /** 折射带宽度 ÷ 圆半径。带上越靠边，取样点推得越远。 */
    private const val REFRACTION_BAND_RATIO = 0.46f

    /** 最大折射位移 ÷ 圆半径。再大就会把圆边拉成一圈旋涡。 */
    private const val REFRACTION_AMOUNT_RATIO = 0.30f

    /** 边缘色散：0 关闭；0.1 是一条很淡的彩边，0.3 以上就成霓虹环了。 */
    private const val REFRACTION_DISPERSION = 0.10f

    /** 半径 → 模糊效果。同一个半径全 App 共用一个对象，别在 draw/graphicsLayer 里现建。 */
    private val blurEffects = HashMap<Int, RenderEffect>()

    /** 几何 → 折射效果。键是「圆半径:节点边长」，两个尺寸不同的玻璃各用各的。 */
    private val refractionEffects = HashMap<String, RenderEffect>()

    /** 这台机器给不给真模糊：系统够新，且不是低内存机（低内存机上模糊会把合成器拖死）。 */
    fun canBlur(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < MIN_SDK_FOR_BLUR) return false
        val am = context.getSystemService(ActivityManager::class.java) ?: return true
        return !am.isLowRamDevice
    }

    /** 能不能做边缘折射：模糊的能力 + Android 13 的 RuntimeShader。 */
    fun canRefract(context: Context): Boolean =
        canBlur(context) && Build.VERSION.SDK_INT >= MIN_SDK_FOR_REFRACTION

    internal fun blurEffect(radiusPx: Int): RenderEffect? {
        if (Build.VERSION.SDK_INT < MIN_SDK_FOR_BLUR || radiusPx <= 0) return null
        return blurEffects.getOrPut(radiusPx) {
            BlurEffect(radiusPx.toFloat(), radiusPx.toFloat(), TileMode.Clamp)
        }
    }

    internal fun refractionEffect(circleRadiusPx: Int, nodeSidePx: Int): RenderEffect? {
        if (Build.VERSION.SDK_INT < MIN_SDK_FOR_REFRACTION) return null
        if (circleRadiusPx <= 0 || nodeSidePx <= 0) return null
        val key = "$circleRadiusPx:$nodeSidePx"
        refractionEffects[key]?.let { return it }
        val effect = createRefractionEffect(circleRadiusPx, nodeSidePx) ?: return null
        refractionEffects[key] = effect
        return effect
    }

    /** 着色器编译失败就当没有这层效果（退回纯模糊），不让一颗按钮把整页拖崩。 */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createRefractionEffect(circleRadiusPx: Int, nodeSidePx: Int): RenderEffect? =
        runCatching {
            val shader = android.graphics.RuntimeShader(CIRCLE_REFRACTION_SHADER)
            val half = nodeSidePx * 0.5f
            shader.setFloatUniform("center", half, half)
            shader.setFloatUniform("radius", circleRadiusPx.toFloat())
            shader.setFloatUniform("band", circleRadiusPx * REFRACTION_BAND_RATIO)
            shader.setFloatUniform("amount", circleRadiusPx * REFRACTION_AMOUNT_RATIO)
            shader.setFloatUniform("dispersion", REFRACTION_DISPERSION)
            android.graphics.RenderEffect
                .createRuntimeShaderEffect(shader, "content")
                .asComposeRenderEffect()
        }.getOrNull()
}

/**
 * 圆形折射镜片（AGSL）。坐标系是这一层自己的像素，圆心在节点正中。
 *
 * 圆边往内 [band] 像素是一圈"折射带"：
 * - `circleMap` 把深度映射成一条越靠边越陡的曲线，位移在圆边上最大、带内侧为 0，接缝没有台阶；
 * - 位移方向沿半径向外，取样点被推出去，视觉上像隔着一段厚玻璃看，边缘的内容被压扁；
 * - 带内按半径方向做三通道错位，得到一条很淡的彩边（色散）。
 */
private const val CIRCLE_REFRACTION_SHADER = """
uniform shader content;
uniform float2 center;
uniform float radius;
uniform float band;
uniform float amount;
uniform float dispersion;

float circleMap(float x) {
    return 1.0 - sqrt(max(0.0, 1.0 - x * x));
}

half4 main(float2 coord) {
    float2 delta = coord - center;
    float dist = length(delta);
    float inner = radius - dist;
    if (inner >= band || dist <= 0.001) {
        return content.eval(coord);
    }
    float depth = 1.0 - max(inner, 0.0) / band;
    float offset = circleMap(depth) * amount;
    float2 dir = delta / dist;
    float2 sampleCoord = coord + dir * offset;
    if (dispersion <= 0.0) {
        return content.eval(sampleCoord);
    }
    float2 spread = dir * offset * dispersion;
    half4 color = content.eval(sampleCoord);
    color.r = content.eval(sampleCoord + spread).r;
    color.b = content.eval(sampleCoord - spread).b;
    return color;
}
"""

/**
 * 一块可被玻璃采样的录区（[fathomBackdropSource] 挂在谁身上，谁就能被玻璃取像）。
 *
 * 一个页面挂一处就够：玻璃按窗口坐标去对位，多处玻璃共用同一份录制结果。
 * 位置与尺寸由布局回调写进来，玻璃在绘制阶段读，不触发重组。
 */
@Stable
class FathomBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var sourcePosition by mutableStateOf(Offset.Zero)
    internal var sourceSize by mutableStateOf(IntSize.Zero)
}

/**
 * 建一块录区。和持有它的页面同生命周期，不额外起布局/动画/逐帧任务。
 */
@Composable
fun rememberFathomBackdrop(): FathomBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { FathomBackdrop(layer) }
}

/**
 * 把这一层内容录成玻璃的采样源。挂一次即可，玻璃要挂在它之后（同一父级、绘制顺序在下）
 * 才取得到像，也别把玻璃本体圈进录区里，否则会自己录自己。
 *
 * 录制发生在绘制阶段（每帧一次显示列表重录），不重组、不分配位图；
 * 这一层自己照常显示，玻璃看到的是同一帧的内容。
 */
fun Modifier.fathomBackdropSource(backdrop: FathomBackdrop): Modifier = this
    .onGloballyPositioned { coords ->
        backdrop.sourcePosition = coords.positionInRoot()
        backdrop.sourceSize = IntSize(coords.size.width, coords.size.height)
    }
    .drawWithContent {
        val nodeSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
        backdrop.layer.record(this, layoutDirection, nodeSize) { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/**
 * 玻璃图标按钮：外观是"透出下层内容的一小块玻璃"，尺寸、按压、触觉、涟漪、读屏与
 * [FathomIconButtonSlot] 同一口径，图标仍然由调用方画。
 *
 * 需要真实玻璃感时给 [backdrop]（页面根的录区）；不给、或设备不支持时自动退回半透明实底，
 * 调用点不用分两套写。
 *
 * @param wash 整块玻璃的着色（忙碌态的淡红底这类），默认不着色。
 */
@Composable
fun FathomGlassIconButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: FathomBackdrop? = null,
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
    val refractAllowed = remember(context) { FathomGlass.canRefract(context) }

    var position by remember { mutableStateOf(Offset.Zero) }
    val sidePx = with(density) { edge.roundToPx() }

    Box(
        modifier
            .size(edge)
            .onGloballyPositioned { position = it.positionInRoot() }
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
        GlassFill(
            backdrop = backdrop,
            blurAllowed = blurAllowed,
            refractAllowed = refractAllowed,
            glassPosition = position,
            glassSidePx = sidePx,
        )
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
 * 玻璃的底：把录区里对应的一块画进按钮，外面套两层 `graphicsLayer`。
 *
 * 内层模糊：模糊尾巴越过圆边落在外扩的采样区里，圆边上不出现黑边。
 * 外层折射：整层（含外扩）过一次圆形镜片着色器，圆边那圈把取样点推出去。
 *
 * 节点比按钮大 [FathomGlass.bleed] 一圈，外面的部分被按钮的圆角裁掉。
 * 采样偏移在绘制阶段读位置，滚动/键盘变化都不重组这一块。
 */
@Composable
private fun GlassFill(
    backdrop: FathomBackdrop?,
    blurAllowed: Boolean,
    refractAllowed: Boolean,
    glassPosition: Offset,
    glassSidePx: Int,
) {
    val density = LocalDensity.current
    val bleedPx = with(density) { FathomGlass.bleed.roundToPx() }
    val blurPx = with(density) { FathomGlass.blurRadius.roundToPx() }
    val nodeSidePx = glassSidePx + bleedPx * 2
    val innerSide = with(density) { nodeSidePx.toDp() }

    val blur = remember(blurPx, blurAllowed) {
        if (blurAllowed) FathomGlass.blurEffect(blurPx) else null
    }
    val refraction = remember(nodeSidePx, glassSidePx, refractAllowed) {
        if (refractAllowed) FathomGlass.refractionEffect(glassSidePx / 2, nodeSidePx) else null
    }
    val sampled = backdrop != null && blur != null

    Box(
        Modifier
            .requiredSize(innerSide)
            .graphicsLayer { renderEffect = refraction },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { renderEffect = blur },
        ) {
            if (!sampled) {
                Box(Modifier.fillMaxSize().background(FathomColors.Panel.copy(alpha = 0.86f)))
            } else {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    val layer = backdrop.layer
                    val sourceSize = backdrop.sourceSize
                    if (sourceSize.width <= 0 || sourceSize.height <= 0) return@Canvas
                    // 玻璃在录区里的对应位置；不在录区里就贴到最近的角，取到的仍是最近那段内容
                    val maxX = (sourceSize.width - glassSidePx).coerceAtLeast(0).toFloat()
                    val maxY = (sourceSize.height - glassSidePx).coerceAtLeast(0).toFloat()
                    val dx = (glassPosition.x - backdrop.sourcePosition.x).coerceIn(0f, maxX)
                    val dy = (glassPosition.y - backdrop.sourcePosition.y).coerceIn(0f, maxY)
                    translate(bleedPx - dx, bleedPx - dy) {
                        drawLayer(layer)
                    }
                }
            }
        }
    }
}
