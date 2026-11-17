package com.lbzz.servicemanager.ui.feature.extensions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Size
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomText
import com.lbzz.guard.components.FathomThemeState
import com.lbzz.servicemanager.ControlLink
import com.lbzz.servicemanager.FrameEncoder
import com.lbzz.servicemanager.H5ToolService
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.shell.openInBrowser
import com.lbzz.servicemanager.ui.components.SubPageHint
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 通用 H5 插件容器（原 openH5Page + newWebView(WebMode.H5) + H5Bridge）。
 *
 * 口径照旧：
 * 1. 未下载不给用——本机没有 index.html 就只说明「先去扩展列表下载」，不做在线回源试用；
 * 2. WebView 只从本机离线包出（LOAD_NO_CACHE + shouldInterceptRequest 按 URL 的 path 命中
 *    filesDir/h5，`.wasm` 显式给 application/wasm），没命中才回源守护；
 * 3. 设备能力走注入的 GuardNative 桥：相机（CameraX 出帧）、倾斜（原生读加速度计 30fps 推
 *    window.onNativeTilt）、关页；
 * 4. 页头右上角全屏：藏页头、页面吃满整屏，系统状态栏保留；返回手势先退全屏再退页；
 * 5. 页面配色跟 App 主题走：加载 URL 带 `theme=dark|light`，插件页据此切 CSS 变量
 *    （切主题会重建 Activity，WebView 重进即拿到新值）。
 */
@Composable
fun H5Screen(
    toolName: String,
    h5Path: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val context = LocalContext.current
    // 插件目录名（清单里的 h5 字段）就是离线包的落盘目录名
    val plugin = h5Path
    val downloaded = remember(plugin) { h5PluginDownloaded(context, plugin) }
    val base = remember(plugin) { ControlLink.base(context) }
    if (!downloaded || base == null) {
        GuardSubPage(title = toolName, onBack = onBack, modifier = modifier, insetTop = insetTop) {
            SubPageHint(
                if (!downloaded) "「$toolName」还没下载，先去「扩展」列表下载到本机"
                else "未连接守护程序",
            )
        }
        return
    }
    H5Container(
        toolName = toolName,
        plugin = plugin,
        base = base,
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
    )
}

