package com.lbzz.servicemanager.ui.feature.chat

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 语音输入的点阵波形（2026-12-02 用户定，照 OpenCode 语音输入那条 "dot scope"）。
 *
 * OpenCode 那套不是「一排柱子按音量长高」，而是一块**点阵屏**：
 * 1. 先是满屏固定间距的点，压暗着常亮（安静时也看得出这块在监听）；
 * 2. 两条互相镜像的迹线（braid）在点阵上扫，迹线是被声音驱动的一串正弦；
 * 3. 点被迹线扫到就亮，亮度按「荧光余辉」衰减（head 快、tail 慢），于是拖出尾迹；
 * 4. 点越亮，半径越大、颜色越往白芯偏，所以亮处是一团带光晕的点，不是一根线。
 *
 * 数值照 OpenCode 的 `dot-scope.ts` 搬过来：音量包络、双迹线相位、四路空间谐波、
 * 呼吸基线、余辉系数。区别只在于我们把它铺满整张输入卡，并按卡高换算出格数。
 *
 * 为什么不直接搬 240Hz：手机上按帧驱动（约 60），仿真步长仍固定 1/60 秒，
 * 这样 `past()` 取历史时按帧下标算，行为稳定、不会因为掉帧把波形拉花。
 */
@Composable
internal fun DotWave(level: Float, color: Color, modifier: Modifier = Modifier) {
    val scope = remember { DotScope() }
    val latest by rememberUpdatedState(level.coerceIn(0f, 1f))
    // 每帧 +1：让 Canvas 跟着重画，仿真本身不在组合里跑
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (last == 0L) {
                last = now
                continue
            }
            scope.advance((now - last) / 1_000_000_000f, latest)
            last = now
            frame++
        }
    }
    // 读一下，订阅帧计数
    val tick = frame
    Canvas(modifier) { drawDotScope(scope, color, tick) }
}

/** 画一次点阵：格距按 dp 固定，整块区域铺满点，再逐点按亮度给半径与透明度。 */
private fun DrawScope.drawDotScope(scope: DotScope, color: Color, @Suppress("UNUSED_PARAMETER") tick: Int) {
    // 点距固定 4dp：不论卡多高多宽，点的大小都一样，铺出来才像一块点阵屏。
    // 宽屏（平板）例外：卡宽是手机的两三倍，只按 2.6dp 排会排出七八千个点，
    // 所以点太多时把格距整体放大一档，宁可点大一点也要铺满整张卡
    // （2026-12-02 用户报：平板下点阵只占中间一小段，两侧是空的）。
    // 波的横向长度不跟卡宽走（见 [REFERENCE_SPAN]）：平板宽出来的部分接着往后排同样的波，
    // 不是把一条波横着拉扁——2026-12-05 用户报「平板点阵被拉伸、太扭曲」就是按整幅宽度归一造成的。
    val pitch = fitPitch(size.width, size.height, DOT_PITCH.toPx())
    if (pitch <= 0f || size.width <= 0f || size.height <= 0f) return
    val cols = (size.width / pitch).toInt().coerceAtLeast(8)
    val rows = (size.height / pitch).toInt().coerceAtLeast(3)
    scope.resize(cols, rows, REFERENCE_SPAN.toPx() / pitch)
    with(scope) { draw(color, pitch) }
}

/**
 * 转写中的点阵（2026-12-02 用户定：松手后不再写「正在转写…」，改成用点阵说这件事）。
 *
 * 和「在听」的 [DotWave] 刻意长得不一样，一眼就能分出现在是哪种状态：
 * - 在听：两条被声音推着走的乱波，幅度跟着音量抖；
 * - 转写：**一团圆光扫过**，扫过的位置冒小星星，像机器在逐段解码刚录的音频。
 * 没有声音也不假装在听——就是"机器正在读你刚说的话"。
 *
 * 2026-12-04 用户定：原来的匀速扫 + 9Hz 整组闪点是「一跳一跳的进度光」，不够流畅。
 * 现在改成圆团缓入缓出、尾部淡出，星星各闪各的、只长在光团身后一条带子里。
 */
