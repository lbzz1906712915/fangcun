package com.lbzz.guard.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable

/**
 * 共享组件唯一入口。
 *
 * 契约（guard-app-interaction-contract）：新页面复用既有壳层与共享组件，
 * 不重复造按钮、弹窗、间距、图标或返回逻辑。Compose 侧从此文件出去，
 * 页面里不要再手写 Surface + 圆角 + 边框。
 */

private val CardShape = RoundedCornerShape(FathomRadius.card)
private val PillCorner = RoundedCornerShape(FathomRadius.pill)

/**
 * 卡片：1px 描边 + 18dp 圆角。
 *
 * 透明主题（[FathomThemeState.applyTransparent]）下整张卡就是一块真玻璃：
 * 走 [FathomGlassSurface]——Haze 模糊 + 一层雾 + 断光边。雾默认跟主题走
 * （深色档黑雾、浅色档白雾），所以看上去就是透过一块磨砂玻璃看到后面的封面光晕。
 *
 * 画在玻璃面板里（[LocalFathomInsideGlass]：底部抽屉、侧栏、整页玻璃）时不再叠玻璃，
 * 也不铺任何不透明底或边框，只当透明容器用（设计口径 2026-12-27）。
 *
 * @param solid 给独立窗口（Dialog / Popup）用：Haze 取不到跨窗口的下层画面，
 *              会退化成不明底色的薄纱，改用近不透明的 Sheet 面。
 */
@Composable
fun FathomCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    solid: Boolean = false,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    // 卡片是整幅大面：整块缩小会在四周露出一圈页面底（浅色档是一条白边），
    // 所以轮廓不动，按住只压暗/提亮卡面（弹簧照旧，见 [pressWash]）。
    val press = if (onClick != null) Modifier.pressWash(interaction) else Modifier
    val clickable = Modifier
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = interaction,
                    indication = ripple(color = FathomColors.Accent),
                    role = Role.Button,
                ) {
                    Haptics.tap(view)
                    onClick()
                }
            } else Modifier,
        )

    // 设计口径：玻璃面板里的内部容器不再叠玻璃，也不铺不透明底，只做透明容器。
    if (LocalFathomInsideGlass.current) {
        Column(modifier.then(press).then(clickable)) { content() }
        return
    }

    if (!solid && (LocalFathomGlassPanel.current || FathomThemeState.mode == FathomThemeMode.Transparent)) {
        FathomGlassSurface(
            modifier = modifier.then(clickable),
            shape = CardShape,
            // 浅色档的设备不支持模糊时要退回浅卡面；中性暗纱兜底只适用于深色/透明档
            fallback = if (FathomThemeState.mode == FathomThemeMode.Light) {
                FathomColors.Card
            } else {
                FathomColors.GlassFallback
            },
        ) {
            // 洗在玻璃的雾之上、内容之下，压在玻璃容器上会被糊底盖掉
            Column(press) { content() }
        }
        return
    }

    val base = modifier
        .clip(CardShape)
        .background(if (solid) FathomColors.Sheet else FathomColors.Card)
        .then(press)
        .then(
            if (solid) Modifier.border(1.dp, FathomColors.BorderSoft, CardShape)
            else Modifier
        )
        .then(clickable)
    Column(base) { content() }
}

/**
 * 卡片组：一个分区里放两张以上卡片时，必须套这一层。
 *
 * 为什么要有它：卡片自己是方的（圆角），直接连着放进 Column 会两张贴在一起——
 * 圆角叠圆角既没有分组感，看着还像渲染错了。间距由组件定死，页面不再各写各的 Spacer，
 * 也不会出现"这张补了 8dp、那张忘了补"。
 *
 * 一张卡的分区不要用它：单张卡就是 [FathomCard] 本体，多包一层只会多一层空 Column。
 *
 * @param spacing 组内卡片间距，默认 [FathomSpace.groupGap]；只有特别密的场景才往下调。
 */
