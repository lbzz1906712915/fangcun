package com.lbzz.guard.components

import android.content.Context
import android.graphics.Bitmap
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 「火箭升空」整屏点阵——切换会话时铺满消息区，加载中火箭一颗接一颗从下往上射。
 *
 * 画在 [SurfaceView] 上、由自己的渲染线程出帧：主线程被首屏取数、整页历史排版卡住时，
 * 它照样在动（普通 View 靠主线程 invalidate，一卡就成了一张静止的图）。
 *
 * 视觉口径与语音转写那块点阵同一套（2026-12-07 用户定）：
 * - 点钉死在格点上不挪位，点径只跟亮度走；格距 2.6dp，屏幕大到点太多时整体放大一档；
 * - 每颗火箭的出发时刻、快慢、入射角、起点、头尾大小、撒尘疏密都不一样，场上数量不固定；
 * - 轨道是带小抖动的斜线，碰到左壁或右壁就反弹，撞壁那一下头会亮开并崩出一簇碎屑；
 * - 尘埃先原地闪烁，闪完才往下掉，掉落有快有慢、横向微飘，越掉越暗；
 * - 扫过的地方留一层灰，浓淡不一，慢慢淡掉。
 *
 * 加载完成由 [setLoading] false 触发一次：停止发射，整屏一起淡掉，播完停帧并回调 [onGone]。
 */
class RocketFieldView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : SurfaceView(context, attrs, defStyleAttr), SurfaceHolder.Callback {

    private enum class Phase { Enter, Hold, Fade, Done }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var phase = Phase.Enter
    private var phaseT = 0f
    private var t = 0f
    private var snap = true
    private var alpha = 1f

    @Volatile private var loading = true
    @Volatile private var running = false
    private var thread: Thread? = null
    private var surfW = 0
    private var surfH = 0

    // 主题只在主线程取一次存成颜色值：渲染线程不碰 Compose 的主题状态
    @Volatile private var ink = 0
    @Volatile private var core = 0
    @Volatile private var ashDim = 0
    @Volatile private var ashBright = 0

    /** 淡掉播完回调一次（在主线程）：调用方据此把这张点阵撤掉。 */
    var onGone: (() -> Unit)? = null

    /** 开始淡掉那一刻回调（在主线程）：调用方可以在这时让内容露脸。 */
    var onFading: (() -> Unit)? = null

    // 点阵（按尺寸重建；只有渲染线程碰）
    private var cols = 0
    private var rows = 0
    private var pitch = 1f
    private var cur = FloatArray(0)
    private var tgt = FloatArray(0)
    private var fresh = FloatArray(0)
    private var ash = FloatArray(0)
    private var ashTgt = FloatArray(0)
    private var ashNoise = FloatArray(0)
    private var edge = FloatArray(0)

    /**
     * 底光那层暗点：整屏几万颗、长得都一样，尺寸定下来就画进这张图里，
     * 每帧只贴一次。点再密也不掉帧（逐点画几万颗会把软件画布拖垮）。
     */
    private var baseBitmap: Bitmap? = null

    /** 底图要重画：尺寸变了或主题换了（只有渲染线程真正动这张图）。 */
    @Volatile private var baseDirty = true

    private val rockets = ArrayList<Rocket>()
    private var nextN = 0
    private var nextT = 0f

    /** 左右壁：各留出最外一列，火箭不会贴到屏幕边上。 */
    private val lo = 1f
    private val hi: Float get() = (cols - 2).toFloat()
    private val hw: Float get() = hi - lo

    /** 轨道起点（行，格）：在屏幕下方外侧；[span] 是从起点到屏幕上方外侧的总行数。 */
    private val y0: Float get() = rows + Y_PAD
    private val span: Float get() = rows + 2f * Y_PAD

    init {
        // 透明底压在消息区上面：点阵在场上时消息区本来就是空的，淡掉时内容已经在下面露脸
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderOnTop(true)
        holder.addCallback(this)
        startLoop()
    }

