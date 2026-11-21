package com.lbzz.guard.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp

/** 侧边栏从哪一侧滑出。 */
enum class FathomDrawerSide { Start, End }

/**
 * 抽屉宽度（唯一口径）：只有两档，按 [FathomBreakpoint.tablet] 分——手机 160dp、平板 200dp。
 *
 * 不按屏宽比例算：比例在窄屏只够半句标题，在宽屏越算越胖。页面不要自己写宽度。
 */
object FathomDrawerWidth {
    /** 手机档宽度（2026-11-17 用户定）。 */
    val phone = 160.dp

    /** 平板档宽度（2026-11-17 用户定）。 */
    val tablet = 200.dp

    /**
     * 面板宽度：手机档 160dp、平板档 200dp。
     *
     * 兜底：极窄屏上别让面板比屏幕还宽（右边总得留一截能点到、能往回收起）。
     */
    fun of(screenWidth: Dp): Dp {
        val base = if (screenWidth >= FathomBreakpoint.tablet) tablet else phone
        return base.coerceAtMost(screenWidth - 40.dp).coerceAtLeast(140.dp)
    }
}

/** 侧栏底部动作行的触区边长：设置与右侧扩展按钮统一 38dp。 */
val FathomDrawerActionSize = 38.dp

/** 侧栏底部动作行里的图标边长：统一 22dp。 */
val FathomDrawerActionIconSize = 22.dp

/**
 * 把手（[FathomDrawerToggle.Handle]）的宽度。
 *
 * 页头标题行要给它让位时用这个值，别自己写死；把手贴边时它同时是屏幕边到内容的距离。
 * 正文整列不让位——把手是浮层，让位只发生在页头标题那一行。
 */
val FathomDrawerHandleWidth = 40.dp

/**
 * 把手的长度（竖直方向）：44dp 显得太长，收到 38dp，和 40dp 的宽度基本成方块。
 *
 * 页头用它对齐：把手顶边距 [FathomSpace.sm] + 本高度的一半就是屏幕坐标里的把手中线，
 * 页头行高不低于本值、标题垂直居中，中线就自然重合。别在页面里另写 38.dp。
 */
val FathomDrawerHandleHeight = 38.dp

/**
 * 侧边栏开合入口的两种形态（2026-11-17 用户定，两种都保留，由参数选）。
 *
 * [External] 外部按钮：开关放在页面自己的顶栏，抽屉本身不出任何按钮（老做法，默认）。
 * [Handle] 把手：按钮做成一小块挂在面板上边缘那侧的顶部，跟着面板一起滑进滑出——
 * 收起时贴在屏幕边上当入口，展开时停在面板外沿的连接处（方寸手机档用的就是这个）。
 */
enum class FathomDrawerToggle { External, Handle }

/**
 * 侧边栏（抽屉）：左/右同一个实现，自带遮罩、滑入滑出与底部动作行。
 *
 * 底部动作行只有一种形态：设置钉在左下角（38dp 触区、22dp 图标），右侧同一水平线上
 * 留给宿主扩展按钮（[footerActions]）——不再有「整条脚栏都能点」或「居中单图标」的写法。
 * 一行左右各留 16dp，贴面板左下角；[onSettings] 为 null 时整行不出现。
 *
 * [docked] 为 true 时是「常驻侧栏」：不再有遮罩、滑入滑出与收起，直接占宿主给的一栏位置
 * （平板把会话栏钉在最左侧用），面板本体、内容与脚栏跟抽屉是同一份画法。
 *
 * 非 docked 的浮层形态是整屏覆盖层（fillMaxSize + 遮罩），必须摆在内容之上当兄弟层：
 * 塞进带 weight 的 Row 里会先吃掉整行宽度，正文只剩 0 宽（2026-11-18 AI资产白屏）。
 *
 * [toggle] 决定开合入口在哪：默认 [FathomDrawerToggle.External]（页面自己在顶栏放按钮）；
 * 传 [FathomDrawerToggle.Handle] 就把按钮做成挂在面板上边缘的一小块，随面板滑进滑出，
 * 点它开合，回调走 [onToggle]（宿主翻转 visible；不给时展开态点它走 [onDismiss]）。
 *
 * [handleContent] 换掉把手里的图形：默认是三根横线（展开时转 90° 变三根竖线），
 * 传了就整块换成宿主给的内容，尺寸、贴边、圆角与外侧描边仍由把手管，宿主管好内部排版。
 */