@Composable
internal fun DotScan(color: Color, modifier: Modifier = Modifier) {
    val scope = remember { ScanScope() }
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (last == 0L) {
                last = now
                continue
            }
            scope.advance((now - last) / 1_000_000_000f)
            last = now
            frame++
        }
    }
    val tick = frame
    Canvas(modifier) { drawDotScan(scope, color, tick) }
}

/** 画一次转写点阵：格距与在听时同一套算法，保证切换时点的密度不变。 */
private fun DrawScope.drawDotScan(scope: ScanScope, color: Color, @Suppress("UNUSED_PARAMETER") tick: Int) {
    val pitch = fitPitch(size.width, size.height, DOT_PITCH.toPx())
    if (pitch <= 0f || size.width <= 0f || size.height <= 0f) return
    val cols = (size.width / pitch).toInt().coerceAtLeast(8)
    val rows = (size.height / pitch).toInt().coerceAtLeast(3)
    scope.resize(cols, rows)
    with(scope) { draw(color, pitch) }
}


/**
 * 按区域宽度决定格距：点总数超过 [MAX_DOTS] 就把格距放大，
 * 保证整张卡从左边到右边都排满点，而不是被列数上限截成中间一段。
 */
private fun fitPitch(width: Float, height: Float, preferred: Float): Float {
    if (preferred <= 0f) return 0f
    val dots = (width / preferred) * (height / preferred)
    if (dots <= MAX_DOTS) return preferred
    return sqrt(width * height / MAX_DOTS)
}

/**
 * 点阵的仿真状态机（OpenCode `Scope` 的 Kotlin 版）。
 *
 * 只在 [cols] 变化时重建数组；其余时间原地改，避免每帧分配。
 */
private class DotScope {
    var cols = 0
        private set
    var rows = 0
        private set

    /** 每点的（亮度, 新鲜度），按行优先展开。 */
    private var dots = FloatArray(0)
    private val head = arrayOf(FloatArray(0), FloatArray(0))
    private val tail = arrayOf(FloatArray(0), FloatArray(0))
    private val ys = arrayOf(FloatArray(0), FloatArray(0))
    private val bright = arrayOf(FloatArray(0), FloatArray(0))

    private val voices = arrayOf(Voice(), Voice())
    private val traces = arrayOf(
        Trace(floatArrayOf(0.1f, 1.7f, 3.3f, 4.6f)),
        Trace(floatArrayOf(2.4f, 0.6f, 5.1f, 1.9f)),
    )

    private var pending = 0f
    private var elapsed = 0f
    private var carrier = 0f
    private var time = 0f
    private var glow = 0f
    /**
     * 一条波横跨多少格（不是卡宽）：波形按这个尺度归一，宽屏就多排几段同样的波。
     * 按卡宽归一时，平板会把同一条波横向拉扁（2026-12-05 用户报）。
     */
    private var span = 1f
    // 一开场的「展开」：从中间亮起来，0.4 秒铺满
    private var enter = 0f

    fun resize(c: Int, r: Int, spanCells: Float) {
        span = max(spanCells, 1f)
        if (c == cols && r == rows) return
        cols = c
        rows = r
        val n = c * r
        dots = FloatArray(n * 2)
        head[0] = FloatArray(n); head[1] = FloatArray(n)
        tail[0] = FloatArray(n); tail[1] = FloatArray(n)
        val samples = (c - 1) * SUB + 1
        ys[0] = FloatArray(samples); ys[1] = FloatArray(samples)
        bright[0] = FloatArray(samples); bright[1] = FloatArray(samples)
    }

    fun advance(dt: Float, raw: Float) {
        if (cols == 0) return
        pending += dt.coerceIn(0f, 0.05f)
        // 固定步长：历史缓冲按帧下标取，掉帧时也不会把波形取错位
        while (pending >= STEP) {
            pending -= STEP
            step(raw)
        }
    }