@Composable
fun FathomCardGroup(
    modifier: Modifier = Modifier,
    spacing: Dp = FathomSpace.groupGap,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

/** 区块小标题：卡片上方那行灰字。 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, color: Color = FathomColors.MutedDim) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 6.dp),
    )
}

/** 观感：填充/柔色/危险/幽灵（面板底）/描边（透明 + 细边）/透明（无底无框，只有字）。 */
enum class FathomButtonTone { Primary, Secondary, Danger, Ghost, Outline, Transparent }

/** 按钮尺寸三档：高度、内边距、图标与字号一起缩放，页面不再自己拼第四档。 */
enum class FathomButtonSize { Small, Medium, Large }

/** 按钮形态：胶囊（默认）、圆角方形、正圆（只装一个图标）；与观感正交，任意组合都成立。 */
enum class FathomButtonShape { Pill, Square, Circle }

/** 一档尺寸的成套取值。 */
private class FathomButtonDims(
    val height: Dp,
    val padH: Dp,
    val icon: Dp,
    val text: TextStyle,
)

/** 按钮：六种观感 × 三档尺寸 × 三种形态，触觉按危险性分档。 */
@Composable
fun FathomButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: FathomButtonTone = FathomButtonTone.Primary,
    size: FathomButtonSize = FathomButtonSize.Medium,
    shape: FathomButtonShape = FathomButtonShape.Pill,
    enabled: Boolean = true,
    leading: ImageVector? = null,
    textStyle: TextStyle? = null,
) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val bg: Color
    val fg: Color
    val border: Color?
    when (tone) {
        FathomButtonTone.Primary -> { bg = FathomColors.Accent; fg = FathomColors.AccentInk; border = null }
        FathomButtonTone.Secondary -> { bg = FathomColors.AccentSoft; fg = FathomColors.AccentHi; border = null }
        FathomButtonTone.Danger -> { bg = FathomColors.RedSoft; fg = FathomColors.Red; border = null }
        FathomButtonTone.Ghost -> { bg = FathomColors.Panel; fg = FathomColors.FgSoft; border = null }
        FathomButtonTone.Outline -> { bg = Color.Transparent; fg = FathomColors.White; border = FathomColors.Border }
        FathomButtonTone.Transparent -> { bg = Color.Transparent; fg = FathomColors.FgSoft; border = null }
    }
    val alpha by animateFloatAsState(if (enabled) 1f else 0.45f, label = "pillAlpha")
    val dims = when (size) {
        FathomButtonSize.Small -> FathomButtonDims(32.dp, 12.dp, 14.dp, MaterialTheme.typography.labelMedium)
        FathomButtonSize.Medium -> FathomButtonDims(40.dp, 16.dp, 18.dp, MaterialTheme.typography.labelLarge)
        FathomButtonSize.Large -> FathomButtonDims(44.dp, 18.dp, 18.dp, MaterialTheme.typography.titleMedium)
    }
    val corner = when (shape) {
        FathomButtonShape.Pill -> PillCorner
        FathomButtonShape.Square -> RoundedCornerShape(FathomRadius.row)
        FathomButtonShape.Circle -> CircleShape
    }
    // 圆形只装一个图标：宽度夹到与高度相同，左右内边距归零，否则会拉成椭圆
    val circle = shape == FathomButtonShape.Circle
    // 幽灵档在透明主题下切玻璃；玻璃面板里其余元素一律不再叠玻璃，幽灵档直接透明无底。
    // 其余观感是语义色（主色、危险色、柔色底），照旧平涂。
    val insideGlass = LocalFathomInsideGlass.current
    val useGlass = tone == FathomButtonTone.Ghost && !insideGlass &&
        (LocalFathomGlassPanel.current || FathomThemeState.mode == FathomThemeMode.Transparent)
    val flatBg = if (tone == FathomButtonTone.Ghost && insideGlass) Color.Transparent else bg
    val content: @Composable RowScope.() -> Unit = {
        if (leading != null) {
            Icon(leading, contentDescription = null, tint = fg.copy(alpha = alpha), modifier = Modifier.size(dims.icon))
            if (!circle && text.isNotEmpty()) Spacer(Modifier.width(FathomSpace.sm))
        }
        if (text.isNotEmpty()) Text(text, style = textStyle ?: dims.text, color = fg.copy(alpha = alpha))
    }
    val frame = modifier
        .height(dims.height)
        .then(if (circle) Modifier.width(dims.height) else Modifier)
        .pressFeedback(interaction)
    val tap = Modifier.clickable(
        interactionSource = interaction,
        indication = ripple(color = fg),
        enabled = enabled,
        role = Role.Button,
    ) {
        // 触觉按危险性分档：危险最重，主要保持原强度，次要轻一档，幽灵/透明最轻
        when (tone) {
            FathomButtonTone.Danger -> Haptics.reject(view)
            FathomButtonTone.Primary -> Haptics.tap(view)
            FathomButtonTone.Secondary, FathomButtonTone.Outline -> Haptics.softTap(view)
            FathomButtonTone.Ghost, FathomButtonTone.Transparent -> Haptics.tick(view)
        }
        onClick()
    }
    if (useGlass) {
        FathomGlassSurface(
            modifier = frame.then(tap),
            shape = corner,
            fallback = bg,
        ) {
            // 内容自己量宽，靠 align 居中到固定高度里；不要用 matchParentSize，
            // 那样面板里没有任何可量的内容，玻璃会塌成 0 宽
            Row(
                Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = if (circle) 0.dp else dims.padH),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                content = content,
            )
        }
        return
    }
    Row(
        modifier = frame
            .clip(corner)
            .background(flatBg)
            .then(if (border != null) Modifier.border(1.dp, border, corner) else Modifier)
            .then(tap)
            .padding(horizontal = if (circle) 0.dp else dims.padH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        content = content,
    )
}