@Composable
fun FathomDrawer(
    visible: Boolean,
    onDismiss: () -> Unit,
    side: FathomDrawerSide = FathomDrawerSide.Start,
    width: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
    /** 左下角的设置：给了才显示底部动作行；点击只作用在 38dp 图标区上。 */
    onSettings: (() -> Unit)? = null,
    /** 右下角的扩展动作，和设置同一行；方寸在这里放模式切换。 */
    footerActions: (@Composable RowScope.() -> Unit)? = null,
    docked: Boolean = false,
    toggle: FathomDrawerToggle = FathomDrawerToggle.External,
    onToggle: (() -> Unit)? = null,
    /** 把手里的内容：null 用默认三根横线；给了就整块换掉（浏览器用一个带数字的框）。 */
    handleContent: (@Composable () -> Unit)? = null,
) {
    val fromStart = side == FathomDrawerSide.Start
    val scrimSource = remember { MutableInteractionSource() }

    if (docked) {
        if (toggle == FathomDrawerToggle.Handle) {
            DockedHandleDrawer(
                visible = visible,
                onDismiss = onDismiss,
                side = side,
                width = width,
                content = content,
                onSettings = onSettings,
                footerActions = footerActions,
                onToggle = onToggle,
                handleContent = handleContent,
                modifier = modifier,
            )
            return
        }
        FathomGlassSurface(
            modifier = modifier
                .width(width)
                .fillMaxHeight(),
            shape = RoundedCornerShape(0.dp),
            blurRadius = FathomGlass.sheetBlurRadius,
            // 常驻栏在布局里是单独一列，背后是外壳底色而不是页面正文——没有可糊的画面，
            // 玻璃在这里只能是"雾 + 边光"。深色档默认的黑雾压在纯黑上还是纯黑，栏就和正文
            // 糊成一片，所以显式给白雾当材质本体。
            mist = FathomGlassMist.White,
            mistAlpha = FathomGlass.drawerMistAlpha,
            fallback = FathomColors.Panel,
        ) {
            Column(
                Modifier
                    .fillMaxHeight()
                    .statusBarsPadding(),
            ) {
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                if (onSettings != null) {
                    DrawerActionsBar(onSettings = onSettings, actions = footerActions)
                }
            }
        }
        return
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        // 平板档不让底部导航栏留白：平板任务栏是自动隐藏的，让出来就是一条空带；
        // 手机维持原样，避免图标压到手势条
        val wide = maxWidth >= FathomBreakpoint.tablet
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    // 压暗给到 0.3：再黑一层，底下的正文就没了，玻璃没有可采的画面，
                    // 表现就是"整块侧栏一片黑、看不出是玻璃"（聆那边踩过同一条）
                    .background(Color.Black.copy(alpha = 0.3f))
                    .clickable(interactionSource = scrimSource, indication = null, onClick = onDismiss),
            )
        }
        if (toggle == FathomDrawerToggle.Handle) {
            // 把手档：面板与把手是同一个整体，一起平移。收起后把手正好停在屏幕边上，
            // 它就是再次展开的入口；展开后把手停在面板外沿的连接处。
            val travel = with(LocalDensity.current) { width.toPx() }
            val closed = if (fromStart) -travel else travel
            val shift by animateFloatAsState(
                targetValue = if (visible) 0f else closed,
                animationSpec = tween(if (visible) 220 else 180),
                label = "drawerHandle",
            )
            Row(
                Modifier
                    .fillMaxHeight()
                    .align(if (fromStart) Alignment.TopStart else Alignment.TopEnd)
                    .offset { IntOffset(shift.roundToInt(), 0) },
                verticalAlignment = Alignment.Top,
            ) {
                if (!fromStart) {
                    DrawerHandle(
                        side = side,
                        expanded = visible,
                        onToggle = onToggle,
                        onDismiss = onDismiss,
                        content = handleContent,
                    )
                }
                DrawerBody(
                    width = width,
                    side = side,
                    wide = wide,
                    content = content,
                    onSettings = onSettings,
                    footerActions = footerActions,
                )
                if (fromStart) {
                    DrawerHandle(
                        side = side,
                        expanded = visible,
                        onToggle = onToggle,
                        onDismiss = onDismiss,
                        content = handleContent,
                    )
                }
            }
        } else {
            AnimatedVisibility(
                visible = visible,
                enter = slideInHorizontally(tween(220)) { if (fromStart) -it else it },
                exit = slideOutHorizontally(tween(180)) { if (fromStart) -it else it },
            ) {
                Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd,
                ) {
                    DrawerBody(
                        width = width,
                        side = side,
                        wide = wide,
                        content = content,
                        onSettings = onSettings,
                        footerActions = footerActions,
                    )
                }
            }
        }
    }
}

