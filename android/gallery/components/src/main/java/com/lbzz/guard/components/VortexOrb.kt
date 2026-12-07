package com.lbzz.guard.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 「漩涡」点阵加载球——切换会话时摆在消息区正中，加载中一直转，加载完成才收场。
 *
 * 画在 [SurfaceView] 上、由自己的渲染线程出帧：主线程被首屏取数、整页历史排版卡住时，
 * 它照样在转（普通 View 靠主线程 invalidate，一卡就成了一颗静止的球）。
 *
 * 视觉口径（2026-12-07 用户定，草稿 `/Users/mac/.opencode/plan/fangcun-orb-draft.html`）：
 * - 格距、点径、亮芯与语音输入那块点阵同一套（2.6dp 一格，点径只跟亮度走）；
 * - 三条对数螺线旋臂往里卷，越靠中心缠得越紧；旋臂自己忽快忽慢地拧；
 * - 臂上有一段段亮段往里走，水纹一圈圈往中心推，中心跟着节奏一亮一灭；
 * - 臂上甩下、中心溅出的水珠先原地闪几下再掉下去；
 * - 出场从中心铺开；加载完成整个场往中心收，收成中心一点后淡掉。
 *
 * 退场只由 [setLoading] false 触发一次，播完停帧并回调 [onGone]。
 */
class VortexOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : SurfaceView(context, attrs, defStyleAttr), SurfaceHolder.Callback {

    private enum class Phase { Enter, Hold, Suck, Fade, Done }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    // 场参数：渲染线程在 lock 里推进，主线程只通过 setLoading 改 loading
    private var phase = Phase.Enter
    private var phaseT = 0f
    private var t = 0f
    private var snap = true
    private var scale = 1f
    private var alpha = 1f
    private var collapse = 0f

    @Volatile private var loading = true
    @Volatile private var dark = FathomThemeState.dark
    @Volatile private var running = false
    private var thread: Thread? = null
    private var surfW = 0
    private var surfH = 0

    /** 退场播完回调一次（在主线程）：调用方据此把球撤掉。 */
    var onGone: (() -> Unit)? = null

    /** 退场收成中心一点、开始淡掉那一刻回调（在主线程）：调用方可以在这时让内容露脸。 */
    var onCollapsed: (() -> Unit)? = null

    // 点阵（按尺寸重建；只有渲染线程碰）
    private var cells = 0
    private var pitch = 1f
    private var radius = 1f
    private var count = 0
    private var gx = FloatArray(0)
    private var gy = FloatArray(0)
    private var gr = FloatArray(0)
    private var gth = FloatArray(0)
    private var cell = IntArray(0)
    private var cur = FloatArray(0)
    private var tgt = FloatArray(0)
    private var fresh = FloatArray(0)

    private val drops = ArrayList<Drop>()
    private var nextN = 0
    private var nextT = 0f

    init {
        // 透明底压在消息区上面：球在场上时消息区本来就是空的，退场那粒淡掉时内容已经在下面露脸
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderOnTop(true)
        holder.addCallback(this)
        startLoop()
    }

    /** 加载中传 true（从中心铺开并一直转）；加载完成传 false（收进中心再淡掉）。 */
    fun setLoading(value: Boolean) {
        dark = FathomThemeState.dark
        loading = value
        startLoop()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        dark = FathomThemeState.dark
        startLoop()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfW = width
        surfH = height
        synchronized(lock) { snap = true }
        startLoop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 点阵也在主线程先铺好：渲染线程第一帧只管画，不再现算格点
        if (w > 0 && h > 0) synchronized(lock) { ensureLattice(min(w, h).toFloat()) }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        stopLoop()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    private fun startLoop() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "vortex-orb").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopLoop() {
        running = false
        thread?.let { runCatching { it.join(300) } }
        thread = null
    }

    private fun loop() {
        var last = 0L
        while (running) {
            val begin = SystemClock.uptimeMillis()
            val dt = if (last == 0L) 0f else ((begin - last) / 1000f).coerceAtMost(0.1f)
            last = begin
            val done = synchronized(lock) { step(dt) }
            if (done) {
                running = false
                main.post { onGone?.invoke() }
                return
            }
            val h = holder
            if (surfW > 0 && surfH > 0 && h.surface.isValid) {
                val canvas = runCatching { h.lockCanvas() }.getOrNull()
                if (canvas != null) {
                    try {
                        drawFrame(canvas)
                    } finally {
                        runCatching { h.unlockCanvasAndPost(canvas) }
                    }
                }
            }
            val rest = FRAME_MS - (SystemClock.uptimeMillis() - begin)
            if (rest > 0) SystemClock.sleep(rest)
        }
    }

