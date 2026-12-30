package com.lbzz.guard.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset

import androidx.compose.ui.zIndex
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 宫格里的一个卡片：只记 id 与所属列。
 *
 * 顺序由列表本身决定，列由 [column] 决定；两者都由宿主持久化，组件自己不写偏好。
 */
data class FathomGridSlot(val id: String, val column: Int = 1)

/** 卡片之间的间距：列间、列内、末排到下一块内容都用它，三列与单列一致。 */
/** 网格内元素间距：取 token 里的组内间距，与卡片组同一口径。 */
private val GridGap = FathomSpace.groupGap

/** 拖动中抬手算出的落点：落到目标卡前/后；跨列时列跟随目标列。 */
private data class GridDrop(val targetId: String?, val before: Boolean, val column: Int)

/**
 * 宫格拖动排序：平板三列、手机单列，同一套手势与落点判定。
 *
 * 常态下卡片就是普通内容；长按任意卡片直接进入拖拽状态，同一个手势继续跟手换位，
 * 松手即确认落点并自动退出编辑态，不需要抬手再按，也不需要宿主另放「完成」按钮；
 * 编辑态下按住卡片拖同样换位，点一下松手即退出。拖动时先按横坐标判列（列容器自己登记，
 * 空列也算），再在列内按落点或竖向最近卡定位——只按"最近卡"判会让空列永远落不进去。
 *
 * 拖动过程中别的卡片就按预览顺序让位（位移只改图层，不重新测量），抬手才把结果交给宿主：
 * 落手前后位置一致，不会先弹一下再排。
 *
 * 注意长按后的那一下松手：Compose 的 tap 不认"up 已被消费"，卡片内部的点击照样会触发，
 * 所以宿主在编辑态里要把卡片上的动作当空操作，否则拖一次会顺手翻开折叠栏。
 *
 * 组件只管排布与换序，不管滚动：放进宿主的滚动容器里即可。
 *
 * @param slots 卡片清单，顺序即同列内的上下顺序
 * @param editing 是否编辑态，由宿主持有（拖完松手会自动回调退出）
 * @param onEditingChange 长按 / 点卡片时回调，宿主在这里翻转 editing
 * @param onSlotsChange 换序结果，宿主存偏好并回写 slots
 * @param columns 1＝手机单列竖排，2～3＝多列并排（平板）
 * @param itemContent 按 id 画卡片本体；卡片内部可随意放可点控件
 */