    private fun step(raw: Float) {
        // 手机麦克风出来的 RMS 正常说话只有三成左右，直接喂进去振幅永远很小：
        // 先抬到接近满幅，波形才撑得开（2026-12-02 用户定位「只在中间一条线」）
        val drive = (raw * WAVE_GAIN).coerceIn(0f, 1f)
        voices[0].step(drive, STEP)
        voices[1].step(drive * 0.85f, STEP)
        traces[0].tick(voices[0], STEP)
        traces[1].tick(voices[1], STEP)
        glow = (traces[0].glow + traces[1].glow) / 2f
        time += STEP
        elapsed += STEP
        enter = smoothstep(0f, 0.4f, elapsed)
        val breath = 0.5f + 0.5f * sin(time * TAU / BREATH_PERIOD)
        // 基线：安静时也有一条很浅的波纹在呼吸，一出声就被撑开
        rest = (0.55f + 0.35f * breath) * (0.4f + 0.6f) * enter
        val energy = max(voices[0].energy, voices[1].energy)
        carrier = (carrier + STEP * TAU * (0.14f + 0.22f * energy)) % TAU
        beam()
    }

    private var rest = 0f

    /**
     * 把两条迹线打进点阵并让余辉衰减（OpenCode `Scope.beam` 的移植）。
     *
     * 每条迹线先按列采样出 y（行单位），再对每个点找它离迹线折线的最近距离：
     * 距离越近越亮；同时把上一帧的 head/tail 乘衰减系数留下，就是荧光拖尾。
     */
    private fun beam() {
        val columns = cols
        val rowCount = rows
        val samples = (columns - 1) * SUB + 1
        val mid = (rowCount - 1) / 2f
        val half = mid - 0.55f
        val halfCols = (columns - 1) / 2f
        // 波长按参考跨度归一，不按卡宽：宽屏多排几段同样的波，不是把一条波横着拉扁
        //（2026-12-05 用户报「平板点阵被拉伸」就是这里按整幅宽度归一造成的）。
        val spanCols = max(span, 1f)

        for (k in 0..1) {
            val trace = traces[k]
            val sign = if (k == 0) 1f else -1f
            val ysK = ys[k]
            val br = bright[k]
            for (s in 0 until samples) {
                // 列坐标（单位：格）
                val x = s.toFloat() / SUB - halfCols
                val own = abs(x)
                val xn = (x + halfCols) / spanCols
                // 两端收边：靠近卡边时高度自己收回去，不硬生生被裁断
                val ends = min(
                    smoothstep(1.2f, 9f, x + halfCols),
                    smoothstep(1.2f, 9f, halfCols - x),
                )
                val reach = 1f - 0.8f * smoothstep(halfCols * 0.25f, halfCols, own)
                val delay = own / HISTORY_SPEED
                val a = trace.past(delay, 0)
                var spread = 0f
                for (c in 0..3) spread += trace.past(delay, 1 + c) * sin(TAU * SPATIAL[c] * xn - trace.phases[c])
                val helix = (rest + half * 0.55f * a * reach) * sin(TAU * HELIX_CYCLES * xn - carrier)
                // 抬过振幅后不再额外压缩：卡只有一行高，但点阵密（2.6dp 一格）时
                // 中间几行留给波动、上下两行留给常亮底点，正好是一块屏的样子
                val y = half * tanh((helix + half * 0.7f * spread * reach) / half) * ends * enter
                ysK[s] = mid - sign * y
                val spatial = (0.3f + 0.7f * min(a * 1.8f, 1f)) * (0.45f + 0.55f * ends)
                br[s] = spatial
            }
            // 坡度越大越暗：横着走的顶点比斜着扫过的地方亮，看着像光打在曲面上
            for (s in 0 until samples) {
                val slope = ((ysK[min(s + 1, samples - 1)] - ysK[max(s - 1, 0)]) * SUB) / 2f
                br[s] *= 1f - 0.55f + 0.55f / sqrt(1f + 0.22f * slope * slope)
            }
        }

        val headKeep = exp(-STEP / PHOSPHOR_HEAD)
        val tailKeep = exp(-STEP / PHOSPHOR)
        val dx = 1f / SUB
        val lit = FloatArray(2)
        for (i in 0 until columns) {
            val s0 = max(i - 3, 0) * SUB
            val s1 = min((i + 3) * SUB, samples - 1)
            for (j in 0 until rowCount) {
                val n = j * columns + i
                var now = 0f
                var total = 0f
                for (k in 0..1) {
                    val ysK = ys[k]
                    var best = Float.MAX_VALUE
                    var nearest = i * SUB
                    for (s in s0 until s1) {
                        val ay = ysK[s]
                        val dy = ysK[s + 1] - ay
                        val px = i - s * dx
                        val py = j - ay
                        val t = ((px * dx + py * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1f)
                        val ex = px - t * dx
                        val ey = py - t * dy
                        val d2 = ex * ex + ey * ey
                        if (d2 < best) {
                            best = d2
                            nearest = s
                        }
                    }
                    val b = bright[k][nearest]
                    val onBeam = exp(-best / 0.25f)
                    val instant = min(onBeam + 0.5f * exp(-sqrt(best) / 0.8f), 1.2f) * b
                    val core = onBeam * b
                    val h = max(head[k][n] * headKeep, core)
                    head[k][n] = h
                    val t = max(tail[k][n] * tailKeep, core)
                    tail[k][n] = t
                    val light = max(instant, max(h, 0.55f * t))
                    lit[k] = light
                    now += instant
                    total += light
                }
                val power = 1f - (1f - min(lit[0], 1f)) * (1f - min(lit[1], 1f))
                dots[n * 2] = power.coerceIn(0f, 1f)
                dots[n * 2 + 1] = min(now / max(total, 1e-4f), 1f)
            }
        }
    }

    /** 逐点点亮：常亮的底光 + 被迹线扫到的亮度；亮处半径更大、颜色更白。 */
    fun DrawScope.draw(color: Color, pitch: Float) {
        if (cols == 0) return
        drawDotField(
            cols = cols,
            rows = rows,
            dots = dots,
            pitch = pitch,
            color = color,
            presence = 0.5f + 0.5f * enter,
            glow = glow,
        )
    }
}

/**
 * 画一遍点阵屏：底光 + 每点的亮度（数组里每点两个浮点：亮度、新鲜度）。
 *
 * 在听（[DotScope]）和转写（[ScanScope]）共用这一套像素级的手感——
 * 点大小、白芯、上下边渐暗都一样，只有「哪里亮」的算法不同，切换时才像同一块屏。
 */
private fun DrawScope.drawDotField(
    cols: Int,
    rows: Int,
    dots: FloatArray,
    pitch: Float,
    color: Color,
    presence: Float,
    glow: Float,
    glowCenter: Offset = center,
    grow: Float = 0f,
) {
    if (cols == 0 || rows == 0) return
    // 亮芯色：深色主题往白偏（发光），浅色主题就保持正文墨色不再提亮——
    // 一律往白偏会在浅底上把每个亮点的中心挖成一个白色空心点（2026-12-05 用户报）。
    val coreTint = if (color.luminance() > 0.5f) Color.White else color
    val ox = (cols - 1) / 2f
    val oy = (rows - 1) / 2f
    val halfH = (rows - 1) * pitch / 2f
    // 光晕：亮起来时中心透出一团很淡的光
    if (glow > 0.01f) {
        val reach = (34f + 20f * glow) * pitch / 2.6f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = 0.16f * min(glow, 1f)), Color.Transparent),
                center = glowCenter,
                radius = reach,
            ),
            radius = reach,
            center = glowCenter,
        )
    }
    for (j in 0 until rows) {
        for (i in 0 until cols) {
            // 点坐标以区域中心为原点（左右对称、上下居中），
            // 画布原点却在左上角，必须补上半个宽高，否则一半的点画到画布外
            val cx = center.x + (i - ox) * pitch
            val cy = center.y + (j - oy) * pitch
            val n = j * cols + i
            val power = max(dots[n * 2], 1e-5f)
            val fresh = dots[n * 2 + 1]
            // 越靠上下边越暗：点阵像一块发光的胶囊，不是一块方板
            val row = abs((j - oy) * pitch) / max(halfH, 1f)
            val floorAlpha = 0.25f * (1f - 0.4f * smoothstep(0.35f, 0.95f, row)) * presence
            val alpha = floorAlpha + (1f - floorAlpha) * power.pow(0.9f * (1.4f - 0.4f * fresh))
            // 半径分两段：原来那段「一亮就略胀」不动（在听已认可），
            // 转写再叠一层 grow：被光团扫到时明显撑大、外圈也扩开，光在动才有体积感
            val bulge = smoothstep(0.02f, 0.55f, power)
            val baseR = (0.25f + 0.17f * power.pow(0.6f)) *
                (1f + (0.82f + 0.18f * fresh - 1f) * smoothstep(0.03f, 0.2f, power))
            val dotR = baseR * (1f + grow * bulge + grow * 0.6f * fresh * bulge) * pitch
            val coreT = (power * power * 1.1f).coerceIn(0f, 0.9f) * (0.3f + 0.7f * fresh)
            val col = lerp(color, coreTint, coreT)
            // 只让亮的地方留一点外扩，暗点不要糊成一片
            if (power > 0.05f) {
                drawCircle(
                    col.copy(alpha = (0.132f + 0.008f * grow) * power * power),
                    dotR * (2f + 2.4f * grow * bulge),
                    Offset(cx, cy),
                )
            }
            drawCircle(col.copy(alpha = alpha.coerceIn(0f, 1f)), dotR, Offset(cx, cy))
        }
    }
}

