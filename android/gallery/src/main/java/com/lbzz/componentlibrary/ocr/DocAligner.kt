package com.lbzz.componentlibrary.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * 纸边检测：DocAligner 的 lcnet100（Apache-2.0，4.8MB，256×256 输入）。
 *
 * 输入取 BGR、除以 255，与上游 `point_reg` 的 `preprocess` 一致；输出是 4×128×128 热力图，
 * 一个通道对一个角。通道顺序是**图像空间顺序**，不是文档阅读顺序——所以这里只负责把角找出来，
 * 谁上谁下交给页面上的旋转按钮（方向判定实测不可靠，理由见 DocScanScreen 的注释）。
 *
 * 单张 4096×3072 照片在手机上约 60–150ms，缩略预览可每 120ms 跑一次。
 */
internal object DocAligner {
    private const val MODEL = "docaligner_lcnet100.onnx"
    private const val SIZE = 256
    private const val HEAT = 128
    /** 峰值低于这个值就认为画面里没有完整文档，交给页面上的兜底框。 */
    private const val MIN_PEAK = 0.2f
    private const val TAG = "DocAligner"

    @Volatile
    private var session: OrtSession? = null

    @Volatile
    private var env: OrtEnvironment? = null

    private val lock = Any()

    /** 首次调用加载模型（约 5MB），之后复用；加载失败返回 null，页面退化成手动框选。 */
    private fun session(context: Context): OrtSession? = session ?: synchronized(lock) {
        session ?: try {
            val environment = OrtEnvironment.getEnvironment()
            val bytes = context.assets.open(MODEL).use { it.readBytes() }
            val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
            environment.createSession(bytes, options).also {
                env = environment
                session = it
                Log.i(TAG, "模型已加载 ${bytes.size / 1024}KB")
            }
        } catch (e: Throwable) {
            // 以前这里吞掉了原因，页面上只表现为「框总是兜底的 10%」——必须留一条日志
            Log.w(TAG, "模型加载失败", e)
            null
        }
    }

