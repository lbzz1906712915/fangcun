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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/**
 * 玻璃的两种雾面形态。
 *
 * 玻璃的"材质"= 模糊 + 一层雾。雾只有两种，不是随便染色：
 * - [Black] 黑雾：把下层压深，白字压在深底上才站得住，深色主题默认这一档；
 * - [White] 白雾：把下层提亮成奶白，深色文字压在浅底上才站得住，浅色主题默认这一档。
 *
 * [Auto] 不选具体形态，按当前主题自动取（[FathomThemeState.dark] 为真取黑雾）。
 * 想要"只有模糊、没有雾"就传 `mistAlpha = 0f`，不要自造第三种颜色。
 */
enum class FathomGlassMist { Auto, Black, White }

/**
 * 玻璃压着的宿主底面：决定雾怎么取（唯一口径，页面不要自己写死 [FathomGlassMist]）。
 *
 * - [Themed] 普通页面：雾跟主题走（深色黑雾、浅色白雾），组件库默认档。
 * - [Aura] 封面光晕/近黑底（聆这类透明档页面）：黑雾压在近黑底上等于没做玻璃，
 *   整块面板会变成一块黑板，所以这一档整块改用白雾（2026-11-23 用户报「所有抽屉透明效果都没了」）。
 */
enum class FathomGlassHost { Themed, Aura }

/**
 * 玻璃边光画在哪几条边。
 *
 * 默认四条都描——卡片、浮层、圆钮这类完整断面本来就要一整圈。
 * 通高、贴屏幕边的侧栏只描朝正文那一侧；底部抽屉贴上、左、右三条屏幕边，只描上沿：
 * 已经贴着画面外沿的那几边再描一道线，相当于给屏幕加了一圈内框，面板看着像嵌进去的一块板
 * （2026-11-22 用户定侧栏、2026-12-11 用户定底部抽屉）。
 */
data class FathomRim(
    val top: Boolean = true,
    val right: Boolean = true,
    val bottom: Boolean = true,
    val left: Boolean = true,
) {
    companion object {
        /** 四条边都描：默认口径，卡片、浮层这些完整面板用。 */
        val All = FathomRim()

        /** 只描右沿：左侧栏（贴上、左、下三边）用。 */
        val OnlyRight = FathomRim(top = false, right = true, bottom = false, left = false)

        /** 只描左沿：右侧栏（贴上、右、下三边）用。 */
        val OnlyLeft = FathomRim(top = false, right = false, bottom = false, left = true)

        /** 只描上沿：底部抽屉（贴上、左、右三边）用，圆角顶肩的弧线一起描。 */
        val Top = FathomRim(top = true, right = false, bottom = false, left = false)

        /** 四边都不描：整页/整屏的子页面（返回预览时会缩成纸卡，描边会跟着露出来）。 */
        val None = FathomRim(top = false, right = false, bottom = false, left = false)
    }
}

/**
 * 玻璃底向画面外多铺出的量：只扩玻璃本身的绘制范围，不改布局尺寸与内容位置。
 *
 * 通高贴屏幕边的面板（侧栏）用它把玻璃自身的上/下/贴屏那一边推到画面外：
 * Glass 的折射、曲边高光与边光都以自己的形状边界为起点，边界留在屏幕边就会多出一条边光线。
 */
data class FathomGlassBleed(
    val top: Dp = 0.dp,
    val right: Dp = 0.dp,
    val bottom: Dp = 0.dp,
    val left: Dp = 0.dp,
)

/**
 * 玻璃材质：Haze 2.3 官方 Glass（折射 + 模糊 + 厚度 + 高光）+ 一层雾 + 语义着色 + 断光边，
 * 不是渐隐、也不是半透明实底。
 *
 * 1. **唯一模糊路径**：页面根用 [rememberFathomBackdrop] + [LocalFathomBackdrop]，被糊的内容层
 *    挂 [Modifier.fathomBackdropSource]；玻璃走 Haze 官方推荐的 `HazeInput.Backdrop`：
 *    Android 17 起由窗口合成器直接采样，其余版本自动回落 source 采集，页面不用分两套。
 *    采样外扩保持 Haze 默认口径（不再按组件单独开关），避免同一块玻璃随边缘取样改变观感。
 * 2. **雾面只有黑/白两档**（[FathomGlassMist]），并且必须跟主题走（2026-11-25 用户定，
 *    组件库标准规范）：所有玻璃面板默认 [FathomGlassMist.Auto]（调用点直接不传 `mist`），
 *    深色档黑雾、浅色档白雾；页面里不许写死 `Black` / `White`，构建前的设计闸门会拦。
 *    雾负责让下层后退、让文字可读，语义 wash 与断光边仍由调用点叠。
 * 3. **降级**：低内存机、Android 12 以下，或录区没挂 source 时退回调用点给的实底色，
 *    版式、尺寸、交互一律不变，只是少了那层光学。
 *
 * 口径：玻璃只该压在**有内容的区域**上（列表、图片、视频）。压在纯色页面上看不到任何
 * 玻璃感，那就用普通按钮，别为了效果硬套。
 */