/** 面板本体：内容铺满，脚栏压暗一层，手机档再让开底部手势条；抽屉、把手档与常驻栏共用。 */
@Composable
private fun DrawerBody(
    width: Dp,
    side: FathomDrawerSide,
    wide: Boolean,
    content: @Composable () -> Unit,
    onSettings: (() -> Unit)?,
    footerActions: (@Composable RowScope.() -> Unit)?,
) {
    // 面板就是玻璃：系统原生 backdrop 把下层页面糊掉，面板本身不再铺实心底。
    // 形状保持方角（改造前就是这样），只换材质，不改版式。
    //
    // 雾显式点名白雾、浓度走 FathomGlass.drawerMistAlpha：手机上这一栏是浮层，压在聊天正文上，
    // 深色档默认的黑雾会把可采的画面一起压死（和聆的抽屉同一条坑）；平板上它是常驻一列，
    // 背后根本没有画面，只有这层白雾能把"这里有块磨砂玻璃"撑出来。
    FathomGlassSurface(
        modifier = Modifier
            .width(width)
            .fillMaxHeight(),
        shape = RoundedCornerShape(0.dp),
        blurRadius = FathomGlass.sheetBlurRadius,
        mist = FathomGlassMist.White,
        mistAlpha = FathomGlass.drawerMistAlpha,
        // 系统不支持原生 backdrop（老设备、独立窗口）时退回原来的实心底
        fallback = FathomColors.Panel,
    ) {
        Column(
            Modifier
                .fillMaxHeight()
                // 抽屉顶到屏幕两端：内容让开状态栏，底色仍然铺满
                .statusBarsPadding(),
        ) {
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            if (onSettings != null) {
                DrawerActionsBar(onSettings = onSettings, actions = footerActions)
            }
            // 手机档再让开底部手势条；平板任务栏是自动隐藏的，让出来就是一条空带
            if (!wide) Spacer(Modifier.fillMaxWidth().navigationBarsPadding())
        }
    }
}

/**
 * 常驻栏的把手形态：面板钉在最左侧，但可以收起——收起后只剩一条把手宽，正文自己占满剩下的宽度。
 * 宽度与平移同时动，看起来就是这根侧栏自己缩进去了。
 */
