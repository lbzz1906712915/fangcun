package com.lbzz.guard.components

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect

/**
 * 底部抽屉的高度（唯一口径）：占屏高 70%。
 *
 * 为什么是 70%（2026-11-22 用户定）：再矮一行标题加两三条列表就贴到底，看着像浮窗；
 * 再高就包住了整屏，和整页滑入没区别、玻璃也没有可透出的画面。
 */
object FathomBottomDrawerHeight {
    /** 面板占可用高度的比例。 */
    const val fraction = 0.70f
}

/**
 * 底部抽屉：从屏幕底边滑上来的玻璃面板，用来放「只有列表」的子页面。
 *
 * 与侧边栏（[FathomDrawer]）的分工：侧栏是模块自己的常驻/半常驻导航；
 * 这里是一次性的内容层——点遮罩或系统返回就整块退下去，不占正文宽度。
 *
 * 材质与侧栏同一套：系统原生 backdrop 模糊 + 一层雾 + 断光边，顶部两个圆角
 * （[FathomRadius.sheet]）；不透实底色，底下的页面要能看见，玻璃才有得采。
 *
 * 雾跟主题走（2026-11-22 用户定）：浅色主题白雾、深色主题黑雾，不写死某一档；
 * 面板里的卡片也顺着这一套切玻璃（[LocalFathomGlassPanel]），卡片上不再出现实心底。
 * 浓度走 [FathomGlass.panelMistAlpha]：白雾按大面积调淡，黑雾用默认档。
 *
 * 上方阴影与侧栏外沿投影同一套（2026-11-22 用户定）：不压暗整屏，只从面板顶边往屏幕顶端
 * 铺一片由浅到深的竖向渐变，面板这一侧浓度为 0，接缝看不出来；位置固定，开合只改浓度。
 *
 * [content] 铺满面板可用高度（不含底部手势条）：页面内容与滚动容器都放里面。
 * 抽屉自己不带页头——不画标题、也不给左上角返回（2026-11-22 用户定），关闭靠点遮罩或系统返回；
 * 退场动画期间内容还会再画一帧，所以宿主可以一直传同一个页面，不用在 visible=false 时清空。
 */