    /**
     * 找文档四角，归一化到 0–1，顺序为左上、右上、右下、左下（图像空间）。
     * 找不到返回 null。
     */
    fun detect(context: Context, bitmap: Bitmap): FloatArray? {
        val ort = session(context) ?: return null
        val environment = env ?: return null

        val scaled = if (bitmap.width == SIZE && bitmap.height == SIZE) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, SIZE, SIZE, true)
        }
        val pixels = IntArray(SIZE * SIZE)
        scaled.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        if (scaled !== bitmap) scaled.recycle()

        // 通道顺序 B、G、R：上游用 cv2 读图，训练口径就是 BGR。
        val input = FloatArray(3 * SIZE * SIZE)
        for (i in pixels.indices) {
            val c = pixels[i]
            input[i] = (c and 0xFF) / 255f
            input[SIZE * SIZE + i] = ((c shr 8) and 0xFF) / 255f
            input[2 * SIZE * SIZE + i] = ((c shr 16) and 0xFF) / 255f
        }

        return try {
            OnnxTensor.createTensor(
                environment,
                direct(input),
                longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong()),
            ).use { tensor ->
                ort.run(mapOf("img" to tensor)).use { result ->
                    readCorners((result[0] as OnnxTensor).floatBuffer)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "推理失败", e)
            null
        }
    }

    /** 直接缓冲区（本机字节序）：ORT 拿堆上的 FloatBuffer 会多拷一次。 */
    private fun direct(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(values)
                position(0)
            }

    /**
     * 每个通道取热力图的**峰值**作为角点，再用峰值附近 5×5 的加权平均补到亚像素。
     *
     * 不用「阈值化后最大连通块的质心」：文档角贴到画面边缘时热区被截掉一块，
     * 质心会被拉向画面内侧（实测右下角能偏出 10%），峰值不会。
     */
    private fun readCorners(heat: FloatBuffer): FloatArray? {
        val channel = FloatArray(HEAT * HEAT)
        val points = FloatArray(8)
        val peaks = FloatArray(4)
        for (ch in 0 until 4) {
            heat.position(ch * HEAT * HEAT)
            heat.get(channel)
            var best = 0
            for (i in 1 until channel.size) if (channel[i] > channel[best]) best = i
            peaks[ch] = channel[best]
            if (channel[best] < MIN_PEAK) {
                Log.w(TAG, "通道 $ch 峰值 ${channel[best]}，低于 $MIN_PEAK，按没拍到文档处理")
                return null
            }
            val corner = cornerAt(channel, best, channel[best])
            points[ch * 2] = corner.first
            points[ch * 2 + 1] = corner.second
        }
        Log.i(TAG, "峰值 ${peaks.joinToString()} 四角 ${points.joinToString()}")
        return order(points)
    }

    private fun cornerAt(heat: FloatArray, best: Int, peak: Float): Pair<Float, Float> {
        val px = best % HEAT
        val py = best / HEAT
        val floor = peak * 0.6f
        var weight = 0f
        var sumX = 0f
        var sumY = 0f
        for (dy in -2..2) {
            val y = py + dy
            if (y !in 0 until HEAT) continue
            for (dx in -2..2) {
                val x = px + dx
                if (x !in 0 until HEAT) continue
                val w = heat[y * HEAT + x] - floor
                if (w <= 0f) continue
                weight += w
                sumX += w * x
                sumY += w * y
            }
        }
        // 格子中心当坐标，除以热力图边长得到 0–1
        if (weight <= 0f) return (px + 0.5f) / HEAT to (py + 0.5f) / HEAT
        return (sumX / weight + 0.5f) / HEAT to (sumY / weight + 0.5f) / HEAT
    }

    /** 按 坐标和 / 坐标差 把四点拍成 左上、右上、右下、左下。 */
    private fun order(points: FloatArray): FloatArray {
        var tl = 0
        var br = 0
        var tr = 0
        var bl = 0
        var minSum = Float.MAX_VALUE
        var maxSum = -Float.MAX_VALUE
        var minDiff = Float.MAX_VALUE
        var maxDiff = -Float.MAX_VALUE
        for (i in 0 until 4) {
            val x = points[i * 2]
            val y = points[i * 2 + 1]
            val sum = x + y
            val diff = y - x
            if (sum < minSum) { minSum = sum; tl = i }
            if (sum > maxSum) { maxSum = sum; br = i }
            if (diff < minDiff) { minDiff = diff; tr = i }
            if (diff > maxDiff) { maxDiff = diff; bl = i }
        }
        if (tl == tr || tl == br || tl == bl || tr == br || tr == bl || br == bl) return points
        val out = FloatArray(8)
        for ((slot, index) in intArrayOf(tl, tr, br, bl).withIndex()) {
            out[slot * 2] = points[index * 2]
            out[slot * 2 + 1] = points[index * 2 + 1]
        }
        return out
    }

    /** 判断四点围出的形状是否像个文档（太小、正负面积异常的都不算）。 */
    fun plausible(points: FloatArray): Boolean {
        val xs = floatArrayOf(points[0], points[2], points[4], points[6])
        val ys = floatArrayOf(points[1], points[3], points[5], points[7])
        val w = xs.max() - xs.min()
        val h = ys.max() - ys.min()
        if (w < 0.2f || h < 0.2f) return false
        val area = polygonArea(points)
        return area > 0.03f
    }

    private fun polygonArea(p: FloatArray): Float {
        var sum = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            sum += p[i * 2] * p[j * 2 + 1] - p[j * 2] * p[i * 2 + 1]
        }
        return kotlin.math.abs(sum) / 2f
    }

    /** 页面上画框用：把归一化四点夹回画面内，避免拖到框外。 */
    fun clamp(points: FloatArray): FloatArray = FloatArray(8) { it ->
        min(1f, max(0f, points[it]))
    }
}