/**
 * 只放图标的按钮：三档尺寸按 [size] 取，默认中档 38dp；页头右上角的开关与设置入口用它。
 *
 * 页头横向位置紧，按钮上不写字，文字只给读屏（[contentDescription]）；
 * 开合这类两态开关用 [active] 换底色，不换图标——同一个按钮、同一个位置，不让图标跳来跳去。
 * 形态与 [FathomButton] 同一组取值，圆形就传 [FathomButtonShape.Circle]。
 */
@Composable
fun FathomIconButton(
    icon: Painter,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    size: FathomButtonSize = FathomButtonSize.Medium,
    shape: FathomButtonShape = FathomButtonShape.Pill,
    glass: Boolean = true,
    /** 玻璃背后是否加背景磨砂（同 FathomGlassSurface.frosted），默认磨砂模糊。 */
    frosted: Boolean = FathomGlass.frostedDefault,
    /** 边框显示开关：默认 None 不带边框；传 FathomRim.All 等才画边光。 */
    rim: FathomRim = FathomRim.None,
) {
    IconButtonShell(
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        active = active,
        enabled = enabled,
        size = size,
        shape = shape,
        glass = glass,
        frosted = frosted,
        rim = rim,
    ) { tint, iconEdge ->
        Icon(painter = icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconEdge))
    }
}

/**
 * 两态图标按钮：同一个位置、同一颗按钮，按 [checked] 在两个图标之间换画。
 *
 * 给「编辑 ↔ 保存」这类有来有回的动作：一个按钮身兼两态，不并排两个钮，也不靠换底色冒充切换。
 * 切换时旧图标缩小淡出、新图标放大淡入（缩放走 [Motion.spatialFast]，透明度走 [Motion.fade]），
 * 按钮本体与底色不动，所以眼睛不会看到一颗钮突然变成另一颗。
 */
