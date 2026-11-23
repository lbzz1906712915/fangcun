package com.lbzz.browser.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GeomSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.Image
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.lbzz.browser.R
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 扫一扫（2026-11-23 用户定）：桌面长按图标的「扫一扫」、书签首页右上角那颗扫描钮都进这里。
 *
 * 口径：相机在本机出帧，ZXing 纯 Java 解码（不依赖 Play 服务，没网也能扫）。
 * 扫到网页链接直接跳去网页；扫到某个 App 的链接（`tg://login?token=…`、`weixin://` 这类）
 * 交给系统找对应应用打开；两样都不是（或没有应用认领）才停在结果卡上给「复制」。
 * 返回键先收结果卡，再退出扫码。
 */
@Composable
fun ScanPage(
    insetTop: Boolean,
    onClose: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current

    var granted by remember { mutableStateOf(hasCameraPermission(context)) }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted = it }
    LaunchedEffect(Unit) {
        if (!granted) permission.launch(Manifest.permission.CAMERA)
    }

    var result by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var hasTorch by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    // 图库识别的一句提示（正在识别 / 没认出来），认出来就直接走结果卡
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeWarn by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // 认出一段内容（相机、图库共用）：网页链接交给浏览器打开；tg://、weixin:// 这类交给
    // 系统找对应应用；两样都不是（或没有应用认领）才停在结果卡上等复制
    fun accept(text: String) {
        copied = false
        notice = null
        noticeWarn = false
        Haptics.confirm(view)
        val url = scanHttpUrl(text)
        if (url != null) {
            result = text
            onOpen(url)
            return
        }
        val appUri = scanAppUri(text)
        if (appUri != null && openExternal(context, appUri)) {
            // 已经交给别的应用（Telegram 之类的登录码）：扫码页回到继续扫的状态，回来接着扫
            result = null
            notice = "已交给对应应用打开"
            return
        }
        result = text
        if (appUri != null) {
            notice = "没有能打开这个链接的应用"
            noticeWarn = true
        }
    }

    // 从图库挑一张图识别：系统照片选择器不需要存储权限，大图先抽样降采样再解码
    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        notice = "正在识别图片…"
        noticeWarn = false
        scope.launch {
            val text = withContext(Dispatchers.IO) { decodeImage(context, uri) }
            if (text != null) accept(text) else {
                notice = "这张图里没识别到二维码"
                noticeWarn = true
            }
        }
    }

    BackHandler {
        if (result != null) {
            result = null
            copied = false
        } else {
            onClose()
        }
    }

    // 扫码页整屏是黑的：状态栏/导航栏图标强制走浅色，浅色主题下也不会黑配黑看不见。
    // 离开时还原成进来前的样子（设置页、网页页各自的口径不动）。
    val activity = context.findActivity()
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val lightStatus = controller?.isAppearanceLightStatusBars
        val lightNav = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        onDispose {
            if (lightStatus != null) controller?.isAppearanceLightStatusBars = lightStatus
            if (lightNav != null) controller?.isAppearanceLightNavigationBars = lightNav
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            QrCamera(
                scanning = result == null,
                torchOn = torchOn,
                onTorch = { hasTorch = it },
                onQr = { text ->
                    if (result == null) accept(text)
                },
                onError = { cameraError = it },
                modifier = Modifier.fillMaxSize(),
            )
            if (result == null) ScanMask(Modifier.fillMaxSize())
        }

        Row(
            Modifier
                .fillMaxWidth()
                .let { if (insetTop) it.statusBarsPadding() else it }
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundGlassButton(R.drawable.ic_close, "关闭扫码", onClose)
            Spacer(Modifier.weight(1f))
            // 图库入口常驻：没给相机权限也能先拿相册里的图识别
            RoundGlassButton(
                icon = R.drawable.ic_gallery,
                desc = "从图库选二维码",
                onClick = {
                    pickImage.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
            )
            if (granted && hasTorch) {
                Spacer(Modifier.width(FathomSpace.sm))
                RoundGlassButton(
                    icon = R.drawable.ic_flash,
                    desc = if (torchOn) "关闭手电筒" else "打开手电筒",
                    onClick = { torchOn = !torchOn },
                    tint = if (torchOn) FathomColors.Accent else FathomColors.FgSoft,
                )
            }
        }

        val hint = notice
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodyMedium,
                color = if (noticeWarn) FathomColors.Amber else FathomColors.White,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 56.dp),
            )
        } else if (granted && result == null && cameraError == null) {
            Text(
                text = "把二维码放进框内",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 56.dp),
            )
        }

        if (!granted) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = FathomSpace.xxxl),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "扫一扫需要相机",
                    style = MaterialTheme.typography.titleLarge,
                    color = FathomColors.White,
                )
                Spacer(Modifier.height(FathomSpace.sm))
                Text(
                    text = "画面只在本机识别，不会上传。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.Muted,
                )
                Spacer(Modifier.height(FathomSpace.xl))
                Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
                    FathomButton("授予权限", { permission.launch(Manifest.permission.CAMERA) })
                    FathomButton(
                        "去设置",
                        { openAppSettings(context) },
                        tone = FathomButtonTone.Secondary,
                    )
                }
            }
        }

        val error = cameraError
        if (error != null) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.Red,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(FathomSpace.xxl),
            )
        }

        val text = result
        if (text != null) {
            ScanResultCard(
                text = text,
                copied = copied,
                onOpen = {
                    val url = scanHttpUrl(text)
                    if (url != null) onOpen(url)
                },
                onCopy = {
                    copyText(context, text)
                    copied = true
                },
                onContinue = {
                    result = null
                    copied = false
                    notice = null
                    noticeWarn = false
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** 结果卡：链接给「打开」，任何内容都能「复制」，或者接着扫下一张。 */
@Composable
private fun ScanResultCard(
    text: String,
    copied: Boolean,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val url = scanHttpUrl(text)
    Column(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(FathomSpace.lg)
            .clip(RoundedCornerShape(FathomRadius.card))
            .background(FathomColors.Panel)
            .padding(FathomSpace.lg),
    ) {
        Text(
            text = if (copied) "已复制到剪贴板" else if (url != null) "扫到一条链接" else "扫到一段内容",
            style = MaterialTheme.typography.labelMedium,
            color = if (copied) FathomColors.Green else FathomColors.Muted,
        )
        Spacer(Modifier.height(FathomSpace.xs))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Normal),
            color = FathomColors.White,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(FathomSpace.lg))
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
            if (url != null) {
                FathomButton("打开", onOpen)
                FathomButton("复制", onCopy, tone = FathomButtonTone.Secondary)
            } else {
                FathomButton("复制", onCopy)
            }
            FathomButton("继续扫", onContinue, tone = FathomButtonTone.Ghost)
        }
    }
}