object FathomGlass {
    /** 所有玻璃默认磨砂模糊（唯一开关口径）；要透明玻璃的调用点显式传 frosted = false。 */
    const val frostedDefault: Boolean = true

    /** 面板类的模糊半径：组件库全部玻璃（面板、图标钮、把手、输入卡）统一 22dp（2026-12-18 用户定）。 */
    val blurRadius: Dp = 22.dp

    /** 玻璃叠在另一层玻璃上时的模糊半径：两层高斯叠加按 σ√2 算，比单层更糊。 */
    val stackedBlurRadius: Dp get() = blurRadius * 1.414f

    /** 抽屉这类整块大面板：统一 22dp。 */
    val sheetBlurRadius: Dp = 22.dp

    /** 压在封面光晕上的大面板（[FathomGlassHost.Aura]）：统一 22dp。 */
    val auraSheetBlurRadius: Dp = 22.dp

    /**
     * 历史兼容值：模糊采样外扩已交给 Haze 官方 Glass 自己按半径/折射范围计算，
     * 不再由调用点手写外扩倍数；保留属性避免旧调用编译失败。
     */
    val blurExpand: Dp get() = blurRadius * 2f

    /** 宿主底面落到具体雾形态：普通页面跟主题，封面光晕底一律白雾。 */
    fun mistFor(host: FathomGlassHost): FathomGlassMist = when (host) {
        FathomGlassHost.Aura -> FathomGlassMist.White
        FathomGlassHost.Themed -> FathomGlassMist.Auto
    }

    /**
     * 宿主底面的大面板雾浓度：普通页面走 [panelMistAlpha]；
     * 封面光晕底在深色档用薄白雾（[drawerMistAlpha]，别把封面压成白板），浅色档用默认白雾。
     */
    fun panelMistAlphaFor(host: FathomGlassHost): Float = when (host) {
        FathomGlassHost.Aura -> if (FathomThemeState.dark) drawerMistAlpha else defaultMistAlpha(FathomGlassMist.White)
        FathomGlassHost.Themed -> panelMistAlpha()
    }

    /**
     * 这台机器给不给真模糊：唯一路径是 Haze（Android 12 / API 31 起），且不是低内存机
     * （低内存机上模糊会把合成器拖死）。[haze] 表示页面提供了可用的 [FathomBackdrop]。
     */
    fun canBlur(context: Context, haze: Boolean = true): Boolean {
        val am = context.getSystemService(ActivityManager::class.java)
        if (am?.isLowRamDevice == true) return false
        return haze && HazeBlurSupported
    }

    /** 黑雾：把下层压深，白字才站得住。 */
    val BlackMist: Color = Color.Black

    /** 白雾：把下层提成奶白，深色文字才站得住。 */
    val WhiteMist: Color = Color.White

    /** [FathomGlassMist.Auto] 落到具体是黑雾还是白雾：深色档（含透明档）黑雾，浅色档白雾。 */
    fun resolveMist(mist: FathomGlassMist): FathomGlassMist = when (mist) {
        FathomGlassMist.Auto -> if (FathomThemeState.dark) FathomGlassMist.Black else FathomGlassMist.White
        else -> mist
    }

    /**
     * 雾的默认浓度。雾是**玻璃的稳定器**：糊后的画面有多亮，雾就按 (1 − 浓度) 往下透，
     * 浓度越低，底下内容滚过去时整块玻璃越跟着忽明忽暗（2026-12-18 用户报）。
     * 主流材质（iOS materials、Haze materials）都是"中等模糊 + 有厚度的雾"，不是只靠模糊。
     */
    fun defaultMistAlpha(mist: FathomGlassMist): Float = when (resolveMist(mist)) {
        FathomGlassMist.White -> 0.30f
        else -> 0.26f
    }

