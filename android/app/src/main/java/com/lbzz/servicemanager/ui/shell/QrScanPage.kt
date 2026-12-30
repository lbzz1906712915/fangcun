package com.lbzz.servicemanager.ui.shell

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GeomSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomSpace
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 设置页配对二维码扫描页：CameraX 出帧、ZXing 离线解码，只负责识别并把原文交给上层。 */
@Composable
internal fun QrScanPage(
    onCancel: () -> Unit,
    onResult: (String) -> Unit,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }
    var error by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().background(FathomColors.Bg)) {
        if (granted) {
            QrCamera(
                scanning = true,
                onQr = onResult,
                onError = { error = it },
                modifier = Modifier.fillMaxSize(),
            )
            ScanFrame(Modifier.fillMaxSize())
        } else {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    error ?: "需要相机权限才能扫描二维码",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.White,
                )
                if (error == null) {
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = FathomSpace.sm))
                    FathomButton(text = "允许使用相机", onClick = { permission.launch(Manifest.permission.CAMERA) })
                }
            }
        }
        FathomButton(
            text = "取消",
            onClick = onCancel,
            tone = FathomButtonTone.Ghost,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = FathomSpace.xxl),
        )
    }
}

@Composable
private fun ScanFrame(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val side = minOf(size.width, size.height) * 0.68f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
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
    }
}

@Composable
private fun QrCamera(
    scanning: Boolean,
    onQr: (String) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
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
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (t: Throwable) {
                if (!disposed.get()) main.post { onError("相机打不开：${t.message ?: "未知原因"}") }
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed.set(true)
            runCatching { future.get().unbindAll() }
            executor.shutdownNow()
        }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}

private object QrDecoder {
    private const val MaxSide = 900
    private val hints = mapOf(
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
            frame.data, frame.width, frame.height, left, top, side, side, false,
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