@Composable
fun FathomReorderGrid(
    slots: List<FathomGridSlot>,
    editing: Boolean,
    onEditingChange: (Boolean) -> Unit,
    onSlotsChange: (List<FathomGridSlot>) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = 3,
    itemContent: @Composable (id: String) -> Unit,
) {
    val cols = columns.coerceIn(1, 3)
    val bounds = remember { mutableStateMapOf<String, Rect>() }
    val colBounds = remember { mutableStateMapOf<Int, Rect>() }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var dragStartCenter by remember { mutableStateOf(Offset.Zero) }
    // 拖动中的预览顺序：别的卡先按它让位，抬手才把结果交给宿主
    var previewOrder by remember { mutableStateOf<List<FathomGridSlot>?>(null) }
    val gapPx = with(LocalDensity.current) { GridGap.toPx() }
    // 实际画出来的顺序：单列时按列号稳定排序（列号是平板的分栏，手机只是把它压平），
    // 判定落点、算让位、抬手写回都必须用同一份顺序——否则手机上一次拖动，
    // 视觉顺序（排过序）和让位顺序（原始列表）不是一回事，卡片会互相乱窜。
    val displaySlots = if (cols == 1) slots.sortedBy { it.column } else slots

    // 抖动只在编辑态跑，且以 State 下传、由卡片在 graphicsLayer 里读：
    // 一旦在组合期读值，整页会跟着这个无限动画按帧重组。
    val shakeAngle: State<Float>? = if (editing) {
        val shake = rememberInfiniteTransition(label = "gridShake")
        shake.animateFloat(
            initialValue = -Motion.SHAKE_DEGREE,
            targetValue = Motion.SHAKE_DEGREE,
            animationSpec = infiniteRepeatable(
                tween(Motion.SHAKE_MS, easing = LinearEasing),
                RepeatMode.Reverse,
            ),
            label = "gridShakeAngle",
        )
    } else {
        null
    }

    /** 当前该显示的让位位移：预览顺序下每张没被拖的卡该挪多少。 */
    fun shiftsFor(order: List<FathomGridSlot>): Map<String, Offset> {
        val dragged = dragId ?: return emptyMap()
        return gridShifts(order, previewOrder ?: order, dragged, bounds, colBounds, gapPx, cols)
    }

    /** 抬手：把预览顺序交给宿主，再清掉拖动状态（同一次快照里改完，不会先归位再重排）。 */
    fun endDrag() {
        if (dragId == null) return
        val preview = previewOrder
        if (preview != null && preview != displaySlots) onSlotsChange(preview)
        dragId = null
        dragOffset = Offset.Zero
        previewOrder = null
        // 松开即确认落点并退出拖动/编辑态，不需要额外的确认按钮。
        onEditingChange(false)
    }

    // 用 lambda 而不是本地 @Composable 函数：本地函数没有可见性修饰，会被设计闸门当成
    // 公开组件要求登记；真正的公开入口只有 FathomReorderGrid 一个。
    val item: @Composable (FathomGridSlot) -> Unit = { slot ->
        val dragging = dragId == slot.id
        FathomGridItem(
            id = slot.id,
            editing = editing,
            shake = shakeAngle,
            drag = if (dragging) dragOffset else Offset.Zero,
            // 被拖的那张跟手走，不参与让位；其余按预览顺序挪到该在的位置
            shift = if (dragging) Offset.Zero else shiftsFor(displaySlots)[slot.id] ?: Offset.Zero,
            animateShift = dragId != null,
            onBounds = { bounds[slot.id] = it },
            onLongPress = { if (!editing) onEditingChange(true) },
            onDragStart = {
                dragId = slot.id
                dragOffset = Offset.Zero
                previewOrder = null
                dragStartCenter = bounds[slot.id]?.center ?: Offset.Zero
            },
            onDrag = { amount ->
                val dragged = dragId
                if (dragged != null) {
                    dragOffset += amount
                    val shown = previewOrder ?: displaySlots
                    dropAt(
                        id = dragged,
                        point = dragStartCenter + dragOffset,
                        // 落点基准用拖动开始前的排布位置，不能用预览顺序：卡片高矮不一时，
                        // 预览顺序变了会让插槽高度跟着变，上下让位触发点就跟着乱跳。
                        order = displaySlots,
                        bounds = bounds,
                        colBounds = colBounds,
                        draggedHeight = bounds[dragged]?.height ?: 0f,
                        gapPx = gapPx,
                        columns = cols,
                    )?.let { target ->
                        val next = moveTo(shown, dragged, target)
                        if (next != shown) previewOrder = next
                    }
                }
            },
            onDragEnd = { endDrag() },
        ) { itemContent(slot.id) }
    }

    if (cols == 1) {
        // 手机：单列竖排，列号只用来记原位置，不参与排布
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(GridGap)) {
            displaySlots.forEach { slot -> key(slot.id) { item(slot) } }
            Spacer(Modifier.height(GridGap))
        }
        return
    }

    // 平板：按列容器分栏，列容器自己登记 bounds，空列也能接落点
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GridGap)) {
        repeat(cols) { index ->
            val column = index + 1
            Column(
                Modifier
                    .weight(1f)
                    .onGloballyPositioned { colBounds[column] = it.boundsInRoot() },
                verticalArrangement = Arrangement.spacedBy(GridGap),
            ) {
                displaySlots.filter { it.column.coerceIn(1, cols) == column }.forEach { slot ->
                    key(slot.id) { item(slot) }
                }
                Spacer(Modifier.height(GridGap))
            }
        }
    }
}

/**
 * 可拖动卡片外壳：长按后同一个手势直接拖动换序，编辑态下点按松手退出。
 */