    /** 推进一帧；返回 true 表示退场播完。 */
    private fun step(dt: Float): Boolean {
        val want = loading
        if (want && phase != Phase.Enter && phase != Phase.Hold) {
            phase = Phase.Enter
            phaseT = 0f
            t = 0f
            nextT = 0f
            drops.clear()
            snap = true
        } else if (!want && (phase == Phase.Enter || phase == Phase.Hold)) {
            phase = Phase.Suck
            phaseT = 0f
        }
        t += dt
        phaseT += dt
        snap = snap || dt <= 0f
        var collapsed = false
        when (phase) {
            Phase.Enter -> if (phaseT >= T_ENTER) { phase = Phase.Hold; phaseT = 0f }
            Phase.Hold -> Unit
            Phase.Suck -> if (phaseT >= T_SUCK) {
                phase = Phase.Fade
                phaseT = 0f
                collapsed = true
            }
            Phase.Fade -> if (phaseT >= T_FADE) { phase = Phase.Done; phaseT = 0f }
            Phase.Done -> Unit
        }
        // 出场从中心铺开；退场整个场往中心收，收成中心一点后淡掉
        scale = 1f
        alpha = 1f
        collapse = 0f
        when (phase) {
            Phase.Enter -> scale = 0.35f + 0.65f * smooth01(phaseT / T_ENTER)
            Phase.Hold -> Unit
            Phase.Suck -> {
                collapse = smooth01(phaseT / T_SUCK)
                scale = 1f - collapse
            }
            Phase.Fade -> {
                collapse = 1f
                scale = 0f
                alpha = 1f - smooth01(phaseT / T_FADE)
            }
            Phase.Done -> { scale = 0f; alpha = 0f; collapse = 1f }
        }
        field()
        if (collapsed) main.post { onCollapsed?.invoke() }
        return phase == Phase.Done
    }

    /** 旋臂自己忽快忽慢地拧：像水在找方向。 */
    private fun twistAt(time: Float): Float =
        0.34f * sin(time * 0.7f) + 0.16f * sin(time * 1.9f + 1.1f)

    /** 旋臂相位：越往里缠得越紧（对数螺线）。 */
    private fun armPhase(r: Float, th: Float, time: Float): Float =
        ARMS * (th + WIND * ln(r + 1.2f) + twistAt(time)) - time * SPIN * ARMS

    /** 给定半径，求落在第 k 条旋臂上的角度（出生那一刻的位置）。 */
    private fun armAngle(r: Float, k: Int, time: Float): Float =
        TAU * k / ARMS - WIND * ln(r + 1.2f) - twistAt(time) + time * SPIN

    private fun rnd(seed: Int): Lcg = Lcg(seed)

    /** 臂上甩下一小簇水珠。 */
    private fun shed(time: Float) {
        val r = rnd(nextN * 7919 + 5)
        nextN++
        val k = floor(r.next() * ARMS).toInt()
        val rad = 3f + r.next() * (radius - 5f)
        val n = 2 + floor(r.next() * 4f).toInt()
        for (c in 0 until n) {
            val rr = (rad + (r.next() - 0.5f) * 4f).coerceIn(1.5f, radius - 1f)
            val th = armAngle(rr, k, time) + (r.next() - 0.5f) * 0.3f
            drops.add(
                Drop(
                    x = rr * cos(th),
                    y = rr * sin(th),
                    vx = 0f,
                    vy = 0f,
                    birth = time + r.next() * 0.12f,
                    amp = if (r.next() < 0.2f) 0.95f + r.next() * 0.05f else 0.5f + r.next() * 0.4f,
                    w = 13f + r.next() * 15f,
                    ph = r.next() * TAU,
                    tw = DROP_TW * (0.6f + r.next() * 1.5f),
                    grav = DROP_GRAV * (0.55f + r.next() * 0.8f),
                    drift = -2.6f + r.next() * 4.2f,
                    big = r.next() < 0.2f,
                ),
            )
        }
    }