    /** 通栏顶栏、工具条这类玻璃：和默认同一套浓度（黑 0.26 / 白 0.30）。 */
    fun chromeMistAlpha(mist: FathomGlassMist = FathomGlassMist.Auto): Float = when (resolveMist(mist)) {
        FathomGlassMist.White -> 0.30f
        else -> 0.26f
    }

    /** 雾色。只有黑白两种，别在调用点自造第三种玻璃颜色。 */
    fun mistColor(mist: FathomGlassMist): Color = when (resolveMist(mist)) {
        FathomGlassMist.White -> WhiteMist
        else -> BlackMist
    }

    /**
     * 白雾在**竖长一整条**面板（侧栏、底部抽屉）上的浓度：和默认白雾统一为 0.30
     * （2026-12-19 用户定：0.45 时底下内容看不清，减重到 0.30）。
     */
    const val drawerMistAlpha = 0.30f

    /**
     * 大面板（侧栏、底部抽屉）的雾浓度：白雾按大面积调淡（[drawerMistAlpha]），
     * 黑雾用默认浓度——黑雾本来就轻，再淡一档就只剩模糊、看不出是块玻璃。
     */
    fun panelMistAlpha(mist: FathomGlassMist = FathomGlassMist.Auto): Float =
        if (resolveMist(mist) == FathomGlassMist.White) drawerMistAlpha else defaultMistAlpha(mist)

    /**
     * 边光颜色：和雾面反着来。
     * 黑雾（深色档）用白边 = 玻璃断面的反光；白雾（浅色档）用黑边 = 断面阴影。
     */
    fun edgeColor(mist: FathomGlassMist): Color = when (resolveMist(mist)) {
        FathomGlassMist.White -> BlackMist
        else -> WhiteMist
    }

    /** 边光三段透明度：上沿最亮、腰线几乎消失、下沿回一点，玻璃"厚度"全靠这条曲线。 */
    const val edgeAlphaTop = 0.28f
    const val edgeAlphaMid = 0.05f
    const val edgeAlphaBottom = 0.14f
}

/**
 * 一块"页面录区"：页面里被玻璃糊住的那层内容。
 *
 * 内部持有一个 Haze 的 state：挂了 [Modifier.fathomBackdropSource] 的内容会被登记成 source，
 * 页面里的玻璃据此走 Haze 模糊；页面没给录区或没挂 source 时玻璃退回调用点给的实底。
 */
@Stable
class FathomBackdrop internal constructor(internal val hazeState: HazeState)

/**
 * 当前页面录区。页根 `CompositionLocalProvider(LocalFathomBackdrop provides backdrop)` 挂一次，
 * 之后页面里所有玻璃组件（[FathomGlassSurface]、[FathomGlassIconButton]）都不用逐个传 `backdrop`。
 */
val LocalFathomBackdrop = compositionLocalOf<FathomBackdrop?> { null }

/**
 * 当前内容是不是画在一块玻璃面板里（底部抽屉、侧栏这类整块玻璃）。
 *
 * 进去以后卡片也走玻璃面（[FathomCard] 据此切材质），雾跟主题走：
 * 浅色白雾、深色黑雾——和面板同一套，卡片才不会在面板上显得像一块实心贴纸。
 */
val LocalFathomGlassPanel = compositionLocalOf { false }

/**
 * 玻璃面板里的玻璃跟着哪一档雾走。
 *
 * 白雾面板里再长出一张黑雾卡片，就是两块不搭的材质拼在一起（2026-11-23 用户定：
 * 玻璃背板上的元素必须同属一套玻璃，雾跟面板一致）。所以 [FathomGlassSurface] 会把
 * 自己的雾写进这个 local，里层的玻璃不单独指定 `mist` 时就沿用它。
 *
 * 里层只继承"雾的形态"，浓度按大面板档（[FathomGlass.panelMistAlpha]）算：
 * 卡片的面积比面板小，用面板那档薄雾、靠边光成板，才不会在面板上糊成一块白板。
 */
val LocalFathomGlassMist = compositionLocalOf<FathomGlassMist?> { null }

/**
 * 当前是否画在一块玻璃面板内部。
 *
 * 设计口径（2026-12-27 用户定）：玻璃面板内的其他元素不再叠玻璃效果，
 * 内部容器也不铺不透明背景；它们一律退成透明容器，只由最外层那一块玻璃负责糊底与雾。
 */
internal val LocalFathomInsideGlass = compositionLocalOf { false }