/**
 * 转写扫描的仿真（[DotScan]）：没有声音进来，只推进一团扫过点阵的光。
 *
 * 2026-12-04 用户定（草稿 `/Users/mac/AI/.tmp/fangcun-voice-dot-draft.html`）：
 * - 光团是椭圆高斯，横竖同一尺度，圆润、边界柔和，不再是细月牙；
 * - 缓入缓出，走到尾部整道光淡出，再从左侧淡入，取代原来 1.4 秒匀速后的硬切重启；
 * - 星星各点各有频率、相位、余辉，只长在光团身后一条带子里，越往尾越暗，
 *   取代原来 9Hz 整组同时明灭——那看着是一跳一跳的进度光。
 */
private class ScanScope {
    var cols = 0
        private set
    var rows = 0
        private set

    /** 每点的（亮度, 新鲜度），按行优先展开，与 [DotScope] 同一套画法。 */
    private var dots = FloatArray(0)

    /** 每点三个随机量：成不成星、闪烁频率、相位，另有余辉倍率与亮度上限。 */
    private var starPick = FloatArray(0)
    private var starFreq = FloatArray(0)
    private var starPhase = FloatArray(0)
    private var lifeK = FloatArray(0)
    private var amp = FloatArray(0)

    private var time = 0f
    private var enter = 0f

