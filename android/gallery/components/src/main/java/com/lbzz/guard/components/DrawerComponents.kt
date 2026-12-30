package com.lbzz.guard.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp

/** 侧边栏从哪一侧滑出。 */
enum class FathomDrawerSide { Start, End }

/**
 * 抽屉宽度（唯一口径）：默认两档，按 [FathomBreakpoint.tablet] 分——手机 160dp、平板 200dp。
 *
 * 默认不按屏宽比例算：比例在窄屏只够半句标题，在宽屏越算越胖。页面不要自己写宽度。
 * 例外只有方寸手机档的会话抽屉：要铺到屏宽 70%（2026-11-25 用户定），走 [ofFraction]；
 * 组件库默认档不动，其它 App（开发文档、浏览器）的侧栏宽度保持 160/200dp。
 */
object FathomDrawerWidth {
    /** 手机档宽度（2026-11-17 用户定）。 */
    val phone = 160.dp

    /** 平板档宽度（2026-11-17 用户定）。 */
    val tablet = 200.dp

    /** 方寸手机档会话抽屉的屏宽占比（2026-11-25 用户定）。 */
    const val phoneFraction = 0.70f

    /**
     * 面板宽度：手机档 160dp、平板档 200dp。
     *
     * 兜底：极窄屏上别让面板比屏幕还宽（右边总得留一截能点到、能往回收起）。
     */
    fun of(screenWidth: Dp): Dp {
        val base = if (screenWidth >= FathomBreakpoint.tablet) tablet else phone
        return base.coerceAtMost(screenWidth - 40.dp).coerceAtLeast(140.dp)
    }