@Composable
fun FathomIconToggleButton(
    offIcon: Painter,
    onIcon: Painter,
    checked: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: FathomButtonSize = FathomButtonSize.Medium,
    shape: FathomButtonShape = FathomButtonShape.Circle,
    /** 边框显示开关：默认 None 不带边框；传 FathomRim.All 等才画边光。 */
    rim: FathomRim = FathomRim.None,
) {
    IconButtonShell(
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        active = false,
        enabled = enabled,
        size = size,
        shape = shape,
        rim = rim,
    ) { tint, iconEdge ->
        AnimatedContent(
            targetState = checked,
            transitionSpec = {
                (
                    fadeIn(animationSpec = Motion.fade) +
                        scaleIn(initialScale = 0.72f, animationSpec = Motion.spatialFast)
                    ) togetherWith (
                    fadeOut(animationSpec = Motion.fade) +
                        scaleOut(targetScale = 0.72f, animationSpec = Motion.spatialFast)
                    )
            },
            contentAlignment = Alignment.Center,
            label = "iconToggle",
        ) { on ->
            Icon(
                painter = if (on) onIcon else offIcon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(iconEdge),
            )
        }
    }
}

/**
 * 图标按钮的公共壳：尺寸、圆角、底色、按压反馈、触觉、读屏都在这。
 *
 * 图标本体交给调用方画（单图标 / 两态切换），只传出去当前描边色与图标边长，
 * 免得每个变体各抄一遍按钮外观。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IconButtonShell(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier,
    active: Boolean,
    enabled: Boolean,
    size: FathomButtonSize,
    shape: FathomButtonShape,
    edge: Dp? = null,
    background: Color? = null,
    tint: Color? = null,
    glass: Boolean = true,
    /** 玻璃背后是否加背景磨砂（同 FathomGlassSurface.frosted），默认磨砂模糊。 */
    frosted: Boolean = FathomGlass.frostedDefault,
    /** 边框显示开关：默认 [FathomRim.None] 不带边框；传 All / OnlyRight / Top 等才画边光。 */
    rim: FathomRim = FathomRim.None,
    /** 玻璃的进出场进度 0..1（见 [FathomGlassSurface.fade]）；不传就是常亮。 */
    fade: () -> Float = { 1f },
    onLongClick: (() -> Unit)? = null,
    /** 单击那一下要不要震。带长按的按钮可关掉：动作 0.5 秒后才生效时，按下即震等于报了假信号。 */
    tapHaptic: Boolean = true,
    content: @Composable (tint: Color, iconEdge: Dp) -> Unit,
) {
    val side = edge ?: when (size) {
        FathomButtonSize.Small -> 32.dp
        FathomButtonSize.Medium -> 38.dp
        FathomButtonSize.Large -> 42.dp
    }
    val corner = when (shape) {
        FathomButtonShape.Pill -> PillCorner
        FathomButtonShape.Square -> RoundedCornerShape(FathomRadius.row)
        FathomButtonShape.Circle -> CircleShape
    }
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val alpha by animateFloatAsState(if (enabled) 1f else 0.45f, label = "iconAlpha")
    // 玻璃面板内部不再用玻璃，也不铺默认 Panel 实底；语义底色（强调柔色、红色这类）保留。
    val insideGlass = LocalFathomInsideGlass.current
    val defaultSurface = background == null || background == FathomColors.Panel
    val bg = when {
        background != null -> if (insideGlass && background == FathomColors.Panel) Color.Transparent else background
        active -> FathomColors.AccentSoft
        insideGlass -> Color.Transparent
        else -> FathomColors.Panel
    }
    val fg = tint ?: if (active) FathomColors.AccentHi else FathomColors.FgSoft
    // 默认那一档（Panel / 选中态柔色）就是"面"：默认走 Haze 玻璃，没有可用录区时退回原底色。
    // 调用点显式给了别的底色（透明、危险色这类）仍然是平涂——那是语义色，不是玻璃。
    val useGlass = glass && defaultSurface && !insideGlass
    // 带 onLongClick 的按钮走 combinedClickable：长按阈值固定用系统那档（500ms），
    // 拖动超过触摸容差会自动取消，等于自带一份「按住才触发」的防误触。
    // combinedClickable 自己会在判定成长按那一刻震一下；这里关掉它，统一由下面手写的
    // Haptics.longPress 出，否则同一秒内震两下（2026-11-28）。
    val tap = Modifier
        .then(
            if (onLongClick != null) {
                Modifier.combinedClickable(
                    interactionSource = interaction,
                    indication = ripple(color = fg),
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = contentDescription,
                    onLongClickLabel = contentDescription,
                    hapticFeedbackEnabled = false,
                    onLongClick = {
                        Haptics.longPress(view)
                        onLongClick()
                    },
                    onClick = {
                        if (tapHaptic) Haptics.tap(view)
                        onClick()
                    },
                )
            } else {
                Modifier.clickable(
                    interactionSource = interaction,
                    indication = ripple(color = fg),
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = contentDescription,
                ) {
                    if (tapHaptic) Haptics.tap(view)
                    onClick()
                }
            },
        )
        .semantics { this.contentDescription = contentDescription }

    if (useGlass) {
        // 压在另一块玻璃面板上就是双层玻璃叠加：模糊按 σ√2 加一档，不是和底下那层一样糊
        val stacked = LocalFathomGlassMist.current != null
        FathomGlassSurface(
            modifier = modifier.defaultMinSize(minWidth = side, minHeight = side).pressFeedback(interaction),
            shape = corner,
            blurRadius = if (stacked) FathomGlass.stackedBlurRadius else FathomGlass.blurRadius,
            blurStrength = fade,
            fade = fade,
            frosted = frosted,
            rim = rim,
            fallback = bg,
        ) {
            Box(
                Modifier.matchParentSize().then(tap),
                contentAlignment = Alignment.Center,
            ) {
                // 图标跟着玻璃一起淡：这里是普通绘制，套 alpha 不会把糊底裁成方角
                content(fg.copy(alpha = alpha * fade()), side * 0.5f)
            }
        }
        return
    }

    Box(
        modifier
            // 只给最小边长：图标是固定 dp，边长就等于 side；放进文字（返回角标这类）时
            // 字号放大撑得动，不会把字裁掉。所以页面不必再为「大字号」单独写一份按钮。
            .defaultMinSize(minWidth = side, minHeight = side)
            .pressFeedback(interaction)
            .clip(corner)
            .background(bg)
            .then(tap),
        contentAlignment = Alignment.Center,
    ) {
        content(fg.copy(alpha = alpha), side * 0.5f)
    }
}