@Composable
private fun FathomGridItem(
    id: String,
    editing: Boolean,
    shake: State<Float>?,
    drag: Offset,
    shift: Offset,
    animateShift: Boolean,
    onBounds: (Rect) -> Unit,
    onLongPress: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    // 编辑态判断要在手势开始的瞬间读最新值，又不能作为 pointerInput 的 key：
    // 长按刚把 editing 翻成 true，key 一变协程就被重启，这次手势后面的消费全丢。
    val editingNow by rememberUpdatedState(editing)
    // 手势协程的 key 只有 id，排过一次序后宿主换了顺序、回调也换了，但协程不会重启；
    // 直接调用捕获的旧 lambda 会拿旧顺序判落点，第二次拖就排错。一律经 State 取最新回调。
    val dragStartNow by rememberUpdatedState(onDragStart)
    val dragNow by rememberUpdatedState(onDrag)
    val dragEndNow by rememberUpdatedState(onDragEnd)
    val longPressNow by rememberUpdatedState(onLongPress)
    // 让位动画：目标位移一变就沿空间弹簧滑过去。
    // 抬手那一帧不能再用动画里的旧值：宿主这时已经把卡片排到新位置，再叠上「往新位置挪」
    // 的让位位移就会多走一格，整帧闪一下（下一帧才归零）。所以 animateShift 为 false 时
    // 放置阶段直接按 0 算，snap 只负责把动画状态收干净。
    val spec = if (animateShift) Motion.spatial else snap()
    val shiftX = animateFloatAsState(shift.x, spec, label = "gridShiftX")
    val shiftY = animateFloatAsState(shift.y, spec, label = "gridShiftY")
    Box(
        Modifier
            .zIndex(if (drag != Offset.Zero) 1f else 0f)
            // 量的是排布位置（在位移之前量），抬手判落点、算让位都靠它
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            // 位移只在放置阶段读 State，不牵动重组；让位与被拖共用同一条位移
            .offset {
                if (animateShift) {
                    IntOffset(
                        (shiftX.value + drag.x).roundToInt(),
                        (shiftY.value + drag.y).roundToInt(),
                    )
                } else {
                    IntOffset(drag.x.roundToInt(), drag.y.roundToInt())
                }
            }
            // 抖动在图层里读：旋转逐帧变化只让这一层失效，不牵动重组
            .graphicsLayer { rotationZ = if (editing) shake?.value ?: 0f else 0f }
            .pointerInput(id) {
                // 卡片内部全是可点控件，长按要在 Initial 阶段先拿到按下事件，
                // 否则按下就被子控件消费掉了，只有卡片留白能长按。
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    // 已在编辑态：按下直接开始拖，点一下松手即退出编辑态。
                    if (editingNow) {
                        Haptics.grab(view)
                        dragStartNow()
                        var pressed = true
                        while (pressed) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { change ->
                                val delta = change.position - change.previousPosition
                                if (delta.x != 0f || delta.y != 0f) dragNow(delta)
                                change.consume()
                            }
                            pressed = event.changes.any { it.pressed }
                        }
                        dragEndNow()
                        return@awaitEachGesture
                    }
                    val longPressed = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var event = awaitPointerEvent(PointerEventPass.Initial)
                        while (
                            event.changes.all {
                                it.pressed &&
                                    (it.position - down.position).getDistance() < viewConfiguration.touchSlop
                            }
                        ) {
                            event = awaitPointerEvent(PointerEventPass.Initial)
                        }
                        true
                    } == null
                    if (!longPressed) return@awaitEachGesture
                    // 长按即开始拖：同一个手势继续跟手移动，松手落位并退出编辑态，不用抬手再按。
                    Haptics.longPress(view)
                    longPressNow()
                    Haptics.grab(view)
                    dragStartNow()
                    var pressed = true
                    while (pressed) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { change ->
                            val delta = change.position - change.previousPosition
                            if (delta.x != 0f || delta.y != 0f) dragNow(delta)
                            change.consume()
                        }
                        pressed = event.changes.any { it.pressed }
                    }
                    dragEndNow()
                }
            },
    ) {
        content()
    }
}

/**
 * 让位位移：把每张没被拖的卡，从它现在的位置挪到「按预览顺序重排后」该在的位置。
 *
 * 单列时中间那些卡整段上下移一格；多列时跨列也能对上——目标 y 按该列的卡高依次累加，
 * x 取目标列中心。被拖的那张跳过：它跟手走，不参与让位（抬手后才落到预览位置上）。
 */
private fun gridShifts(
    order: List<FathomGridSlot>,
    preview: List<FathomGridSlot>,
    dragId: String,
    bounds: Map<String, Rect>,
    colBounds: Map<Int, Rect>,
    gapPx: Float,
    columns: Int,
): Map<String, Offset> {
    val out = mutableMapOf<String, Offset>()
    val topLine = order.mapNotNull { bounds[it.id]?.top }.minOrNull() ?: return out
    val colList = if (columns == 1) listOf(1) else (1..columns).toList()
    for (col in colList) {
        val next = preview.filter { it.column.coerceIn(1, columns) == col }
        if (next.isEmpty()) continue
        // 列顶取当前第一张卡的顶边；这一列当前空了就退回全场最高那条线
        val top = order.filter { it.column.coerceIn(1, columns) == col }
            .firstNotNullOfOrNull { bounds[it.id]?.top } ?: topLine
        val centerX = if (columns == 1) null else colBounds[col]?.center?.x
        var y = top
        for (slot in next) {
            val rect = bounds[slot.id] ?: continue
            val targetY = y + rect.height / 2f
            y += rect.height + gapPx
            if (slot.id == dragId) continue
            out[slot.id] = Offset(
                (centerX ?: rect.center.x) - rect.center.x,
                targetY - rect.center.y,
            )
        }
    }
    return out
}

