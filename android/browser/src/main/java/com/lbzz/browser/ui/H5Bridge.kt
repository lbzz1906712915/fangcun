package com.lbzz.browser.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.util.Size
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.lbzz.browser.MainActivity
import com.lbzz.browser.R
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 浏览器里的「应用」（方寸的 H5 扩展）走原生相机的那一套。
 *
 * 为什么不能只靠网页自己的 getUserMedia：应用页是守护的明文 http（局域网或隧道），
 * 不是安全上下文，Chromium 直接不给 `navigator.mediaDevices`，页面只能退回"没有相机"。
 * 所以照方寸的口径，由容器注入同名桥（GuardNative），CameraX 出帧后按
 * `window.onNativeFrame({jpeg,w,h,frameId,captureNs})` 推到页面——页面 JS 一行都不用改。
 */
object H5FrameEncoder {

    data class EncodedFrame(val jpeg: ByteArray, val width: Int, val height: Int)

    /**
     * @param rotate 0 不转；90 顺时针转 90°（后置摄像头竖屏正像）；
     *               270 逆时针转 90°（前置摄像头传感器方向相反）。
     *               旋转后输出的宽高随之交换。
     */
    fun encode(image: ImageProxy, quality: Int = 72, rotate: Int = 90): EncodedFrame? {
        return try {
            val w = image.width
            val h = image.height
            if (w <= 0 || h <= 0) return null
            val nv21 = toNv21(image, w, h)
            val out = ByteArrayOutputStream()
            if (rotate == 0 || w % 2 != 0 || h % 2 != 0) {
                val yuv = YuvImage(nv21, ImageFormat.NV21, w, h, null)
                if (!yuv.compressToJpeg(Rect(0, 0, w, h), quality, out)) return null
                EncodedFrame(out.toByteArray(), w, h)
            } else {
                val rotated = if (rotate == 270) rotateNv21CounterClockwise(nv21, w, h)
                else rotateNv21Clockwise(nv21, w, h)
                val yuv = YuvImage(rotated, ImageFormat.NV21, h, w, null)
                if (!yuv.compressToJpeg(Rect(0, 0, h, w), quality, out)) return null
                EncodedFrame(out.toByteArray(), h, w)
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** NV21 顺时针旋转 90°：Y 平面 src(x,y) → dst(y' = x, x' = h-1-y)，色度按 2x2 块整体映射。 */
    private fun rotateNv21Clockwise(nv21: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(nv21.size)
        val ySize = w * h
        val outW = h
        for (y in 0 until h) {
            val srcRow = y * w
            for (x in 0 until w) {
                out[x * outW + (h - 1 - y)] = nv21[srcRow + x]
            }
        }
        val cw = w / 2
        val ch = h / 2
        val outCw = h / 2
        for (cy in 0 until ch) {
            for (cx in 0 until cw) {
                val srcIdx = ySize + cy * w + cx * 2
                val dstIdx = ySize + cx * outW + (outCw - 1 - cy) * 2
                out[dstIdx] = nv21[srcIdx]
                out[dstIdx + 1] = nv21[srcIdx + 1]
            }
        }
        return out
    }

    /** NV21 逆时针旋转 90°（前置出正像）：Y 平面 src(x,y) → dst(row = w-1-x, col = y)。 */
    private fun rotateNv21CounterClockwise(nv21: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(nv21.size)
        val ySize = w * h
        val outW = h
        for (y in 0 until h) {
            val srcRow = y * w
            for (x in 0 until w) {
                out[(w - 1 - x) * outW + y] = nv21[srcRow + x]
            }
        }
        val cw = w / 2
        val ch = h / 2
        for (cy in 0 until ch) {
            for (cx in 0 until cw) {
                val srcIdx = ySize + cy * w + cx * 2
                val dstIdx = ySize + (cw - 1 - cx) * outW + cy * 2
                out[dstIdx] = nv21[srcIdx]
                out[dstIdx + 1] = nv21[srcIdx + 1]
            }
        }
        return out
    }

    private fun toNv21(image: ImageProxy, w: Int, h: Int): ByteArray {
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val nv21 = ByteArray(w * h * 3 / 2)

        val yBuf = yPlane.buffer
        val yRow = ByteArray(yPlane.rowStride)
        var out = 0
        for (y in 0 until h) {
            val base = y * yPlane.rowStride
            if (base >= yBuf.limit()) break
            yBuf.position(base)
            val n = minOf(yPlane.rowStride, yBuf.remaining())
            yBuf.get(yRow, 0, n)
            System.arraycopy(yRow, 0, nv21, out, minOf(w, n))
            out += w
        }

        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val uvOut = w * h
        var p = 0
        for (y in 0 until h / 2) {
            val uBase = y * uPlane.rowStride
            val vBase = y * vPlane.rowStride
            if (uBase >= uBuf.limit() || vBase >= vBuf.limit()) break
            for (x in 0 until w / 2) {
                val ui = uBase + x * uPlane.pixelStride
                val vi = vBase + x * vPlane.pixelStride
                if (ui >= uBuf.limit() || vi >= vBuf.limit()) break
                nv21[uvOut + p] = vBuf.get(vi)
                nv21[uvOut + p + 1] = uBuf.get(ui)
                p += 2
            }
        }
        return nv21
    }
}

/**
 * 恒 RESUMED 的 LifecycleOwner：页面退后台也不让 CameraX 自动停相机
 * （配合 camera 型前台服务解除系统后台相机限制）。
 */
private class H5CamOwner : LifecycleOwner {
    private val registry = LifecycleRegistry.createUnsafe(this)

    init {
        registry.currentState = Lifecycle.State.RESUMED
    }

    override val lifecycle: Lifecycle get() = registry

    fun destroy() {
        runCatching { registry.currentState = Lifecycle.State.DESTROYED }
    }
}

/**
 * 相机：CameraX 出帧 → JPEG → 约 11fps 注入页面（推帧上限 8fps 由页面自己节流）。
 *
 * 目标 WebView 每次现取：页面可能已经切标签、关标签，过期引用一律不碰。
 */
class H5CameraHost(
    private val context: Context,
    private val targetWeb: () -> WebView?,
    private val onError: (String) -> Unit,
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val frameId = AtomicLong(0)
    private var lastInjectAt = 0L
    private var provider: ProcessCameraProvider? = null
    private var owner: H5CamOwner? = null

    @Volatile
    private var on = false

    /** 现在是否在出帧：会话据此判断"已经按这个镜头绑过了"，不用重复绑。 */
    val running: Boolean get() = on

    @Volatile
    private var front = false

    fun bind(front: Boolean) {
        if (on) return
        this.front = front
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetResolution(Size(640, 360))
                    .build()
                analysis.setAnalyzer(executor) { image ->
                    try {
                        if (!on) return@setAnalyzer
                        // 前置传感器方向相反：后置顺时针 90° 出正像，前置要逆时针（270）
                        val enc = H5FrameEncoder.encode(image, 55, rotate = if (front) 270 else 90)
                        val now = System.currentTimeMillis()
                        if (enc != null && now - lastInjectAt >= 90) {
                            lastInjectAt = now
                            val id = frameId.incrementAndGet()
                            val json = JSONObject()
                                .put("jpeg", Base64.encodeToString(enc.jpeg, Base64.NO_WRAP))
                                .put("w", enc.width)
                                .put("h", enc.height)
                                .put("frameId", id)
                                .put("captureNs", image.imageInfo.timestamp)
                            val js = "window.onNativeFrame&&onNativeFrame($json)"
                            targetWeb()?.post {
                                runCatching { targetWeb()?.evaluateJavascript(js, null) }
                            }
                        }
                    } catch (_: Exception) {
                    } finally {
                        image.close()
                    }
                }
                p.unbindAll()
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA
                else CameraSelector.DEFAULT_BACK_CAMERA
                val life = owner ?: H5CamOwner().also { owner = it }
                p.bindToLifecycle(life, selector, analysis)
                provider = p
                on = true
                // 权限此刻已授予，可以安全地以 camera 型前台服务保活（退后台继续出帧）
                H5CamService.start(context)
            } catch (e: Throwable) {
                onError("相机绑定失败：${e.message}")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        on = false
        runCatching { provider?.unbindAll() }
        H5CamService.stop(context)
    }

    fun release() {
        stop()
        owner?.destroy()
        owner = null
        provider = null
        runCatching { executor.shutdownNow() }
    }
}

/** Compose 每次重组更新这些函数引用，桥线程只读它们再回主线程执行。 */
class H5Actions {
    var requestCamera: (Boolean) -> Unit = {}
    var stopCamera: () -> Unit = {}
    var close: () -> Unit = {}
}

/** 注入给应用页面的设备能力桥（与方寸同名 GuardNative，页面 JS 不用改）。 */
class H5Bridge(private val main: Handler, private val actions: H5Actions) {

    @JavascriptInterface
    fun startCamera() {
        main.post { actions.requestCamera(false) }
    }

    /** 前置摄像头（视线焦点页用）。 */
    @JavascriptInterface
    fun startFrontCamera() {
        main.post { actions.requestCamera(true) }
    }

    @JavascriptInterface
    fun stopCamera() {
        main.post { actions.stopCamera() }
    }

    /** 这几个应用页用不到倾斜/关页，但桥要"有这个名字"：页面按 `window.GuardNative` 判分支，
     *  缺方法会让它退到 getUserMedia（明文 http 下拿不到），所以给空实现兜住。 */
    @JavascriptInterface
    fun startTilt(): Boolean = false

    @JavascriptInterface
    fun stopTilt() {}

    @JavascriptInterface
    fun close() {
        main.post { actions.close() }
    }
}

/**
 * 应用页在跑相机时的保活前台服务（camera 类型）。
 *
 * Android 9+ 后台禁用摄像头，切走 App 后没有前台服务，页面里的模型就断帧了。
 * 只在相机权限已授予后才启动（Android 14 硬校验，未授权会抛异常）。
 */
class H5CamService : Service() {

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(build())
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun build(): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_menu)
            .setContentTitle("应用 · 相机运行中")
            .setContentText("切到后台仍继续出帧；离开应用页自动停止")
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0,
                    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIF, n)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "应用 · 相机运行中", NotificationManager.IMPORTANCE_LOW).apply {
                description = "应用页在后台继续使用相机时的常驻提示"
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    companion object {
        private const val CHANNEL = "h5cam_running"
        private const val NOTIF = 31

        fun start(context: Context) {
            runCatching {
                context.startForegroundService(Intent(context, H5CamService::class.java))
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, H5CamService::class.java)) }
        }
    }
}