/** 建一块录区。和持有它的页面同生命周期，不额外起布局/动画/逐帧任务。 */
@Composable
fun rememberFathomBackdrop(): FathomBackdrop {
    val hazeState = rememberHazeState()
    return remember(hazeState) { FathomBackdrop(hazeState) }
}

/**
 * 标出这一层是"玻璃背后的内容"：玻璃按 Haze 的方式糊它。
 *
 * 同一个 [backdrop] 可以挂多层（比如列表本体 + 浮在上面的图片），玻璃会把它们一起糊进去。
 */
fun Modifier.fathomBackdropSource(backdrop: FathomBackdrop): Modifier =
    this.hazeSource(backdrop.hazeState)

/**
 * 玻璃面板：任意形状（卡片圆角、胶囊、底部抽屉顶弧）的一层"液态玻璃"，
 * 与 [FathomGlassIconButton] 同一套光学——Haze 模糊 + 着色 + 断光边。
 *
 * 透明主题（[FathomThemeState.applyTransparent]）下的卡片、工具条、浮层都用它：
 * 页面自己画的背景（封面光晕、壁纸、视频）从这里透上来，面板只表示"这里有块玻璃"。
 *
 * **雾只有黑/白两档**（[mist]，默认按主题自动）：雾负责让下层退后、让文字站得住；
 * 想要压得更深或更亮用 [mistAlpha]；只有"独立窗口里取不到下层画面"这种情形才用
 * [tint] / [tintAlpha] 叠实色。
 *
 * @param backdrop 页面录区，不传取 [LocalFathomBackdrop]。玻璃走 Haze 模糊（Android 12 起
 *        真糊）；没给录区、或录区里没挂 [Modifier.fathomBackdropSource] 时铺 [fallback] 实底，
 *        不会整块消失。
 * @param blurBackground 是否做真模糊。列表里成片的卡片必须关掉：Haze 会跟着列表滚动重放，
 *        成片卡片每帧重糊开销大；关掉后用 [fallback] 传调用点原本的底色，再靠雾面成板。
 * @param mist 雾面形态。标准规范：一律不传（`null`）——先跟外层玻璃的雾
 *        （[LocalFathomGlassMist]），没有外层就按主题自动（深色档黑雾、浅色档白雾）。
 *        页面里不许写死 `Black` / `White`（2026-11-25 用户定，设计闸门会拦）。
 * @param mistAlpha 雾的浓度；不传就按形态取默认（黑雾淡、白雾厚）。传 `0f` 是"只模糊不下雾"。
 * @param panel 这一层是背板（抽屉、侧栏、整页）：置 true 后，里面的卡片与幽灵按钮
 *        自动切成玻璃（[LocalFathomGlassPanel]），宿主不用自己包一层 composition local。
 * @param tint 叠在雾之上的实色，默认不着色。只为取不到下层画面的独立窗口保留。
 * @param wash 整块的语义着色（危险态淡红底这类），叠在玻璃之上、内容之下。
 * @param rim 边光画在哪几条边：默认四边都描；通高贴屏幕边的侧栏只描朝正文那一条
 *            （[FathomRim.OnlyRight] / [FathomRim.OnlyLeft]），别让屏幕边缘多出一圈内框。
 * @param bleed 玻璃底向指定边外扩多少（只扩玻璃填充层，不改布局）；贴屏幕边的侧栏把
 *              贴屏的几边外扩，Glass 自身的折射与曲边高光就被推到画面外，不露边光线。
 * @param fallback 设备不支持模糊（Android 16 以下、低内存机）时铺的实心底；
 *                传调用点原本的底色，降级后的观感就和改造前一致，不会变成一块看不清的纱。
 */