    /**
     * 按屏宽比例取面板宽度：只对手机档生效。
     *
     * 平板档（[FathomBreakpoint.tablet] 及以上）一律返回 [tablet]——那一档的侧栏是常驻栏，
     * 右边还要并排聊天与工具页，按比例放大会把正文挤没。
     * 手机档同样兜底：右边至少留 40dp 能点到，窄屏不低于 140dp。
     */
    fun ofFraction(screenWidth: Dp, fraction: Float): Dp {
        if (screenWidth >= FathomBreakpoint.tablet) return tablet
        return (screenWidth * fraction)
            .coerceAtMost(screenWidth - 40.dp)
            .coerceAtLeast(140.dp)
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
 *
 * [handleReveal] 是把手跟着顶栏显隐的进度（1f 完全露出、0f 完全滑出屏幕上沿）：
 * 宿主按顶栏的显隐给值，把手与顶栏同进退。面板展开时把手始终挂在面板外沿，不受它影响。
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
    /**
     * 面板材质：true 走实色（[FathomColors.Panel]），false 走玻璃。
     *
     * 常驻形态（[docked]）默认实色：它自己占着一栏，底下没有可透的内容，玻璃既白烧一次模糊，
     * 又把整条侧栏雾上一层（2026-11-22 用户定）。压在正文上的浮层抽屉才要玻璃。
     */
    solid: Boolean = docked,
    toggle: FathomDrawerToggle = FathomDrawerToggle.External,
    onToggle: (() -> Unit)? = null,
    /** 把手里的内容：null 用默认三根横线；给了就整块换掉（浏览器用一个带数字的框）。 */
    handleContent: (@Composable () -> Unit)? = null,
    /**
     * 把手露出程度：1f 完全露出，0f 整块滑出屏幕上沿（面板展开时不起作用）。
     *
     * 传 lambda 是为了在布局阶段读：滚动时每帧都在变，直接传值会让整页跟着每帧重组。
     */
    handleReveal: () -> Float = { 1f },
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
                solid = solid,
                modifier = modifier,
            )
            return
        }
        DrawerBody(
            width = width,
            side = side,
            wide = true,
            modifier = modifier,
            content = content,
            onSettings = onSettings,
            footerActions = footerActions,
            solid = solid,
        )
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
                    // 点遮罩关侧栏：整屏都能点（面板本身的可点区域会先吃掉自己的点击）。
                    // 这层只管点击、不着色：着色交给面板分支里那条渐变，避免整屏一起暗一档。
                    .clickable(interactionSource = scrimSource, indication = null, onClick = onDismiss),
            )
        }
        if (toggle == FathomDrawerToggle.Handle) {
            // 面板展开时把手挂在面板外沿，不跟着页面滚动收起；收起态才按宿主的进度让位
            val handleShown: () -> Float = { if (visible) 1f else handleReveal() }
            // 把手档：面板与把手是同一个整体，一起平移。收起后把手正好停在屏幕边上，
            // 它就是再次展开的入口；展开后把手停在面板外沿的连接处。
            val travel = with(LocalDensity.current) { width.toPx() }
            val closed = if (fromStart) -travel else travel
            // 位移只有一个来源：自己持有的 [Animatable]，不再用 animateFloatAsState。
            // 之前这块面板自己不吃横向手势，在它上面往右拖，动的是底下的翻页（侧栏原地不动，
            // 玻璃的模糊也跟着没了）；现在整块（面板＋把手）自己吃横向拖、自己换算成位移，
            // 松手按走过一半与否落到对面。
            //
            // 跟手与程序动画必须分开（2026-11-30 报「按住滑动不放严重抖动」）：
            // 原先是每帧 `scope.launch { shift.snapTo() }`，Animatable 的 mutex 被每帧新起的
            // 协程来回抢，stop/snap 交替生效，位置就在相邻帧之间跳。拖动期间走普通状态直接赋值，
            // 松手才把位置交接给 Animatable 跑那一下 tween。
            val shift = remember { Animatable(if (visible) 0f else closed) }
            var dragX by remember { mutableFloatStateOf(if (visible) 0f else closed) }
            var dragging by remember { mutableStateOf(false) }
            // 面板在根窗口里的左边位置：手指位移要用它换成根坐标来算。
            // 面板自己在动的时候，pointerInput 给的 change.position 是**面板内部**坐标，
            // 面板往左走一格，手指的局部坐标就自己往右涨一格；照着这个算位移，等于把
            // 面板自己的移动当成手指移动再推回去，落到屏幕上就是"按住拖动时来回抖"
            // （2026-11-30 用户又报了一次：收起半途按住把速度压慢，抖得很明显）。
            // 用数组装着存，是故意的：它不是快照状态，这里是每帧布局回调写、手势协程读，
            // 走 State 会在布局里反复触发重组。
            val panelLeft = remember { floatArrayOf(0f) }
            // 位移一律在布局/绘制阶段读（lambda 里），不在组合期读：
            // 拖动时每帧都在变，组合期读会让抽屉里整棵列表跟着每帧重组。
            val offsetAt: () -> Float = if (dragging) ({ dragX }) else ({ shift.value })
            val scope = rememberCoroutineScope()
            // 程序动画（开合那一下）的句柄：手指一按上来就要把它掐掉，
            // 否则它的动画还在往旧目标跑，松手时 snapTo 还得等它交出 mutex，位置先卡一下。
            var animJob by remember { mutableStateOf<Job?>(null) }
            LaunchedEffect(visible) {
                // 手指正按着就不让程序动画插进来抢位移：那时由拖动独占
                if (dragging) return@LaunchedEffect
                val job = launch {
                    shift.animateTo(
                        targetValue = if (visible) 0f else closed,
                        animationSpec = tween(if (visible) 220 else 180),
                    )
                }
                animJob = job
                job.join()
            }
            // 横向拖只挂在面板本体上，不能挂在整条 Row 上：
            // Row 是 fillMaxHeight 的，收起后左移一个面板宽，左边还留着把手那一列 40dp
            // 通高的条——那一列正好压在输入框左下的加号上，点击先被这条手势层吃掉，
            // 加号就再也展不开工具区（2026-11-22 报）。面板收起时整体在屏幕外，不占命中区。
            val panelDrag = Modifier
                .fillMaxHeight()
                // 横向拖自己吃：它会推移位，不该漏给底层翻页（漏过去侧栏不动、翻页乱跑，
                // 翻页一动这块玻璃就采不到下层画面，看着像"模糊消失"）
                .pointerInput(fromStart, closed, visible) {
                    val lo = minOf(closed, 0f)
                    val hi = maxOf(closed, 0f)
                    // 认成「拖面板」的横向门槛：必须比抽屉里列表行自己的横滑门槛大（会话行 12dp），
                    // 否则面板在 2dp 就先认领并 consume，行的右滑锁定/左滑删除永远拿不到这一次拖动
                    // （2026-12-03 报「左划删会话，结果收起的是侧边栏」）。
                    // 手势两条都读 Main pass：子层（行）先、父层（面板）后，行到 12dp 就 consume，
                    // 面板到这里看到 isConsumed 会直接放手。
                    val panelSlop = 18.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var acc = shift.value
                        var totalX = 0f
                        var totalY = 0f
                        var claimed = false
                        // 认成拖动那一下：手指在**根窗口**里的位置，以及面板当时的位移。
                        // 之后全程用"手指根坐标 - 起始根坐标 + 起始位移"算位移，不再看
                        // change.position 的增量——那是面板内部坐标，面板自己一动它就变，
                        // 拿来做反馈等于自己推自己（2026-11-30 报的抖动就是这个：
                        // 收起动画往左走，局部坐标就被"看成"手指往右拖，于是拖动去抢收起）。
                        var fingerX = down.position.x + panelLeft[0]
                        val originFingerX = fingerX
                        var originShift = 0f
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) break
                            // 子层已经接手这次拖动（会话行的右滑锁定就是），别再推整块面板：
                            // 那时面板和行会一起动，看着像侧栏自己滑走了（2026-11-30）
                            if (change.isConsumed) break
                            val nextFingerX = change.position.x + panelLeft[0]
                            if (!claimed) {
                                // 起步判据也走根坐标：动画里的面板位移不该冒充手指位移
                                totalX += nextFingerX - fingerX
                                totalY += change.position.y - change.previousPosition.y
                                fingerX = nextFingerX
                                if (abs(totalX) < panelSlop) continue
                                if (abs(totalX) <= abs(totalY)) break
                                claimed = true
                                // 接管这一下：程序动画停下，位置从当前位置接着跟手
                                animJob?.cancel()
                                originShift = shift.value
                                dragX = originShift
                                dragging = true
                                acc = originShift
                                change.consume()
                                continue
                            }
                            fingerX = nextFingerX
                            acc = (originShift + (fingerX - originFingerX)).coerceIn(lo, hi)
                            change.consume()
                            // 拖动期间直接写状态：每帧起协程抢 Animatable 是另一处抖动来源
                            dragX = acc
                        }
                        if (claimed) {
                            // 手指抬起：先把位置交接给 Animatable，再由它跑收尾动画
                            // 0 是展开位、closed 是收起位：走过一半就落到对面，
                            // 由 [onToggle] 翻转 visible、再由上面的动画收尾
                            val from = dragX
                            val toOpen = (from - closed) / (0f - closed)
                            scope.launch {
                                shift.snapTo(from)
                                dragging = false
                                if (toOpen >= 0.5f) {
                                    if (visible) shift.animateTo(0f, tween(160))
                                    else onToggle?.invoke()
                                } else {
                                    if (!visible) shift.animateTo(closed, tween(160))
                                    else if (onToggle != null) onToggle() else onDismiss()
                                }
                            }
                        }
                    }
                }
            // 面板外侧的过渡：从面板自己那条外沿起，往屏幕另一头越走越深，边缘那一侧浓度为 0，
            // 于是"面板压住正文"这条边本身就是渐变的起点，看不出接缝，也不需要一条窄窄的影子
            // （2026-11-22 用户定：左侧侧边栏边缘向屏幕最右侧过渡，越到右侧越深）。
            // 起点是面板右沿，不是把手右沿（2026-11-24 用户定）：把手是浮在正文上的小件，
            // 影子从它右边才开始就会在面板与影子之间空出一截 40dp 的亮带。
            //
            // 位置固定不动，宽度也不跟着面板走：整片就是"面板外沿 → 屏幕另一端"这一条，
            // 开合只改浓度——展开渐显、收起渐隐（2026-11-22 用户定：收起不要再从右侧划出）。
            // 之前让左沿随进度退回屏幕右端，收回时像有人把影子往右拽走；跟着面板平移又会让
            // 收起态铺满整屏，两种都试过，用户都不认。
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val open = (1f - abs(offsetAt()) / abs(closed)).coerceIn(0f, 1f)
                        if (open <= 0.01f) return@drawBehind
                        // 展开时面板外沿的位置；另一端就是屏幕边。把手不算在内。
                        // 起点跟着面板宽（[width]）走，面板加宽/收窄时这条边自动跟着移——
                        // 手机档铺到屏宽 70% 时影子就从 70% 处起，不要在这里写死 160dp 之类的字面量。
                        val edgeOpen = travel
                        val far = if (fromStart) size.width else 0f
                        val start = if (fromStart) edgeOpen else size.width - edgeOpen
                        val width = abs(far - start)
                        if (width < 1f) return@drawBehind
                        // 只淡浓度：展开渐显、收起渐隐。
                        // 用 smoothstep 让两端更缓，中段才明显，比线性淡出更像影子的消散。
                        val fade = open * open * (3f - 2f * open)
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colorStops = arrayOf(
                                    0f to Color.Black.copy(alpha = 0f),
                                    // 中间插一档，让暗部往右压得更实：纯两段渐变到远端才够深，
                                    // 前段几乎看不出变化（2026-11-22 用户要「右侧再加深一点」）
                                    0.55f to Color.Black.copy(alpha = 0.20f * fade),
                                    1f to Color.Black.copy(alpha = 0.38f * fade),
                                ),
                                startX = start,
                                endX = far,
                            ),
                            topLeft = Offset(minOf(start, far), 0f),
                            size = Size(width, size.height),
                        )
                    },
            )
            Row(
                Modifier
                    .fillMaxHeight()
                    .align(if (fromStart) Alignment.TopStart else Alignment.TopEnd)
                    .offset { IntOffset(offsetAt().roundToInt(), 0) },
                verticalAlignment = Alignment.Top,
            ) {
                if (!fromStart) {
                    DrawerHandle(
                        side = side,
                        expanded = visible,
                        onToggle = onToggle,
                        onDismiss = onDismiss,
                        content = handleContent,
                        reveal = handleShown,
                    )
                }
                Box(
                    panelDrag.onGloballyPositioned { coords ->
                        // 面板本体在根窗口里的左边位置：手势用它把手势局部坐标换成根坐标。
                        // 拖动时它每帧都在变，跟着记最新值即可；只在数组里存，不触发重组。
                        panelLeft[0] = coords.positionInWindow().x
                    }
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
                if (fromStart) {
                    DrawerHandle(
                        side = side,
                        expanded = visible,
                        onToggle = onToggle,
                        onDismiss = onDismiss,
                        content = handleContent,
                        reveal = handleShown,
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

/** 玻璃底在贴屏几边外扩的距离：盖过 Haze Regular 的边缘折射带与曲边高光衰减（约 20dp 折射带＋光晕）。 */
private val DrawerGlassBleed = 56.dp

/** 面板本体：内容铺满，脚栏压暗一层，手机档再让开底部手势条；抽屉、把手档与常驻栏共用。
 *
 * 边光只描朝正文那一侧（左侧栏描右沿、右侧栏描左沿）：贴屏幕的三条边不描线，
 * 屏幕边缘不会多出一圈内框（2026-11-22 用户定）。
 */
@Composable
private fun DrawerBody(
    width: Dp,
    side: FathomDrawerSide,
    wide: Boolean,
    content: @Composable () -> Unit,
    onSettings: (() -> Unit)?,
    footerActions: (@Composable RowScope.() -> Unit)?,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
) {
    // 面板就是玻璃：Haze 把下层页面当 source 糊掉，面板本身不再铺实心底。
    // 形状保持方角（改造前就是这样），只换材质，不改版式。
    //
    // 雾跟主题走（2026-11-22 用户定）：深色档黑雾、浅色档白雾，浓度走组件库默认档。
    FathomGlassSurface(
        modifier = modifier
            .width(width)
            .fillMaxHeight(),
        shape = RoundedCornerShape(0.dp),
        // 常驻实色面板：关掉模糊、连雾也不下，剩下的就是原来那块 Panel 实心底。
        // 常驻栏底下没有可透的内容，玻璃在这里只是白烧一次模糊并把侧栏雾上一层。
        blurBackground = !solid,
        mistAlpha = if (solid) 0f else null,
        // 玻璃背板：里层的卡片与幽灵按钮跟着切玻璃，雾沿用侧栏这一档；
        // 常驻实色栏不提供，里面的元素保持实心底
        panel = !solid,
        // 边光只描朝正文那一侧：上、下和屏幕那一侧的边已经贴着画面外沿，
        // 再描线就是给屏幕加一圈内框，侧栏看着像嵌进去的一块板（2026-11-22 用户定）。
        rim = if (side == FathomDrawerSide.Start) FathomRim.OnlyRight else FathomRim.OnlyLeft,
        // 贴屏幕的几边再把玻璃底推出去同等距离：Glass 自身的折射/曲边高光也以形状边界为起点，
        // 不推出去上、下边仍会留一条边光线（2026-12-27 用户报）。
        bleed = if (side == FathomDrawerSide.Start) {
            FathomGlassBleed(top = DrawerGlassBleed, bottom = DrawerGlassBleed, left = DrawerGlassBleed)
        } else {
            FathomGlassBleed(top = DrawerGlassBleed, bottom = DrawerGlassBleed, right = DrawerGlassBleed)
        },
        // 没有可用录区或低内存机时退回原来的实心底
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
    solid: Boolean = false,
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
                solid = solid,
            )
            DrawerHandle(
                side = side,
                expanded = visible,
                onToggle = onToggle,
                onDismiss = onDismiss,
                content = handleContent,
                solid = solid,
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
 *
 * [reveal] 是露出程度：1f 完全露出，0f 连状态栏带把手整块滑出屏幕上沿（宿主按顶栏显隐给值，布局阶段读）。
 */
@Composable
private fun DrawerHandle(
    side: FathomDrawerSide,
    expanded: Boolean,
    onToggle: (() -> Unit)?,
    onDismiss: () -> Unit,
    content: (@Composable () -> Unit)? = null,
    solid: Boolean = false,
    reveal: () -> Float = { 1f },
) {
    val fromStart = side == FathomDrawerSide.Start
    val shape = if (fromStart) {
        RoundedCornerShape(topEnd = FathomRadius.pill, bottomEnd = FathomRadius.pill)
    } else {
        RoundedCornerShape(topStart = FathomRadius.pill, bottomStart = FathomRadius.pill)
    }
    val view = LocalView.current
    val context = LocalContext.current
    val density = LocalDensity.current
    // 收起要滑出的距离：状态栏 + 上边距 + 把手自身高度，正好整块离开屏幕上沿
    val hidePx = with(density) { (FathomDrawerHandleHeight + FathomSpace.sm).toPx() } +
        WindowInsets.statusBars.getTop(density)
    // 把手是浮在正文上的小件：走背景磨砂把底下内容糊开，不再透出清晰底图（2026-12-28 用户定）。
    // 它自己描外侧三条边（靠面板那侧不描线），所以不走 FathomGlassSurface，手工挂 Haze Glass。
    // 雾与浓度跟面板同一套（深色黑雾、浅色白雾，组件库默认档）。
    val hazeBackdrop = LocalFathomBackdrop.current?.takeIf { HazeBlurSupported }
    val blurAllowed = remember(context, hazeBackdrop != null) {
        FathomGlass.canBlur(context, haze = hazeBackdrop != null)
    } && !solid
    val mist = FathomGlassMist.Auto
    val mistAlpha = if (blurAllowed) FathomGlass.defaultMistAlpha(mist) else 0f
    // 描线跟雾面反着来：黑雾上配亮线，白雾上配暗线（与面板边光同一套）
    val edge = FathomGlass.edgeColor(mist).copy(alpha = FathomGlass.edgeAlphaTop)
    Box(
        Modifier
            .offset { IntOffset(0, -(hidePx * (1f - reveal().coerceIn(0f, 1f))).roundToInt()) }
            .statusBarsPadding()
            .padding(top = FathomSpace.sm)
            .width(FathomDrawerHandleWidth)
            .height(FathomDrawerHandleHeight)
            .clip(shape)
            // 磨砂档底下要垫不透明面板色：Haze 采不到时退回实底，也不让下层清晰内容从半透明兜底透上来
            .background(FathomColors.Panel, shape)
            .then(
                if (blurAllowed && hazeBackdrop != null) {
                    Modifier.fathomHazeGlass(
                        backdrop = hazeBackdrop,
                        radius = FathomGlass.blurRadius,
                        shape = shape,
                        mistColor = FathomGlass.mistColor(mist),
                        mistAlpha = mistAlpha,
                    )
                } else {
                    Modifier
                }
            )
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
                    // 边光与雾面反着来（和面板同一套）：黑雾配白边＝断面反光，白雾配暗边＝断面阴影
                    brush = if (fromStart) {
                        Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, edge),
                            startX = inset,
                            endX = size.width * 0.6f,
                        )
                    } else {
                        Brush.horizontalGradient(
                            colors = listOf(edge, Color.Transparent),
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
 *
 * 按钮本身走 [FathomIconButton]（默认玻璃档）：面板是玻璃，里面的按钮也是同一块材质上的
 * 小块玻璃，不再是一块平涂的圆底（2026-11-22 用户定）。
 */
@Composable
private fun DrawerActionsBar(
    onSettings: () -> Unit,
    actions: (@Composable RowScope.() -> Unit)?,
) {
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
        FathomIconButtonSlot(
            contentDescription = "设置",
            onClick = onSettings,
            edge = FathomDrawerActionSize,
            shape = FathomButtonShape.Circle,
        ) { tint, _ ->
            Icon(
                painter = painterResource(R.drawable.ic_settings),
                contentDescription = null,
                tint = tint,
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
