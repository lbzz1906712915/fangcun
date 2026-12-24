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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.WorkingOrb
import com.lbzz.guard.components.WorkingOrbView
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val HOLD_COMPACT_MS = 300L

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
    DisposableEffect(view) {
        val sensorManager = view.context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val accel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rawX = event.values[0]
                val rawY = event.values[1]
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
            phase.floatValue += dt * (2.4f + slosh * 1.2f)
            velX.floatValue += ((targetX.floatValue - curX.floatValue) * 95f -
                velX.floatValue * 7.5f) * dt
            velY.floatValue += ((targetY.floatValue - curY.floatValue) * 95f -
                velY.floatValue * 7.5f) * dt
            curX.floatValue += velX.floatValue * dt
            curY.floatValue += velY.floatValue * dt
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
        Canvas(Modifier.matchParentSize()) {
            val stroke = 1.dp.toPx()
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val inner = radius - stroke / 2f
            drawCircle(color = FathomColors.Panel, radius = inner)
            if (level > 0f) {
                val circle = Path().apply {
                    addOval(
                        Rect(
                            center.x - inner,
                            center.y - inner,
                            center.x + inner,
                            center.y + inner,
                        ),
                    )
                }
                val norm = hypot(curX.floatValue, curY.floatValue)
                val dx = if (norm < 0.001f) 0f else curX.floatValue / norm
                val dy = if (norm < 0.001f) 1f else curY.floatValue / norm
                val tx = -dy
                val ty = dx
                val offset = surfaceOffset(level, inner)
                val slosh = hypot(velX.floatValue, velY.floatValue)
                val waveAmp = (0.5.dp.toPx() + slosh * 0.35.dp.toPx())
                    .coerceAtMost(1.8.dp.toPx())
                val p = phase.floatValue
                val reach = inner * 1.8f
                val step = 1.dp.toPx()
                val wave = Path()
                var u = -reach
                var first = true
                while (u <= reach) {
                    val along = offset +
                        waveAmp * sin(p + u / inner * 2.4f) +
                        waveAmp * 0.35f * sin(p * 0.7f + u / inner * 4.4f)
                    val px = center.x + dx * along + tx * u
                    val py = center.y + dy * along + ty * u
                    if (first) {
                        wave.moveTo(px, py)
                        first = false
                    } else {
                        wave.lineTo(px, py)
                    }
                    u += step
                }
                clipPath(circle) {
                    val deep = inner * 3f
                    val fill = Path().apply {
                        addPath(wave)
                        lineTo(
                            center.x + dx * (offset + deep) + tx * reach,
                            center.y + dy * (offset + deep) + ty * reach,
                        )
                        lineTo(
                            center.x + dx * (offset + deep) - tx * reach,
                            center.y + dy * (offset + deep) - ty * reach,
                        )
                        close()
                    }
                    drawPath(fill, color = fillColor.copy(alpha = 0.34f))
                    if (level < 1f) {
                        drawPath(
                            path = wave,
                            color = fillColor.copy(alpha = 0.85f),
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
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