/** 取景框：框外压暗一层，四角画强调色，中间一条上下扫的细线。 */
@Composable
private fun ScanMask(modifier: Modifier = Modifier) {
    val sweep = rememberInfiniteTransition(label = "scanSweep")
    val progress by sweep.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200), RepeatMode.Reverse),
        label = "scanSweepPos",
    )
    Canvas(modifier) {
        val side = minOf(size.width, size.height) * 0.68f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        val scrim = Color.Black.copy(alpha = 0.42f)

        drawRect(scrim, topLeft = Offset(0f, 0f), size = GeomSize(size.width, top))
        drawRect(
            scrim,
            topLeft = Offset(0f, top + side),
            size = GeomSize(size.width, size.height - top - side),
        )
        drawRect(scrim, topLeft = Offset(0f, top), size = GeomSize(left, side))
        drawRect(
            scrim,
            topLeft = Offset(left + side, top),
            size = GeomSize(size.width - left - side, side),
        )

        val corner = 28.dp.toPx()
        val stroke = 3.dp.toPx()
        val bracket = Path().apply {
            moveTo(left, top + corner); lineTo(left, top); lineTo(left + corner, top)
            moveTo(left + side - corner, top); lineTo(left + side, top); lineTo(left + side, top + corner)
            moveTo(left + side, top + side - corner); lineTo(left + side, top + side)
            lineTo(left + side - corner, top + side)
            moveTo(left + corner, top + side); lineTo(left, top + side); lineTo(left, top + side - corner)
        }
        drawPath(
            bracket,
            FathomColors.Accent,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        val y = top + side * progress
        drawLine(
            color = FathomColors.Accent.copy(alpha = 0.55f),
            start = Offset(left + corner / 2f, y),
            end = Offset(left + side - corner / 2f, y),
            strokeWidth = 1.5.dp.toPx(),
        )
    }
}