    fun resize(c: Int, r: Int) {
        if (c == cols && r == rows) return
        cols = c
        rows = r
        val n = c * r
        dots = FloatArray(n * 2)
        starPick = FloatArray(n)
        starFreq = FloatArray(n)
        starPhase = FloatArray(n)
        lifeK = FloatArray(n)
        amp = FloatArray(n)
        val random = java.util.Random(20261204L)
        for (i in 0 until n) {
            starPick[i] = random.nextFloat()
            starFreq[i] = 0.45f + 0.9f * random.nextFloat()
            starPhase[i] = random.nextFloat()
            lifeK[i] = 0.65f + 0.7f * random.nextFloat()
            amp[i] = 0.55f + 0.45f * random.nextFloat()
        }
    }

    /**
     * 每一帧都推进（2026-12-02 用户报「一点都不流畅」）：
     * 120Hz 屏上按固定 1/60 步进会让画面只更新一半帧，看着就是一跳一跳的；
     * 这里改成拿真实帧间隔直接积分，屏幕多少帧就更新多少帧。
     */
    fun advance(dt: Float) {
        if (cols == 0) return
        step(dt.coerceIn(0f, 0.05f))
    }

    private fun step(dt: Float) {
        if (dt <= 0f) return
        time += dt
        // 一进来先淡入，别让光团凭空砸在屏上
        enter = smoothstep(0f, 0.3f, time)
        val ph = (time % SCAN_PERIOD) / SCAN_PERIOD
        // 中段快、两端慢：一路摸着走，不是匀速传送带
        val eased = 0.5f * ph + 0.5f * smoothstep(0f, 1f, ph)
        val headNorm = -0.02f + 1.04f * eased
        // 尾部整道光淡出再从左边淡入，接缝处没有亮度突变
        val gain = smoothstep(0f, 0.1f, ph) * (1f - smoothstep(0.88f, 1f, ph))

        val span = (cols - 1).coerceAtLeast(1).toFloat()
        val head = headNorm * span
        // 光团半径横竖同一个尺度，铺在点阵上才是一团圆的光；至少 2 格，
        // 否则点阵离散会让光团碎成几个亮点
        val sigma = max(rows * 0.30f, 2f)
        val tailSpan = max(span * 0.05f, 2.5f)
        // 星星只长在光团身后这一条带子里：跟着光走，越往尾越暗
        val starBand = span * 0.26f
        val oy = (rows - 1) / 2f
        val speed = time * SCAN_SPARK_SPEED * TAU
        for (j in 0 until rows) {
            val dy = (j - oy) / sigma
            val gy = exp(-0.5f * dy * dy)
            for (i in 0 until cols) {
                val d = i - head
                val n = j * cols + i
                // 椭圆高斯 + 外圈柔光：有体积感，边界不硬
                val core = gy * exp(-0.5f * (d / sigma) * (d / sigma)) * gain
                val halo = gy * exp(-abs(d) / (sigma * 2.2f)) * 0.38f * gain
                val tail = if (d < 0f) gy * exp(d / tailSpan) * 0.3f * gain else 0f

                // 星星：sin 取 6 次方，亮一下很快就安静；频率、相位、余辉各不相同，
                // 所以是稀稀拉拉各处闪，不是一批点同时明灭
                val gate = if (d < 0f) exp(d / starBand) * gy else 0f
                val star = if (gate > 0.01f && starPick[n] < SCAN_SPARK_DENSITY) {
                    val s = 0.5f + 0.5f * sin(speed * starFreq[n] + starPhase[n] * TAU)
                    val b = s * s * s
                    b * b * gate * 0.95f * amp[n]
                } else {
                    0f
                }

                val inst = min(core + halo + tail + star, 1f)
                val keep = exp(-dt / (SCAN_PHOSPHOR * lifeK[n]))
                dots[n * 2] = max(dots[n * 2] * keep, inst)
                dots[n * 2 + 1] = max(dots[n * 2 + 1] * keep, max(core, star))
            }
        }
    }