@Composable
fun FathomGlassSurface(
    modifier: Modifier = Modifier,
    backdrop: FathomBackdrop? = LocalFathomBackdrop.current,
    blurBackground: Boolean = true,
    /**
     * 玻璃背后是否加磨砂模糊（唯一开关）：默认 true，Haze Glass 的 depth 拉满做全模糊；
     * 只有明确要透明玻璃（折射+边光、底图清晰）的调用点才传 false。
     */
    frosted: Boolean = FathomGlass.frostedDefault,
    blurRadius: Dp = FathomGlass.blurRadius,
    /**
     * 模糊强度 0..1，给浮层做进出场用：让糊底跟着进度从"满档磨砂"淡到"什么都不糊"。
     *
     * Haze Glass 的光学参数也在快照观察下收：模糊半径、深度与折射强度一起按它缩放，
     * 动画期间不触发重组。
     */
    blurStrength: () -> Float = { 1f },
    /**
     * 整块玻璃的进出场进度 0..1。
     *
     * 淡入淡出**只能靠它**，不能在外面给整块套一层 `alpha`：套了透明度就成了离屏图层，
     * 裁不到整块玻璃的圆角（2026-11-26、2026-12-02 用户各报一次「玻璃展示出来的时候没有圆角」）。
     * 走 Haze Glass 时它写进 GlassStyle 的 alpha，降级实底时乘到雾、染色、边光与实底上，
     * 0 时整块什么都不画，全程都是圆的。
     */
    fade: () -> Float = { 1f },
    shape: Shape = RoundedCornerShape(FathomRadius.card),
    mist: FathomGlassMist? = null,
    mistAlpha: Float? = null,
    /**
     * 宿主底面（唯一口径，页面别写死 [FathomGlassMist]）：传 [FathomGlassHost.Aura] 时
     * 这块玻璃按封面光晕底取雾（整块白雾 + 大面板浓度）。不传就按老口径：继承外层玻璃或跟主题。
     */
    host: FathomGlassHost? = null,
    panel: Boolean = false,
    tint: Color = Color.Transparent,
    tintAlpha: Float = 0f,
    wash: Color = Color.Transparent,
    /** 玻璃边框显示开关：默认 None 不带边框；传 All / OnlyRight / Top 等才画对应边光。 */
    rim: FathomRim = FathomRim.None,
    bleed: FathomGlassBleed = FathomGlassBleed(),
    /**
     * 边光下面垫一条不透明雾色细带。半透明边光直接叠在模糊画面上时，底下内容一滚，
     * 边缘那条线就跟着忽明忽暗；垫上固定色后边光亮度与底下内容无关（2026-12-18 用户报）。
     */
    rimSolid: Boolean = false,
    /**
     * 历史兼容参数：采样外扩由 Haze 官方 Glass 自己按半径/折射范围计算，
     * 统一保持默认开启，不再按调用点改，也不读这个值。
     */
    blurExpand: Dp = FathomGlass.blurExpand,
    fallback: Color = FathomColors.GlassFallback,
    content: @Composable BoxScope.() -> Unit,
) {
    val context = LocalContext.current
    val inheritedInsideGlass = LocalFathomInsideGlass.current
    // 已在玻璃面板内部：不再叠第二层玻璃，内部容器不铺任何不透明背景，只保留圆角裁剪与内容。
    if (inheritedInsideGlass) {
        Box(modifier.clip(shape)) {
            content()
        }
        return
    }
    // 唯一路径是 Haze：页面没给录区时不糊，走 fallback 实底。
    val hazeBackdrop = backdrop?.takeIf { HazeBlurSupported }
    val blurAllowed = remember(context, hazeBackdrop != null) {
        FathomGlass.canBlur(context, haze = hazeBackdrop != null)
    }
    // 雾：自己点名了用自己那档；没点名就沿用它外面那层玻璃（面板里的卡片跟面板同一套材质），
    // 外面也没有玻璃时按宿主底面取（没指定宿主才按主题自动）。
    val inheritedMist = LocalFathomGlassMist.current
    val surfaceMist = mist ?: inheritedMist ?: host?.let { FathomGlass.mistFor(it) } ?: FathomGlassMist.Auto
    val mistColor = FathomGlass.mistColor(surfaceMist)
    // 不支持模糊时没有可压的"下层画面"，雾只会把 fallback 实底再糊一层，所以直接关掉。
    // 继承来的雾按大面板浓度算：卡片面积比面板小，用面板那档薄雾、靠边光成板，不会糊成白板。
    val mistStrength = if (blurAllowed) {
        mistAlpha ?: when {
            mist == null && inheritedMist != null -> FathomGlass.panelMistAlpha(surfaceMist)
            // 点名了宿主底面：按大面板浓度算（封面光晕底深色档用薄白雾，浅色档用默认白雾）
            host != null -> FathomGlass.panelMistAlphaFor(host)
            else -> FathomGlass.defaultMistAlpha(surfaceMist)
        }
    } else 0f
    val fadeAmount = fade().coerceIn(0f, 1f)
    val mistNow = mistStrength * fadeAmount
    val glassBlur = blurAllowed && blurBackground
    val usesHazeGlass = glassBlur && hazeBackdrop != null
    val borderless = rim == FathomRim.None

    Box(
        modifier
            .clip(shape),
    ) {
        // 装饰层一律 matchParentSize：铺满面板但不参与尺寸测量。
        // 用 fillMaxSize 会反过来把 Box 撑到父容器的最大高度——面板里只有内容和定尺寸的垫层时，
        // 整块玻璃会变成整屏大，自带的手势（clickable）就把整页的滑动吃掉了。
        GlassPanelFill(
            modifier = if (bleed == FathomGlassBleed()) {
                Modifier.matchParentSize()
            } else {
                Modifier.matchParentSize().bleed(bleed)
            },
            blurAllowed = glassBlur,
            blurRadius = blurRadius,
            fallback = fallback.copy(alpha = fallback.alpha * fadeAmount),
            blurStrength = blurStrength,
            fade = fade,
            frosted = frosted,
            borderless = borderless,
            shape = shape,
            mistColor = mistColor,
            mistAlpha = mistStrength,
            hazeBackdrop = hazeBackdrop,
        )
        // 雾：走 Haze Glass 时作为 tint 叠在折射后的画面上；降级实底时才单独铺这一层。
        if (mistNow > 0f && !usesHazeGlass) {
            Box(Modifier.matchParentSize().background(mistColor.copy(alpha = mistNow)))
        }
        if (tintAlpha > 0f) {
            Box(Modifier.matchParentSize().background(tint.copy(alpha = tintAlpha * fadeAmount)))
        }
        if (wash != Color.Transparent) {
            Box(Modifier.matchParentSize().background(wash.copy(alpha = wash.alpha * fadeAmount)))
        }
        // 边光：与圆钮同一套布光（上亮、中暗、下微亮），面板的"厚度"就靠这一圈。
        // 边光颜色跟雾面反着来：黑雾上配亮边（反光），白雾上配暗边（断面阴影），
        // 否则浅色主题里白边贴在白雾上等于没画。
        val rimColor = FathomGlass.edgeColor(surfaceMist)
        GlassRim(
            modifier = Modifier.matchParentSize(),
            rim = rim,
            color = rimColor,
            shape = shape,
            base = if (rimSolid) mistColor else null,
            // 边光也要跟着淡：只淡糊底和雾的话，收起最后一段只剩一圈亮线，很突兀
            // （2026-12-02 用户定）
            fade = fadeAmount,
        )
        // 里层元素与这一层同属一块面板：内部不再叠玻璃，容器保持透明；
        // 雾与 panel 标记继续传下去，供极少数需要同一套取色的组件使用。
        CompositionLocalProvider(
            LocalFathomGlassMist provides surfaceMist,
            LocalFathomGlassPanel provides (panel || LocalFathomGlassPanel.current),
            LocalFathomInsideGlass provides blurBackground,
        ) {
            content()
        }
    }
}

