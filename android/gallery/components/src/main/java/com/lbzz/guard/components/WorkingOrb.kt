package com.lbzz.guard.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.AnimationUtils
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 「Working」点阵球——从 OpenCode 安卓版反编译出的 AGSL 着色器（7×7 点阵 + 菲涅尔边光 + 辉光）
 * 复刻成 Canvas 版：不依赖 RuntimeShader，minSdk 26 也能画。
 *
 * 视觉模型（与着色器同口径）：
 * - 7×7 格、格距 = 直径/7，只有落在球面内的格点可见；
 * - 每格亮度 P 由"从球心向外扫过的波"驱动，半径、亮度、光晕都随 P 变化；
 * - 圆点半径 ≈ (0.25 + 0.17·P^0.6) × 格距；
 * - 光晕 alpha ≈ 0.22·P²，边光是冰蓝→薄荷的斜向渐变（用户侧／代理侧两个色）；
 * - 球心有一层很淡的径向辉光，外层留 10% 的"wisp"余量防止光晕被裁。
 *
 * 性能（2026-11-13 掉帧修复）：旧版每帧、每个点都新建一个 RadialGradient —— 49 个点就是
 * 每帧 49 次着色器编译级分配，滑动手势里直接表现为"时不时卡一下"。现在：
 * - 光晕改成**一张预渲染的软圆位图**，按点半径缩放贴图，零分配；
 * - 球心辉光与边光各缓存一个 shader，尺寸没变就不重建；
 * - 帧率降到 30fps（1.9 秒一圈的扫波，30fps 完全够顺），滚动帧预算让给列表。
 *
 * 只用它表达"正在干活"，跑完就 [setRunning] false 停帧，不做常驻无限动画。
 */
class WorkingOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /**
     * 点阵球的四个状态（照 OpenCode：Orb 只在"正在干活"时出现，干完就交给复制按钮）。
     * - Thinking：思考中，慢呼吸、暗一档
     * - Working：调用工具/写代码，扫波快、最亮
     * - Waiting：等用户确认/等输入，冰蓝（用户侧颜色）缓慢脉动
     * - Stop：停止钮专用，红色（与危险动作同色系），扫波比执行再快一点
     * - Compacting：上下文压缩中，沿用停止钮的红，节奏放慢
     * - Idle：不在跑，不出现——调用方直接不挂这个 View
     */
    enum class Mode { Thinking, Working, Waiting, Stop, Compacting }

    private var mode = Mode.Thinking

    private val cols = 7
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var phase = 0f
    private var lastFrame = 0L
    private var running = true
    private var frameScheduled = false

    /** 用户侧冰蓝 / 代理侧薄荷绿（对应着色器 USER_BASE / AGENT_BASE）。 */
    private val userBase = intArrayOf(153, 230, 250)
    private val agentBase = intArrayOf(112, 232, 173)

    /** 浅色模式下整球单色黑：冰蓝与薄荷在浅底上发灰，看不出"在干活"。 */
    private fun mono(): IntArray {
        val argb = FathomColors.White.toArgb()
        return intArrayOf((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
    }

    /** 停止钮的红（对应 colors.xml 的 red / red_ink，另配一档更暗的起点色）。 */
    private val stopBase = intArrayOf(240, 106, 117)
    private val stopHi = intArrayOf(245, 140, 149)
    private val stopDim = intArrayOf(196, 74, 86)

    /** 0=静止、1=满强度；跑完收尾时降到 0。 */
    private var intensity = 1f

    /**
     * 只画点阵，不画外面那层玻璃球壳（球心辉光 + 边光）。
     * 2026-12-02 用户定：过程窗口左侧的点阵图不要玻璃面板，直接把点阵暴露在最外层。
     */
    private var bare = false

    /** 软圆光晕贴图（白色径向渐变，画的时候用 alpha 控制强度），一次生成、按尺寸复用。 */
    private var halo: android.graphics.Bitmap? = null

    /** 缓存 shader：几何没变就不重建（尺寸、强度档位为键）。 */
    private var glowShader: Shader? = null
    private var glowKey = ""
    private var rimShader: Shader? = null
    private var rimKey = ""

    /** 软圆贴图与复用的目标矩形：每帧只改坐标，不 new 对象。 */
    private val HALO_SRC = android.graphics.Rect(0, 0, HALO_PX, HALO_PX)
    private val HALO_DST = android.graphics.Rect()

    private val frame = object : Runnable {
        override fun run() {
            val now = AnimationUtils.currentAnimationTimeMillis()
            val dt = if (lastFrame == 0L) 0f else (now - lastFrame) / 1000f
            lastFrame = now
            // 每个状态自己的节奏：思考慢、执行快、等待中等
            phase = (phase + dt / periodFor(mode)) % 1f
            // 列表滚动期间只走相位不重绘：滚动帧预算优先给列表，抬手后自动恢复
            if (!scrollPaused) invalidate()
            frameScheduled = false
            if (isAttachedToWindow && visibility == VISIBLE) { frameScheduled = true; postDelayed(this, FRAME_MS) }
        }
    }

    init {
        rimPaint.strokeWidth = 1f
    }

    /** 切换状态：只换节奏与配色，不重建视图（OpenCode 也是同一颗球切 glow）。 */
    fun setMode(value: Mode) {
        if (mode == value) return
        mode = value
        glowKey = ""   // 配色变了，缓存作废
        rimKey = ""
        invalidate()
    }

    /** 打开"只留点阵"：去掉球心辉光与边光那层玻璃壳（过程窗口用，2026-12-02 用户定）。 */
    fun setBare(value: Boolean) {
        if (bare == value) return
        bare = value
        glowKey = ""
        rimKey = ""
        invalidate()
    }

    fun setRunning(value: Boolean) {
        if (running == value) return
        running = value
        if (value) {
            // 复跑时必须把强度拉回满值：上一轮停下时把 intensity 归零了，
            // 只恢复帧循环会让它继续画"透明球"——表现就是"按钮不见了"（2026-11-13 实测根因）
            intensity = 1f
            lastFrame = 0L
            frameScheduled = true
            postDelayed(frame, FRAME_MS)
            invalidate()
        } else {
            removeCallbacks(frame)
            frameScheduled = false
            intensity = 0f
            invalidate()
        }
    }

    /** 列表滚动时停帧（滚动帧预算优先给列表；静止后由调用方恢复）。 */
    fun setAnimating(value: Boolean) {
        if (!running) return
        if (value) {
            if (!frameScheduled) { lastFrame = 0L; frameScheduled = true; postDelayed(frame, FRAME_MS) }
        } else {
            removeCallbacks(frame)
            frameScheduled = false
        }
    }

    /** 画一帧静止的球（不跑动画）：给"过程跑完、只在历史里回看"的行用，
     *  避免一屏几十个点阵球各自 30fps 重绘把滚动拖垮。 */
    fun freeze() {
        removeCallbacks(frame)
        frameScheduled = false
        running = false
        intensity = 1f
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (running && !frameScheduled) {
            lastFrame = 0L
            frameScheduled = true
            postDelayed(frame, FRAME_MS)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frame)
        frameScheduled = false
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && running) {
            lastFrame = 0L
            frameScheduled = true
            postDelayed(frame, FRAME_MS)
        } else {
            removeCallbacks(frame)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        // 留 8% 给光晕溢出
        val radius = min(w, h) / 2f * 0.92f
        val pitch = radius * 2f / cols
        val off = (cols - 1) / 2f

        // 1. 球心辉光（shader 缓存：只有尺寸/强度/模式变了才重建）
        val lum = brightnessFor(mode) * intensity
        // bare：不铺这层玻璃壳，点阵直接落在页面底色上
        if (!bare) {
            val tint = tintFor(mode)
            val gk = "${w}x${h}:${(lum * 20).toInt()}:${mode.ordinal}:${FathomThemeState.dark}"
            if (glowKey != gk) {
                glowKey = gk
                glowShader = RadialGradient(
                    cx, cy, radius * 1.15f,
                    intArrayOf(Color.argb((46 * lum).toInt().coerceIn(0, 255), tint[0], tint[1], tint[2]), Color.TRANSPARENT),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            glowPaint.shader = glowShader
            canvas.drawCircle(cx, cy, radius * 1.15f, glowPaint)
        }

        // 2. 点阵
        val haloBmp = ensureHalo()
        // 思考：慢扫、暗；执行：快扫、亮；等待：中速、柔和
        val sweepSpeed = when (mode) {
            Mode.Thinking -> 1.1f
            Mode.Working -> 1.8f
            Mode.Waiting -> 1.4f
            Mode.Stop -> 2.0f
            Mode.Compacting -> 1.5f
        }
        val baseMin = when (mode) {
            Mode.Thinking -> 0.10f
            Mode.Working -> 0.18f
            Mode.Waiting -> 0.14f
            Mode.Stop -> 0.22f
            Mode.Compacting -> 0.20f
        }
        for (row in 0 until cols) {
            for (col in 0 until cols) {
                val dx = (col - off) * pitch
                val dy = (row - off) * pitch
                val distCells = hypot(dx, dy) / pitch
                if (distCells > 3.4f) continue // 只画球面内的格

                // 波从球心向外扫：distCells 越大越晚亮起来
                val wave = 0.5f + 0.5f * sin((phase * 2f * PI).toFloat() - distCells * sweepSpeed)
                val edgeFade = (1f - (distCells / 3.4f).pow(2.2f)).coerceIn(0f, 1f)
                val power = (baseMin + (1f - baseMin) * wave) * edgeFade * lum
                if (power <= 0.02f) continue

                val dotR = (0.25f + 0.17f * power.pow(0.6f)) * pitch
                val px = cx + dx
                val py = cy + dy

                // 光晕：贴一张预渲染软圆（比每帧新建 RadialGradient 便宜一个数量级）
                val haloA = (0.22f * power * power * 255).toInt().coerceIn(0, 255)
                if (haloA > 6) {
                    val hr = dotR * 2.4f
                    val c = colorAt(power)
                    corePaint.color = Color.argb(haloA, Color.red(c), Color.green(c), Color.blue(c))
                    val src = HALO_SRC
                    HALO_DST.set(
                        (px - hr).toInt(), (py - hr).toInt(),
                        (px + hr).toInt(), (py + hr).toInt(),
                    )
                    canvas.drawBitmap(haloBmp, src, HALO_DST, corePaint)
                }

                val c = colorAt(power)
                corePaint.color = Color.argb(
                    (255 * min(1f, power + 0.15f)).toInt().coerceIn(0, 255),
                    Color.red(c), Color.green(c), Color.blue(c),
                )
                canvas.drawCircle(px, py, dotR, corePaint)
            }
        }

        // 3. 边光：斜向渐变，只在球缘内侧（bare 时不要这圈壳）
        if (!bare && lum > 0.05f) {
            val rk = "${w}x${h}:${(lum * 20).toInt()}:${mode.ordinal}:${FathomThemeState.dark}"
            if (rimKey != rk) {
                rimKey = rk
                val a = (86 * lum).toInt()
                rimShader = LinearGradient(
                    cx - radius, cy - radius, cx + radius, cy + radius,
                    intArrayOf(argbA(fromTint(mode), a), Color.TRANSPARENT, argbA(toTint(mode), a)),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            rimPaint.shader = rimShader
            rimPaint.strokeWidth = (radius * 0.16f).coerceAtLeast(1f)
            canvas.drawCircle(cx, cy, radius - rimPaint.strokeWidth / 2f, rimPaint)
        }
    }

    /** 浅色模式除红语义（停止/压缩）外一律单色黑；红色不跟主题改。 */
    private fun isMono(m: Mode): Boolean =
        m != Mode.Stop && m != Mode.Compacting && !FathomThemeState.dark

    /** 每个状态的节奏（秒/圈）：思考慢、执行快、等待缓。 */
    private fun periodFor(m: Mode): Float = when (m) {
        Mode.Thinking -> 2.6f
        Mode.Working -> 1.6f
        Mode.Waiting -> 2.0f
        Mode.Stop -> 1.3f
        Mode.Compacting -> 1.8f
    }

    /** 每个状态的亮度：只有执行中是满亮，其余压暗，一眼分得出"还在想"和"在动手"。 */
    private fun brightnessFor(m: Mode): Float = when (m) {
        Mode.Thinking -> 0.55f
        Mode.Working -> 1f
        Mode.Waiting -> 0.7f
        Mode.Stop -> 0.92f
        Mode.Compacting -> 0.92f
    }

    /** 主色调：思考偏中性灰蓝、执行偏代理薄荷、等待偏用户冰蓝（对着色器两端色的取舍）。 */
    private fun tintFor(m: Mode): IntArray = if (isMono(m)) mono() else when (m) {
        Mode.Thinking -> intArrayOf(150, 190, 210)
        Mode.Working -> agentBase
        Mode.Waiting -> userBase
        Mode.Stop -> stopBase
        Mode.Compacting -> stopBase
    }

    private fun fromTint(m: Mode): IntArray = if (isMono(m)) mono() else when (m) {
        Mode.Thinking -> intArrayOf(140, 170, 190)
        Mode.Working -> userBase
        Mode.Waiting -> userBase
        Mode.Stop -> stopDim
        Mode.Compacting -> stopDim
    }

    private fun toTint(m: Mode): IntArray = if (isMono(m)) mono() else when (m) {
        Mode.Thinking -> intArrayOf(160, 200, 210)
        Mode.Working -> agentBase
        Mode.Waiting -> agentBase
        Mode.Stop -> stopHi
        Mode.Compacting -> stopHi
    }

    /** 预渲染的白色软圆：中心不透明，边缘平滑到 0，alpha 由绘制时的 paint 颜色决定。 */
    private fun ensureHalo(): android.graphics.Bitmap {
        halo?.let { return it }
        val size = HALO_PX
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ALPHA_8)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(
            size / 2f, size / 2f, size / 2f,
            intArrayOf(0xFFFFFFFF.toInt(), 0x00000000),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawCircle(size / 2f, size / 2f, size / 2f, p)
        halo = bmp
        return bmp
    }

    /** P 高时偏代理侧薄荷，低时偏用户侧冰蓝（对应着色器 neutral→accent 混色）。 */
    private fun colorAt(power: Float): Int {
        if (isMono(mode)) {
            val m = mono()
            return Color.rgb(m[0], m[1], m[2])
        }
        val t = power.coerceIn(0f, 1f)
        val from = when (mode) {
            Mode.Thinking -> intArrayOf(140, 170, 190)
            Mode.Stop, Mode.Compacting -> stopDim
            else -> userBase
        }
        val to = when (mode) {
            Mode.Thinking -> intArrayOf(160, 200, 210)
            Mode.Waiting -> userBase
            Mode.Working -> agentBase
            Mode.Stop, Mode.Compacting -> stopBase
        }
        val r = (from[0] + (to[0] - from[0]) * t).toInt().coerceIn(0, 255)
        val g = (from[1] + (to[1] - from[1]) * t).toInt().coerceIn(0, 255)
        val b = (from[2] + (to[2] - from[2]) * t).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun argbA(rgb: IntArray, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), rgb[0], rgb[1], rgb[2])

    companion object {
        /** 30fps：够表现扫波，又把帧预算留给列表滚动。 */
        private const val FRAME_MS = 33L

        /** 光晕贴图边长（像素）：18dp 的球在 3x 屏上是 54px，64 足够。 */
        private const val HALO_PX = 64

        /** 列表滚动中：只走相位不重绘（全局，避免每颗球各自判断滚动状态）。 */
        @Volatile
        var scrollPaused = false
    }
}

/**
 * 滚动停帧开关：页面把自己的滚动状态推进来，合并成一颗全局开关。
 *
 * 聊天页与首页在 [androidx.compose.foundation.pager.HorizontalPager] 里同时存活，
 * 两边都要报，才不会出现"一边滚完把另一边正在滚的也放开"。
 */
object ScrollPause {
    @Volatile private var chatScrolling = false
    @Volatile private var homeScrolling = false

    fun chat(scrolling: Boolean) {
        chatScrolling = scrolling
        WorkingOrbView.scrollPaused = chatScrolling || homeScrolling
    }

    fun home(scrolling: Boolean) {
        homeScrolling = scrolling
        WorkingOrbView.scrollPaused = chatScrolling || homeScrolling
    }
}

/** Compose 侧用法：`WorkingOrb(Modifier.size(18.dp))`。 */
@Composable
fun WorkingOrb(
    modifier: Modifier = Modifier,
    running: Boolean = true,
    mode: WorkingOrbView.Mode = WorkingOrbView.Mode.Thinking,
    bare: Boolean = false,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WorkingOrbView(context).also {
                it.setMode(mode)
                it.setBare(bare)
                it.setRunning(running)
            }
        },
        update = {
            it.setMode(mode)
            it.setBare(bare)
            it.setRunning(running)
        },
    )
}