@Composable
private fun H5Container(
    toolName: String,
    plugin: String,
    base: String,
    onBack: () -> Unit,
    modifier: Modifier,
    insetTop: Boolean,
) {
    val context = LocalContext.current
    var fullscreen by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    val webRef = remember { AtomicReference<WebView?>(null) }
    val tilt = remember { H5TiltController(context) { webRef.get() } }
    val camera = remember {
        H5CameraController(context, { webRef.get() }, toolName) { message -> notice = message }
    }
    var pendingFront by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) camera.bind(pendingFront)
        else notice = "未授予相机权限，插件拿不到画面"
    }

    // 桥方法跑在 WebView 的后台线程：碰到 UI / 权限一律先回主线程
    val actions = remember { H5Actions() }
    val requestCamera: (Boolean) -> Unit = { front ->
        if (!(camera.on && camera.front == front)) {
            camera.stop()   // 前后切换必须重新绑定
            pendingFront = front
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            if (granted) camera.bind(front) else permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
    SideEffect {
        actions.requestCamera = requestCamera
        actions.stopCamera = { camera.stop() }
        actions.startTilt = { tilt.start() }
        actions.stopTilt = { tilt.stop() }
        actions.hasAccelerometer = { tilt.hasSensor() }
        actions.close = { onBack() }
    }

    val bridge = remember { H5Bridge(Handler(Looper.getMainLooper()), actions) }

    // 倾斜：退后台只解绑（省电），回前台续绑；页面要过才绑
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> tilt.resume()
                Lifecycle.Event.ON_PAUSE -> tilt.unbind()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 退页清理：停倾斜/相机/保活服务，WebView 先摘下来再 destroy（退场动画期间还挂在窗口上）
    DisposableEffect(Unit) {
        onDispose {
            tilt.stop()
            camera.release()
            H5ToolService.stop(context)
            fullscreen = false
            val web = webRef.getAndSet(null)
            if (web != null) {
                (web.parent as? ViewGroup)?.removeView(web)
                runCatching { web.destroy() }
            }
        }
    }

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(4000)
            notice = null
        }
    }

    // 系统返回手势：全屏时先退全屏，这一层吃掉，不退页
    BackHandler(enabled = fullscreen) { fullscreen = false }

    Column(
        modifier
            .fillMaxSize()
            .background(FathomColors.Bg)
            .let { if (insetTop) it.statusBarsPadding() else it },
    ) {
        // 全屏只藏本页页头，WebView 自动吃满整屏；系统状态栏不藏
        AnimatedVisibility(visible = !fullscreen) {
            H5Header(
                title = toolName,
                onBack = onBack,
                onFullscreen = { fullscreen = true },
            )
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // 只从本机离线包出：读写都禁，不给 WebView 留 HTTP 缓存副本
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        // TTS 连播等：上一句 ended 后自动起播，不逼用户每句再点
                        settings.mediaPlaybackRequiresUserGesture = false
                        setBackgroundColor(FathomColors.Bg.toArgb())
                        addJavascriptInterface(bridge, "GuardNative")
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val url = request?.url?.toString() ?: return true
                                // 插件内部跳转（含 #hash 路由）留在本页
                                if (url.startsWith(base)) return false
                                // 站外链接不留在插件页里；Compose 侧没有内置浏览器回调，交给「浏览器」App
                                // （openInBrowser 会开成它自己的任务，不挂进方寸、也不弹选择框）
                                openInBrowser(ctx, url)
                                return true
                            }

                            // 离线优先：本机有这份资源就直接回文件，没下的照常回源守护。
                            // 只认 URL 的 path（不看 host）：局域网与隧道切地址时同一份离线包仍该命中。
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse? {
                                val path = request?.url?.path ?: return null
                                if (!path.startsWith("/h5/")) return null
                                val local = h5LocalFileFor(ctx, path.removePrefix("/h5/").trim('/')) ?: return null
                                return try {
                                    WebResourceResponse(h5MimeOf(path), null, local.inputStream())
                                } catch (_: Exception) {
                                    null
                                }
                            }
                        }
                        loadUrl(
                            "$base/h5/$plugin/index.html?android_id=${ControlLink.deviceId(ctx)}" +
                                "&theme=${if (FathomThemeState.dark) "dark" else "light"}",
                        )
                        webRef.set(this)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            notice?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.White,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(FathomSpace.xl)
                        .clip(RoundedCornerShape(FathomRadius.pill))
                        .background(FathomColors.Panel)
                        .padding(horizontal = FathomSpace.xl, vertical = FathomSpace.md),
                )
            }
        }
    }
}

/**
 * 容器页头：返回 + 标题 + 右上角全屏钮。
 *
 * 尺寸照抄 GuardSubPage（左右 20dp、上 4dp、下 2dp，返回块 28dp，标题 15sp 粗体，间隔 8dp）；
 * 不复用 GuardSubPage 是因为全屏要整条页头消失，而它没有「隐藏页头」的档位。
 */
@Composable
private fun H5Header(title: String, onBack: () -> Unit, onFullscreen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(
                start = FathomSpace.pageEdge,
                top = FathomSpace.xs,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxs,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                // 字号可调：给最小尺寸，字号放大时 chip 跟着长，别把「‹」裁掉
                .defaultMinSize(minWidth = 28.dp, minHeight = 28.dp)
                .clip(RoundedCornerShape(FathomRadius.row))
                .background(FathomColors.Panel)
                .clickable(role = Role.Button) { onBack() }
                .semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "‹",
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.FgSoft,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        Spacer(Modifier.width(FathomSpace.md))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = FathomText.page.sp,
            ),
            color = FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier
                .clip(RoundedCornerShape(FathomRadius.row))
                .clickable(role = Role.Button) { onFullscreen() }
                .semantics { contentDescription = "全屏" }
                .padding(FathomSpace.md),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_fullscreen),
                contentDescription = null,
                tint = FathomColors.Muted,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** 桥上的动作槽：Compose 每次重组更新函数引用，桥线程只读这个对象再回主线程执行。 */
private class H5Actions {
    var requestCamera: (Boolean) -> Unit = {}
    var stopCamera: () -> Unit = {}
    var startTilt: () -> Boolean = { false }
    var stopTilt: () -> Unit = {}
    var close: () -> Unit = {}
    var hasAccelerometer: () -> Boolean = { false }
}