/** 只把被修饰的玻璃底按 [bleed] 向外多测一圈再偏移回来：父 Box 的 clip 把它裁回原边界，内容尺寸不受影响。 */
private fun Modifier.bleed(bleed: FathomGlassBleed): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
        val child = measurable.measure(constraints)
        return@layout layout(child.width, child.height) { child.place(0, 0) }
    }
    val left = bleed.left.roundToPx()
    val top = bleed.top.roundToPx()
    val right = bleed.right.roundToPx()
    val bottom = bleed.bottom.roundToPx()
    val child = measurable.measure(
        Constraints.fixed(
            width = constraints.maxWidth + left + right,
            height = constraints.maxHeight + top + bottom,
        ),
    )
    layout(constraints.maxWidth, constraints.maxHeight) {
        child.place(-left, -top)
    }
}

/**
 * 面板的断光边：默认按 [shape] 描一整圈；[rim] 只选几边时按直线画。
 *
 * 只描上沿要连顶角弧线一起留：整圈照描一遍、把上沿以下裁掉，而不是拿直线从弧线上切过去
 * （底部抽屉的顶肩是圆的）。其余几档是贴屏幕边的方角侧栏用的，只走直线。
 *
 * [base] 非空时先垫一条同宽的不透明细带，边光叠在固定色上：否则半透明边光透在模糊画面上，
 * 底下内容一滚边缘就忽明忽暗。
 */