    fun DrawScope.draw(color: Color, pitch: Float) {
        if (cols == 0) return
        drawDotField(
            cols = cols,
            rows = rows,
            dots = dots,
            pitch = pitch,
            color = color,
            presence = 0.55f + 0.45f * enter,
            glow = 0f,
            grow = SCAN_GROW,
        )
    }
}

/** 单声道包络（OpenCode `Voice`）：电平跟随 + 能量蓄积 + 低频起音。 */
private class Voice {
    var level = 0f
    private var reservoir = 0f
    var energy = 0f
    var kick = 0f
    private var kickV = 0f
    var band = 0f

    fun step(raw: Float, h: Float) {
        val previous = level
        level += (raw - level) * (1f - exp(-h / if (raw > level) 0.035f else 0.095f))
        val rise = max((level - previous) / h, 0f)
        reservoir += (1.75f * level * level - reservoir / 1.8f) * h
        energy = 1f - exp(-reservoir * 1.45f)
        val w = TAU * 1.3f
        kickV += (-w * w * kick - 2f * 0.22f * w * kickV + 15f * rise + 2.2f * level) * h
        kick += kickV * h
        band += (raw - band) * (1f - exp(-h / if (raw > band) 0.025f else 0.14f))
    }
}

/** 一条迹线（OpenCode `Trace`）：包络、振幅弹簧、四路谐波相位、按时间取的历史。 */
private class Trace(val phases: FloatArray) {
    private var envelope = 0f
    private var amplitude = 0f
    private var amplitudeV = 0f
    private var glowFast = 0f
    private var glowSpring = 0f
    private var glowSpringV = 0f
    private var glowSlow = 0f
    var glow = 0f
    private val history = FloatArray(HISTORY * 5)
    private var head = 0

