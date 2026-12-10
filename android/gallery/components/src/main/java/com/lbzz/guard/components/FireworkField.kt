package com.lbzz.guard.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.SurfaceHolder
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
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 「烟花」整屏点阵——铺满整个页面，烟花一颗接一颗从下往上打、在高处炸开。
 *
 * 视觉口径与语音转写那块点阵同一套（2026-12-07 用户定）：
 * - 点钉死在格点上不挪位，点径只跟亮度走；格距 2.6dp，屏幕大到点太多时整体放大一档；
 * - 每颗烟花升空的快慢、横向漂移、爆开的高度与横向位置、爆开半径、火星数量都不一样；
 * - 爆点是任取的：横着铺满整幅、纵向落在 8%～72% 之间还各抖两三个点，绝不落成一排；
 * - 火星从爆点向外冲、带阻力很快就慢下来，个别大颗闪一下十字星芒，随后垂落、闪烁、熄灭；
 * - 升空的尾巴和炸开的中心留一层烟，浓淡不一，慢慢淡掉。
 *
 * 加载完成由 [setLoading] false 触发一次：停止发射，整屏一起淡掉，播完停帧并回调 [onGone]。
 */
internal class FireworkEngine(
    private val density: Float,
    /** 当背景长期挂着时用：发射间隔拉长，屏幕上同时炸着的烟花少一些。 */
    private val sparse: Boolean,
) {

    private enum class Phase { Enter, Hold, Fade, Done }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val main = Handler(Looper.getMainLooper())

    private var phase = Phase.Enter
    private var phaseT = 0f
    private var t = 0f
    private var snap = true
    private var alpha = 1f

    @Volatile private var loading = true

    // 主题只在主线程取一次存成颜色值：渲染线程不碰 Compose 的主题状态
    @Volatile private var ink = 0
    @Volatile private var core = 0

    /** 浅色底（米白纸面）：亮处得靠一圈暗晕托出来，不能照深色那套直接点白。 */
    @Volatile private var light = false
    @Volatile private var ashDim = 0
    @Volatile private var ashBright = 0

    /** 淡掉播完回调一次（在主线程）：调用方据此把这张点阵撤掉。 */
    var onFading: (() -> Unit)? = null

    // 点阵（按尺寸重建；调用方保证都在同一把锁里动）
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

    /** 底图要重画：尺寸变了或主题换了。 */
    private var baseDirty = true

    private val bursts = ArrayList<Firework>()
    private var nextN = 0
    private var nextT = 0f

    /** 左右壁：各留出最外一列，点阵不会贴到屏幕边上。 */
    private val lo = 1f
    private val hi: Float get() = (cols - 2).toFloat()
    private val hw: Float get() = hi - lo

    /** 发射点在屏幕下方外侧。 */
    private val launchY: Float get() = rows + 6f

    /** 加载中传 true（烟花一直打）；加载完成传 false（停止发射，整屏淡掉）。 */
    fun setLoading(value: Boolean) {
        loading = value
    }

    fun syncTheme() {
        ink = FathomColors.White.toArgb()
        light = !FathomThemeState.dark
        // 两套都往纯白推：深色里白芯本来就亮；浅色里白芯底下会先铺一层暗晕，
        // 所以它落在米白纸上也能显出来（早先浅色不推白，只剩灰点在动）
        core = Color.WHITE
        ashDim = FathomColors.MutedDim.toArgb()
        ashBright = FathomColors.Muted.toArgb()
        baseDirty = true
    }

    fun resize(w: Float, h: Float) {
        if (w > 0f && h > 0f) ensureLattice(w, h)
    }

    /** 推进一帧；返回 true 表示淡出播完。 */
    fun step(dt: Float): Boolean {
        val want = loading
        if (want && phase != Phase.Enter && phase != Phase.Hold) {
            phase = Phase.Enter
            phaseT = 0f
            t = 0f
            nextT = 0f
            bursts.clear()
            // 一露面场上就得有烟花：先补几颗「已经在半路 / 刚刚炸开」的，不然头半秒屏幕是空的
            if (rows > 0) {
                val r = Rnd(PREWARM_SEED)
                repeat(if (sparse) PREWARM_SPARSE else PREWARM) {
                    bursts.add(spawn(nextN++, -r.next() * 2.1f - 0.1f))
                }
            }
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

    /**
     * 一颗烟花：升空参数 + 炸开后的若干层壳 + 炸开的灰。
     *
     * 七种打法轮流出现，半径、火星数、垂落快慢、拖尾长短都不一样：
     * 牡丹（球状均匀）、柳枝（慢、垂得重、拖得久）、环形（正圆等分）、
     * 菊花（外圈 + 中心一小团，两下错开）、棕榈（十几根粗火星甩得很远）、
     * 碎金（密密麻麻的小火星，长时间闪）、双爆（两个爆点前后错开）。
     */
    private fun spawn(n: Int, t0: Float): Firework {
        // 种子必须打散：按序号线性去种，相邻两颗会排出一条固定的节奏（看着像往一个方向挪）
        val r = Rnd(seedOf(n))
        val rise = 0.52f + r.next() * 0.44f
        // 爆点横向、纵向都是三角分布（两次取样求平均）：中间的权重大，两端偶尔到一次。
        // 纵向两端放开——最高的能贴到顶栏下面、最低的落到输入卡上方，只是概率很低
        val ux = (r.next() + r.next()) * 0.5f
        val bx = (lo + 5f + (hw - 10f) * (0.10f + 0.80f * ux) + (r.next() - 0.5f) * 3.5f)
            .coerceIn(lo + 4.5f, hi - 4.5f)
        val uy = (r.next() + r.next()) * 0.5f
        val by = (rows * (0.03f + 0.71f * uy) + (r.next() - 0.5f) * 3.5f)
            .coerceIn(rows * 0.02f, rows * 0.74f)
        // 升空方向：从爆点斜下方射进来，偏多少随机；弧线中途偏出去、到爆点收回正位。
        // 发射点嵌在爆点正下方（扣掉这次偏多少），不然头一路升到这儿、炸开却挪到别处，
        // 看着就像飞上去没了
        val lean = (r.next() - 0.5f) * 22f
        val arc = (r.next() - 0.5f) * 7f
        val launchX = (bx - lean).coerceIn(lo + 0.5f, hi - 0.5f)
        val kind = (r.next() * 7f).toInt()
        val base = 12f + r.next() * 14f
        val shells = ArrayList<Shell>(2)
        when (kind) {
            // 牡丹：球状炸开，快、齐、亮
            0 -> shells.add(
                shell(
                    r, 0f, 0f, 0f, 68 + (r.next() * 40f).toInt(), base,
                    spreadJitter = 0.34f, dirJitter = 1f, tau = 0.26f + r.next() * 0.1f,
                    life = 0.9f + r.next() * 0.35f, grav = 14f + r.next() * 8f,
                    amp = 1f, size = 0.6f, halo = 0.1f, flash = 1.2f,
                ),
            )
            // 柳枝：飞得慢、垂得重、拖得久，火星少
            1 -> shells.add(
                shell(
                    r, 0f, 0f, 0f, 38 + (r.next() * 24f).toInt(), base * 1.1f,
                    spreadJitter = 0.4f, dirJitter = 1f, tau = 0.62f + r.next() * 0.25f,
                    life = 1.7f + r.next() * 0.7f, grav = 7f + r.next() * 4f,
                    amp = 0.9f, size = 0.72f, halo = 0.05f, flash = 1f,
                ),
            )
            // 环形：方向几乎等分，一圈正圆
            2 -> shells.add(
                shell(
                    r, 0f, 0f, 0f, 58 + (r.next() * 30f).toInt(), base * 1.15f,
                    spreadJitter = 0.06f, dirJitter = 0.18f, tau = 0.2f + r.next() * 0.08f,
                    life = 0.85f + r.next() * 0.3f, grav = 9f + r.next() * 6f,
                    amp = 1.15f, size = 0.55f, halo = 0.18f, flash = 1.25f,
                ),
            )
            // 菊花：先炸一圈，再在中心补一小团，两下错开
            3 -> {
                shells.add(
                    shell(
                        r, 0f, 0f, 0f, 52 + (r.next() * 26f).toInt(), base * 1.2f,
                        spreadJitter = 0.2f, dirJitter = 0.35f, tau = 0.3f + r.next() * 0.12f,
                        life = 1.1f + r.next() * 0.4f, grav = 11f + r.next() * 7f,
                        amp = 1f, size = 0.58f, halo = 0.1f, flash = 1.2f,
                    ),
                )
                shells.add(
                    shell(
                        r, 0f, 0f, 0.08f + r.next() * 0.1f,
                        26 + (r.next() * 20f).toInt(), base * 0.42f,
                        spreadJitter = 0.45f, dirJitter = 1f, tau = 0.22f + r.next() * 0.1f,
                        life = 0.8f + r.next() * 0.35f, grav = 12f + r.next() * 8f,
                        amp = 1.25f, size = 0.62f, halo = 0.22f, flash = 0.9f,
                    ),
                )
            }
            // 棕榈：十几根粗火星，甩得特别远，垂得慢
            4 -> shells.add(
                shell(
                    r, 0f, 0f, 0f, 10 + (r.next() * 8f).toInt(), base * 1.9f,
                    spreadJitter = 0.22f, dirJitter = 0.3f, tau = 0.5f + r.next() * 0.2f,
                    life = 1.5f + r.next() * 0.6f, grav = 6f + r.next() * 3f,
                    amp = 1.25f, size = 1f, halo = 0.3f, flash = 1.3f,
                ),
            )
            // 碎金：密密麻麻的小火星，长时间明灭
            5 -> shells.add(
                shell(
                    r, 0f, 0f, 0f, 92 + (r.next() * 44f).toInt(), base * 0.95f,
                    spreadJitter = 0.5f, dirJitter = 1f, tau = 0.34f + r.next() * 0.14f,
                    life = 1.5f + r.next() * 0.7f, grav = 10f + r.next() * 8f,
                    amp = 0.8f, size = 0.46f, halo = 0.24f, flash = 1.15f, twScale = 1.9f,
                ),
            )
            // 双爆：两个爆点横向错开一截，第二下晚一点点
            else -> {
                val dx = (12f + r.next() * 16f) * (if (r.next() < 0.5f) -1f else 1f)
                val dy = -8f + r.next() * 20f
                shells.add(
                    shell(
                        r, 0f, 0f, 0f, 60 + (r.next() * 30f).toInt(), base,
                        spreadJitter = 0.35f, dirJitter = 1f, tau = 0.26f,
                        life = 0.95f, grav = 14f, amp = 1f, size = 0.57f, halo = 0.1f,
                        flash = 1.15f,
                    ),
                )
                shells.add(
                    shell(
                        r, dx, dy, 0.18f + r.next() * 0.2f, 40 + (r.next() * 30f).toInt(),
                        base * 0.75f, spreadJitter = 0.4f, dirJitter = 0.8f, tau = 0.28f,
                        life = 1f, grav = 13f, amp = 1f, size = 0.55f, halo = 0.12f,
                        flash = 1f,
                    ),
                )
            }
        }
        // 炸开之后掉下来的灰：打在炸开的那个圈上，先原地闪，再往下掉
        val grainCount = when (kind) {
            1, 4 -> 26 + (r.next() * 22f).toInt()
            5 -> 60 + (r.next() * 40f).toInt()
            else -> 40 + (r.next() * 34f).toInt()
        }
        var tail = 0f
        val grains = Array(grainCount) {
            val ang = r.next() * TAU
            val rad = base * (0.2f + 0.9f * sqrt(r.next()))
            val tw = 0.45f + r.next() * 1.1f
            tail = max(tail, 0.35f + tw + GRAIN_FALL)
            Grain(
                dx = cos(ang) * rad,
                dy = sin(ang) * rad * 0.85f,
                birth = r.next() * 0.35f,
                amp = 0.5f + r.next() * 0.55f,
                w = 12f + r.next() * 16f,
                ph = r.next() * TAU,
                tw = tw,
                grav = 14f + r.next() * 18f,
                drift = -3.2f + r.next() * 6.4f,
                big = r.next() < 0.12f,
            )
        }
        return Firework(
            t0 = t0,
            rise = rise,
            riseX = launchX,
            arc = arc,
            bx = bx,
            by = by,
            ash = 0.45f + r.next() * 0.5f,
            shells = shells,
            grains = grains,
            // 淡出从最后一层火星熄灭、最后一把灰落完起算，再多留半秒
            endAge = rise + 0.5f + max(shells.maxOf { it.end }, tail),
        )
    }

    /** 一层火星：同一爆点、同一时刻炸开的一片。 */
    private fun shell(
        r: Rnd,
        dx: Float,
        dy: Float,
        delay: Float,
        count: Int,
        spread: Float,
        spreadJitter: Float,
        dirJitter: Float,
        tau: Float,
        life: Float,
        grav: Float,
        amp: Float,
        size: Float,
        halo: Float,
        flash: Float,
        twScale: Float = 1f,
    ): Shell {
        var end = delay
        val sparks = Array(count) { i ->
            // 方向：正圆就是等分；抖得越厉害越像随意溅开的一团
            val ang = TAU * (i + (r.next() - 0.5f) * dirJitter) / count
            var reach = spread * (1f - spreadJitter * r.next())
            // 少量火星甩得特别远：边缘不是一刀齐的圆
            if (r.next() < 0.07f) reach *= 1.6f
            val sLife = life * (0.72f + r.next() * 0.6f)
            val sDelay = if (r.next() < 0.16f) 0.05f + r.next() * 0.2f else 0f
            end = max(end, delay + sDelay + sLife)
            Spark(
                dx = cos(ang),
                dy = sin(ang),
                reach = reach,
                tau = tau * (0.8f + r.next() * 0.45f),
                life = sLife,
                delay = sDelay,
                amp = amp * (0.8f + r.next() * 0.45f),
                grav = grav * (0.7f + r.next() * 0.65f),
                twF = (9f + r.next() * 17f) * twScale,
                twP = r.next() * TAU,
                size = size * (0.85f + r.next() * 0.35f),
                halo = r.next() < halo,
            )
        }
        return Shell(dx, dy, delay, flash, sparks, end)
    }

    /** 把这一帧的亮度场算出来：底光、烟花、火星、烟。 */
    private fun field() {
        val columns = cols
        val rowCount = rows
        if (columns == 0 || rowCount == 0) return
        val time = t
        if (phase == Phase.Enter || phase == Phase.Hold) {
            // 发射间隔忽长忽短，偶尔连着打两颗，场上数量不固定
            while (nextT <= time) {
                bursts.add(spawn(nextN, nextT))
                val r = Rnd(seedOf(nextN) xor 0x5BF03635)
                val gap = if (sparse) GAP_SPARSE else GAP_BUSY
                nextT += gap * (0.35f + r.next() * 1.9f)
                nextN++
            }
        }
        var keep = 0
        for (k in bursts.indices) {
            val f = bursts[k]
            if (time - f.t0 <= f.endAge) bursts[keep++] = f
        }
        while (bursts.size > keep) bursts.removeAt(bursts.size - 1)

        val total = columns * rowCount
        for (n in 0 until total) {
            tgt[n] = BASE * edge[n]
            fresh[n] = 0f
            ashTgt[n] = 0f
        }

        for (f in bursts) {
            val age = time - f.t0
            if (age < 0f) continue
            if (age < f.rise) {
                // ---- 升空：一颗带尾巴的亮点，尾巴往回挂三四个采样点 ----
                val u = age / f.rise
                val hx = f.riseX + (f.bx - f.riseX) * u + f.arc * sin(u * PI.toFloat())
                val hy = launchY + (f.by - launchY) * u
                val flick = 0.88f + 0.12f * sin(time * 34f + f.arc)
                splat(hx, hy, 1.25f * flick, 0.72f)
                splat(hx, hy, 0.32f * flick, 1.7f)
                for (k in 1..TAIL_DOTS) {
                    val uk = u - k * 0.022f
                    if (uk < 0f) break
                    val tx = f.riseX + (f.bx - f.riseX) * uk + f.arc * sin(uk * PI.toFloat())
                    val ty = launchY + (f.by - launchY) * uk
                    val kv = (1f - k.toFloat() / (TAIL_DOTS + 1)) * 0.75f
                    splat(tx, ty, kv * flick, 0.45f)
                }
                // 一路拖一条淡烟
                ashAt(hx, hy, 0.9f, 0.3f * f.ash)
            } else {
                val a = age - f.rise
                for (sh in f.shells) {
                    // 一层一层的壳：菊花、双爆是后面那层晚一点再炸
                    val g = a - sh.delay
                    if (g < 0f) continue
                    val cx = f.bx + sh.dx
                    val cy = f.by + sh.dy
                    // ---- 炸开那一下的闪光：一小片白，很快收掉 ----
                    if (g < 0.3f) {
                        splat(cx, cy, sh.flash * exp(-g / 0.07f), 0.7f + 2.2f * smooth01(g / 0.12f))
                    }
                    // ---- 火星：向外冲，阻力一刹就慢下来，随后垂落、闪烁、熄灭 ----
                    for (s in sh.sparks) {
                        val sg = g - s.delay
                        if (sg < 0f || sg > s.life) continue
                        val travel = s.reach * (1f - exp(-sg / s.tau))
                        val px = cx + s.dx * travel
                        val py = cy + s.dy * travel + 0.5f * s.grav * sg * sg
                        if (py > rowCount + 2f || px < -3f || px > columns + 3f) continue
                        val k = sg / s.life
                        val decay = (1f - k) * (1f - k)
                        val hot = 0.9f * exp(-sg / 0.09f)
                        val flick = 0.72f + 0.28f * sin(sg * s.twF + s.twP)
                        val v = s.amp * (decay * flick + hot)
                        if (v < 0.02f) continue
                        splat(px, py, v, s.size)
                        // 少数大颗的闪一下十字星芒
                        if (s.halo && v > 0.6f) {
                            val c = v * 0.4f
                            splat(px - 1.3f, py, c, 0.3f)
                            splat(px + 1.3f, py, c, 0.3f)
                            splat(px, py - 1.3f, c, 0.3f)
                            splat(px, py + 1.3f, c, 0.3f)
                        }
                    }
                }
                // ---- 灰：炸开时撒在圈上，先原地闪，闪完才往下掉 ----
                for (d in f.grains) {
                    val g = a - d.birth
                    if (g < 0f) continue
                    val twinkling = g < d.tw
                    val fa = if (twinkling) 0f else g - d.tw
                    if (fa > GRAIN_FALL) continue
                    val gx = f.bx + d.dx + d.drift * fa
                    val gy = f.by + d.dy + 0.5f * d.grav * fa * fa
                    if (gy > rowCount + 2f) continue
                    val v = if (twinkling) {
                        val tw1 = 0.5f + 0.5f * sin(g * d.w + d.ph)
                        val tw2 = 0.5f + 0.5f * sin(g * d.w * 2.3f + d.ph * 1.7f)
                        d.amp * (0.22f + 0.78f * tw1.pow(2.2f) * (0.6f + 0.4f * tw2)) *
                            smooth01(g / d.tw / 0.12f)
                    } else {
                        // 落的时候还带一点明灭，像灰烬翻面
                        val flick = 0.8f + 0.2f * sin(fa * d.w * 1.4f + d.ph)
                        d.amp * 0.5f * flick * (1f - 0.9f * smooth01(fa / GRAIN_FALL))
                    }
                    splat(gx, gy, v, 0.46f)
                    // 少数大颗的闪一下十字星芒，像碎金子
                    if (d.big && twinkling && v > 0.7f) {
                        val c = (v - 0.7f) * 0.55f
                        splat(gx - 1f, gy, c, 0.3f)
                        splat(gx + 1f, gy, c, 0.3f)
                        splat(gx, gy - 1f, c, 0.3f)
                        splat(gx, gy + 1f, c, 0.3f)
                    }
                }
                // ---- 炸点散开的一团烟 ----
                if (a < 0.9f) ashAt(f.bx, f.by, 2.4f + a * 2.6f, 0.55f * f.ash * (1f - a / 0.9f))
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
            // 烟：熏上去慢慢显出来（淡入），烟花过去后拖一阵才散（淡出）
            val at = ashTgt[n]
            val a = ash[n]
            ash[n] = a + (at - a) * (if (at > a) ashRise else ashFall)
        }
    }

    /** 往点阵上叠一个高斯亮点：采样窗控制在 ±2σ，火星再多也不至于逐屏刷。 */
    private fun splat(x: Float, y: Float, v: Float, sigma: Float) {
        if (v <= 0.004f) return
        val reach = sigma * 2f
        val i0 = max(0, floor(x - reach).toInt())
        val i1 = min(cols - 1, floor(x + reach).toInt())
        val j0 = max(0, floor(y - reach).toInt())
        val j1 = min(rows - 1, floor(y + reach).toInt())
        if (i1 < i0 || j1 < j0) return
        val two = 2f * sigma * sigma
        for (j in j0..j1) {
            val dy = j - y
            for (i in i0..i1) {
                val dx = i - x
                val g = exp(-(dx * dx + dy * dy) / two)
                if (g < 0.02f) continue
                val n = j * cols + i
                val e = edge[n]
                val s = v * g * e
                val sum = tgt[n] + s
                tgt[n] = if (sum > 1f) 1f else sum
                if (s > fresh[n]) fresh[n] = if (s > 1f) 1f else s
            }
        }
    }

    /** 烟只铺一层印子：同一块地方反复盖也只取最浓的那次。 */
    private fun ashAt(x: Float, y: Float, r: Float, v: Float) {
        if (v <= 0.01f) return
        val i0 = max(0, floor(x - r).toInt())
        val i1 = min(cols - 1, floor(x + r).toInt())
        val j0 = max(0, floor(y - r).toInt())
        val j1 = min(rows - 1, floor(y + r).toInt())
        for (j in j0..j1) {
            val dy = j - y
            for (i in i0..i1) {
                val dx = i - x
                val d = sqrt(dx * dx + dy * dy) / r
                if (d > 1f) continue
                val n = j * cols + i
                val k = (1f - d * d) * v * ashNoise[n]
                if (k > ashTgt[n]) ashTgt[n] = k
            }
        }
    }

    private fun ensureLattice(w: Float, h: Float) {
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
        // 靠边几列暗一点：整屏点阵像一块发光的屏，不是一张方板。
        // 上下两端不压暗（2026-12-10 用户定：点阵要一直铺到屏幕上下两端）。
        val minDim = min(c, r)
        val rnd = Rnd(c * 131 + r * 17 + 7)
        for (j in 0 until r) {
            for (i in 0 until c) {
                val k = j * c + i
                val nearX = min(i, c - 1 - i) / (0.22f * minDim)
                val nearY = min(j, r - 1 - j) / (0.03f * minDim)
                edge[k] = (1f - 0.5f * smooth01(1f - nearX)) * (1f - 0.5f * smooth01(1f - nearY))
                // 烟的浓淡：大片起伏 + 逐点抖动，所以不是一整片均匀的灰
                val blotch = 0.55f +
                    0.26f * sin(i * 0.21f + j * 0.13f) +
                    0.2f * sin(i * 0.07f - j * 0.31f + 1.7f)
                ashNoise[k] = (blotch + (rnd.next() - 0.5f) * 0.36f).coerceIn(0.15f, 1f)
            }
        }
        bursts.clear()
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
        val baseR = (0.25f + 0.17f * BASE.pow(0.6f)) * pitch * (if (light) 1.15f else 1f)
        val r = (ink shr 16) and 0xFF
        val g = (ink shr 8) and 0xFF
        val b = ink and 0xFF
        for (j in 0 until rows) {
            val y = cy + (j - oy) * pitch
            for (i in 0 until cols) {
                val al = if (light) 0.19f * edge[j * cols + i] + 0.012f
                else 0.25f * edge[j * cols + i] + 0.015f
                dotPaint.color = Color.argb((255 * al).toInt().coerceIn(0, 255), r, g, b)
                c.drawCircle(cx + (i - ox) * pitch, y, baseR, dotPaint)
            }
        }
    }

    fun draw(canvas: Canvas, w: Float, h: Float) {
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        if (w <= 0f || h <= 0f) return
        ensureLattice(w, h)
        val columns = cols
        val rowCount = rows
        if (columns == 0 || rowCount == 0) return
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
        // 浅色下点径略放大：纸面上小点没劲；只放一点，放多了每帧光栅化的面积翻倍
        val dotScale = if (light) 1.12f else 1f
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
                // 暗点已经在底图里：只有被烟花、烟熏亮的地方才逐点画
                if (power <= BATCH_MAX && soot < 0.02f) continue
                val x = cx + (i - ox) * pitch
                val fr = fresh[n]
                // 烟层：浓的地方往亮灰靠、淡的地方停在暗灰
                if (soot >= 0.02f) {
                    val ar = if (light) 0.08f + 0.26f * soot else 0.16f + 0.5f * soot
                    val r = lerpByte(ashDim, ashBright, soot, 16)
                    val g = lerpByte(ashDim, ashBright, soot, 8)
                    val b = lerpByte(ashDim, ashBright, soot, 0)
                    val rad = (0.25f + 0.17f * soot.pow(0.6f)) * pitch
                    val sootSpread = if (light) 0.05f else 0.1f
                    dotPaint.color = Color.argb((255 * sootSpread * soot * a).toInt().coerceIn(0, 255), r, g, b)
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
                val dotR = baseR * (1f + GROW * bulge + GROW * 0.6f * fr * bulge) * pitch *
                    dotScale
                val coreT = min(0.9f, power * power * 1.1f) * (0.3f + 0.7f * fr)
                val r = lerpByte(ink, core, coreT, 16)
                val g = lerpByte(ink, core, coreT, 8)
                val b = lerpByte(ink, core, coreT, 0)
                // 只让亮的地方留一点外扩，暗点不要糊成一片。
                // 浅色跟深色是同一套结构（一个点最多两个圆）：只是外扩这圈换成墨色、略重，
                // 当成白芯底下的托，白点才在米白纸上显出来
                if (power > 0.05f) {
                    if (light) {
                        val ir = (ink shr 16) and 0xFF
                        val ig = (ink shr 8) and 0xFF
                        val ib = ink and 0xFF
                        dotPaint.color = Color.argb(
                            (255 * 0.26f * power * power * a).toInt().coerceIn(0, 255), ir, ig, ib,
                        )
                        canvas.drawCircle(x, y, dotR * (2.4f + 2.2f * GROW * bulge), dotPaint)
                    } else {
                        dotPaint.color = Color.argb(
                            (255 * 0.132f * power * power * a).toInt().coerceIn(0, 255), r, g, b,
                        )
                        canvas.drawCircle(x, y, dotR * (2f + 2.4f * GROW * bulge), dotPaint)
                    }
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

    /** 一颗烟花：升空轨迹 + 爆点 + 炸开的几层壳 + 掉下来的灰。 */
    private class Firework(
        val t0: Float,
        /** 从发射到爆开要多久（秒）。 */
        val rise: Float,
        /** 发射点的列。 */
        val riseX: Float,
        /** 上升途中向外拱出去多少（点）：中段偏得多、到爆点收回正位。 */
        val arc: Float,
        /** 爆点列、爆点行（点）。 */
        val bx: Float,
        val by: Float,
        /** 这颗烟花留下的烟有多重：每颗不一样。 */
        val ash: Float,
        val shells: ArrayList<Shell>,
        val grains: Array<Grain>,
        /** 从发射起多久之后可以丢掉了。 */
        val endAge: Float,
    )

    /** 一层壳：自己一个爆点偏移、自己一个炸开时刻。 */
    private class Shell(
        val dx: Float,
        val dy: Float,
        /** 相对爆开的延迟：菊花、双爆的第二层晚一点。 */
        val delay: Float,
        val flash: Float,
        val sparks: Array<Spark>,
        /** 这层火星全部熄灭的时刻（相对爆开）。 */
        val end: Float,
    )

    /** 一粒火星：方向、冲多远、多快慢下来、亮多久，全是自己的。 */
    private class Spark(
        val dx: Float,
        val dy: Float,
        val reach: Float,
        val tau: Float,
        val life: Float,
        val delay: Float,
        val amp: Float,
        val grav: Float,
        val twF: Float,
        val twP: Float,
        val size: Float,
        val halo: Boolean,
    )

    /** 一粒灰：炸开时撒出去，先原地闪，闪够自己的时长再往下掉。 */
    private class Grain(
        val dx: Float,
        val dy: Float,
        val birth: Float,
        val amp: Float,
        val w: Float,
        val ph: Float,
        val tw: Float,
        val grav: Float,
        val drift: Float,
        val big: Boolean,
    )

    /**
     * 序号打散成种子（splitmix32）：相邻序号种出来的烟花必须毫不相干，
     * 否则一条条看下去就是同一个模子按固定步长平移，一眼能看出规律。
     */
    private fun seedOf(n: Int): Int {
        var z = n + 0x9E3779B9.toInt()
        z = (z xor (z ushr 16)) * 0x85EBCA6B.toInt()
        z = (z xor (z ushr 13)) * 0xC2B2AE35.toInt()
        return z xor (z ushr 16)
    }

    /** 小号 xorshift32：同一个种子给出同一串数，序列本身也不成节奏。 */
    private class Rnd(seed: Int) {
        private var s = if (seed == 0) 0x9E3779B9.toInt() else seed
        fun next(): Float {
            s = s xor (s shl 13)
            s = s xor (s ushr 17)
            s = s xor (s shl 5)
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

        /** 升空尾巴往回挂几个采样点。 */
        private const val TAIL_DOTS = 5

        /** 两颗烟花的平均间隔（秒），实际忽长忽短。 */
        private const val GAP_BUSY = 0.42f
        private const val GAP_SPARSE = 1.15f

        /** 一开场先补几颗已经在半路的烟花，屏幕一露面就不是空的。 */
        private const val PREWARM = 3
        private const val PREWARM_SPARSE = 2
        private const val PREWARM_SEED = 4242

        private const val RISE = 0.03f
        private const val GLOW_FALL = 0.06f
        private const val GROW = 0.2f
        private const val BASE = 0.045f

        /** 烟层：熏上去多久显出来 / 拖多久才散（秒）。 */
        private const val ASH_RISE = 0.12f
        private const val ASH_FALL = 0.9f

        /** 一粒灰从闪完到落出画面要多久（秒）。 */
        private const val GRAIN_FALL = 0.8f
    }
}

/** 出帧线程：只管按帧对表，抓画布与推进都在 [step]/[paint] 里，两种载体共用。 */
private class FieldDriver(
    private val step: (Float) -> Boolean,
    private val paint: () -> Unit,
    private val onDone: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var alive = false
    private var thread: Thread? = null

    fun start() {
        if (alive) return
        alive = true
        thread = Thread({ loop() }, "firework-field").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        alive = false
        thread?.let { runCatching { it.join(300) } }
        thread = null
    }

    private fun loop() {
        var last = 0L
        while (alive) {
            val begin = SystemClock.uptimeMillis()
            val dt = if (last == 0L) 0f else ((begin - last) / 1000f).coerceAtMost(0.1f)
            last = begin
            if (step(dt)) {
                alive = false
                main.post(onDone)
                return
            }
            paint()
            val rest = FRAME_MS - (SystemClock.uptimeMillis() - begin)
            if (rest > 0) SystemClock.sleep(rest)
        }
    }

    private companion object {
        const val FRAME_MS = 16L
    }
}

/**
 * 加载遮罩用的载体：画在 [SurfaceView] 上、z-on-top，只盖自己那块 bounds。
 * 主线程被首屏取数、整页历史排版卡住时它照样在动（普通 View 靠主线程 invalidate，一卡就成一张静止的图）。
 */
class FireworkFieldView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
    sparse: Boolean = false,
) : SurfaceView(context, attrs, defStyleAttr), SurfaceHolder.Callback {

    private val engine = FireworkEngine(context.resources.displayMetrics.density, sparse)
    private val driver = FieldDriver(
        step = { dt -> synchronized(engine) { engine.step(dt) } },
        paint = { paintFrame() },
        onDone = { onGone?.invoke() },
    )

    private var surfW = 0
    private var surfH = 0

    var onGone: (() -> Unit)? = null
    var onFading: (() -> Unit)? = null

    init {
        // 透明底压在内容上面：点阵在场上时内容区本来就是空的，淡掉时内容已经在下面露脸
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderOnTop(true)
        holder.addCallback(this)
        engine.onFading = { onFading?.invoke() }
        driver.start()
    }

    /** 加载中传 true（烟花一直打）；加载完成传 false（停止发射，整屏淡掉）。 */
    fun setLoading(value: Boolean) {
        synchronized(engine) { engine.syncTheme() }
        engine.setLoading(value)
        driver.start()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        synchronized(engine) { engine.syncTheme() }
        driver.start()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfW = width
        surfH = height
        synchronized(engine) {
            engine.syncTheme()
            engine.resize(width.toFloat(), height.toFloat())
        }
        driver.start()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 点阵也在主线程先铺好：渲染线程第一帧只管画，不再现算格点
        if (w > 0 && h > 0) synchronized(engine) { engine.resize(w.toFloat(), h.toFloat()) }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        driver.stop()
    }

    override fun onDetachedFromWindow() {
        driver.stop()
        super.onDetachedFromWindow()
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
class FireworkBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    sparse: Boolean = false,
) : TextureView(context, attrs), TextureView.SurfaceTextureListener {

    private val engine = FireworkEngine(context.resources.displayMetrics.density, sparse)
    private val driver = FieldDriver(
        step = { dt -> synchronized(engine) { engine.step(dt) } },
        paint = { paintFrame() },
        onDone = { onGone?.invoke() },
    )

    private var surfW = 0
    private var surfH = 0

    var onGone: (() -> Unit)? = null
    var onFading: (() -> Unit)? = null

    init {
        isOpaque = false
        surfaceTextureListener = this
        engine.onFading = { onFading?.invoke() }
    }

    /** 空态背景一直挂着，loading 恒传 true；传 false 就淡掉。 */
    fun setLoading(value: Boolean) {
        synchronized(engine) { engine.syncTheme() }
        engine.setLoading(value)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isAvailable) driver.start()
    }

    override fun onDetachedFromWindow() {
        driver.stop()
        super.onDetachedFromWindow()
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        surfW = width
        surfH = height
        synchronized(engine) {
            engine.syncTheme()
            engine.resize(width.toFloat(), height.toFloat())
        }
        driver.start()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        surfW = width
        surfH = height
        synchronized(engine) { engine.resize(width.toFloat(), height.toFloat()) }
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
 * Compose 侧用法：`FireworkField(loading = landing, modifier = Modifier.fillMaxSize())`。
 *
 * loading 为 true 时烟花一直打；变 false 时停止发射、整屏淡掉：开始淡掉时回调 [onFading]，
 * 完全淡掉后自己撤掉并回调 [onGone]。
 */
@Composable
fun FireworkField(
    loading: Boolean,
    modifier: Modifier = Modifier,
    onFading: () -> Unit = {},
    onGone: () -> Unit = {},
    /** 长期当空态背景时传 true：烟花少一些，不会满屏一直在炸。 */
    sparse: Boolean = false,
    /** 铺在页面最底层当整页背景（能落在顶栏、输入卡后面）时传 true。 */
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
                FireworkBackdropView(context, sparse = sparse).also { v ->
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
                FireworkFieldView(context, sparse = sparse).also { v ->
                    v.onFading = { fading() }
                    v.onGone = { present = false; gone() }
                }
            },
            update = { it.setLoading(loading) },
        )
    }
}
