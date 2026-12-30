package com.lbzz.guard.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.View
import android.view.SurfaceView
import android.view.TextureView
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 「折光」整屏动画：三片竖玻璃折面开合，一道高光从折缝上扫过。
 *
 * 两种档位共用一套画法，只换节奏：
 * - 空态（behind = true）：折角在 ±28° 间每 6.5 秒呼吸一次，高光每 6.5 秒扫一遍，不铺底；
 * - 加载遮罩（behind = false）：折面连成翻浪（±60°，1.7 秒一周期），高光 1.5 秒扫一遍，
 *   先铺一层底色压住下面的内容；[setLoading] 传 false 时整层淡掉（0.45 秒），播完回调 [onGone]。
 *
 * 出帧在独立线程，主线程被首屏取数、历史排版卡住时动画照常走。
 */
internal class FoldLightEngine(
    /** true 空态背景档（慢呼吸）；false 加载遮罩档（翻浪 + 铺底）。 */
    private val ambient: Boolean,
) {

    private enum class Phase { Enter, Hold, Fade, Done }

    private val main = Handler(Looper.getMainLooper())
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val angles = FloatArray(3)
    private val widths = FloatArray(3)
    private val shifts = FloatArray(3)
    private val panelPaths = Array(3) { Path() }
    private val panelColors = Array(3) { IntArray(3) }
    private val panelStops = floatArrayOf(0f, 0.45f, 1f)
    private val sheenColors = IntArray(3)
    private val sheenStops = floatArrayOf(0f, 0.5f, 1f)
    private val auraColors = IntArray(3)
    private val auraStops = floatArrayOf(0f, 0.5f, 1f)
    private val coreColors = IntArray(2)
    private val coreStops = floatArrayOf(0f, 1f)
    private val colorsA = IntArray(3)
    private val colorsB = IntArray(3)
    // Shader 按尺寸/主题缓存，折面与扫光只推 localMatrix：60fps 下每帧重建渐变换来 GC 顿挫
    private val panelShaders = arrayOfNulls<LinearGradient>(3)
    private var sheenShader: LinearGradient? = null
    private var auraShader: RadialGradient? = null
    private var coreShader: RadialGradient? = null
    private val shaderMatrix = Matrix()
    private var cachedW = -1f
    private var cachedH = -1f
    private var shadersDirty = true

    private var phase = Phase.Enter
    private var phaseT = 0f
    private var t = 0f
    private var alpha = 0f

    @Volatile private var loading = true
    @Volatile private var bg = 0
    @Volatile private var ink = 0
    @Volatile private var accent = 0
    @Volatile private var accentHi = 0
    @Volatile private var purple = 0
    @Volatile private var dark = true

    /** 淡掉播完回调一次（在主线程）：调用方据此把这张动画撤掉。 */
    var onFading: (() -> Unit)? = null

    /** 加载中传 true（一直播）；加载完成传 false（开始淡掉）。 */
    fun setLoading(value: Boolean) {
        loading = value
    }

    fun syncTheme() {
        bg = FathomColors.Bg.toArgb()
        ink = FathomColors.White.toArgb()
        accent = FathomColors.Accent.toArgb()
        accentHi = FathomColors.AccentHi.toArgb()
        purple = FathomColors.Purple.toArgb()
        dark = FathomThemeState.dark
        shadersDirty = true
    }

    /** 推进一帧；返回 true 表示淡出播完。 */
    fun step(dt: Float): Boolean {
        val want = loading
        if (want && phase != Phase.Enter && phase != Phase.Hold) {
            phase = Phase.Enter
            phaseT = 0f
            t = 0f
        } else if (!want && (phase == Phase.Enter || phase == Phase.Hold)) {
            phase = Phase.Fade
            phaseT = 0f
            main.post { onFading?.invoke() }
        }
        t += dt
        phaseT += dt
        when (phase) {
            Phase.Enter -> if (phaseT >= T_ENTER) {
                phase = Phase.Hold
                phaseT = 0f
            }
            Phase.Fade -> if (phaseT >= T_FADE) {
                phase = Phase.Done
                phaseT = 0f
            }
            else -> Unit
        }
        alpha = when (phase) {
            Phase.Enter -> smooth01(phaseT / T_ENTER)
            Phase.Fade -> 1f - smooth01(phaseT / T_FADE)
            Phase.Done -> 0f
            else -> 1f
        }
        return phase == Phase.Done
    }

    fun draw(canvas: Canvas, w: Float, h: Float) {
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        if (w <= 0f || h <= 0f || alpha <= 0.002f) return
        ensureShaders(w, h)
        val a = alpha.coerceIn(0f, 1f)
        val a255 = (a * 255f).toInt().coerceIn(0, 255)

        val bgColor = bg
        val inkColor = ink
        val isDark = dark

        if (!ambient) {
            canvas.drawColor(withAlpha(bgColor, (if (isDark) 0.86f else 0.88f) * a))
        }

        // 所有尺寸跟着短边与高度收：手机竖屏用满宽度，横屏/分屏自动缩，不溢出去
        val unit = min(w, h * 0.68f)
        val cx = w * 0.5f
        val cy = if (ambient) h * 0.435f else h * 0.485f
        val ph = unit * 0.63f
        val pw = unit * 0.225f
        val amplitude = if (ambient) 0.50f else 1.02f
        val period = if (ambient) 6.5f else 1.7f
        val base = t * (TAU / period) - 0.94f
        val lightBoost = if (isDark) 1f else 1.22f

        // 背后一团柔光
        val auraR = unit * 0.60f
        fillPaint.shader = auraShader
        fillPaint.alpha = a255
        canvas.drawCircle(cx, cy, auraR, fillPaint)

        // 中心一点呼吸光核
        val coreR = unit * 0.17f
        fillPaint.shader = coreShader
        fillPaint.alpha = a255
        canvas.drawCircle(cx, cy, coreR, fillPaint)

        var totalW = 0f
        var totalShift = 0f
        for (i in 0 until 3) {
            val ang = amplitude * sin(base + i * (if (ambient) 0.5f else 0.9f))
            val ww = pw * maxOf(0.26f, abs(cos(ang)))
            angles[i] = ang
            widths[i] = ww
            shifts[i] = sin(ang) * pw * 0.24f
            totalW += ww
            totalShift += shifts[i]
        }

        val top = cy - ph * 0.5f
        val bot = cy + ph * 0.5f
        var bx = cx - totalW * 0.5f
        var tx = cx - totalW * 0.5f - totalShift * 0.5f
        val sheenPeriod = if (ambient) 6.5f else 1.5f
        val sheenT = ((t / sheenPeriod) % 1.22f) - 0.11f
        val sheenX = cx - totalW * 0.72f + totalW * 1.44f * sheenT
        val lineUnit = unit * 0.004f

        for (i in 0 until 3) {
            val ww = widths[i]
            val ang = angles[i]
            val tl = tx
            val tr = tx + ww
            val br = bx + ww
            val bl = bx
            val bright = (0.62f + 0.42f * cos(ang)).coerceIn(0.25f, 1.05f)

            val path = panelPaths[i]
            path.reset()
            path.moveTo(tl, top)
            path.lineTo(tr, top)
            path.lineTo(br, bot)
            path.lineTo(bl, bot)
            path.close()

            shaderMatrix.setScale(ww, ph)
            shaderMatrix.postTranslate(bl, top)
            panelShaders[i]!!.setLocalMatrix(shaderMatrix)
            fillPaint.shader = panelShaders[i]
            fillPaint.alpha = ((bright / 1.05f).coerceIn(0f, 1f) * a * 255f).toInt()
            canvas.drawPath(path, fillPaint)

            // 扫光：裁在折面里，一道斜向亮带从左往右过
            val left = min(tl, bl) - 2f
            val right = maxOf(tr, br) + 2f
            canvas.save()
            canvas.clipPath(path)
            val halfSpan = ww * 1.05f
            shaderMatrix.setScale(halfSpan, 1f)
            shaderMatrix.postTranslate(sheenX, 0f)
            sheenShader!!.setLocalMatrix(shaderMatrix)
            fillPaint.shader = sheenShader
            fillPaint.alpha = a255
            canvas.drawRect(left, top - 2f, right, bot + 2f, fillPaint)
            canvas.restore()

            // 面板轮廓
            strokePaint.shader = null
            strokePaint.color = withAlpha(inkColor, (if (isDark) 0.15f else 0.12f) * a)
            strokePaint.strokeWidth = lineUnit
            canvas.drawPath(path, strokePaint)

            // 顶边亮线
            strokePaint.color = withAlpha(colorsB[i], (if (isDark) 0.42f else 0.30f) * bright * a)
            strokePaint.strokeWidth = lineUnit * 1.3f
            canvas.drawLine(tl, top, tr, top, strokePaint)

            // 折缝亮线：朝向光时亮、背光时暗
            if (i < 2) {
                val foldLight = (abs(cos(ang)) * 0.75f + 0.25f).coerceIn(0.1f, 1f)
                val inset = unit * 0.028f
                if (isDark) {
                    strokePaint.color = withAlpha(colorsB[i], 0.17f * foldLight * a)
                    strokePaint.strokeWidth = unit * 0.025f
                    canvas.drawLine(tr, top + inset, br, bot - inset, strokePaint)
                }
                strokePaint.color = withAlpha(colorsB[i], (if (isDark) 0.80f else 0.55f) * foldLight * lightBoost * a)
                strokePaint.strokeWidth = lineUnit * 1.5f
                canvas.drawLine(tr, top + inset, br, bot - inset, strokePaint)
            }

            bx += ww
            tx += ww + shifts[i]
        }
        fillPaint.shader = null
        fillPaint.alpha = 255
        strokePaint.shader = null
    }

    private fun ensureShaders(w: Float, h: Float) {
        if (!shadersDirty && cachedW == w && cachedH == h) return
        shadersDirty = false
        cachedW = w
        cachedH = h
        val isDark = dark
        val unit = min(w, h * 0.68f)
        val cx = w * 0.5f
        val cy = if (ambient) h * 0.435f else h * 0.485f
        val auraR = unit * 0.60f
        auraColors[0] = withAlpha(accent, if (isDark) (if (ambient) 0.16f else 0.20f) else 0.10f)
        auraColors[1] = withAlpha(purple, if (isDark) 0.07f else 0.04f)
        auraColors[2] = withAlpha(accent, 0f)
        auraShader = RadialGradient(cx, cy, auraR, auraColors, auraStops, Shader.TileMode.CLAMP)

        val coreR = unit * 0.17f
        coreColors[0] = withAlpha(
            if (ambient) accent else accentHi,
            if (isDark) (if (ambient) 0.15f else 0.24f) else 0.09f,
        )
        coreColors[1] = withAlpha(accentHi, 0f)
        coreShader = RadialGradient(cx, cy, coreR, coreColors, coreStops, Shader.TileMode.CLAMP)

        val lightBoost = if (isDark) 1f else 1.22f
        val baseTop = (if (isDark) 0.36f else 0.25f) * 1.05f * lightBoost
        val baseMid = (if (isDark) 0.17f else 0.13f) * 1.05f * lightBoost
        val baseBot = 0.06f * 1.05f * lightBoost
        colorsA[0] = accent
        colorsA[1] = purple
        colorsA[2] = accentHi
        colorsB[0] = accentHi
        colorsB[1] = accent
        colorsB[2] = purple
        for (i in 0 until 3) {
            val colors = panelColors[i]
            colors[0] = withAlpha(colorsA[i], baseTop)
            colors[1] = withAlpha(colorsB[i], baseMid)
            colors[2] = withAlpha(colorsB[i], baseBot)
            panelShaders[i] = LinearGradient(0f, 0f, 1f, 1f, colors, panelStops, Shader.TileMode.CLAMP)
        }

        sheenColors[0] = withAlpha(ink, 0f)
        sheenColors[1] = withAlpha(ink, if (isDark) 0.30f else 0.24f)
        sheenColors[2] = withAlpha(ink, 0f)
        sheenShader = LinearGradient(-1f, 0f, 1f, 0f, sheenColors, sheenStops, Shader.TileMode.CLAMP)
    }

    private fun withAlpha(color: Int, a: Float): Int =
        Color.argb(
            (a.coerceIn(0f, 1f) * 255f).toInt(),
            Color.red(color),
            Color.green(color),
            Color.blue(color),
        )

    private fun smooth01(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private companion object {
        const val TAU = (PI * 2).toFloat()
        const val T_ENTER = 0.28f
        const val T_FADE = 0.45f
    }
}

/** 出帧线程：按屏幕 vsync 对表，抓画布与推进都在 [step]/[paint] 里，两种载体共用。 */
private class FoldLightDriver(
    private val step: (Float) -> Boolean,
    private val paint: () -> Unit,
    private val onDone: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    @Volatile private var alive = false
    @Volatile private var generation = 0
    private var thread: Thread? = null
    @Volatile private var looper: Looper? = null

    fun start() {
        synchronized(lock) {
            if (alive) return
            alive = true
            val gen = ++generation
            val t = Thread({
                Looper.prepare()
                val lp = Looper.myLooper()!!
                looper = lp
                val choreographer = Choreographer.getInstance()
                var last = 0L
                val callback = object : Choreographer.FrameCallback {
                    override fun doFrame(frameTimeNanos: Long) {
                        if (!alive || gen != generation) {
                            lp.quit()
                            return
                        }
                        val dt = if (last == 0L) 0f else
                            ((frameTimeNanos - last) / 1_000_000_000f).coerceAtMost(0.1f)
                        last = frameTimeNanos
                        if (step(dt)) {
                            alive = false
                            main.post(onDone)
                            lp.quit()
                            return
                        }
                        paint()
                        if (alive && gen == generation) {
                            choreographer.postFrameCallback(this)
                        } else {
                            lp.quit()
                        }
                    }
                }
                choreographer.postFrameCallback(callback)
                Looper.loop()
                if (looper === lp) looper = null
            }, "fold-light-field")
            t.isDaemon = true
            thread = t
            t.start()
        }
    }

    fun stop() {
        synchronized(lock) {
            alive = false
            generation++
            val lp = looper
            if (lp != null) Handler(lp).post { lp.quit() }
            val t = thread
            thread = null
            if (t != null) runCatching { t.join(300) }
        }
    }
}

/**
 * 加载遮罩用的载体：画在 [SurfaceView] 上、z-on-top，只盖自己那块 bounds。
 * 主线程被首屏取数、整页历史排版卡住时它照样在动（普通 View 靠主线程 invalidate，一卡就成一张静止的图）。
 */
class FoldLightFieldView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : SurfaceView(context, attrs, defStyleAttr), SurfaceHolder.Callback {

    private val engine = FoldLightEngine(ambient = false)
    private val driver = FoldLightDriver(
        step = { dt -> synchronized(engine) { engine.step(dt) } },
        paint = { paintFrame() },
        onDone = { onGone?.invoke() },
    )

    private var surfW = 0
    private var surfH = 0
    private var loadingValue: Boolean? = null

    var onGone: (() -> Unit)? = null
    var onFading: (() -> Unit)? = null

    init {
        // 透明底压在内容上面：遮罩在场上时内容区本来就是空的，淡掉时内容已经在下面露脸
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderOnTop(true)
        holder.addCallback(this)
        engine.onFading = { onFading?.invoke() }
        driver.start()
    }

    /** 加载中传 true（折面翻浪）；加载完成传 false（整层淡掉）。 */
    fun setLoading(value: Boolean) {
        if (loadingValue != value) {
            loadingValue = value
            synchronized(engine) { engine.syncTheme() }
            engine.setLoading(value)
        }
        driver.start()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        synchronized(engine) { engine.syncTheme() }
        driver.start()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfW = width
        surfH = height
        synchronized(engine) { engine.syncTheme() }
        driver.start()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        driver.stop()
    }

    override fun onDetachedFromWindow() {
        driver.stop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility == View.VISIBLE && isAttachedToWindow) driver.start() else driver.stop()
        super.onWindowVisibilityChanged(visibility)
    }

    private fun paintFrame() {
        if (surfW <= 0 || surfH <= 0) return
        val h = holder
        if (!h.surface.isValid) return
        val canvas = runCatching { h.lockCanvas() }.getOrNull() ?: return
        try {
            synchronized(engine) { engine.draw(canvas, surfW.toFloat(), surfH.toFloat()) }
        } finally {
            runCatching { h.unlockCanvasAndPost(canvas) }
        }
    }
}