/**
 * 图标按钮的自定义内容版：外观仍归组件库（尺寸、圆角、底色、按压反馈、涟漪、触觉、读屏），
 * 图标自己画——旋转、两态变形、图标画布尺寸与按钮不同档这类特效留在调用点，不逼组件猜。
 *
 * 与 [FathomIconButton] 的差别只有三个口子：[edge] 直接给边长（聊天发送钮 44dp、工具区小钮 32dp
 * 这类不在三档里的尺寸），[background] / [tint] 给底色与前景色（强调色加号、危险色停止钮）。
 * 默认值就是 [FathomIconButton] 那一套（38dp、Panel 底、FgSoft 前景），不传即同款。
 *
 * 内容槽拿到的是已经算好禁用透明度的前景色与「按钮边长的一半」，与单图标版完全同一个口径；
 * 图标要多大自己定，槽里只负责画。
 *
 * [glass] 传 false 就是"不要面"：平涂 `background`（常配 [Color.Transparent]）。
 * 压在正文上的小钮（输入行加号、工具区圆钮、顶栏新建）用这一档——
 * 那一小块玻璃在一片正文里只剩一层发白的雾，看着像按钮自己在发光（2026-11-22 用户定）。
 */
@Composable
fun FathomIconButtonSlot(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    edge: Dp = 38.dp,
    shape: FathomButtonShape = FathomButtonShape.Circle,
    background: Color = FathomColors.Panel,
    tint: Color = FathomColors.FgSoft,
    glass: Boolean = true,
    /** 玻璃背后是否加背景磨砂（同 FathomGlassSurface.frosted），默认磨砂模糊。 */
    frosted: Boolean = FathomGlass.frostedDefault,
    /** 边框显示开关：默认 [FathomRim.None] 不带边框；传 All / OnlyRight / Top 等才画边光。 */
    rim: FathomRim = FathomRim.None,
    /** 玻璃的进出场进度 0..1（见 [FathomGlassSurface.fade]）；不传就是常亮。 */
    fade: () -> Float = { 1f },
    /** 传了就走长按：按住系统阈值（500ms）才回调，单击回到 [onClick]。防擦边误触用。 */
    onLongClick: (() -> Unit)? = null,
    /**
     * 单击那一下要不要震。带长按、且动作要等长按判定的按钮传 false：
     * 否则手指按下/轻抬就先震一下，0.5 秒后真正生效时再震一下，等于报了两次假信号（2026-11-28）。
     */
    tapHaptic: Boolean = true,
    content: @Composable (tint: Color, iconEdge: Dp) -> Unit,
) {
    IconButtonShell(
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        active = active,
        enabled = enabled,
        size = FathomButtonSize.Medium,
        shape = shape,
        edge = edge,
        background = background,
        tint = tint,
        glass = glass,
        frosted = frosted,
        rim = rim,
        fade = fade,
        onLongClick = onLongClick,
        tapHaptic = tapHaptic,
        content = content,
    )
}

