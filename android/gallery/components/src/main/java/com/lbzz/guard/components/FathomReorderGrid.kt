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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * 宫格里的一个卡片：只记 id 与所属列。
 *
 * 顺序由列表本身决定，列由 [column] 决定；两者都由宿主持久化，组件自己不写偏好。
 */
data class FathomGridSlot(val id: String, val column: Int = 1)

/** 卡片之间的间距：列间、列内、末排到下一块内容都用它，三列与单列一致。 */
private val GridGap = 10.dp

/** 拖动中抬手算出的落点：落到目标卡前/后；跨列时列跟随目标列。 */
private data class GridDrop(val targetId: String?, val before: Boolean, val column: Int)

/**
 * 宫格拖动排序：平板三列、手机单列，同一套手势与落点判定。
 *
 * 常态下卡片就是普通内容；长按任意卡片进编辑态（宿主可另放「完成」退出），
 * 编辑态下整块卡片轻微抖动、盖一层透明手势层：拖它换位，点它退出编辑。
 * 拖动时先按横坐标判列（列容器自己登记，空列也算），再在列内按落点或竖向最近卡定位——
 * 只按"最近卡"判会让空列永远落不进去。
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
 * @param editing 是否编辑态，由宿主持有（页头的「完成」要改它）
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

    // 抖动只在编辑态跑，且以 State 下传、由卡片在 graphicsLayer 里读：
    // 一旦在组合期读值，整页会跟着这个无限动画按帧重组。
    val shakeAngle: State<Float>? = if (editing) {
        val shake = rememberInfiniteTransition(label = "gridShake")
        shake.animateFloat(
            initialValue = -1.1f,
            targetValue = 1.1f,
            animationSpec = infiniteRepeatable(tween(240, easing = LinearEasing), RepeatMode.Reverse),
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

    /** 抬手判落点用的位置：让位之后的视觉位置（没让位就是原位置）。 */
    fun liveBounds(): Map<String, Rect> {
        val shifts = shiftsFor(slots)
        if (shifts.isEmpty()) return bounds
        return bounds.mapValues { (id, rect) -> rect.translate(shifts[id] ?: Offset.Zero) }
    }

    fun endDrag() {
        val dragged = dragId
        if (dragged != null) {
            val preview = previewOrder
            if (preview != null && preview != slots) onSlotsChange(preview)
        }
        dragId = null
        dragOffset = Offset.Zero
        previewOrder = null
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
            shift = if (dragging) Offset.Zero else shiftsFor(slots)[slot.id] ?: Offset.Zero,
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
                    val shown = previewOrder ?: slots
                    dropAt(dragged, dragStartCenter + dragOffset, shown, liveBounds(), colBounds, cols == 1)
                        ?.let { target ->
                            val next = moveTo(shown, dragged, target)
                            if (next != shown) previewOrder = next
                        }
                }
            },
            onDragEnd = { endDrag() },
            onTap = { onEditingChange(false) },
        ) { itemContent(slot.id) }
    }

    if (cols == 1) {
        // 手机：单列竖排，列号只用来记原位置，不参与排布
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(GridGap)) {
            slots.sortedBy { it.column }.forEach { item(it) }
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
                slots.filter { it.column.coerceIn(1, cols) == column }.forEach { item(it) }
                Spacer(Modifier.height(GridGap))
            }
        }
    }
}