/** 相机预览 + 逐帧解码：解码跑在单线程上，读一帧就关一帧。 */
@Composable
private fun QrCamera(
    scanning: Boolean,
    torchOn: Boolean,
    onTorch: (Boolean) -> Unit,
    onQr: (String) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val owner: LifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            setBackgroundColor(android.graphics.Color.BLACK)
        }
    }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val scanningNow = rememberUpdatedState(scanning)
    val deliverQr = rememberUpdatedState(onQr)
    val main = remember { Handler(Looper.getMainLooper()) }

    DisposableEffect(Unit) {
        val disposed = AtomicBoolean(false)
        val executor = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (disposed.get()) return@addListener
            try {
                val provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetResolution(Size(1280, 720))
                    .build()
                var lastAt = 0L
                analysis.setAnalyzer(executor) { image ->
                    try {
                        // 约 9 次/秒够扫了，再快只是白烧电
                        val now = SystemClock.uptimeMillis()
                        if (!scanningNow.value || now - lastAt < 110) return@setAnalyzer
                        lastAt = now
                        val text = QrDecoder.decode(image) ?: return@setAnalyzer
                        if (!disposed.get()) main.post { deliverQr.value(text) }
                    } catch (_: Throwable) {
                    } finally {
                        image.close()
                    }
                }
                provider.unbindAll()
                val bound = provider.bindToLifecycle(
                    owner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
                if (!disposed.get()) {
                    camera = bound
                    onTorch(bound.cameraInfo.hasFlashUnit())
                }
            } catch (t: Throwable) {
                if (!disposed.get()) onError("相机打不开：${t.message ?: "未知原因"}")
            }
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            disposed.set(true)
            runCatching { future.get().unbindAll() }
            runCatching { camera?.cameraControl?.enableTorch(false) }
            executor.shutdownNow()
        }
    }

    LaunchedEffect(torchOn, camera) {
        runCatching { camera?.cameraControl?.enableTorch(torchOn) }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}

/** ZXing 解码：只取 Y 平面（灰度），摆正 + 缩到 900px 以内 + 取中间正方形，再交给 ZXing 认二维码。
 *  全程只碰一块字节数组，不做 Bitmap 转换——9 帧/秒扫下去不制造大对象垃圾。 */
private object QrDecoder {
    private const val MaxSide = 900

    val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    private class Frame(val data: ByteArray, val width: Int, val height: Int)

    fun decode(image: ImageProxy): String? {
        val frame = uprightLuma(image) ?: return null
        val side = minOf(frame.width, frame.height)
        val left = (frame.width - side) / 2
        val top = (frame.height - side) / 2
        val source = PlanarYUVLuminanceSource(
            frame.data,
            frame.width,
            frame.height,
            left,
            top,
            side,
            side,
            false,
        )
        val reader = MultiFormatReader().apply { setHints(hints) }
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: Throwable) {
            null
        } finally {
            reader.reset()
        }
    }

    /** 把 Y 平面按 `rotationDegrees` 顺时针摆正，并等比缩到 [MaxSide] 以内。 */
    private fun uprightLuma(image: ImageProxy): Frame? {
        val plane = image.planes.getOrNull(0) ?: return null
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return null
        val buffer = plane.buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)

        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride.coerceAtLeast(1)
        val degrees = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
        val swap = degrees == 90 || degrees == 270
        val uprightW = if (swap) h else w
        val uprightH = if (swap) w else h

        val scale = minOf(1f, MaxSide.toFloat() / maxOf(uprightW, uprightH))
        val outW = (uprightW * scale).toInt().coerceAtLeast(1)
        val outH = (uprightH * scale).toInt().coerceAtLeast(1)
        val out = ByteArray(outW * outH)

        for (oy in 0 until outH) {
            val uy = (oy / scale).toInt().coerceIn(0, uprightH - 1)
            for (ox in 0 until outW) {
                val ux = (ox / scale).toInt().coerceIn(0, uprightW - 1)
                val sx: Int
                val sy: Int
                when (degrees) {
                    90 -> { sx = uy; sy = h - 1 - ux }
                    180 -> { sx = w - 1 - ux; sy = h - 1 - uy }
                    270 -> { sx = w - 1 - uy; sy = ux }
                    else -> { sx = ux; sy = uy }
                }
                val idx = sy * rowStride + sx * pixelStride
                out[oy * outW + ox] = if (idx in bytes.indices) bytes[idx] else 0
            }
        }
        return Frame(out, outW, outH)
    }
}