/** 列表行：只放身份/时间/状态 + 短动作，明细进详情弹窗（契约口径）。 */
@Composable
fun FathomRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleColor: Color = FathomColors.Muted,
    status: String? = null,
    statusColor: Color = FathomColors.Muted,
    onClick: (() -> Unit)? = null,
    /** 行尾的动作位（三点菜单这类小钮）：贴在右沿，自己不撑行高。 */
    trailing: (@Composable () -> Unit)? = null,
) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .then(if (onClick != null) Modifier.pressFeedback(interaction, 0.985f) else Modifier)
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = interaction, indication = ripple(color = FathomColors.Accent)) {
                        Haptics.tap(view)
                        onClick()
                    }
                } else Modifier,
            )
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = FathomColors.White)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                    maxLines = 1,
                )
            }
        }
        if (status != null) {
            Spacer(Modifier.width(10.dp))
            Text(status, style = MaterialTheme.typography.labelMedium, color = statusColor, maxLines = 1)
        }
        if (trailing != null) {
            Spacer(Modifier.width(6.dp))
            trailing()
        }
    }
}

/** 开关行：整行点按切态，触觉 + 弹簧滑块。 */
@Composable
fun FathomSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    titleStyle: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val view = LocalView.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = {
                    Haptics.tap(view)
                    onCheckedChange(it)
                },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = titleStyle, color = FathomColors.White)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
            }
        }
        FathomToggleSwitch(checked = checked, onCheckedChange = null)
    }
}

/**
 * 紧凑开关（轨 38×22dp 基准）。
 *
 * 不用 Material3 [androidx.compose.material3.Switch]：它对轨道 `requiredSize(52×32dp)`，
 * 字号档位调大调小都纹丝不动，在设置页/服务行里比正文还壮一圈（2026-11-14 用户指出）。
 * 这里自绘一条轨道 + 滑块，尺寸按当前字号倍率同比缩放（0.9–1.3 钳位），
 * 与文字大小同步；点按语义仍是 Switch，触觉反馈同 FathomSwitchRow。
 * [onCheckedChange] 为 null 时只显示状态、不接收点按（整行已有点按入口的场景）。
 */
@Composable
fun FathomToggleSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val fontScale = LocalDensity.current.fontScale.coerceIn(0.9f, 1.3f)
    val trackW = 38.dp * fontScale
    val trackH = 22.dp * fontScale
    val thumbSize = trackH - 4.dp
    val gap = 2.dp
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) trackW - thumbSize - gap else gap,
        animationSpec = Motion.spatialDp,
        label = "switchThumb",
    )
    val view = LocalView.current
    val toggle = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = {
                Haptics.tap(view)
                onCheckedChange.invoke(it)
            },
        )
    } else {
        Modifier
    }
    Box(
        modifier
            .size(trackW, trackH)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(CircleShape)
            .background(if (checked) FathomColors.Accent else FathomColors.Track)
            .border(1.dp, if (checked) FathomColors.Accent else FathomColors.Border, CircleShape)
            .then(toggle),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = thumbOffset)
                .size(thumbSize)
                .clip(CircleShape)
                .background(if (checked) FathomColors.AccentInk else FathomColors.Muted),
        )
    }
}