    /** 中心溅出一圈水珠。 */
    private fun splash(time: Float) {
        val r = rnd(nextN * 6151 + 17)
        nextN++
        val n = 4 + floor(r.next() * 5f).toInt()
        for (c in 0 until n) {
            val a = r.next() * TAU
            val sp = 5f + r.next() * 9f
            drops.add(
                Drop(
                    x = 0f,
                    y = 0f,
                    vx = cos(a) * sp,
                    vy = sin(a) * sp,
                    birth = time + r.next() * 0.05f,
                    amp = 0.7f + r.next() * 0.3f,
                    w = 13f + r.next() * 15f,
                    ph = r.next() * TAU,
                    tw = DROP_TW * (0.6f + r.next() * 1.5f),
                    grav = DROP_GRAV * (0.55f + r.next() * 0.8f),
                    drift = 0f,
                    big = r.next() < 0.2f,
                ),
            )
        }
    }

    /** 把这一帧的亮度场算出来：水纹、旋臂、中心、水珠。 */
    private fun field() {
        if (count == 0) return
        val time = t
        if (phase == Phase.Enter || phase == Phase.Hold) {
            while (nextT <= time) {
                val r = rnd(nextN * 9173 + 11)
                if (r.next() < 0.28f) splash(nextT) else shed(nextT)
                nextT += if (r.next() < 0.25f) {
                    SHED_GAP * (0.15f + r.next() * 0.25f)
                } else {
                    SHED_GAP * (0.4f + r.next() * 1.5f)
                }
            }
        }
        var keep = 0
        for (i in drops.indices) {
            if (time - drops[i].birth < drops[i].tw + DROP_FALL) drops[keep++] = drops[i]
        }
        while (drops.size > keep) drops.removeAt(drops.size - 1)

        // 中心：水纹一圈圈推到这里，节奏到了就亮一下
        val pulse = (0.5f + 0.5f * sin(time * RIPPLE_SPEED + 1.2f)).pow(3f)
        val rs = max(scale, 0.001f)
        for (i in 0 until count) {
            val r = gr[i] / rs
            val th = gth[i]
            var v = 0f
            if (r <= radius) {
                val arm = (0.5f + 0.5f * cos(armPhase(r, th, time))).pow(ARM_SHARP)
                // 臂上的亮段往里走
                val sg = 1f - SURGE + SURGE * (0.5f + 0.5f * sin(r * SURGE_K + time * SURGE_SPEED + 2f * th))
                // 水纹一圈圈往中心推
                val rip = 0.5f + 0.5f * sin(r * RIPPLE_K + time * RIPPLE_SPEED + 2f * th)
                val edge = smoothRange(radius, radius - 2.5f, r)
                val inward = 0.5f + 0.5f * smoothRange(radius * 0.95f, radius * 0.15f, r)
                v = (0.16f + 0.84f * arm * sg) * (1f - RIPPLE + RIPPLE * rip) * edge * inward
                v += (0.32f + 0.34f * pulse) * exp(-r * r / (2f * 1.6f * 1.6f))
            }
            // 收起时最后收成中心一点：这点不跟着场缩，缩完了还留一下再淡掉
            if (collapse > 0f) {
                v += 0.95f * collapse * exp(-gr[i] * gr[i] / (2f * 1.1f * 1.1f))
            }
            tgt[cell[i]] = min(1f, v)
            fresh[cell[i]] = 0f
        }

        // 水珠：先闪，再落
        for (d in drops) {
            val a = time - d.birth
            if (a < 0f || a > d.tw + DROP_FALL) continue
            val twinkling = a < d.tw
            val fa = if (twinkling) 0f else a - d.tw
            val v = if (twinkling) {
                val tw1 = 0.5f + 0.5f * sin(a * d.w + d.ph)
                val tw2 = 0.5f + 0.5f * sin(a * d.w * 2.3f + d.ph * 1.7f)
                d.amp * (0.22f + 0.78f * tw1.pow(2.2f) * (0.6f + 0.4f * tw2)) *
                    smoothRange(0f, 0.12f, a / d.tw)
            } else {
                val flick = 0.8f + 0.2f * sin(fa * d.w * 1.4f + d.ph)
                d.amp * 0.5f * flick * (1f - 0.9f * smoothRange(0f, 1f, fa / DROP_FALL))
            }
            val k = (1f - exp(-a * 5f)) / 5f
            var x = d.x + d.vx * k + d.drift * fa
            var y = d.y + d.vy * k + 0.5f * d.grav * fa * fa
            x *= scale
            y *= scale
            val rr = sqrt(x * x + y * y)
            if (rr > radius) continue
            val fade = 1f - smoothRange(radius - 2.5f, radius, rr)
            val gi = floor(x + 0.5f).toInt()
            val gj = floor(y + 0.5f).toInt()
            val ex = x - gi
            val ey = y - gj
            put(gi, gj, v * exp(-(ex * ex + ey * ey) / (2f * 0.42f * 0.42f)) * fade)
            if (d.big && twinkling && v > 0.7f) {
                val s = (v - 0.7f) * 1.1f * 0.55f * fade
                put(gi - 1, gj, s)
                put(gi + 1, gj, s)
                put(gi, gj - 1, s)
                put(gi, gj + 1, s)
            }
        }

        val rise = if (snap) 1f else 1f - exp(-FRAME_MS / 1000f / RISE)
        val fall = if (snap) 1f else 1f - exp(-FRAME_MS / 1000f / GLOW_FALL)
        for (i in 0 until count) {
            val n = cell[i]
            val tg = tgt[n]
            val c = cur[n]
            cur[n] = c + (tg - c) * (if (tg > c) rise else fall)
        }
    }

