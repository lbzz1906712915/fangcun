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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * 玻璃材质：系统原生 backdrop 模糊 + 一层雾 + 着色 + 断光边，不是渐隐、也不是半透明实底。
 *
 * 1. **不录不重放**：模糊由 `RenderNode.setBackdropRenderEffect` 交给合成器，
 *    让系统把这块后面的真实画面糊掉（[FathomNativeBackdrop]）。之前"录一帧再重放"
 *    的路线在 Compose 里实测画出来是空的，已废弃。
 * 2. **块自己负责坐标**：节点画在玻璃自己的 `drawBehind` 里，坐标系原点就是玻璃左上角，
 *    不需要按窗口坐标对位，也没有跨层采样。
 * 3. **雾面只有黑/白两档**（[FathomGlassMist]），并且必须跟主题走（2026-11-25 用户定，
 *    组件库标准规范）：所有玻璃面板一律用 [FathomGlassMist.Auto]（调用点直接不传 `mist`），
 *    深色档黑雾、浅色档白雾；页面里不许写死 `Black` / `White`，构建前的设计闸门会拦。
 *    雾负责让下层后退、让文字可读，语义 wash 与断光边仍由调用点叠。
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
     * 压在封面光晕上的大面板（[FathomGlassHost.Aura]）：底下的画面是整片色块，
     * 22dp 糊不成块，聆的抽屉一直用 40dp 这一档。
     */
    val auraSheetBlurRadius: Dp = 40.dp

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
     * 这台机器给不给真模糊：系统要支持原生 backdrop（Android 16 / API 36 起），
     * 且不是低内存机（低内存机上模糊会把合成器拖死）。
     */
    fun canBlur(context: Context): Boolean {
        if (!FathomNativeBackdrop.isSupported) return false
        val am = context.getSystemService(ActivityManager::class.java) ?: return true
        return !am.isLowRamDevice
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

    /** 雾的默认浓度：黑雾要压住画面但别压死，白雾要盖住彩底才看得清字，所以给得更厚。 */
    fun defaultMistAlpha(mist: FathomGlassMist): Float = when (resolveMist(mist)) {
        FathomGlassMist.White -> 0.24f
        else -> 0.24f
    }

    /** 雾色。只有黑白两种，别在调用点自造第三种玻璃颜色。 */
    fun mistColor(mist: FathomGlassMist): Color = when (resolveMist(mist)) {
        FathomGlassMist.White -> WhiteMist
        else -> BlackMist
    }

    /**
     * 白雾在**竖长一整条**面板（侧栏、底部抽屉）上的浓度：比默认白雾更淡。
     * 面积越大，同浓度越显白；这一栏通常又压在深色正文上，浓一点就成了一块白板。
     *
     * 只作用于白雾；深色档的黑雾走 [defaultMistAlpha]，别拿这个值去下黑雾
     * （黑雾本来就轻，再淡一档就只剩模糊、看不出是块玻璃）。
     */
    const val drawerMistAlpha = 0.10f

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
 * **雾只有黑/白两档**（[mist]，默认按主题自动）：雾负责让下层退后、让文字站得住；
 * 想要压得更深或更亮用 [mistAlpha]；只有"独立窗口里取不到下层画面"这种情形才用
 * [tint] / [tintAlpha] 叠实色。
 *
 * @param backdrop 旧口径的录区参数，仅为调用点兼容保留；原生 backdrop 不再需要它。
 * @param blurBackground 是否做真模糊。列表里成片的卡片必须关掉：原生 backdrop 由合成器
 *        直接取真实背景，不是画布内容，列表的 clip 与渐隐图层都盖不住它，滚动时会溢到
 *        列表上边界外；关掉后用 [fallback] 传调用点原本的薄底，再靠雾面成板。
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
 * @param fallback 设备不支持模糊（Android 16 以下、低内存机）时铺的实心底；
 *                传调用点原本的底色，降级后的观感就和改造前一致，不会变成一块看不清的纱。
 */
@Composable
fun FathomGlassSurface(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") backdrop: FathomBackdrop? = LocalFathomBackdrop.current,
    blurBackground: Boolean = true,
    blurRadius: Dp = FathomGlass.blurRadius,
    /**
     * 模糊强度 0..1，给浮层做进出场用：让糊底跟着进度从"满档磨砂"淡到"什么都不糊"。
     *
     * 玻璃的淡出不能只靠整层 `alpha`：糊底由系统合成器采真实背景画，不跟着层透明度走，
     * 压到一半会先剩一块方角糊底（2026-11-26 用户报）。要淡就把半径一起收。
     */
    blurStrength: () -> Float = { 1f },
    /**
     * 整块玻璃的进出场进度 0..1。
     *
     * 淡入淡出**只能靠它**，不能在外面给整块套一层 `alpha`：套了透明度就成了离屏图层，
     * 系统合成器画 backdrop 糊底时会丢掉那层的圆角裁剪，露出方角（2026-11-26、2026-12-02
     * 用户各报一次「玻璃展示出来的时候没有圆角」）。所以这里把进度乘到糊底、雾、染色、
     * 边光和不支持模糊时的实底上，0 时整块什么都不画，全程都是圆的。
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
    rim: FathomRim = FathomRim.All,
    fallback: Color = FathomColors.GlassFallback,
    content: @Composable BoxScope.() -> Unit,
) {
    val context = LocalContext.current
    val blurAllowed = remember(context) { FathomGlass.canBlur(context) }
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
            fallback = fallback.copy(alpha = fallback.alpha * fadeAmount),
            blurStrength = blurStrength,
            shape = shape,
        )
        // 雾：玻璃的材质本体。黑雾压深托白字，白雾提亮托深字。
        if (mistNow > 0f) {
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
            // 边光也要跟着淡：只淡糊底和雾的话，收起最后一段只剩一圈亮线，很突兀
            // （2026-12-02 用户定）
            fade = fadeAmount,
        )
        // 里层元素与这一层同属一套玻璃：卡片/幽灵按钮切玻璃（panel），玻璃面沿用它这层雾。
        CompositionLocalProvider(
            LocalFathomGlassMist provides surfaceMist,
            LocalFathomGlassPanel provides (panel || LocalFathomGlassPanel.current),
        ) {
            content()
        }
    }
}

/**
 * 面板的断光边：默认按 [shape] 描一整圈；[rim] 只选几边时按直线画。
 *
 * 只描上沿要连顶角弧线一起留：整圈照描一遍、把上沿以下裁掉，而不是拿直线从弧线上切过去
 * （底部抽屉的顶肩是圆的）。其余几档是贴屏幕边的方角侧栏用的，只走直线。
 */
@Composable
private fun GlassRim(modifier: Modifier, rim: FathomRim, color: Color, shape: Shape, fade: Float = 1f) {
    val brush = Brush.verticalGradient(
        0f to color.copy(alpha = FathomGlass.edgeAlphaTop * fade),
        0.45f to color.copy(alpha = FathomGlass.edgeAlphaMid * fade),
        1f to color.copy(alpha = FathomGlass.edgeAlphaBottom * fade),
    )
    if (rim == FathomRim.All) {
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
            if (rim.top) {
                drawLine(lineBrush, Offset(inset, inset), Offset(size.width - inset, inset), stroke)
            }
            if (rim.bottom) {
                drawLine(
                    lineBrush,
                    Offset(inset, size.height - inset),
                    Offset(size.width - inset, size.height - inset),
                    stroke,
                )
            }
            if (rim.left) {
                drawLine(lineBrush, Offset(inset, inset), Offset(inset, size.height - inset), stroke)
            }
            if (rim.right) {
                drawLine(
                    lineBrush,
                    Offset(size.width - inset, inset),
                    Offset(size.width - inset, size.height - inset),
                    stroke,
                )
            }
        },
    )
}

/**
 * 面板的玻璃底：一块铺满面板的系统原生 backdrop 模糊。
 *
 * 形状由 [shape] 在绘制时自己裁（不能只靠外层 `clip`，那层裁剪会被合成器忽略）。
 */
@Composable
private fun GlassPanelFill(
    modifier: Modifier = Modifier,
    blurAllowed: Boolean,
    blurRadius: Dp,
    fallback: Color,
    blurStrength: () -> Float,
    shape: Shape? = null,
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
    Box(modifier.fathomBackdropBlur(radiusPx, blurStrength, shape))
}

/**
 * 玻璃图标按钮：外观是"透出下层内容的一小块玻璃"，尺寸、按压、触觉、涟漪、读屏与
 * [FathomIconButtonSlot] 同一口径，图标仍然由调用方画。
 *
 * 设备不支持原生 backdrop 时自动退回半透明实底，调用点不用分两套写。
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
    @Suppress("UNUSED_PARAMETER") backdrop: FathomBackdrop? = LocalFathomBackdrop.current,
    edge: Dp = 44.dp,
    tint: Color = FathomColors.Accent,
    mist: FathomGlassMist? = null,
    mistAlpha: Float? = null,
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
    // 雾跟外层玻璃同一套（面板里的圆钮不再自成一档）
    val surfaceMist = mist ?: LocalFathomGlassMist.current ?: FathomGlassMist.Auto
    val mistColor = FathomGlass.mistColor(surfaceMist)
    // 小圆钮按面板的 8 成给雾，盖太满就看不见图标了；不支持模糊时同样不叠
    val mistStrength = if (blurAllowed) {
        mistAlpha ?: (FathomGlass.defaultMistAlpha(surfaceMist) * 0.8f)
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
        GlassFill(blurAllowed = blurAllowed, sidePx = sidePx)
        if (mistStrength > 0f) {
            Box(Modifier.matchParentSize().background(mistColor.copy(alpha = mistStrength)))
        }
        if (wash != Color.Transparent) {
            Box(Modifier.matchParentSize().background(wash))
        }
        // 边光：玻璃断面的反光，上亮、中暗、下微亮（上下各一个光峰，和参考同一套布光）
        val rim = FathomGlass.edgeColor(surfaceMist)
        Box(
            Modifier
                .matchParentSize()
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        0f to rim.copy(alpha = FathomGlass.edgeAlphaTop),
                        0.42f to rim.copy(alpha = FathomGlass.edgeAlphaMid),
                        1f to rim.copy(alpha = FathomGlass.edgeAlphaBottom),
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
    Box(Modifier.size(sideDp).fathomBackdropBlur(radiusPx, shape = CircleShape))
}