    fun tick(voice: Voice, h: Float) {
        val follow = { v: Float, target: Float, rise: Float, fall: Float ->
            v + (target - v) * (1f - exp(-h / if (target > v) rise else fall))
        }
        envelope = follow(envelope, voice.level, 0.022f, RELEASE)
        val w = TAU * RESPONSE
        amplitudeV += (-w * w * (amplitude - envelope) - 2f * 0.52f * w * amplitudeV) * h
        amplitude += amplitudeV * h
        glowFast = follow(glowFast, voice.level, 0.045f, 0.13f)
        val gw = TAU * 3.6f
        glowSpringV += (-gw * gw * (glowSpring - glowFast) - 2f * 0.5f * gw * glowSpringV) * h
        glowSpring += glowSpringV * h
        glowSlow = follow(glowSlow, voice.level, 0.15f, 0.7f)
        val swell = 0.8f * max(glowSpring - 0.25f, 0f) + 0.04f * max(voice.kick, -0.5f)
        glow = min(max(swell, 0f) + 0.42f * glowSlow + 0.2f * voice.energy, 1.15f)
        val go = 0.6f + 1.1f * min(envelope * 1.6f, 1f)
        for (i in 0..3) phases[i] = (phases[i] + h * TAU * SPEEDS[i] * go) % TAU
        val emphasis = 0.35f + 0.65f * min(voice.band / (voice.band + 0.06f), 2f)
        val off = head * 5
        val amp = max(amplitude, 0f)
        history[off] = amp
        for (c in 0..3) history[off + 1 + c] = amp * BASE[c] * emphasis
        head = (head + 1) % HISTORY
    }

    /** 按读取延迟（秒）取历史：越往两侧越延时，波形于是从中间往两边蔓延。 */
    fun past(delay: Float, channel: Int): Float {
        val d = min(delay / STEP, (HISTORY - 2).toFloat())
        val i = floor(d).toInt()
        val k = d - i
        val a = (head + 2 * HISTORY - 1 - i) % HISTORY
        val b = (a + HISTORY - 1) % HISTORY
        return history[a * 5 + channel] * (1f - k) + history[b * 5 + channel] * k
    }
}

/** 点距 2.6dp：一行高的卡也能排十几行、一百多列，密到看得出是「一块点阵屏」。 */
private val DOT_PITCH = 2.6.dp

/**
 * 一条波形横跨多宽（dp）：按手机输入卡的内容宽度定，不跟卡的实时宽度走。
 *
 * 卡比这更宽（平板、横屏）时，宽出来的部分接着往后排同样的波，波长不变；
 * 否则同一条波会被横向拉扁，看着扭曲（2026-12-05 用户报）。
 */
private val REFERENCE_SPAN = 320.dp

/** 一块卡上最多铺这么多点：超过就放大格距，宽屏才铺得满又不至于拖垮帧率。 */
private const val MAX_DOTS = 7000f

/** 音量放大：麦克风正常说话只到 0.3 左右，乘 2.4 才推得满振幅。 */
private const val WAVE_GAIN = 2.4f
private const val STEP = 1f / 60f
private const val HISTORY = 512
private const val SUB = 3
private const val TAU = (PI * 2).toFloat()
private val SPEEDS = floatArrayOf(0.8f, 1.25f, 1.85f, 2.6f)
private val BASE = floatArrayOf(0.55f, 0.42f, 0.3f, 0.2f)
private val SPATIAL = floatArrayOf(1.4f, 2.4f, 3.8f, 5.6f)
private const val HELIX_CYCLES = 1.6f
private const val RESPONSE = 6.5f
private const val RELEASE = 0.15f
private const val PHOSPHOR = 0.6f
private const val PHOSPHOR_HEAD = 0.15f
private const val BREATH_PERIOD = 5.5f

/** 历史波的读取速度（格/秒）：越大，同一个尾迹越短、跟着声音越紧。 */
private const val HISTORY_SPEED = 58f

/** 转写扫描：一趟走完的时间（2026-12-04 用户定 2 秒）。 */
private const val SCAN_PERIOD = 2.0f

/** 扫过之后每点余辉的衰减时间（秒）：用户定 0.8 秒，星星灭得慢一点。 */
private const val SCAN_PHOSPHOR = 0.8f

/** 星星密度：约 7.5% 的点会闪（2026-12-04 用户定）。 */
private const val SCAN_SPARK_DENSITY = 0.075f

/** 星星闪烁速度倍率：0.9 倍时一颗星约一盏茶的功夫亮一次，太慢像卡住。 */
private const val SCAN_SPARK_SPEED = 0.9f

/** 点被光扫亮时额外放大的比例：0 回到只变色不胀大（2026-12-04 用户定 0.2）。 */
private const val SCAN_GROW = 0.2f

private fun smoothstep(a: Float, b: Float, x: Float): Float {
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