    private fun put(i: Int, j: Int, v: Float) {
        val half = (cells - 1) / 2
        val ci = i + half
        val cj = j + half
        if (ci < 0 || ci >= cells || cj < 0 || cj >= cells) return
        val n = cj * cells + ci
        val s = tgt[n] + v
        tgt[n] = if (s > 1f) 1f else s
        if (v > fresh[n]) fresh[n] = v
    }

    private fun ensureLattice(size: Float) {
        // 格距按 dp 固定 2.6：与语音输入那块点阵同一套，高分屏上也不会密成一坨
        val dp = size / resources.displayMetrics.density
        val c = min(MAX_CELLS, max(9, (dp / PITCH_DP).toInt()))
        if (c == cells) return
        cells = c
        pitch = PITCH_DP * resources.displayMetrics.density
        radius = c / 2f - 0.5f
        val n = c * c
        gx = FloatArray(n); gy = FloatArray(n); gr = FloatArray(n); gth = FloatArray(n)
        cell = IntArray(n)
        cur = FloatArray(n); tgt = FloatArray(n); fresh = FloatArray(n)
        val half = (c - 1) / 2f
        var k = 0
        for (j in 0 until c) {
            for (i in 0 until c) {
                val x = i - half
                val y = j - half
                val r = sqrt(x * x + y * y)
                if (r > radius) continue
                gx[k] = x; gy[k] = y; gr[k] = r; gth[k] = atan2(y, x)
                cell[k] = j * c + i
                k++
            }
        }
        count = k
        snap = true
    }

    private fun drawFrame(canvas: Canvas) {
        val w = surfW.toFloat()
        val h = surfH.toFloat()
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        if (w <= 0f || h <= 0f || count == 0) return
        ensureLattice(min(w, h))
        val cx = w / 2f
        val cy = h / 2f
        val presence = 0.55f + 0.45f * smoothRange(0f, 0.3f, t)
        val ink = if (dark) INK_DARK else INK_LIGHT
        val core = if (dark) CORE_DARK else INK_LIGHT

        for (i in 0 until count) {
            val n = cell[i]
            val power = max(cur[n], 1e-5f)
            val fr = fresh[n]
            val row = gr[i] / radius
            val floorAlpha = 0.25f * (1f - 0.4f * smoothRange(0.35f, 0.95f, row)) * presence
            val a = floorAlpha + (1f - floorAlpha) * power.pow(0.9f * (1.4f - 0.4f * fr))
            val bulge = smoothRange(0.02f, 0.55f, power)
            val baseR = (0.25f + 0.17f * power.pow(0.6f)) *
                (1f + (0.82f + 0.18f * fr - 1f) * smoothRange(0.03f, 0.2f, power))
            val dotR = baseR * (1f + GROW * bulge + GROW * 0.6f * fr * bulge) * pitch
            val coreT = min(0.9f, power * power * 1.1f) * (0.3f + 0.7f * fr)
            val x = cx + gx[i] * pitch
            val y = cy + gy[i] * pitch
            val r = (ink[0] + (core[0] - ink[0]) * coreT).toInt().coerceIn(0, 255)
            val g = (ink[1] + (core[1] - ink[1]) * coreT).toInt().coerceIn(0, 255)
            val b = (ink[2] + (core[2] - ink[2]) * coreT).toInt().coerceIn(0, 255)
            // 只让亮的地方留一点外扩，暗点不要糊成一片
            if (power > 0.05f) {
                dotPaint.color = Color.argb((255 * 0.132f * power * power * alpha).toInt().coerceIn(0, 255), r, g, b)
                canvas.drawCircle(x, y, dotR * (2f + 2.4f * GROW * bulge), dotPaint)
            }
            dotPaint.color = Color.argb((255 * a * alpha).toInt().coerceIn(0, 255), r, g, b)
            canvas.drawCircle(x, y, dotR, dotPaint)
        }
        snap = false
    }