/** 注入给插件页面的设备能力桥（同名 GuardNative，页面 JS 不用改）。 */
private class H5Bridge(private val main: Handler, private val actions: H5Actions) {
    @JavascriptInterface
    fun startCamera() {
        main.post { actions.requestCamera(false) }
    }

    /** 前置摄像头（视线焦点页用）：传感器方向与后置相反，帧要逆时针转才有正像。 */
    @JavascriptInterface
    fun startFrontCamera() {
        main.post { actions.requestCamera(true) }
    }

    @JavascriptInterface
    fun stopCamera() {
        main.post { actions.stopCamera() }
    }

    /** 有没有传感器同步答，绑定动作回主线程做（WebView 桥线程没有主 Looper）。 */
    @JavascriptInterface
    fun startTilt(): Boolean {
        val has = actions.hasAccelerometer()
        if (has) {
            main.post { actions.startTilt() }
        }
        return has
    }

    @JavascriptInterface
    fun stopTilt() {
        main.post { actions.stopTilt() }
    }

    @JavascriptInterface
    fun close() {
        main.post { actions.close() }
    }
}

/**
 * 恒 RESUMED 的 LifecycleOwner：页面退后台也不让 CameraX 自动停相机
 * （配合 camera 型前台服务解除系统后台相机限制，H5 工具切后台继续跑）。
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

/** 相机：CameraX 出帧 → JPEG → 约 11fps 注入页面（推帧上限 8fps 由页面自己节流）。 */
private class H5CameraController(
    private val context: Context,
    private val currentWeb: () -> WebView?,
    private val title: String,
    private val onError: (String) -> Unit,
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val frameId = AtomicLong(0)
    private var lastInjectAt = 0L
    private var provider: ProcessCameraProvider? = null
    private var owner: H5CamOwner? = null

    @Volatile
    var on = false
        private set

    @Volatile
    var front = false
        private set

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
                        val enc = FrameEncoder.encode(image, 55, rotate = if (front) 270 else 90)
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
                            currentWeb()?.post {
                                runCatching { currentWeb()?.evaluateJavascript(js, null) }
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
                // 相机权限此刻已授予，可以安全地以 camera 型前台服务保活（退后台继续出帧）
                H5ToolService.start(context, title)
            } catch (e: Throwable) {
                onError("相机绑定失败：${e.message}")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        on = false
        runCatching { provider?.unbindAll() }
    }

    fun release() {
        stop()
        owner?.destroy()
        owner = null
        provider = null
        runCatching { executor.shutdownNow() }
    }
}

/**
 * 倾斜：原生读加速度计，按约 30fps 推设备坐标的重力分量（单位 g）给页面。
 * 为什么不在网页里监听：插件页是明文 http，不是安全上下文，Chromium 直接不派发
 * deviceorientation/devicemotion；页面侧只认 window.onNativeTilt。
 */
private class H5TiltController(
    private val context: Context,
    private val currentWeb: () -> WebView?,
) {
    private val main = Handler(Looper.getMainLooper())
    private var listener: SensorEventListener? = null

    @Volatile
    var wanted = false
        private set

    fun hasSensor(): Boolean =
        (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)
            ?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null

    fun start(): Boolean {
        wanted = true
        if (listener != null) return true
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return false
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return false
        var lastPush = 0L
        val l = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val values = event?.values ?: return
                val now = System.currentTimeMillis()
                if (now - lastPush < 33) return   // 约 30fps：再快只会拖慢页面
                lastPush = now
                // 发设备坐标原值，屏幕旋转补偿交给页面（同一段 JS 逻辑管两边）
                val gx = values[0]
                val gy = values[1]
                val web = currentWeb() ?: return
                runCatching {
                    web.evaluateJavascript("window.onNativeTilt&&window.onNativeTilt($gx,$gy)", null)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (!sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_GAME, main)) return false
        listener = l
        return true
    }

    /** 退后台只解绑，意愿保留。 */
    fun unbind() {
        val l = listener ?: return
        (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.unregisterListener(l)
        listener = null
    }

    fun resume() {
        if (wanted && listener == null) start()
    }

    /** 页面主动关掉感应：连"待恢复"的意愿一起清掉。 */
    fun stop() {
        wanted = false
        unbind()
    }
}