@Composable
private fun DockedHandleDrawer(
    visible: Boolean,
    onDismiss: () -> Unit,
    side: FathomDrawerSide,
    width: Dp,
    content: @Composable () -> Unit,
    onSettings: (() -> Unit)?,
    footerActions: (@Composable RowScope.() -> Unit)?,
    onToggle: (() -> Unit)?,
    handleContent: (@Composable () -> Unit)?,
    modifier: Modifier,
) {
    val fromStart = side == FathomDrawerSide.Start
    val density = LocalDensity.current
    val panelPx = with(density) { width.roundToPx() }
    val handlePx = with(density) { FathomDrawerHandleWidth.roundToPx() }
    val spec = tween<Float>(if (visible) 220 else 180)
    // 面板整体挪出去（收起时整块退到屏幕外）
    val shift by animateFloatAsState(
        targetValue = if (visible) 0f else if (fromStart) -panelPx.toFloat() else panelPx.toFloat(),
        animationSpec = spec,
        label = "dockedDrawer",
    )
    // 这条栏实际占多宽：展开＝面板宽，收起＝0（把手不参与布局，正文直接占满）
    val occupied by animateDpAsState(
        targetValue = if (visible) width else 0.dp,
        animationSpec = tween(if (visible) 220 else 180),
        label = "dockedDrawerWidth",
    )
    // 把手是悬浮层：展开时停在面板外沿（紧贴正文那一侧），收起时贴回屏幕边。
    // 位置按屏幕坐标算，不参与布局，所以外层不能裁剪、还要压在正文之上
    val handleShift by animateFloatAsState(
        targetValue = when {
            fromStart -> if (visible) panelPx.toFloat() else 0f
            else -> if (visible) 0f else -handlePx.toFloat()
        },
        animationSpec = spec,
        label = "dockedHandleShift",
    )
    // 面板与把手都显式摆放：外层收起时宽度是 0，用 Box 的对齐来摆会被这个 0 宽挤成 / 居中，
    // 所以这里自己量（面板固定面板宽、把手按自身内容量），再按像素坐标放。
    Layout(
        content = {
            DrawerBody(
                width = width,
                side = side,
                wide = true,
                content = content,
                onSettings = onSettings,
                footerActions = footerActions,
            )
            DrawerHandle(
                side = side,
                expanded = visible,
                onToggle = onToggle,
                onDismiss = onDismiss,
                content = handleContent,
            )
        },
        modifier = modifier
            .width(occupied)
            .fillMaxHeight()
            .zIndex(1f),
    ) { measurables, constraints ->
        val h = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
        val panel = measurables[0].measure(Constraints.fixed(panelPx, h))
        // 把手不跟随父宽：外框只有 0 宽时才不会被压没
        val handle = measurables[1].measure(Constraints())
        val occupiedPx = occupied.roundToPx()
        layout(occupiedPx, if (h > 0) h else handle.height) {
            panel.place(shift.roundToInt(), 0)
            handle.place(handleShift.roundToInt(), 0)
        }
    }
}

/**
 * 把手：挂在面板外沿顶部的一小块，默认展开时三根横线、三竖线是同一个字形转 90°。
 *
 * 收起时它贴在屏幕边上当入口，展开时停在面板外沿、正好在页面标题左侧。
 * 靠面板的那一侧不描线，外侧三条边的线从左端渐隐——和侧栏看起来是一整块。
 *
 * [content] 不为空时整块换掉中间的图形（比如浏览器那个带标签数的框），
 * 外框尺寸、贴边与描边仍然不变，所以宿主内容得自己排进 40×38dp。
 */