    /** 加载中传 true（火箭一直升）；加载完成传 false（停止发射，整屏淡掉）。 */
    fun setLoading(value: Boolean) {
        syncTheme()
        loading = value
        startLoop()
    }

    private fun syncTheme() {
        ink = FathomColors.White.toArgb()
        // 深色里亮处往纯白偏；浅色里保持墨色，不然白芯压在米白底上会糊
        core = if (FathomThemeState.dark) Color.WHITE else ink
        ashDim = FathomColors.MutedDim.toArgb()
        ashBright = FathomColors.Muted.toArgb()
        baseDirty = true
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        syncTheme()
        startLoop()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfW = width
        surfH = height
        synchronized(lock) { snap = true }
        syncTheme()
        startLoop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 点阵也在主线程先铺好：渲染线程第一帧只管画，不再现算格点
        if (w > 0 && h > 0) synchronized(lock) { ensureLattice(w.toFloat(), h.toFloat()) }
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
        thread = Thread({ loop() }, "rocket-field").apply {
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

    /** 推进一帧；返回 true 表示淡出播完。 */
    private fun step(dt: Float): Boolean {
        val want = loading
        if (want && phase != Phase.Enter && phase != Phase.Hold) {
            phase = Phase.Enter
            phaseT = 0f
            t = 0f
            nextT = 0f
            rockets.clear()
            // 一露面场上就得有火箭：先补几颗「已经飞在半路」的，不然头半秒屏幕是空的
            val r = Lcg(PREWARM_SEED)
            repeat(PREWARM) { rockets.add(spawn(nextN++, -r.next() * FLY_MIN - r.next() * FLY_SPREAD)) }
            snap = true
        } else if (!want && (phase == Phase.Enter || phase == Phase.Hold)) {
            phase = Phase.Fade
            phaseT = 0f
            main.post { onFading?.invoke() }
        }
        t += dt
        phaseT += dt
        snap = snap || dt <= 0f
        when (phase) {
            Phase.Enter -> if (phaseT >= T_ENTER) { phase = Phase.Hold; phaseT = 0f }
            Phase.Hold -> Unit
            Phase.Fade -> if (phaseT >= T_FADE) { phase = Phase.Done; phaseT = 0f }
            Phase.Done -> Unit
        }
        alpha = if (phase == Phase.Fade) 1f - smooth01(phaseT / T_FADE) else if (phase == Phase.Done) 0f else 1f
        field()
        return phase == Phase.Done
    }

    /** 轨道：一条带小抖动的斜线，碰到左右壁就反弹。 */
    private fun pathX(b: Rocket, j: Float): Float {
        val period = 2f * hw
        var m = (
            b.x0 + b.slope * (j - y0) +
                b.a1 * sin(j * b.k1 + b.p1) + b.a2 * sin(j * b.k2 + b.p2) - lo
            ) % period
        if (m < 0f) m += period
        return lo + if (m <= hw) m else period - m
    }

    private fun grain(b: Rocket, r: Lcg, j: Float, off: Float, amp: Float) {
        b.grains.add(
            Grain(
                j = j + (r.next() - 0.5f) * 0.5f,
                off = off,
                birth = b.t0 + b.fly * (y0 - j) / span + r.next() * 0.06f,
                amp = amp,
                w = 13f + r.next() * 15f,
                ph = r.next() * TAU,
                tw = DUST_TW * (0.6f + r.next() * 1.5f),
                grav = DUST_GRAV * (0.55f + r.next() * 0.8f),
                drift = -2.6f + r.next() * 4.2f,
                big = amp > 0.9f,
            ),
        )
    }

    /** 每颗火箭一套自己的参数：入射角、起点、快慢、头尾大小、撒尘疏密都不同。 */
    private fun spawn(n: Int, t0: Float): Rocket {
        val r = Lcg(n * 7717 + 3)
        val b = Rocket(
            t0 = t0,
            fly = FLY_MIN + r.next() * FLY_SPREAD,
            x0 = lo + 0.5f + r.next() * (hw - 1f),
            slope = (if (r.next() < 0.5f) -1f else 1f) * (0.04f + r.next() * 0.12f),
            a1 = 0.2f + r.next() * 0.7f,
            k1 = TAU / (26f + r.next() * 70f),
            p1 = r.next() * TAU,
            a2 = 0.15f + r.next() * 0.4f,
            k2 = TAU / (12f + r.next() * 16f),
            p2 = r.next() * TAU,
            head = 0.7f + r.next() * 0.45f,
            tail = 10f + r.next() * 10f,
            tailFall = 3f + r.next() * 2.5f,
            wid = 0.55f + r.next() * 0.25f,
            ash = 0.55f + r.next() * 0.45f,
        )
        val dust = 0.35f + r.next() * 0.35f
        val dust2 = 0.1f + r.next() * 0.2f
        var dir = 0
        for (j in -3 until rows + 3) {
            val count = (if (r.next() < dust) 1 else 0) + (if (r.next() < dust2) 1 else 0)
            for (c in 0 until count) {
                grain(
                    b, r, j.toFloat(), (r.next() - 0.5f) * 2.2f,
                    if (r.next() < 0.16f) 0.95f + r.next() * 0.05f else 0.5f + r.next() * 0.4f,
                )
            }
            // 撞壁：方向一变就崩出一小簇更亮的碎屑
            val d = pathX(b, j + 0.5f) - pathX(b, j - 0.5f)
            val sgn = if (d > 0.02f) 1 else if (d < -0.02f) -1 else 0
            if (sgn != 0 && dir != 0 && sgn != dir) {
                val burst = 5 + floor(r.next() * 4f).toInt()
                for (c in 0 until burst) {
                    grain(b, r, j.toFloat(), (r.next() - 0.5f) * 5f, 0.7f + r.next() * 0.3f)
                }
            }
            if (sgn != 0) dir = sgn
        }
        return b
    }

    /** 把这一帧的亮度场算出来：底光、火箭、尘埃、灰。 */
    private fun field() {
        val columns = cols
        val rowCount = rows
        if (columns == 0 || rowCount == 0) return
        val time = t
        if (phase == Phase.Enter || phase == Phase.Hold) {
            // 出发时刻完全随机：间隔忽长忽短，偶尔连着射两颗，场上数量不固定
            while (nextT <= time) {
                rockets.add(spawn(nextN, nextT))
                val r = Lcg(nextN * 9173 + 11)
                nextT += if (r.next() < 0.25f) {
                    GAP * (0.12f + r.next() * 0.2f)
                } else {
                    GAP * (0.35f + r.next() * 1.6f)
                }
                nextN++
            }
        }
        var keep = 0
        for (k in rockets.indices) {
            val b = rockets[k]
            if (time - b.t0 < b.fly * 1.3f + DUST_TW * 2.1f + DUST_FALL) rockets[keep++] = b
        }
        while (rockets.size > keep) rockets.removeAt(rockets.size - 1)

        val total = columns * rowCount
        for (n in 0 until total) {
            tgt[n] = BASE * edge[n]
            fresh[n] = 0f
            ashTgt[n] = 0f
        }

        val spanRows = span
        for (b in rockets) {
            val u = (time - b.t0) / b.fly
            if (u < -0.05f || u > 1.25f) continue
            val headRow = y0 - spanRows * u
            val hs = b.head
            val reach = hs * 4.5f
            // 撞壁那一下头会亮开一点
            val hx = pathX(b, headRow)
            val dw = min(hx - lo, hi - hx)
            val wall = 0.6f * exp(-dw * dw / 1.5f)
            val j0 = max(0, floor(headRow - reach).toInt())
            val j1 = min(rowCount - 1, floor(headRow + b.tail * 1.6f + 2f).toInt())
            for (j in j0..j1) {
                val s = j - headRow
                val px = pathX(b, j.toFloat())
                val i0 = max(0, floor(px - reach).toInt())
                val i1 = min(columns - 1, floor(px + reach).toInt())
                for (i in i0..i1) {
                    val lat = i - px
                    val n = j * columns + i
                    val e = edge[n]
                    val d2 = s * s + lat * lat
                    val core = exp(-d2 / (2f * hs * hs))
                    var v = 1.35f * core
                    // 十字星芒：横竖各一道细光
                    v += 0.7f * exp(-lat * lat / (2.6f * hs * hs)) * exp(-s * s / 0.5f)
                    v += 0.6f * exp(-s * s / (2.6f * hs * hs)) * exp(-lat * lat / 0.5f)
                    v += wall * exp(-d2 / (2f * hs * hs * 3f))
                    // 尾：贴着轨道的一条细线，越往后越暗、越细，略带抖动
                    if (s > 0f && s < b.tail) {
                        val k = s / b.tail
                        val shim = 0.86f + 0.14f * sin(s * 0.9f - time * 26f)
                        val wdt = b.wid * (1f - 0.55f * k)
                        v += 0.92f * exp(-s / b.tailFall) * (1f - k) * shim *
                            exp(-lat * lat / (2f * wdt * wdt))
                    }
                    val sum = tgt[n] + v * e
                    tgt[n] = if (sum > 1f) 1f else sum
                    if (core > fresh[n]) fresh[n] = core
                    // 灰：头扫过的地方烧得最重，尾巴那条带子也熏一层
                    val ashW = hs * 1.9f
                    var deposit = exp(-d2 / (2f * ashW * ashW))
                    if (s > 0f && s < b.tail * 1.6f) {
                        val bw = b.wid * 2.2f
                        deposit = max(deposit, 0.62f * exp(-lat * lat / (2f * bw * bw)) * (1f - s / (b.tail * 1.6f)))
                    }
                    val a = deposit * b.ash * ashNoise[n] * e
                    if (a > ashTgt[n]) ashTgt[n] = a
                }
            }
        }

        // 尘埃：先闪，再落
        for (b in rockets) {
            for (g in b.grains) {
                val a = time - g.birth
                if (a < 0f || a > g.tw + DUST_FALL) continue
                val twinkling = a < g.tw
                val fa = if (twinkling) 0f else a - g.tw
                val v = if (twinkling) {
                    val tw1 = 0.5f + 0.5f * sin(a * g.w + g.ph)
                    val tw2 = 0.5f + 0.5f * sin(a * g.w * 2.3f + g.ph * 1.7f)
                    g.amp * (0.22f + 0.78f * tw1.pow(2.2f) * (0.6f + 0.4f * tw2)) *
                        smooth01(a / g.tw / 0.12f)
                } else {
                    // 落的时候还带一点明灭，像灰烬翻面
                    val flick = 0.8f + 0.2f * sin(fa * g.w * 1.4f + g.ph)
                    g.amp * 0.5f * flick * (1f - 0.9f * smooth01(fa / DUST_FALL))
                }
                val gx = pathX(b, g.j) + g.off + g.drift * fa
                val gy = g.j + 0.5f * g.grav * fa * fa
                if (gy > rowCount - 0.5f) continue
                val fade = 1f - smooth01((gy - (rowCount - 3.5f)) / 3f)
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

        val rise = if (snap) 1f else 1f - exp(-FRAME_MS / 1000f / RISE)
        val fall = if (snap) 1f else 1f - exp(-FRAME_MS / 1000f / GLOW_FALL)
        val ashRise = if (snap) 1f else 1f - exp(-FRAME_MS / 1000f / ASH_RISE)
        val ashFall = if (snap) 1f else 1f - exp(-FRAME_MS / 1000f / ASH_FALL)
        for (n in 0 until total) {
            val tg = tgt[n]
            val c = cur[n]
            cur[n] = c + (tg - c) * (if (tg > c) rise else fall)
            // 灰：熏上去慢慢显出来（淡入），火箭过去后拖一阵才散（淡出）
            val at = ashTgt[n]
            val a = ash[n]
            ash[n] = a + (at - a) * (if (at > a) ashRise else ashFall)
        }
    }

    private fun put(i: Int, j: Int, v: Float) {
        if (i < 0 || i >= cols || j < 0 || j >= rows) return
        val n = j * cols + i
        val s = tgt[n] + v
        tgt[n] = if (s > 1f) 1f else s
        if (v > fresh[n]) fresh[n] = v
    }

    private fun ensureLattice(w: Float, h: Float) {
        val density = resources.displayMetrics.density
        var p = PITCH_DP * density
        // 屏幕大到点太多就把格距整体放大一档：宁可点大一点，也不能拖垮帧率
        if ((w / p) * (h / p) > MAX_DOTS) p = sqrt(w * h / MAX_DOTS)
        val c = (w / p).toInt().coerceAtLeast(8)
        val r = (h / p).toInt().coerceAtLeast(8)
        if (c == cols && r == rows) return
        cols = c
        rows = r
        pitch = p
        val n = c * r
        cur = FloatArray(n); tgt = FloatArray(n); fresh = FloatArray(n)
        ash = FloatArray(n); ashTgt = FloatArray(n); ashNoise = FloatArray(n); edge = FloatArray(n)
        // 靠边几行几列暗一点：整屏点阵像一块发光的屏，不是一张方板
        val minDim = min(c, r)
        val rnd = Lcg(c * 131 + r * 17 + 7)
        for (j in 0 until r) {
            for (i in 0 until c) {
                val k = j * c + i
                val near = min(min(i, c - 1 - i), min(j, r - 1 - j)).toFloat()
                edge[k] = 1f - 0.5f * smooth01(1f - near / (0.22f * minDim))
                // 灰的浓淡：大片起伏 + 逐点抖动，所以不是一整片均匀的灰
                val blotch = 0.55f +
                    0.26f * sin(i * 0.21f + j * 0.13f) +
                    0.2f * sin(i * 0.07f - j * 0.31f + 1.7f)
                ashNoise[k] = (blotch + (rnd.next() - 0.5f) * 0.36f).coerceIn(0.15f, 1f)
            }
        }
        rockets.clear()
        snap = true
        baseDirty = true
    }

    /** 把底光那层暗点一次性画进 [baseBitmap]：只在尺寸或主题变了的时候重画。 */
    private fun bakeBase(w: Float, h: Float) {
        val bw = w.toInt()
        val bh = h.toInt()
        if (bw <= 0 || bh <= 0) return
        val bmp = baseBitmap?.takeIf { it.width == bw && it.height == bh && !it.isRecycled }
            ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        baseBitmap = bmp
        val c = Canvas(bmp)
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val cx = w / 2f
        val cy = h / 2f
        val ox = (cols - 1) / 2f
        val oy = (rows - 1) / 2f
        val baseR = (0.25f + 0.17f * BASE.pow(0.6f)) * pitch
        val r = (ink shr 16) and 0xFF
        val g = (ink shr 8) and 0xFF
        val b = ink and 0xFF
        for (j in 0 until rows) {
            val y = cy + (j - oy) * pitch
            for (i in 0 until cols) {
                val al = 0.25f * edge[j * cols + i] + 0.015f
                dotPaint.color = Color.argb((255 * al).toInt().coerceIn(0, 255), r, g, b)
                c.drawCircle(cx + (i - ox) * pitch, y, baseR, dotPaint)
            }
        }
    }

    private fun drawFrame(canvas: Canvas) {
        val w = surfW.toFloat()
        val h = surfH.toFloat()
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        if (w <= 0f || h <= 0f || cols == 0 || rows == 0) return
        ensureLattice(w, h)
        val columns = cols
        val rowCount = rows
        val cx = w / 2f
        val cy = h / 2f
        val ox = (columns - 1) / 2f
        val oy = (rowCount - 1) / 2f
        val presence = 0.55f + 0.45f * smooth01(t / 0.3f)
        val ink = this.ink
        val core = this.core
        val ashDim = this.ashDim
        val ashBright = this.ashBright
        val a = alpha
        if (baseDirty) {
            bakeBase(w, h)
            baseDirty = false
        }
        // 底光那层整屏暗点：贴一张预先画好的图
        baseBitmap?.let { bmp ->
            bitmapPaint.alpha = (255 * presence * a).toInt().coerceIn(0, 255)
            canvas.drawBitmap(bmp, 0f, 0f, bitmapPaint)
        }

        for (j in 0 until rowCount) {
            val y = cy + (j - oy) * pitch
            for (i in 0 until columns) {
                val n = j * columns + i
                val power = max(cur[n], 1e-5f)
                val soot = ash[n]
                // 暗点已经在底图里：只有被火箭、尘埃熏亮的地方才逐点画
                if (power <= BATCH_MAX && soot < 0.02f) continue
                val x = cx + (i - ox) * pitch
                val fr = fresh[n]
                // 灰层：浓的地方往亮灰靠、淡的地方停在暗灰
                if (soot >= 0.02f) {
                    val ar = 0.16f + 0.5f * soot
                    val r = lerpByte(ashDim, ashBright, soot, 16)
                    val g = lerpByte(ashDim, ashBright, soot, 8)
                    val b = lerpByte(ashDim, ashBright, soot, 0)
                    val rad = (0.25f + 0.17f * soot.pow(0.6f)) * pitch
                    dotPaint.color = Color.argb((255 * 0.1f * soot * a).toInt().coerceIn(0, 255), r, g, b)
                    canvas.drawCircle(x, y, rad * 2.1f, dotPaint)
                    dotPaint.color = Color.argb((255 * ar * a).toInt().coerceIn(0, 255), r, g, b)
                    canvas.drawCircle(x, y, rad, dotPaint)
                }
                // 与语音输入同一套：点径只跟亮度走，亮处往白芯偏
                val floorAlpha = 0.25f * edge[n] * presence
                val alphaDot = floorAlpha + (1f - floorAlpha) * power.pow(0.9f * (1.4f - 0.4f * fr))
                val bulge = smoothRange(0.02f, 0.55f, power)
                val baseR = (0.25f + 0.17f * power.pow(0.6f)) *
                    (1f + (0.82f + 0.18f * fr - 1f) * smoothRange(0.03f, 0.2f, power))
                val dotR = baseR * (1f + GROW * bulge + GROW * 0.6f * fr * bulge) * pitch
                val coreT = min(0.9f, power * power * 1.1f) * (0.3f + 0.7f * fr)
                val r = lerpByte(ink, core, coreT, 16)
                val g = lerpByte(ink, core, coreT, 8)
                val b = lerpByte(ink, core, coreT, 0)
                // 只让亮的地方留一点外扩，暗点不要糊成一片
                if (power > 0.05f) {
                    dotPaint.color = Color.argb((255 * 0.132f * power * power * a).toInt().coerceIn(0, 255), r, g, b)
                    canvas.drawCircle(x, y, dotR * (2f + 2.4f * GROW * bulge), dotPaint)
                }
                dotPaint.color = Color.argb((255 * alphaDot * a).toInt().coerceIn(0, 255), r, g, b)
                canvas.drawCircle(x, y, dotR, dotPaint)
            }
        }
        snap = false
    }

    private fun lerpByte(from: Int, to: Int, k: Float, shift: Int): Int {
        val a = (from shr shift) and 0xFF
        val b = (to shr shift) and 0xFF
        return (a + (b - a) * k).toInt().coerceIn(0, 255)
    }

    private fun smooth01(x: Float): Float {
        val v = x.coerceIn(0f, 1f)
        return v * v * (3f - 2f * v)
    }

    private fun smoothRange(a: Float, b: Float, x: Float): Float = smooth01((x - a) / (b - a))

    private fun pow(v: Float, e: Float): Float = Math.pow(v.toDouble(), e.toDouble()).toFloat()

    /** 一颗火箭：自己的轨道参数 + 它撒下的尘埃。 */
    private class Rocket(
        val t0: Float,
        val fly: Float,
        val x0: Float,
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
        /** 这颗火箭留下的灰有多重：每颗不一样。 */
        val ash: Float,
    ) {
        val grains = ArrayList<Grain>()
    }

    /** 一粒尘埃：先原地闪，闪够自己的时长才往下掉。 */
    private class Grain(
        val j: Float,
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

    /** 草稿里的线性同余发生器：同一个种子给出同一串火箭。 */
    private class Lcg(seed: Int) {
        private var s = seed
        fun next(): Float {
            s = s * 1664525 + 1013904223
            return (s.toLong() and 0xFFFFFFFFL).toFloat() / 4294967296f
        }
    }

    companion object {
        private const val TAU = (PI * 2).toFloat()

        /** 60fps：加载遮罩只此一张，帧预算不用让给别人。 */
        private const val FRAME_MS = 16L

        private const val T_ENTER = 0.30f
        private const val T_FADE = 0.45f

        /** 格距（dp）：与语音输入那块点阵同一套。 */
        private const val PITCH_DP = 2.6f

        /** 一屏最多铺这么多点：超过就放大格距。底光那层是批量画的，所以能铺得比逐点画密得多。 */
        private const val MAX_DOTS = 60000f

        /** 亮度不超过这个值的暗点已经在底图里；再亮的才逐点画（要外扩、要偏白芯）。 */
        private const val BATCH_MAX = 0.05f

        /** 火箭从屏幕下方外侧进、上方外侧出：两头各多出的行数。 */
        private const val Y_PAD = 7f

        /** 两颗火箭出发的平均间隔（秒），实际忽长忽短：整屏比输入卡大得多，所以密。 */
        private const val GAP = 0.2f

        /** 一开场先补几颗已经在半路的火箭，屏幕一露面就是满的。 */
        private const val PREWARM = 4
        private const val PREWARM_SEED = 4242

        /** 一颗火箭从底到顶要多久（秒）：比输入卡上那版快。 */
        private const val FLY_MIN = 0.62f
        private const val FLY_SPREAD = 0.5f

        /** 尘埃原地闪烁的基准时长（秒），每粒 0.6～2.1 倍，落下的先后就错开。 */
        private const val DUST_TW = 0.5f
        private const val DUST_FALL = 0.7f
        private const val DUST_GRAV = 20f

        private const val RISE = 0.03f
        private const val GLOW_FALL = 0.06f
        private const val GROW = 0.2f
        private const val BASE = 0.045f

        /** 灰层：熏上去多久显出来 / 拖多久才散（秒）。 */
        private const val ASH_RISE = 0.12f
        private const val ASH_FALL = 0.9f
    }
}

/**
 * Compose 侧用法：`RocketField(loading = landing, modifier = Modifier.fillMaxSize())`。
 *
 * loading 为 true 时火箭一直升；变 false 时停止发射、整屏淡掉：开始淡掉时回调 [onFading]，
 * 完全淡掉后自己撤掉并回调 [onGone]。
 */
@Composable
fun RocketField(
    loading: Boolean,
    modifier: Modifier = Modifier,
    onFading: () -> Unit = {},
    onGone: () -> Unit = {},
) {
    var present by remember { mutableStateOf(true) }
    if (!present) return
    val fading by rememberUpdatedState(onFading)
    val gone by rememberUpdatedState(onGone)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            RocketFieldView(context).also { v ->
                v.onFading = { fading() }
                v.onGone = { present = false; gone() }
            }
        },
        update = { it.setLoading(loading) },
    )
}