@Composable
fun FathomBottomDrawer(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    heightFraction: Float = FathomBottomDrawerHeight.fraction,
    predictiveBack: (() -> Unit)? = null,
    /** 宿主底面：普通页面跟主题；封面光晕/近黑底传 [FathomGlassHost.Aura]（整块改白雾）。 */
    host: FathomGlassHost = FathomGlassHost.Themed,
    /** 面板模糊半径；一般不用传，[FathomGlassHost.Aura] 自动用厚一档。 */
    blurRadius: Dp = FathomGlass.sheetBlurRadius,
    /** 面板宽度占屏宽的比例；null 铺满。平板上收窄居中时传 0.5f 这类值。 */
    widthFraction: Float? = null,
    /** 整屏压暗浓度；默认 0（不压暗，只铺外沿渐变阴影）。 */
    scrimAlpha: Float = 0f,
    /** 面板外沿那片竖向渐变阴影；默认开。宿主自己压暗时传 false，免得叠两层。 */
    edgeShadow: Boolean = true,
    /** 面板上没放控件的地方是否吃掉手势（否则会漏给下层页面，横向一划就把底下的页翻走）。 */
    blockGestures: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scrimSource = remember { MutableInteractionSource() }
    // 阴影浓度：跟面板开合一起淡进淡出，位置与形状固定（和侧栏同一条口径）
    val shadow = remember { Animatable(0f) }
    LaunchedEffect(visible) {
        shadow.animateTo(if (visible) 1f else 0f, tween(if (visible) 220 else 180))
    }
    // 预测性返回（2026-12-02 用户定）：按住返回时面板跟着手指往下让，跟它自己的退场方向一致
    val backProgress = remember { Animatable(0f) }
    if (predictiveBack != null) {
        PredictiveBackHandler(enabled = visible) { progress ->
            try {
                progress.collect { backProgress.snapTo(it.progress.coerceIn(0f, 1f)) }
                backProgress.animateTo(1f, tween(Motion.PAGE_EXIT_MS))
                predictiveBack()
            } catch (e: CancellationException) {
                backProgress.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                throw e
            }
        }
    }
    LaunchedEffect(visible) {
        if (!visible) {
            delay((Motion.PAGE_EXIT_MS + 60).toLong())
            backProgress.snapTo(0f)
        }
    }
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    // 这一层只管点击：不压暗整屏（侧栏也不压），面板在它上面先吃到手势
                    .clickable(interactionSource = scrimSource, indication = null, onClick = onDismiss)
                    .then(
                        if (scrimAlpha > 0f) {
                            Modifier.background(Color.Black.copy(alpha = scrimAlpha))
                        } else {
                            Modifier
                        }
                    ),
            )
        }
        // 面板上方的过渡：从面板顶边往上，越往屏幕顶端越深（边缘那一侧浓度为 0，
        // 于是"面板压住正文"这条边本身就是渐变的起点，看不出接缝）。
        // 与侧栏外沿投影同一套：位置固定、只改浓度——展开渐显、收起渐隐，不跟着面板上下平移。
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    // 预览期间阴影跟着淡掉：面板已经往下让开，影子不该还压在原位
                    val open = if (edgeShadow) shadow.value.coerceIn(0f, 1f) * (1f - backProgress.value) else 0f
                    if (open <= 0.01f) return@drawBehind
                    val panelTop = size.height * (1f - heightFraction)
                    if (panelTop < 1f) return@drawBehind
                    // 用 smoothstep 让两端更缓，中段才明显，比线性淡出更像影子的消散
                    val fade = open * open * (3f - 2f * open)
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.38f * fade),
                            0.45f to Color.Black.copy(alpha = 0.20f * fade),
                            1f to Color.Black.copy(alpha = 0f),
                            startY = 0f,
                            endY = panelTop,
                        ),
                        topLeft = Offset(0f, 0f),
                        size = Size(size.width, panelTop),
                    )
                },
        )
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.BottomCenter).graphicsLayer {
                translationY = size.height * backProgress.value
            },
            enter = slideInVertically(tween(220)) { it },
            exit = slideOutVertically(tween(190)) { it },
        ) {
            FathomGlassSurface(
                modifier = Modifier
                    .then(
                        if (widthFraction != null) Modifier.fillMaxWidth(widthFraction)
                        else Modifier.fillMaxWidth()
                    )
                    .fillMaxHeight(heightFraction)
                    .then(
                        if (blockGestures) {
                            // 手势挡板：面板里没放控件的地方不再把手势漏给下层
                            Modifier.pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) { awaitPointerEvent() }
                                }
                            }
                        } else {
                            Modifier
                        }
                    ),
                shape = RoundedCornerShape(
                    topStart = FathomRadius.sheet,
                    topEnd = FathomRadius.sheet,
                ),
                blurRadius = if (host == FathomGlassHost.Aura) FathomGlass.auraSheetBlurRadius else blurRadius,
                // 雾面跟宿主底面走：普通页面按主题（浅色白雾、深色黑雾），封面光晕底一律白雾
                mist = FathomGlass.mistFor(host),
                mistAlpha = FathomGlass.panelMistAlphaFor(host),
                // 背板：里层的卡片、幽灵按钮自动切玻璃，雾沿用面板这一档
                panel = true,
                // 面板贴着屏幕左、右、下三边，只描上沿：描一整圈等于在面板里再套一个框
                rim = FathomRim.Top,
                fallback = FathomColors.Panel,
            ) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                    // 面板贴到屏幕底边：内容让开手势条，玻璃底色仍然铺满
                    Spacer(Modifier.fillMaxWidth().navigationBarsPadding())
                }
            }
        }
    }
}