/** 从图库图片里认二维码：先按最长边降到 1600px 左右（原图动辄 4000px，直接解太吃内存），
 *  再用灰度 + 混合二值化识别；混合不行换全局直方图再试一次，翻拍/截图更容易认出来。 */
private fun decodeImage(context: Context, uri: Uri): String? {
    val bitmap = loadScaledBitmap(context, uri) ?: return null
    return try {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val reader = MultiFormatReader().apply { setHints(QrDecoder.hints) }
        try {
            reader.reset()
            val hybrid = runCatching {
                reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
            }.getOrNull()
            if (hybrid != null) return hybrid
            // 混合二值化认不出就换全局直方图再试一次（翻拍、截图都更容易认出来）
            reader.reset()
            runCatching {
                reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source))).text
            }.getOrNull()
        } finally {
            reader.reset()
        }
    } catch (_: Throwable) {
        null
    } finally {
        bitmap.recycle()
    }
}

/** 先读尺寸算采样率，再解码一次：不把整张原图读进内存。 */
private fun loadScaledBitmap(context: Context, uri: Uri): Bitmap? = runCatching {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        null
    } else {
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longest / (sample * 2) >= 1600) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }
}.getOrNull()

/** 扫到的内容像不像网址：只有 http(s) 或裸域名才给「打开」，其余一律只复制。 */
internal fun scanHttpUrl(text: String): String? {
    val s = text.trim()
    if (s.isEmpty()) return null
    if (s.startsWith("http://", true) || s.startsWith("https://", true)) return s
    val host = Regex("^([a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(:\\d+)?(/\\S*)?$")
    return if (host.matches(s)) "https://$s" else null
}

/** 扫到的内容是不是某个 App 的链接（`tg://login?token=…`、`weixin://`、`mailto:` 这类）。
 *  只认 ASCII 字母开头的 scheme、且不含空白——中文正文里冒号很常见，不能当成链接；
 *  网页链接（http/https）与危险 scheme 不归这里管。 */
internal fun scanAppUri(text: String): Uri? {
    val s = text.trim()
    if (s.isEmpty() || s.any { it.isWhitespace() }) return null
    val scheme = s.substringBefore(':', "").lowercase()
    if (scheme.isEmpty() || !Regex("[a-z][a-z0-9+.-]{1,15}").matches(scheme)) return null
    if (scheme in BLOCKED_SCHEMES) return null
    return runCatching { Uri.parse(s) }.getOrNull()
}

/** 不交给系统去打开的 scheme：网页走浏览器，其余是本地文件/脚本，扫码结果不该触发。 */
private val BLOCKED_SCHEMES = setOf(
    "http", "https", "file", "javascript", "data", "content", "about", "blob", "intent",
)

/** 交给系统找应用打开；没有应用认领（ActivityNotFound / SecurityException）返回 false，由结果卡兜底。 */
private fun openExternal(context: Context, uri: Uri): Boolean = runCatching {
    context.startActivity(
        Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    true
}.getOrDefault(false)

@Composable
private fun RoundGlassButton(
    icon: Int,
    desc: String,
    onClick: () -> Unit,
    tint: Color = FathomColors.FgSoft,
) {
    Box(
        Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(FathomColors.PanelDark.copy(alpha = 0.72f))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(icon),
            contentDescription = desc,
            colorFilter = ColorFilter.tint(tint),
            modifier = Modifier.size(19.dp),
        )
    }
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

private fun copyText(context: Context, text: String) {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return
    manager.setPrimaryClip(ClipData.newPlainText("扫一扫", text))
}

private fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