/**
 * 整页背景用的载体：画在 [TextureView] 上，就是视图树里的普通一层，能压在顶栏和输入卡后面。
 * 代价是出帧要靠主线程合帧，页面卡住时会跟着停——所以只拿来当长期挂着的空态背景。
 */
class FoldLightBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : TextureView(context, attrs), TextureView.SurfaceTextureListener {

    private val engine = FoldLightEngine(ambient = true)
    private val driver = FoldLightDriver(
        step = { dt -> synchronized(engine) { engine.step(dt) } },
        paint = { paintFrame() },
        onDone = { onGone?.invoke() },
    )

    private var surfW = 0
    private var surfH = 0
    private var loadingValue: Boolean? = null

    var onGone: (() -> Unit)? = null
    var onFading: (() -> Unit)? = null

    init {
        isOpaque = false
        surfaceTextureListener = this
        engine.onFading = { onFading?.invoke() }
    }

    /** 空态背景一直挂着，loading 恒传 true；传 false 就淡掉。 */
    fun setLoading(value: Boolean) {
        if (loadingValue != value) {
            loadingValue = value
            synchronized(engine) { engine.syncTheme() }
            engine.setLoading(value)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isAvailable) driver.start()
    }

    override fun onDetachedFromWindow() {
        driver.stop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility == View.VISIBLE && isAttachedToWindow && isAvailable) driver.start() else driver.stop()
        super.onWindowVisibilityChanged(visibility)
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        surfW = width
        surfH = height
        synchronized(engine) { engine.syncTheme() }
        driver.start()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        surfW = width
        surfH = height
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        driver.stop()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    private fun paintFrame() {
        if (surfW <= 0 || surfH <= 0 || !isAvailable) return
        val canvas = runCatching { lockCanvas() }.getOrNull() ?: return
        try {
            synchronized(engine) { engine.draw(canvas, surfW.toFloat(), surfH.toFloat()) }
        } finally {
            runCatching { unlockCanvasAndPost(canvas) }
        }
    }
}

/**
 * Compose 侧用法：`FoldLightField(loading = landing, modifier = Modifier.fillMaxSize())`。
 *
 * loading 为 true 时一直播；变 false 时整层淡掉：开始淡掉时回调 [onFading]，
 * 完全淡掉后自己撤掉并回调 [onGone]。
 */
@Composable
fun FoldLightField(
    loading: Boolean,
    modifier: Modifier = Modifier,
    onFading: () -> Unit = {},
    onGone: () -> Unit = {},
    /** 铺在页面最底层当整页背景（能落在顶栏、输入卡后面）时传 true：走空态慢呼吸档、不铺底。 */
    behind: Boolean = false,
) {
    var present by remember { mutableStateOf(true) }
    if (!present) return
    val fading by rememberUpdatedState(onFading)
    val gone by rememberUpdatedState(onGone)
    if (behind) {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                FoldLightBackdropView(context).also { v ->
                    v.onFading = { fading() }
                    v.onGone = { present = false; gone() }
                }
            },
            update = { it.setLoading(loading) },
        )
    } else {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                FoldLightFieldView(context).also { v ->
                    v.onFading = { fading() }
                    v.onGone = { present = false; gone() }
                }
            },
            update = { it.setLoading(loading) },
        )
    }
}