@Composable
private fun GlassRim(
    modifier: Modifier,
    rim: FathomRim,
    color: Color,
    shape: Shape,
    fade: Float = 1f,
    base: Color? = null,
) {
    val brush = Brush.verticalGradient(
        0f to color.copy(alpha = FathomGlass.edgeAlphaTop * fade),
        0.45f to color.copy(alpha = FathomGlass.edgeAlphaMid * fade),
        1f to color.copy(alpha = FathomGlass.edgeAlphaBottom * fade),
    )
    val baseColor = base?.copy(alpha = fade)
    if (rim == FathomRim.All) {
        if (baseColor != null) Box(modifier.border(width = 1.dp, color = baseColor, shape = shape))
        Box(modifier.border(width = 1.dp, brush = brush, shape = shape))
        return
    }
    if (rim.top && !rim.right && !rim.bottom && !rim.left) {
        val stroke = with(LocalDensity.current) { 1.dp.toPx() }
        Box(
            modifier.drawWithContent {
                val outline = shape.createOutline(size, layoutDirection, this)
                val corner = (outline as? Outline.Rounded)?.roundRect?.let {
                    maxOf(it.topLeftCornerRadius.y, it.topRightCornerRadius.y)
                } ?: 0f
                clipRect(bottom = corner + stroke) { this@drawWithContent.drawContent() }
            },
        ) {
            if (baseColor != null) {
                Box(Modifier.fillMaxSize().border(width = 1.dp, color = baseColor, shape = shape))
            }
            Box(Modifier.fillMaxSize().border(width = 1.dp, brush = brush, shape = shape))
        }
        return
    }
    val stroke = with(LocalDensity.current) { 1.dp.toPx() }
    Box(
        modifier.drawBehind {
            val inset = stroke / 2f
            val lineBrush = Brush.verticalGradient(
                0f to color.copy(alpha = FathomGlass.edgeAlphaTop * fade),
                0.45f to color.copy(alpha = FathomGlass.edgeAlphaMid * fade),
                1f to color.copy(alpha = FathomGlass.edgeAlphaBottom * fade),
                startY = 0f,
                endY = size.height,
            )
            fun line(from: Offset, to: Offset) {
                if (baseColor != null) drawLine(baseColor, from, to, stroke)
                drawLine(lineBrush, from, to, stroke)
            }
            if (rim.top) {
                line(Offset(inset, inset), Offset(size.width - inset, inset))
            }
            if (rim.bottom) {
                line(Offset(inset, size.height - inset), Offset(size.width - inset, size.height - inset))
            }
            if (rim.left) {
                line(Offset(inset, inset), Offset(inset, size.height - inset))
            }
            if (rim.right) {
                line(Offset(size.width - inset, inset), Offset(size.width - inset, size.height - inset))
            }
        },
    )
}

/**
 * 面板的玻璃底：一块铺满面板的 Haze 官方 Glass。
 *
 * 形状由 [shape] 在绘制时自己裁（不能只靠外层 `clip`，那层裁剪会被合成器忽略）。
 * Haze 采不到内容时（页面没挂 source、source 还没录到层）什么都不画，所以先铺调用点的实底：
 * 糊底盖在实底之上，采不到时玻璃退回改造前的实底，而不是整块消失。
 */
@Composable
private fun GlassPanelFill(
    modifier: Modifier = Modifier,
    blurAllowed: Boolean,
    blurRadius: Dp,
    fallback: Color,
    blurStrength: () -> Float,
    fade: () -> Float,
    frosted: Boolean,
    borderless: Boolean,
    shape: Shape,
    mistColor: Color,
    mistAlpha: Float,
    hazeBackdrop: FathomBackdrop? = null,
) {
    val floor = modifier.background(fallback, shape)
    if (hazeBackdrop != null && blurAllowed) {
        Box(
            floor.fathomHazeGlass(
                backdrop = hazeBackdrop,
                radius = blurRadius,
                shape = shape,
                mistColor = mistColor,
                mistAlpha = mistAlpha,
                frosted = frosted,
                borderless = borderless,
                strength = blurStrength,
                fade = fade,
            ),
        )
        return
    }
    // 没有可用录区、或低内存机关掉模糊时铺调用点原本的实心底。
    Box(floor)
}

/**
 * 玻璃图标按钮：外观是"透出下层内容的一小块玻璃"，尺寸、按压、触觉、涟漪、读屏与
 * [FathomIconButtonSlot] 同一口径，图标仍然由调用方画。
 *
 * 没有可用录区或设备不支持 Haze 时自动退回实底，调用点不用分两套写。
 *
 * @param mist 雾面形态，默认跟着外层玻璃的雾，没有外层再按主题自动（深色黑雾、浅色白雾），
 *        和 [FathomGlassSurface] 同一套。
 * @param mistAlpha 雾的浓度，不传按形态取默认；小圆钮的默认比面板淡一档，免得盖掉图标。
 * @param wash 整块玻璃的着色（忙碌态的淡红底这类），默认不着色。
 */