/**
 * 换序结果：落到目标卡前/后，列跟随目标列（跨列拖动即认目标列）。
 */
private fun moveTo(order: List<FathomGridSlot>, id: String, target: GridDrop): List<FathomGridSlot> {
    val from = order.indexOfFirst { it.id == id }
    if (from < 0) return order
    val rest = order.toMutableList().also { it.removeAt(from) }
    val slot = order[from].copy(column = target.column)
    val ti = target.targetId?.let { tid -> rest.indexOfFirst { it.id == tid } } ?: -1
    if (ti >= 0) {
        rest.add(if (target.before) ti else ti + 1, slot)
    } else {
        // 空列（或列内暂时没卡）：按列号插回这一列该在的位置，不能因为没有目标卡
        // 就原地不动、也不能一律追加到末尾——手机单列是把列号压平后按列排的，
        // 追加到末尾会让卡片下一次显示时"跳"到别的列前面。
        val insertAt = rest.indexOfFirst { it.column > target.column }
        rest.add(if (insertAt >= 0) insertAt else rest.size, slot)
    }
    return rest
}

/**
 * 抬手落点：先按横坐标定列（列容器自己登记，空列也算），再在这一列里挑插槽。
 *
 * 插槽按「挪得最少」选：把被拖卡片依次插到每个位置，算出它在那份排布里的中心，
 * 取离当前位置最近的那一格。旧口径是拿被拖卡片中心去跟目标卡中心比，对高矮不一的
 * 卡片是错的——大卡往下拖，中心要越过小卡中心才换位，手感就是"拖过头才让位"；
 * 改成插槽中点后，阈值落在相邻两格中间，大卡轻推一格就换。
 */
private fun dropAt(
    id: String,
    point: Offset,
    order: List<FathomGridSlot>,
    bounds: Map<String, Rect>,
    colBounds: Map<Int, Rect>,
    draggedHeight: Float,
    gapPx: Float,
    columns: Int,
): GridDrop? {
    val singleColumn = columns == 1
    if (!singleColumn && colBounds.isEmpty()) return null
    val column = if (singleColumn) {
        1
    } else {
        colBounds.entries.firstOrNull { point.x >= it.value.left && point.x <= it.value.right }?.key
            ?: colBounds.entries.minByOrNull { entry ->
                when {
                    point.x < entry.value.left -> entry.value.left - point.x
                    point.x > entry.value.right -> point.x - entry.value.right
                    else -> 0f
                }
            }?.key
            ?: return null
    }
    // 手机单列是压平的一列，不按列号筛；平板只在这一列里挑
    val others = order.filter { it.id != id && bounds[it.id] != null }
        .let { list -> if (singleColumn) list else list.filter { it.column.coerceIn(1, columns) == column } }
    if (others.isEmpty()) return if (singleColumn) null else GridDrop(null, false, column)
    // 列顶：这一列所有卡（含被拖的那张）在原始排布里最低的顶边
    val top = if (singleColumn) {
        bounds.values.minOfOrNull { it.top }
    } else {
        order.filter { it.column.coerceIn(1, columns) == column }
            .mapNotNull { bounds[it.id]?.top }.minOrNull()
    } ?: return null
    return slotDrop(point.y, others, bounds, top, draggedHeight, gapPx, column)
}

/**
 * 列内插槽：按落位中心离当前位置最近挑一格。
 *
 * 不依赖让位后的视觉位置——那是动画目标，用来判落点会让判定跟着预览来回跳。
 */
private fun slotDrop(
    pointY: Float,
    others: List<FathomGridSlot>,
    bounds: Map<String, Rect>,
    top: Float,
    draggedHeight: Float,
    gapPx: Float,
    fallbackColumn: Int,
): GridDrop {
    val cards = others.mapNotNull { slot -> bounds[slot.id]?.let { slot to it.height } }
    if (cards.isEmpty()) return GridDrop(null, false, fallbackColumn)
    var bestIndex = cards.size
    var bestDistance = Float.MAX_VALUE
    for (k in 0..cards.size) {
        var y = top
        for (i in 0 until k) y += cards[i].second + gapPx
        val distance = abs(y + draggedHeight / 2f - pointY)
        if (distance < bestDistance) {
            bestDistance = distance
            bestIndex = k
        }
    }
    return if (bestIndex >= cards.size) {
        GridDrop(cards.last().first.id, false, cards.last().first.column)
    } else {
        GridDrop(cards[bestIndex].first.id, true, cards[bestIndex].first.column)
    }
}