/**
 * 可展开卡片：点标头展开、再点收起。
 *
 * 展开区自己从标头底下长出来、收回标头里；不许改成"先撤内容、再让卡片高度缩回去"——
 * 那样收起那一下卡片里先空出一整块卡面，浅色档看着就是一片白底在缩。
 */
@Composable
fun ExpandableCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    body: @Composable () -> Unit,
) {
    FathomCard(
        modifier = modifier,
        onClick = onToggle,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = FathomColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (expanded) "收起" else "展开",
                style = MaterialTheme.typography.labelMedium,
                color = FathomColors.Accent,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            // 临界阻尼：回弹会把卡片撑得比内容高，底下同样会留一块空卡面
            enter = expandVertically(
                animationSpec = Motion.spatialSizeStrict,
                expandFrom = Alignment.Top,
            ),
            exit = shrinkVertically(
                animationSpec = Motion.spatialSizeStrict,
                shrinkTowards = Alignment.Top,
            ),
        ) {
            Surface(
                color = if (LocalFathomInsideGlass.current) Color.Transparent else FathomColors.CardInner,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) { body() }
            }
        }
    }
}

/**
 * 细进度条（下载、占比、额度这类）：高度默认 6dp，别用 Material 大号。
 *
 * 进度变化不硬跳：目标值变了就由弹簧从当前位置滑过去，前进后退都一样；
 * 调用方只管把最新进度传进来，不用自己算差值。
 * [level] 按额度分档换色（警告黄 / 危险红，见 [FathomLevel]），默认正常走强调色。
 * 总量还未知（刚开始下载）用 [FathomBarIndeterminate]；要点击/拖动跳转用 [FathomSeekBar]。
 */
@Composable
fun FathomBar(
    progress: Float,
    modifier: Modifier = Modifier,
    level: FathomLevel = FathomLevel.Normal,
    thickness: Dp = 6.dp,
) {
    ProgressTrack(
        progress = { progress },
        color = level.barTone,
        trackColor = FathomColors.Track,
        thickness = thickness,
        modifier = modifier,
    )
}

/**
 * 总量未知的进度条（刚开始下载、页面加载）：一段亮条从左扫到右，循环播放。
 *
 * 已知总量就换 [FathomBar]：有确定终点的进度条不该一直扫。
 */
@Composable
fun FathomBarIndeterminate(
    modifier: Modifier = Modifier,
    color: Color = FathomColors.Accent,
    trackColor: Color = FathomColors.Track,
    thickness: Dp = 6.dp,
) {
    val phase by rememberInfiniteTransition(label = "fathomBar").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(FathomDuration.breath, easing = LinearEasing)),
        label = "phase",
    )
    Canvas(modifier.fillMaxWidth().height(thickness)) {
        val r = size.height / 2
        if (trackColor != Color.Transparent) {
            drawRoundRect(color = trackColor, cornerRadius = CornerRadius(r, r))
        }
        // 亮条两端都滑出轨道外再折返，不在两端"卡"一下
        val seg = size.width * 0.32f
        val x = (size.width + seg) * phase - seg
        drawRoundRect(
            color = color,
            topLeft = Offset(x, 0f),
            size = Size(seg, size.height),
            cornerRadius = CornerRadius(r, r),
        )
    }
}

/**
 * 可跳转的进度条（播放进度这类）：点哪儿就滑到哪儿，不硬跳；按住拖动时跟手走。
 *
 * [progress] 传 lambda：只在绘制与动画里读，播放位置每几百毫秒变一次时不拖累整页重组。
 * 拖动过程持续回报 [onSeek]，松手不再补一次；调用方要"松手才生效"就自己记最后一次的值。
 */