@Composable
fun FathomGlassIconButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: FathomBackdrop? = LocalFathomBackdrop.current,
    edge: Dp = 44.dp,
    tint: Color = FathomColors.Accent,
    mist: FathomGlassMist? = null,
    mistAlpha: Float? = null,
    wash: Color = Color.Transparent,
    enabled: Boolean = true,
    /** 玻璃背后是否加背景磨砂（同 FathomGlassSurface.frosted），默认磨砂模糊。 */
    frosted: Boolean = FathomGlass.frostedDefault,
    /** 边框显示开关：默认 None 不带边框；传 FathomRim.All 等才画边光。 */
    rim: FathomRim = FathomRim.None,
    content: @Composable (tint: Color, iconEdge: Dp) -> Unit,
) {
    val view = LocalView.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val alpha by animateFloatAsState(if (enabled) 1f else 0.45f, label = "glassIconAlpha")

    val insideGlass = LocalFathomInsideGlass.current
    val hazeBackdrop = backdrop?.takeIf { HazeBlurSupported }
    val blurAllowed = remember(context, hazeBackdrop != null) {
        FathomGlass.canBlur(context, haze = hazeBackdrop != null)
    }
    val sidePx = with(density) { edge.roundToPx() }
    // 雾跟外层玻璃同一套（面板里的圆钮不再自成一档）
    val surfaceMist = mist ?: LocalFathomGlassMist.current ?: FathomGlassMist.Auto
    val stacked = LocalFathomGlassMist.current != null
    val mistColor = FathomGlass.mistColor(surfaceMist)
    // 统一雾浓度，不再单独打折；不支持模糊时不叠
    val mistStrength = if (blurAllowed) {
        mistAlpha ?: FathomGlass.defaultMistAlpha(surfaceMist)
    } else 0f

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
        if (!insideGlass) {
            GlassFill(
                blurAllowed = blurAllowed,
                sidePx = sidePx,
                hazeBackdrop = hazeBackdrop,
                blurRadius = if (stacked) FathomGlass.stackedBlurRadius else FathomGlass.blurRadius,
                mistColor = mistColor,
                mistAlpha = mistStrength,
                frosted = frosted,
                borderless = rim == FathomRim.None,
            )
            if (wash != Color.Transparent) {
                Box(Modifier.matchParentSize().background(wash))
            }
            if (rim != FathomRim.None) {
                // 边光：玻璃断面的反光，上亮、中暗、下微亮（上下各一个光峰，和参考同一套布光）
                GlassRim(
                    modifier = Modifier.matchParentSize(),
                    rim = rim,
                    color = FathomGlass.edgeColor(surfaceMist),
                    shape = CircleShape,
                )
            }
        }
        content(tint.copy(alpha = alpha), edge * 0.5f)
    }
}

/**
 * 圆形按钮的玻璃底：一小块模糊，四边由按钮的圆形裁掉。
 *
 * 页面给了录区时走 Haze，否则退回实底。
 */
@Composable
private fun GlassFill(
    blurAllowed: Boolean,
    sidePx: Int,
    hazeBackdrop: FathomBackdrop? = null,
    blurRadius: Dp = FathomGlass.blurRadius,
    mistColor: Color = Color.Transparent,
    mistAlpha: Float = 0f,
    frosted: Boolean = FathomGlass.frostedDefault,
    borderless: Boolean = false,
) {
    val density = LocalDensity.current
    val sideDp = with(density) { sidePx.toDp() }

    if (hazeBackdrop != null && blurAllowed) {
        // 与面板同一套：Haze 采不到内容时退回实底，不让圆钮整块消失。
        // 磨砂档底下要垫不透明面板色，否则下层清晰内容会从半透明兜底透上来，看着还是透明玻璃。
        val floor = if (frosted) FathomColors.Panel else FathomColors.GlassFallback
        Box(
            Modifier
                .size(sideDp)
                .background(floor, CircleShape)
                .fathomHazeGlass(
                    backdrop = hazeBackdrop,
                    radius = blurRadius,
                    shape = CircleShape,
                    mistColor = mistColor,
                    mistAlpha = mistAlpha,
                    frosted = frosted,
                    borderless = borderless,
                ),
        )
        return
    }
    Box(
        Modifier
            .size(sideDp)
            .background(if (frosted) FathomColors.Panel else FathomColors.GlassFallback),
    )
}