@Composable
private fun DrawerHandle(
    side: FathomDrawerSide,
    expanded: Boolean,
    onToggle: (() -> Unit)?,
    onDismiss: () -> Unit,
    content: (@Composable () -> Unit)? = null,
) {
    val fromStart = side == FathomDrawerSide.Start
    val shape = if (fromStart) {
        RoundedCornerShape(topEnd = FathomRadius.pill, bottomEnd = FathomRadius.pill)
    } else {
        RoundedCornerShape(topStart = FathomRadius.pill, bottomStart = FathomRadius.pill)
    }
    val view = LocalView.current
    val context = LocalContext.current
    // 把手贴在面板外沿，是同一块玻璃的延伸：跟着面板一起糊、一起下雾。
    // 它自己描外侧三条边（靠面板那侧不描线），所以不走 FathomGlassSurface，手工挂模糊。
    val blurAllowed = remember(context) { FathomGlass.canBlur(context) }
    val mistAlpha = if (blurAllowed) FathomGlass.drawerMistAlpha * 0.7f else 0f
    // 把手只有 40×38dp，用面板那档半径会连边一起化成一坨，所以按小件给
    val blurPx = with(LocalDensity.current) { FathomGlass.iconBlurRadius.roundToPx().toFloat() }
    Box(
        Modifier
            .statusBarsPadding()
            .padding(top = FathomSpace.sm)
            .width(FathomDrawerHandleWidth)
            .height(FathomDrawerHandleHeight)
            .clip(shape)
            .then(
                if (blurAllowed) Modifier.fathomBackdropBlur(blurPx)
                else Modifier.background(FathomColors.Panel)
            )
            .background(FathomGlass.WhiteMist.copy(alpha = mistAlpha))
            .drawBehind {
                // 只描外侧三条边：贴着面板的那一侧不画线，线条在那一端渐隐，
                // 看起来像是从侧栏里长出来的，而不是贴上去的一块
                val stroke = 1.dp.toPx()
                val inset = stroke / 2f
                val w = size.width - inset
                val h = size.height - inset
                // 半径必须跟上面 clip 的圆角（FathomRadius.pill）对齐，只内缩半个描边；
                // 按 min(w, h) / 2 算会把弧画得比内容圆角大，右上、右下角就露出线外
                val r = (FathomRadius.pill.toPx() - inset)
                    .coerceIn(0f, minOf(w, h) / 2f)
                val path = Path().apply {
                    if (fromStart) {
                        moveTo(inset, inset)
                        lineTo(w - r, inset)
                        arcTo(Rect(w - 2 * r, inset, w, inset + 2 * r), -90f, 90f, false)
                        lineTo(w, h - r)
                        arcTo(Rect(w - 2 * r, h - 2 * r, w, h), 0f, 90f, false)
                        lineTo(inset, h)
                    } else {
                        moveTo(w, inset)
                        lineTo(inset + r, inset)
                        arcTo(Rect(inset, inset, inset + 2 * r, inset + 2 * r), -90f, -90f, false)
                        lineTo(inset, h - r)
                        arcTo(Rect(inset, h - 2 * r, inset + 2 * r, h), 180f, -90f, false)
                        lineTo(w, h)
                    }
                }
                drawPath(
                    path = path,
                    brush = if (fromStart) {
                        Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, FathomColors.BorderSoft),
                            startX = inset,
                            endX = size.width * 0.6f,
                        )
                    } else {
                        Brush.horizontalGradient(
                            colors = listOf(FathomColors.BorderSoft, Color.Transparent),
                            startX = size.width * 0.4f,
                            endX = size.width - inset,
                        )
                    },
                    style = Stroke(width = stroke),
                )
            }
            .clickable(role = Role.Button) {
                Haptics.tap(view)
                if (onToggle != null) onToggle() else if (expanded) onDismiss()
            }
            .semantics {
                contentDescription = if (expanded) "收起侧边栏" else "展开侧边栏"
            },
        contentAlignment = Alignment.Center,
    ) {
        if (content != null) {
            content()
        } else {
            // 三根横线＝可展开，转 90° 变三根竖线＝可收起
            val rotation by animateFloatAsState(
                targetValue = if (expanded) 90f else 0f,
                animationSpec = tween(200),
                label = "drawerHandleBars",
            )
            Canvas(Modifier.size(10.dp).rotate(rotation)) {
                val stroke = 1.6.dp.toPx()
                val step = size.height / 4f
                repeat(3) { index ->
                    val y = step * (index + 1)
                    drawLine(
                        color = FathomColors.FgSoft,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

/**
 * 底部动作行（唯一形态）：设置钉在左下角，右侧同一水平线留给扩展动作。
 *
 * 只有 38dp 的图标区可点、图标 22dp；一行左右各 16dp（[FathomSpace.xl]）、贴面板左下角。
 * 不再是「整条脚栏都能点」的卡片：要加动作就传 [actions]，别自己再拼一行。
 */
@Composable
private fun DrawerActionsBar(
    onSettings: () -> Unit,
    actions: (@Composable RowScope.() -> Unit)?,
) {
    val view = LocalView.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(
                start = FathomSpace.xl,
                end = FathomSpace.xl,
                top = FathomSpace.xs,
                bottom = FathomSpace.xl,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(FathomDrawerActionSize)
                .clip(CircleShape)
                .clickable(role = Role.Button) {
                    Haptics.tap(view)
                    onSettings()
                }
                .semantics { contentDescription = "设置" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_settings),
                contentDescription = null,
                tint = FathomColors.FgSoft,
                modifier = Modifier.size(FathomDrawerActionIconSize),
            )
        }
        Spacer(Modifier.weight(1f))
        if (actions != null) actions()
    }
}

/** 抽屉里的一行：选中态用强调底色，长标题省略（左右两侧边栏共用）。 */
@Composable
fun FathomDrawerItem(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium.copy(
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        ),
        color = if (selected) FathomColors.AccentHi else FathomColors.FgSoft,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (selected) FathomColors.AccentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm + FathomSpace.xxs),
    )
}