    private fun smooth01(x: Float): Float {
        val v = x.coerceIn(0f, 1f)
        return v * v * (3f - 2f * v)
    }

    /** 两端可反向的平滑阶跃：a > b 时就是「从 a 降到 b」。 */
    private fun smoothRange(a: Float, b: Float, x: Float): Float = smooth01((x - a) / (b - a))

    private fun pow(v: Float, e: Float): Float = Math.pow(v.toDouble(), e.toDouble()).toFloat()

    /** 一粒水珠：先原地闪，闪够自己的时长才往下掉。 */
    private class Drop(
        val x: Float,
        val y: Float,
        val vx: Float,
        val vy: Float,
        val birth: Float,
        val amp: Float,
        val w: Float,
        val ph: Float,
        val tw: Float,
        val grav: Float,
        val drift: Float,
        val big: Boolean,
    )

    /** 草稿里的线性同余发生器：同一个种子给出同一串水珠。 */
    private class Lcg(seed: Int) {
        private var s = seed
        fun next(): Float {
            s = s * 1664525 + 1013904223
            return (s.toLong() and 0xFFFFFFFFL).toFloat() / 4294967296f
        }
    }

    companion object {
        private const val TAU = (PI * 2).toFloat()

        /** 60fps：加载遮罩只此一颗，帧预算不用让给别人。 */
        private const val FRAME_MS = 16L

        private const val T_ENTER = 0.60f
        private const val T_SUCK = 0.75f
        private const val T_FADE = 0.35f

        /** 格距（dp）：与语音输入那块点阵同一套。 */
        private const val PITCH_DP = 2.6f
        private const val MAX_CELLS = 44

        private const val ARMS = 3f
        private const val WIND = 5.6f
        private const val SPIN = 0.58f
        private const val ARM_SHARP = 1.7f
        private const val RIPPLE = 0.3f
        private const val RIPPLE_K = 1.1f
        private const val RIPPLE_SPEED = 5.2f
        private const val SURGE = 0.22f
        private const val SURGE_K = 0.6f
        private const val SURGE_SPEED = 2.3f

        /** 臂上甩水珠的平均间隔（秒），实际忽长忽短。 */
        private const val SHED_GAP = 0.6f
        private const val DROP_TW = 0.45f
        private const val DROP_FALL = 0.65f
        private const val DROP_GRAV = 20f

        private const val RISE = 0.03f
        private const val GLOW_FALL = 0.06f
        private const val GROW = 0.2f

        private val INK_DARK = intArrayOf(233, 238, 242)
        private val CORE_DARK = intArrayOf(255, 255, 255)
        private val INK_LIGHT = intArrayOf(24, 32, 40)
    }
}

/**
 * Compose 侧用法：`VortexOrb(loading = landing, modifier = Modifier.size(96.dp))`。
 *
 * loading 为 true 时一直转；变 false 时播一次退场：收成中心一点时回调 [onCollapsed]，
 * 完全淡掉后自己撤掉并回调 [onGone]。
 */
@Composable
fun VortexOrb(
    loading: Boolean,
    modifier: Modifier = Modifier,
    onCollapsed: () -> Unit = {},
    onGone: () -> Unit = {},
) {
    var present by remember { mutableStateOf(true) }
    if (!present) return
    val collapsed by rememberUpdatedState(onCollapsed)
    val gone by rememberUpdatedState(onGone)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            VortexOrbView(context).also { v ->
                v.onCollapsed = { collapsed() }
                v.onGone = { present = false; gone() }
            }
        },
        update = { it.setLoading(loading) },
    )
}
