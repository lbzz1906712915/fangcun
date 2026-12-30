package com.lbzz.servicemanager.ui.feature.chat

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomBackdrop
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomGlassSurface
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.WorkingOrb
import com.lbzz.guard.components.WorkingOrbView
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val HOLD_COMPACT_MS = 300L
private const val MAX_WAVE_POINTS = 96
private const val BUBBLE_SLOTS = 6
private const val BUBBLE_STRIDE = 5 // 切向位置、重力向位置、半径、上升速度、年龄（0 = 空位）
private const val SHAKE_GAIN = 0.05f
private const val SHAKE_DEADZONE = 0.6f
private const val ENERGY_TAU = 0.9f

/**
 * 顶栏上下文水位球：圆内按百分比从下往上注水，数字直接压在球心。
 * 达到阈值后按住 0.3 秒才触发压缩，轻点不动作；压缩中转为红色。
 */
@Composable
internal fun ContextUsageGauge(
    percent: () -> Float?,
    active: Boolean,
    compacting: Boolean = false,
    onCompact: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: FathomBackdrop? = null,
) {
    val view = LocalView.current
    var holding by remember { mutableStateOf(false) }
    val holdProgress by animateFloatAsState(
        targetValue = if (holding) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (holding) HOLD_COMPACT_MS.toInt() else 120,
            easing = LinearEasing,
        ),
        label = "contextHold",
    )
    val pressScale by animateFloatAsState(
        targetValue = if (holding) 0.92f else 1f,
        label = "contextPress",
    )
    val enabled = active && !compacting
    val pct = percent()
    val level = ((pct ?: 0f) / 100f).coerceIn(0f, 1f)
    val fillColor = when {
        compacting -> FathomColors.Red
        active -> FathomColors.Accent
        else -> FathomColors.Muted
    }
    val textColor = when {
        compacting -> FathomColors.Red
        active -> FathomColors.AccentHi
        else -> FathomColors.Muted
    }
    val label = when {
        compacting -> "压缩中"
        pct == null -> "不可用"
        else -> "${pct.roundToInt()}%"
    }
    // 水面姿态：加速度计给出屏幕坐标里的重力方向，弹簧阻尼让水体带惯性晃过去；
    // 手机倒转时重力指向屏幕上方，水会跟着灌到上半圆
    val targetX = remember { mutableFloatStateOf(0f) }
    val targetY = remember { mutableFloatStateOf(1f) }
    val curX = remember { mutableFloatStateOf(0f) }
    val curY = remember { mutableFloatStateOf(1f) }
    val velX = remember { mutableFloatStateOf(0f) }
    val velY = remember { mutableFloatStateOf(0f) }
    val phase = remember { mutableFloatStateOf(0f) }
    // 晃动能量：静置时接近 0（浪高与原来一致），手机一甩就累加，按 ENERGY_TAU 衰减
    val energy = remember { mutableFloatStateOf(0f) }
    val swellPhase = remember { mutableFloatStateOf(0f) }
    val bubbleDebt = remember { mutableFloatStateOf(0f) }
    val bubbles = remember { FloatArray(BUBBLE_SLOTS * BUBBLE_STRIDE) }
    val wavePoints = remember { FloatArray(MAX_WAVE_POINTS * 2) }
    val circlePath = remember { Path() }
    val fillPath = remember { Path() }
    val bandPath = remember { Path() }
    val waterPath = remember { Path() }
    val crestPath = remember { Path() }
    val density = LocalDensity.current
    val pxPerDp = with(density) { 1.dp.toPx() }
    val innerPx = with(density) { 14.5.dp.toPx() }
    DisposableEffect(view) {
        val sensorManager = view.context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val accel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        var primed = false
        var lastX = 0f
        var lastY = 0f
        var lastZ = 0f
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rawX = event.values[0]
                val rawY = event.values[1]
                val rawZ = event.values[2]
                if (primed) {
                    // 只认加速度的变化量，并扣掉一段死区：静置噪声和走路不算晃，手一甩才累加
                    val jx = rawX - lastX
                    val jy = rawY - lastY
                    val jz = rawZ - lastZ
                    val jolt = (sqrt(jx * jx + jy * jy + jz * jz) - SHAKE_DEADZONE)
                        .coerceAtLeast(0f)
                    energy.floatValue = (energy.floatValue + jolt * SHAKE_GAIN).coerceAtMost(1.6f)
                }
                lastX = rawX
                lastY = rawY
                lastZ = rawZ
                primed = true
                // 加速度计是机身自然坐标（Y 朝上），按当前屏幕方向转成界面重力方向（Y 朝下）
                val (dx, dy) = when (view.display?.rotation ?: Surface.ROTATION_0) {
                    Surface.ROTATION_90 -> rawY to rawX
                    Surface.ROTATION_180 -> rawX to -rawY
                    Surface.ROTATION_270 -> -rawY to -rawX
                    else -> -rawX to rawY
                }
                val mag = hypot(dx, dy)
                if (mag < 0.8f) {
                    // 平放时平面内没有重力分量，默认朝屏幕下方
                    targetX.floatValue = 0f
                    targetY.floatValue = 1f
                } else {
                    targetX.floatValue = dx / mag
                    targetY.floatValue = dy / mag
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (accel != null) {
            sensorManager.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
        }
        onDispose { sensorManager?.unregisterListener(listener) }
    }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
            last = now
            val slosh = hypot(velX.floatValue, velY.floatValue)
            val e = energy.floatValue
            phase.floatValue += dt * (2.4f + slosh * 1.2f + e * 3.5f)
            swellPhase.floatValue += dt * (5.2f + e * 3f)
            energy.floatValue = e * exp(-dt / ENERGY_TAU)
            // 弹簧调软、阻尼调小：姿态变化后水面要来回晃几下才停
            velX.floatValue += ((targetX.floatValue - curX.floatValue) * 55f -
                velX.floatValue * 3.6f) * dt
            velY.floatValue += ((targetY.floatValue - curY.floatValue) * 55f -
                velY.floatValue * 3.6f) * dt
            curX.floatValue += velX.floatValue * dt
            curY.floatValue += velY.floatValue * dt
            // 气泡：静置时偶尔冒一个，晃得越厉害冒得越密
            val lvl = ((percent() ?: 0f) / 100f).coerceIn(0f, 1f)
            bubbleDebt.floatValue += (0.35f + e * 7f) * dt
            while (bubbleDebt.floatValue >= 1f) {
                bubbleDebt.floatValue -= 1f
                if (lvl > 0.12f) spawnBubble(bubbles, innerPx, pxPerDp)
            }
            for (i in 0 until BUBBLE_SLOTS) {
                val b = i * BUBBLE_STRIDE
                if (bubbles[b + 4] <= 0f) continue
                bubbles[b + 1] -= bubbles[b + 3] * dt
                bubbles[b + 4] += dt
                if (bubbles[b + 1] < -innerPx) bubbles[b + 4] = 0f
            }
        }
    }
    Box(
        modifier
            .size(30.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .semantics {
                contentDescription = when {
                    compacting -> "上下文用量 $label"
                    enabled -> "上下文用量 $label，按住 0.3 秒压缩"
                    else -> "上下文用量 $label"
                }
                role = Role.Button
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    holding = true
                    val triggered = try {
                        val releasedEarly = withTimeoutOrNull(HOLD_COMPACT_MS) {
                            var done = false
                            while (!done) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                done = change == null || !change.pressed ||
                                    (change.position - down.position).getDistance() >
                                    viewConfiguration.touchSlop
                            }
                            true
                        }
                        releasedEarly == null
                    } finally {
                        holding = false
                    }
                    if (!triggered) return@awaitEachGesture
                    Haptics.longPress(view)
                    onCompact()
                    var pressed = true
                    while (pressed) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                        pressed = event.changes.any { it.pressed }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // 上下文气泡跟组件库默认走磨砂玻璃
        FathomGlassSurface(
            modifier = Modifier.matchParentSize(),
            backdrop = backdrop,
            shape = CircleShape,
            fallback = FathomColors.Panel,
        ) {}
        Canvas(Modifier.matchParentSize()) {
            val stroke = 1.dp.toPx()
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val inner = radius - stroke / 2f
            if (level > 0f) {
                val norm = hypot(curX.floatValue, curY.floatValue)
                val dx = if (norm < 0.001f) 0f else curX.floatValue / norm
                val dy = if (norm < 0.001f) 1f else curY.floatValue / norm
                val tx = -dy
                val ty = dx
                val slosh = hypot(velX.floatValue, velY.floatValue)
                val e = energy.floatValue
                // 静置时浪高与原先一致；晃动只把浪推高，并让整面水上下起伏
                val edgeFade = min(1f, level / 0.05f) * min(1f, (1f - level) / 0.05f)
                val waveAmp = ((0.5.dp.toPx() + slosh * 0.35.dp.toPx() + e * 2.2.dp.toPx())
                    .coerceAtMost(3.2.dp.toPx())) * edgeFade
                val swell = ((e * 1.8.dp.toPx() + slosh * 0.25.dp.toPx())
                    .coerceAtMost(2.4.dp.toPx())) * edgeFade
                val offset = surfaceOffset(level, inner) + swell * sin(swellPhase.floatValue)
                val p = phase.floatValue
                val reach = inner * 1.8f
                val step = 1.dp.toPx()
                var count = 0
                var u = -reach
                while (u <= reach && count < MAX_WAVE_POINTS) {
                    wavePoints[count * 2] = u
                    wavePoints[count * 2 + 1] = offset +
                        waveAmp * sin(p + u / inner * 2.4f) +
                        waveAmp * 0.35f * sin(p * 0.7f + u / inner * 4.4f)
                    count++
                    u += step
                }
                circlePath.reset()
                circlePath.addOval(
                    Rect(
                        center.x - inner,
                        center.y - inner,
                        center.x + inner,
                        center.y + inner,
                    ),
                )
                val deep = inner * 3f
                fillPath.reset()
                bandPath.reset()
                for (i in 0 until count) {
                    val uu = wavePoints[i * 2]
                    val along = wavePoints[i * 2 + 1]
                    val px = center.x + dx * along + tx * uu
                    val py = center.y + dy * along + ty * uu
                    if (i == 0) fillPath.moveTo(px, py) else fillPath.lineTo(px, py)
                    val lx = center.x + dx * (along - stroke / 2f) + tx * uu
                    val ly = center.y + dy * (along - stroke / 2f) + ty * uu
                    if (i == 0) bandPath.moveTo(lx, ly) else bandPath.lineTo(lx, ly)
                }
                fillPath.lineTo(
                    center.x + dx * (offset + deep) + tx * reach,
                    center.y + dy * (offset + deep) + ty * reach,
                )
                fillPath.lineTo(
                    center.x + dx * (offset + deep) - tx * reach,
                    center.y + dy * (offset + deep) - ty * reach,
                )
                fillPath.close()
                for (i in count - 1 downTo 0) {
                    val uu = wavePoints[i * 2]
                    val along = wavePoints[i * 2 + 1] + stroke / 2f
                    bandPath.lineTo(
                        center.x + dx * along + tx * uu,
                        center.y + dy * along + ty * uu,
                    )
                }
                bandPath.close()
                // 求交代替 clipPath：硬件加速画布上裁切不带抗锯齿，水与圆的交界会出锯齿
                waterPath.reset()
                waterPath.op(fillPath, circlePath, PathOperation.Intersect)
                drawPath(waterPath, color = fillColor.copy(alpha = 0.34f))
                if (level < 1f) {
                    crestPath.reset()
                    crestPath.op(bandPath, circlePath, PathOperation.Intersect)
                    drawPath(crestPath, color = fillColor.copy(alpha = 0.85f))
                }
                for (i in 0 until BUBBLE_SLOTS) {
                    val b = i * BUBBLE_STRIDE
                    val age = bubbles[b + 4]
                    if (age <= 0f) continue
                    val bu = bubbles[b]
                    val along = bubbles[b + 1]
                    val r = bubbles[b + 2]
                    if (hypot(bu, along) + r > inner) continue
                    val surface = offset +
                        waveAmp * sin(p + bu / inner * 2.4f) +
                        waveAmp * 0.35f * sin(p * 0.7f + bu / inner * 4.4f)
                    val depth = along - r - surface
                    if (depth <= 0f) continue
                    val alpha = 0.75f * min(1f, age / 0.25f) *
                        (depth / (1.5f * pxPerDp)).coerceIn(0f, 1f)
                    drawCircle(
                        color = textColor.copy(alpha = alpha),
                        radius = r,
                        center = Offset(
                            center.x + dx * along + tx * bu,
                            center.y + dy * along + ty * bu,
                        ),
                    )
                }
            }
            if (holding) {
                drawArc(
                    color = FathomColors.AccentHi,
                    startAngle = -90f,
                    sweepAngle = 360f * holdProgress,
                    useCenter = false,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(width = stroke * 1.8f, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            text = if (pct == null) "—" else "${pct.roundToInt()}",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FathomFonts.Mono,
                fontWeight = FontWeight.SemiBold,
            ),
            color = textColor,
            maxLines = 1,
        )
    }
}

/** 圆内水位：重力方向一侧的弓形面积占整圆 level 时，水面到圆心的有符号距离。 */
private fun surfaceOffset(level: Float, radius: Float): Float {
    var lo = -radius
    var hi = radius
    repeat(16) {
        val mid = (lo + hi) / 2f
        val ratio = (mid / radius).coerceIn(-1f, 1f)
        val area = radius * radius * acos(ratio) - mid * sqrt((radius * radius - mid * mid).coerceAtLeast(0f))
        val frac = area / (PI.toFloat() * radius * radius)
        if (frac > level) lo = mid else hi = mid
    }
    return (lo + hi) / 2f
}

/** 冒一个气泡：从重力方向那侧的圆底出发，逆重力上浮；没有空位就作罢。 */
private fun spawnBubble(bubbles: FloatArray, inner: Float, pxPerDp: Float) {
    var slot = -1
    for (i in 0 until BUBBLE_SLOTS) {
        if (bubbles[i * BUBBLE_STRIDE + 4] <= 0f) {
            slot = i
            break
        }
    }
    if (slot < 0) return
    val r = (0.45f + Random.nextFloat() * 0.4f) * pxPerDp
    val u = (Random.nextFloat() * 2f - 1f) * (inner - r) * 0.75f
    val bottom = sqrt((inner * inner - u * u).coerceAtLeast(0f))
    val b = slot * BUBBLE_STRIDE
    bubbles[b] = u
    bubbles[b + 1] = bottom - r - 0.6f * pxPerDp
    bubbles[b + 2] = r
    bubbles[b + 3] = (5f + Random.nextFloat() * 4f) * pxPerDp
    bubbles[b + 4] = 0.001f
}

/** 聊天内容里的压缩中标识：红色点阵球在前，后面跟「压缩中」。 */
@Composable
internal fun CompactionRow(modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = FathomSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WorkingOrb(
            modifier = Modifier.size(16.dp),
            running = true,
            mode = WorkingOrbView.Mode.Compacting,
            bare = true,
        )
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            text = "压缩中",
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.Red,
            maxLines = 1,
        )
    }
}