@Composable
fun FathomSeekBar(
    progress: () -> Float,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    color: Color = FathomColors.Accent,
    trackColor: Color = FathomColors.Track,
    thickness: Dp = 6.dp,
    touchHeight: Dp = 22.dp,
) {
    val source = rememberUpdatedState(progress)
    val seek = rememberUpdatedState(onSeek)
    val scope = rememberCoroutineScope()
    val shown = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        snapshotFlow { source.value().coerceIn(0f, 1f) }.collect { target ->
            // 拖动中由手指说了算，外部进度不该把条拽回去
            if (!dragging) shown.animateTo(target, Motion.progress)
        }
    }

    fun fractionAt(x: Float, width: Float): Float =
        if (width > 0f) (x / width).coerceIn(0f, 1f) else 0f

    Canvas(
        modifier
            .fillMaxWidth()
            .height(touchHeight)
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    val target = fractionAt(pos.x, size.width.toFloat())
                    scope.launch { shown.animateTo(target, Motion.progress) }
                    seek.value(target)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { pos ->
                        dragging = true
                        val target = fractionAt(pos.x, size.width.toFloat())
                        scope.launch { shown.snapTo(target) }
                        seek.value(target)
                    },
                    onHorizontalDrag = { change, _ ->
                        val target = fractionAt(change.position.x, size.width.toFloat())
                        scope.launch { shown.snapTo(target) }
                        seek.value(target)
                    },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                )
            }
    ) {
        val barHeight = thickness.toPx()
        val top = (size.height - barHeight) / 2f
        val r = barHeight / 2f
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, top),
            size = Size(size.width, barHeight),
            cornerRadius = CornerRadius(r, r),
        )
        val filled = size.width * shown.value.coerceIn(0f, 1f)
        if (filled > 0f) {
            drawRoundRect(
                color = color,
                topLeft = Offset(0f, top),
                size = Size(filled, barHeight),
                cornerRadius = CornerRadius(r, r),
            )
        }
    }
}

/**
 * 进度条本体：一条圆角轨道 + 一段已完成的亮条，亮条长度由弹簧追着 [progress] 走。
 *
 * [progress] 必须是 lambda：值在动画与绘制阶段读，进度变化不触发重组。
 */
@Composable
private fun ProgressTrack(
    progress: () -> Float,
    color: Color,
    trackColor: Color,
    thickness: Dp,
    modifier: Modifier = Modifier,
) {
    val source = rememberUpdatedState(progress)
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        snapshotFlow { source.value().coerceIn(0f, 1f) }.collect { target ->
            shown.animateTo(target, Motion.progress)
        }
    }
    Canvas(modifier.fillMaxWidth().height(thickness)) {
        val r = size.height / 2
        drawRoundRect(color = trackColor, cornerRadius = CornerRadius(r, r))
        val filled = size.width * shown.value.coerceIn(0f, 1f)
        if (filled > 0f) {
            drawRoundRect(
                color = color,
                size = Size(filled, size.height),
                cornerRadius = CornerRadius(r, r),
            )
        }
    }
}

/**
 * 连续滑条：字号这类没有整档边界、要随手拖的数值用它，不再摆一排档位按钮。
 *
 * 拖动过程只回报值、不提交；需要"松手才生效"的页面在 [onValueChangeFinished] 里提交
 * （字号要重建 Activity，边拖边重建会中断手势）。轨道与滑块颜色统一取自 FathomColors。
 * [steps] 大于 0 时是刻度滑条（档位数 = steps + 2），四档字号就是 steps = 2。
 */
@Composable
fun FathomSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
        colors = SliderDefaults.colors(
            thumbColor = FathomColors.AccentHi,
            activeTrackColor = FathomColors.Accent,
            inactiveTrackColor = FathomColors.Track,
        ),
    )
}