/**
 * 可拖动卡片外壳：非编辑态挂长按，编辑态盖一层透明手势层（拖动换序 / 点按退出）。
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
    onTap: () -> Unit,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    // 编辑态判断要在手势开始的瞬间读最新值，又不能作为 pointerInput 的 key：
    // 长按刚把 editing 翻成 true，key 一变协程就被重启，这次手势后面的消费全丢。
    val editingNow by rememberUpdatedState(editing)
    // 让位动画：目标位移一变就沿空间弹簧滑过去，抬手那一下直接归位（snap），
    // 不然卡片会先被宿主重排、再把自己的位移动画补一遍，看起来弹两下。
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
                IntOffset(
                    (shiftX.value + drag.x).roundToInt(),
                    (shiftY.value + drag.y).roundToInt(),
                )
            }
            // 抖动在图层里读：旋转逐帧变化只让这一层失效，不牵动重组
            .graphicsLayer { rotationZ = if (editing) shake?.value ?: 0f else 0f }
            .pointerInput(id) {
                // 卡片内部全是可点控件，长按要在 Initial 阶段先拿到按下事件，
                // 否则按下就被子控件消费掉了，只有卡片留白能长按。
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    // 编辑态交给上面那层手势层管。这里的 return 必须放在 awaitFirstDown 之后：
                    // 空转的 awaitEachGesture 不会挂起，直接 return 会在主线程上死循环（整机卡死）。
                    if (editingNow) return@awaitEachGesture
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
                    Haptics.longPress(view)
                    onLongPress()
                    // 已经算长按，后续事件吃掉，别让子控件再去处理滑动
                    var pressed = true
                    while (pressed) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                        pressed = event.changes.any { it.pressed }
                    }
                }
            },
    ) {
        content()
        if (editing) {
            Box(
                Modifier
                    .matchParentSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onTap() }
                    .pointerInput(id) {
                        detectDragGestures(
                            onDragStart = {
                                Haptics.grab(view)
                                onDragStart()
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                onDrag(amount)
                            },
                            onDragEnd = onDragEnd,
                            onDragCancel = onDragEnd,
                        )
                    },
            )
        }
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
        // 空列（或列内暂时没卡）：落到这一列的末尾，不能因为没有目标卡就原地不动
        val lastInCol = rest.indexOfLast { it.column == target.column }
        rest.add(if (lastInCol >= 0) lastInCol + 1 else rest.size, slot)
    }
    return rest
}

/**
 * 抬手落点：先按横坐标判定落在哪一列（列容器自己登记，空列也算），
 * 再在这一列里找压住的卡；压不中就取竖向最近的卡，列内没卡就落到该列末尾。
 *
 * 只从全部卡里挑欧氏距离最近的会踩同一个坑：空列里没有卡可挑，
 * 抬手永远解析回原列，"拖不到别的列"。
 */
private fun dropAt(
    id: String,
    point: Offset,
    order: List<FathomGridSlot>,
    bounds: Map<String, Rect>,
    colBounds: Map<Int, Rect>,
    singleColumn: Boolean = false,
): GridDrop? {
    if (singleColumn) {
        // 手机是单列竖排：没有列可判，只认落点压住的卡或竖向最近的卡，列沿用目标卡的
        val all = order.filter { it.id != id && bounds[it.id] != null }
        if (all.isEmpty()) return null
        val target = all.firstOrNull { bounds.getValue(it.id).contains(point) }
            ?: all.minByOrNull { (bounds.getValue(it.id).center - point).getDistance() }
            ?: return null
        return GridDrop(target.id, point.y < bounds.getValue(target.id).center.y, target.column)
    }
    if (colBounds.isEmpty()) return null
    val column = colBounds.entries.firstOrNull { point.x >= it.value.left && point.x <= it.value.right }?.key
        ?: colBounds.entries.minByOrNull { entry ->
            when {
                point.x < entry.value.left -> entry.value.left - point.x
                point.x > entry.value.right -> point.x - entry.value.right
                else -> 0f
            }
        }?.key
        ?: return null
    val inCol = order.filter { it.id != id && it.column.coerceIn(1, 3) == column && bounds[it.id] != null }
    if (inCol.isEmpty()) return GridDrop(null, false, column)
    inCol.firstOrNull { bounds.getValue(it.id).contains(point) }?.let {
        return GridDrop(it.id, point.y < bounds.getValue(it.id).center.y, column)
    }
    val nearest = inCol.minByOrNull { (bounds.getValue(it.id).center - point).getDistance() } ?: return null
    return GridDrop(nearest.id, point.y < bounds.getValue(nearest.id).center.y, column)
}
