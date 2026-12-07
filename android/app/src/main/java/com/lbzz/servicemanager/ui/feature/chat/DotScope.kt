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
import com.lbzz.guard.components.FathomColors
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
 * 转写中的点阵（2026-12-07 用户定：松手后不再写「正在转写…」，改成用点阵说这件事）。
 *
 * 和「在听」的 [DotWave] 刻意长得不一样，一眼就能分出现在是哪种状态：
 * - 在听：两条被声音推着走的乱波，幅度跟着音量抖；
 * - 转写：一颗接一颗的小火球从左划到右，各自走各自的弯路，划过的尘埃先像星星闪几下再掉下去；
 *   扫过的地方还留一层灰，浓淡不一，慢慢淡掉（2026-12-07 用户定）。
 *
 * 点钉在格点上不挪位，点径只跟亮度走——和在听共用同一套画法（[drawDotField]）。
 * 草稿：`/Users/mac/.opencode/plan/fangcun-meteor-draft.html`。
 */
@Composable
internal fun DotMeteor(color: Color, modifier: Modifier = Modifier) {
    val scope = remember { MeteorScope() }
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
    Canvas(modifier) { drawMeteor(scope, color, tick) }
}

/** 画一次转写点阵：格距与在听时同一套算法，保证切换时点的密度不变。 */
private fun DrawScope.drawMeteor(scope: MeteorScope, color: Color, @Suppress("UNUSED_PARAMETER") tick: Int) {
    val pitch = fitPitch(size.width, size.height, DOT_PITCH.toPx())
    if (pitch <= 0f || size.width <= 0f || size.height <= 0f) return
    val cols = (size.width / pitch).toInt().coerceAtLeast(8)
    val rows = (size.height / pitch).toInt().coerceAtLeast(3)
    scope.resize(cols, rows)
    with(scope) {
        draw(
            color = color,
            pitch = pitch,
            ashDim = FathomColors.MutedDim,
            ashBright = FathomColors.Muted,
        )
    }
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
 * 在听（[DotScope]）和转写（[MeteorScope]）共用这一套像素级的手感——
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

/** 一颗火球：自己的轨道参数 + 它撒下的尘埃。 */
private class Fireball(
    val t0: Float,
    val fly: Float,
    val y0: Float,
    val slope: Float,
    val a1: Float,
    val k1: Float,
    val p1: Float,
    val a2: Float,
    val k2: Float,
    val p2: Float,
    val head: Float,
    val tail: Float,
    val tailFall: Float,
    val wid: Float,
    /** 这颗火球留下的灰有多重：每颗不一样。 */
    val ash: Float,
) {
    val grains = ArrayList<Grain>()
}

/** 一粒尘埃：先原地闪，闪够自己的时长才往下掉。 */
private class Grain(
    val i: Float,
    val off: Float,
    val birth: Float,
    val amp: Float,
    val w: Float,
    val ph: Float,
    val tw: Float,
    val grav: Float,
    val drift: Float,
    val big: Boolean,
)

/** 草稿里的线性同余发生器：同一个种子给出同一串火球。 */
private class Lcg(seed: Int) {
    private var s = seed
    fun next(): Float {
        s = s * 1664525 + 1013904223
        return (s.toLong() and 0xFFFFFFFFL).toFloat() / 4294967296f
    }
}

/**
 * 转写中的小火球（[DotMeteor]）：没有声音进来，只有火球一颗接一颗划过点阵。
 *
 * 2026-12-07 用户定（草稿 `/Users/mac/.opencode/plan/fangcun-meteor-draft.html`）：
 * - 出发时刻、快慢、入射角、起点高度、头尾大小、撒尘疏密每颗都不一样，场上数量不固定；
 * - 轨道是带小抖动的斜线，碰到上壁或下壁就反弹，撞壁那一下头会亮开并崩出一簇碎屑；
 * - 尘埃先原地闪烁，闪完才往下掉，掉落有快有慢、横向微飘，越掉越暗。
 */
private class MeteorScope {
    var cols = 0
        private set
    var rows = 0
        private set

    /** 每点的（亮度, 新鲜度），按行优先展开，与 [DotScope] 同一套画法。 */
    private var dots = FloatArray(0)
    private var tgt = FloatArray(0)
    private var fresh = FloatArray(0)

    /** 灰层：火球扫过的地方留下一层灰，慢慢淡掉；[ashNoise] 让有的地方重、有的地方轻。 */
    private var ash = FloatArray(0)
    private var ashTgt = FloatArray(0)
    private var ashNoise = FloatArray(0)

    private var time = 0f
    private var enter = 0f
    private var nextN = 0
    private var nextT = 0f
    private val balls = ArrayList<Fireball>()

    /** 上下壁：各留出最外一行，火球不会贴到卡的边上。 */
    private val lo = 1f
    private val hi: Float get() = (rows - 2).toFloat()
    private val hh: Float get() = hi - lo

    fun resize(c: Int, r: Int) {
        if (c == cols && r == rows) return
        cols = c
        rows = r
        val n = c * r
        dots = FloatArray(n * 2)
        tgt = FloatArray(n)
        fresh = FloatArray(n)
        ash = FloatArray(n)
        ashTgt = FloatArray(n)
        // 灰的浓淡：大片起伏 + 逐点抖动，所以不是一整片均匀的灰
        val noise = FloatArray(n)
        val rnd = Lcg(c * 131 + r * 17 + 7)
        for (j in 0 until r) {
            for (i in 0 until c) {
                val k = j * c + i
                val blotch = 0.55f +
                    0.26f * sin(i * 0.21f + j * 0.13f) +
                    0.2f * sin(i * 0.07f - j * 0.31f + 1.7f)
                noise[k] = (blotch + (rnd.next() - 0.5f) * 0.36f).coerceIn(0.15f, 1f)
            }
        }
        ashNoise = noise
    }

    /** 每一帧都按真实帧间隔推进（2026-12-02 用户报「一点都不流畅」：固定步长会让 120Hz 屏只更新一半帧）。 */
    fun advance(dt: Float) {
        if (cols == 0) return
        step(dt.coerceIn(0f, 0.05f))
    }

    /** 轨道：一条带小抖动的斜线，碰到上下壁就反弹。 */
    private fun pathY(b: Fireball, i: Float): Float {
        val period = 2f * hh
        var m = (
            b.y0 + b.slope * (i - METEOR_X0) +
                b.a1 * sin(i * b.k1 + b.p1) + b.a2 * sin(i * b.k2 + b.p2) - lo
            ) % period
        if (m < 0f) m += period
        return lo + if (m <= hh) m else period - m
    }

    private fun grain(b: Fireball, r: Lcg, i: Float, off: Float, span: Float, amp: Float) {
        b.grains.add(
            Grain(
                i = i + (r.next() - 0.5f) * 0.5f,
                off = off,
                birth = b.t0 + b.fly * (i - METEOR_X0) / span + r.next() * 0.06f,
                amp = amp,
                w = 13f + r.next() * 15f,
                ph = r.next() * TAU,
                tw = METEOR_TW * (0.6f + r.next() * 1.5f),
                grav = METEOR_GRAV * (0.55f + r.next() * 0.8f),
                drift = -2.6f + r.next() * 4.2f,
                big = amp > 0.9f,
            ),
        )
    }

    /** 每颗火球一套自己的参数：入射角、高低、快慢、头尾大小、撒尘疏密都不同。 */
    private fun spawn(n: Int, t0: Float): Fireball {
        val r = Lcg(n * 7717 + 3)
        val b = Fireball(
            t0 = t0,
            fly = 0.85f + r.next() * 0.75f,
            y0 = lo + 0.5f + r.next() * (hh - 1f),
            slope = (if (r.next() < 0.5f) -1f else 1f) * (0.1f + r.next() * 0.22f),
            a1 = 0.2f + r.next() * 0.7f,
            k1 = TAU / (22f + r.next() * 60f),
            p1 = r.next() * TAU,
            a2 = 0.15f + r.next() * 0.4f,
            k2 = TAU / (11f + r.next() * 14f),
            p2 = r.next() * TAU,
            head = 0.7f + r.next() * 0.45f,
            tail = 9f + r.next() * 9f,
            tailFall = 3f + r.next() * 2.5f,
            wid = 0.55f + r.next() * 0.25f,
            ash = 0.55f + r.next() * 0.45f,
        )
        val dust = 0.35f + r.next() * 0.35f
        val dust2 = 0.1f + r.next() * 0.2f
        val span = cols + METEOR_SPAN_PAD
        var dir = 0
        for (i in -3 until cols + 3) {
            val count = (if (r.next() < dust) 1 else 0) + (if (r.next() < dust2) 1 else 0)
            for (c in 0 until count) {
                grain(
                    b, r, i.toFloat(), (r.next() - 0.5f) * 2.2f, span,
                    if (r.next() < 0.16f) 0.95f + r.next() * 0.05f else 0.5f + r.next() * 0.4f,
                )
            }
            // 撞壁：方向一变就崩出一小簇更亮的碎屑
            val d = pathY(b, i + 0.5f) - pathY(b, i - 0.5f)
            val sgn = if (d > 0.02f) 1 else if (d < -0.02f) -1 else 0
            if (sgn != 0 && dir != 0 && sgn != dir) {
                val burst = 5 + floor(r.next() * 4f).toInt()
                for (c in 0 until burst) {
                    grain(b, r, i.toFloat(), (r.next() - 0.5f) * 5f, span, 0.7f + r.next() * 0.3f)
                }
            }
            if (sgn != 0) dir = sgn
        }
        return b
    }

    private fun step(dt: Float) {
        if (dt <= 0f) return
        time += dt
        enter = smoothstep(0f, 0.3f, time)
        // 出发时刻完全随机：间隔忽长忽短，偶尔连着射两颗，场上数量不固定
        while (nextT <= time) {
            balls.add(spawn(nextN, nextT))
            val r = Lcg(nextN * 9173 + 11)
            nextT += if (r.next() < 0.25f) {
                METEOR_GAP * (0.12f + r.next() * 0.2f)
            } else {
                METEOR_GAP * (0.35f + r.next() * 1.6f)
            }
            nextN++
        }
        var keep = 0
        for (k in balls.indices) {
            val b = balls[k]
            if (time - b.t0 < b.fly * 1.3f + METEOR_TW * 2.1f + METEOR_FALL) balls[keep++] = b
        }
        while (balls.size > keep) balls.removeAt(balls.size - 1)

        val columns = cols
        val rowCount = rows
        val mid = (rowCount - 1) / 2f
        val midSafe = max(mid, 1f)
        val span = columns + METEOR_SPAN_PAD
        for (j in 0 until rowCount) {
            val edge = 1f - 0.55f * smoothstep(0.45f, 1f, abs(j - mid) / midSafe)
            for (i in 0 until columns) {
                var v = 0.045f * edge
                var fr = 0f
                var soot = 0f
                for (b in balls) {
                    val u = (time - b.t0) / b.fly
                    if (u < -0.05f || u > 1.25f) continue
                    val headX = METEOR_X0 + span * u
                    val s = headX - i
                    val lat = j - pathY(b, i.toFloat())
                    val hs = b.head
                    val d2 = s * s + lat * lat
                    val core = exp(-d2 / (2f * hs * hs))
                    v += 1.35f * core
                    // 十字星芒：横竖各一道细光
                    v += 0.7f * exp(-lat * lat / (2.6f * hs * hs)) * exp(-s * s / 0.5f)
                    v += 0.6f * exp(-s * s / (2.6f * hs * hs)) * exp(-lat * lat / 0.5f)
                    // 撞壁那一下头会亮开一点
                    val hy = pathY(b, headX)
                    val dw = min(hy - lo, hi - hy)
                    v += 0.6f * exp(-dw * dw / 1.5f) * exp(-d2 / (2f * hs * hs * 3f))
                    // 尾：贴着轨道的一条细线，越往后越暗、越细，略带抖动
                    if (s > 0f && s < b.tail) {
                        val k = s / b.tail
                        val shim = 0.86f + 0.14f * sin(s * 0.9f - time * 26f)
                        val wdt = b.wid * (1f - 0.55f * k)
                        v += 0.92f * exp(-s / b.tailFall) * (1f - k) * shim *
                            exp(-lat * lat / (2f * wdt * wdt))
                    }
                    // 灰：头扫过的地方烧得最重，尾巴那条带子也熏一层
                    val ashW = hs * 1.9f
                    var deposit = exp(-d2 / (2f * ashW * ashW))
                    if (s > 0f && s < b.tail * 1.6f) {
                        val bw = b.wid * 2.2f
                        deposit = max(deposit, 0.62f * exp(-lat * lat / (2f * bw * bw)) * (1f - s / (b.tail * 1.6f)))
                    }
                    val d = deposit * b.ash
                    if (d > soot) soot = d
                    if (core > fr) fr = core
                }
                val n = j * columns + i
                tgt[n] = min(1f, v) * edge
                fresh[n] = fr
                ashTgt[n] = soot * ashNoise[n] * edge
            }
        }

        // 尘埃：先闪，再落
        for (b in balls) {
            for (g in b.grains) {
                val a = time - g.birth
                if (a < 0f || a > g.tw + METEOR_FALL) continue
                val twinkling = a < g.tw
                val fa = if (twinkling) 0f else a - g.tw
                val v = if (twinkling) {
                    val tw1 = 0.5f + 0.5f * sin(a * g.w + g.ph)
                    val tw2 = 0.5f + 0.5f * sin(a * g.w * 2.3f + g.ph * 1.7f)
                    g.amp * (0.22f + 0.78f * tw1.pow(2.2f) * (0.6f + 0.4f * tw2)) *
                        smoothstep(0f, 0.12f, a / g.tw)
                } else {
                    // 落的时候还带一点明灭，像灰烬翻面
                    val flick = 0.8f + 0.2f * sin(fa * g.w * 1.4f + g.ph)
                    g.amp * 0.5f * flick * (1f - 0.9f * smoothstep(0f, 1f, fa / METEOR_FALL))
                }
                val gx = g.i + g.drift * fa
                val gy = pathY(b, g.i) + g.off + 0.5f * g.grav * fa * fa
                if (gy > rowCount - 0.5f) continue
                val fade = 1f - smoothstep(rowCount - 3.5f, rowCount - 0.5f, gy)
                val gi = floor(gx + 0.5f).toInt()
                val gj = floor(gy + 0.5f).toInt()
                val ex = gx - gi
                val ey = gy - gj
                put(gi, gj, v * exp(-(ex * ex + ey * ey) / (2f * 0.42f * 0.42f)) * fade)
                // 少数大颗的闪一下十字星芒
                if (g.big && twinkling && v > 0.7f) {
                    val k = (v - 0.7f) * 1.1f * 0.55f * fade
                    put(gi - 1, gj, k)
                    put(gi + 1, gj, k)
                    put(gi, gj - 1, k)
                    put(gi, gj + 1, k)
                }
            }
        }

        val rise = 1f - exp(-dt / METEOR_RISE)
        val fall = 1f - exp(-dt / METEOR_GLOW_FALL)
        val freshKeep = exp(-dt / 0.2f)
        val ashRise = 1f - exp(-dt / METEOR_ASH_RISE)
        val ashFall = 1f - exp(-dt / METEOR_ASH_FALL)
        for (n in 0 until columns * rowCount) {
            val tg = tgt[n]
            val c = dots[n * 2]
            dots[n * 2] = c + (tg - c) * (if (tg > c) rise else fall)
            val f = dots[n * 2 + 1] * freshKeep
            dots[n * 2 + 1] = if (fresh[n] > f) fresh[n] else f
            // 灰：熏上去慢慢显出来（淡入），火球过去后拖一阵才散（淡出）
            val at = ashTgt[n]
            val a = ash[n]
            ash[n] = a + (at - a) * (if (at > a) ashRise else ashFall)
        }
    }

    private fun put(i: Int, j: Int, v: Float) {
        if (i < 0 || i >= cols || j < 0 || j >= rows) return
        val n = j * cols + i
        val t = tgt[n] + v
        tgt[n] = if (t > 1f) 1f else t
        if (v > fresh[n]) fresh[n] = v
    }

    fun DrawScope.draw(color: Color, pitch: Float, ashDim: Color, ashBright: Color) {
        if (cols == 0) return
        drawAsh(ash, ashDim, ashBright, pitch)
        drawDotField(
            cols = cols,
            rows = rows,
            dots = dots,
            pitch = pitch,
            color = color,
            presence = 0.55f + 0.45f * enter,
            glow = 0f,
            grow = METEOR_GROW,
        )
    }

    /**
     * 灰层：火球扫过的地方留下一层灰点，钉在同一个格点上。
     *
     * 浓的地方往 [ashBright] 靠、淡的地方停在 [ashDim]，再加一层很淡的外扩，
     * 所以看上去是一片有轻有重的灰，不是一整块同色的底。
     */
    private fun DrawScope.drawAsh(ash: FloatArray, ashDim: Color, ashBright: Color, pitch: Float) {
        val columns = cols
        val rowCount = rows
        val ox = (columns - 1) / 2f
        val oy = (rowCount - 1) / 2f
        for (j in 0 until rowCount) {
            for (i in 0 until columns) {
                val a = ash[j * columns + i]
                if (a < 0.02f) continue
                val cx = center.x + (i - ox) * pitch
                val cy = center.y + (j - oy) * pitch
                val col = lerp(ashDim, ashBright, a)
                val r = (0.25f + 0.17f * a.pow(0.6f)) * pitch
                drawCircle(col.copy(alpha = 0.1f * a), r * 2.1f, Offset(cx, cy))
                drawCircle(col.copy(alpha = (0.16f + 0.5f * a) * enter), r, Offset(cx, cy))
            }
        }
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

/** 转写小火球：两颗出发的平均间隔（秒），实际忽长忽短。 */
private const val METEOR_GAP = 1.0f

/** 尘埃原地闪烁的基准时长（秒），每粒 0.6～2.1 倍，落下的先后就错开。 */
private const val METEOR_TW = 0.5f

/** 尘埃闪完后的下落时长（秒）。 */
private const val METEOR_FALL = 0.7f

/** 下落加速度（格/秒²），每粒 0.55～1.35 倍：轻重不一，掉得快的慢的都有。 */
private const val METEOR_GRAV = 20f

/** 轨道横向跨度比点阵多出的格数：火球从左侧屏外进、右侧屏外出。 */
private const val METEOR_SPAN_PAD = 14f

/** 轨道起点（列，格）：负数表示在屏外。 */
private const val METEOR_X0 = -7f

/** 亮度上升 / 下降的时间常数（秒）：亮得快、灭得稍慢，像荧光余辉。 */
private const val METEOR_RISE = 0.03f
private const val METEOR_GLOW_FALL = 0.06f

/** 点被火球扫亮时额外放大的比例：与在听同一套点径，只多一层体积感。 */
private const val METEOR_GROW = 0.2f

/** 灰层：熏上去多久显出来（秒，2026-12-07 用户定「要有淡入淡出」）。 */
private const val METEOR_ASH_RISE = 0.12f

/** 灰层：火球过去后拖多久才散干净（秒）。 */
private const val METEOR_ASH_FALL = 0.9f

private fun smoothstep(a: Float, b: Float, x: Float): Float {
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
