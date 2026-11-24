package com.lbzz.componentlibrary.ocr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.util.Size
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.core.content.ContextCompat
import com.lbzz.componentlibrary.docs.DevTopBar
import com.lbzz.componentlibrary.docs.DocsLayout
import com.lbzz.componentlibrary.docs.DocsPageColumn
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min

/**
 * OCR 入口的第一段：相机。
 *
 * 只做「取景 + 拍照」，不在预览上跑检测——本项目真机实测里 `ImageAnalysis` 的 RGBA 输出
 * 在部分机型上直接绑定失败（见 `FrameEncoder` 的注释），而 YUV 转 RGB 每帧的代价比一次
 * 静态检测还高。所以检测放在按下快门之后对整张照片跑一次：结果是准的，功耗也低。
 */
@Composable
internal fun CameraStage(
    onCaptured: (Bitmap, FloatArray?) -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val worker = remember { Executors.newSingleThreadExecutor() }
    var granted by remember { mutableStateOf(hasCameraPermission(context)) }
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        if (!it) message = "没有相机权限，拍不了照"
    }
    // 相册选图：走系统选图器（不申请读存储权限），选完和拍照走同一条路——读图、找四角、进裁切页。
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !busy) {
            busy = true
            message = null
            worker.execute {
                val photo = runCatching { loadImage(context, uri) }.getOrNull()
                if (photo == null) {
                    mainExecutor.execute {
                        busy = false
                        message = "图片读取失败"
                    }
                } else {
                    val quad = DocAligner.detect(context, photo)?.takeIf { DocAligner.plausible(it) }
                    mainExecutor.execute {
                        busy = false
                        onCaptured(photo, quad)
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!granted) permission.launch(Manifest.permission.CAMERA)
    }
    DisposableEffect(Unit) { onDispose { worker.shutdown() } }

    LaunchedEffect(granted) {
        if (!granted) return@LaunchedEffect
        val provider = runCatching { context.cameraProvider() }.getOrElse {
            message = "相机打不开：${it.message}"
            return@LaunchedEffect
        }
        // 预览与拍照显式指定分辨率：不指定时 CameraX 可能挑到 720p 这类低档，
        // 取景看着就肉，拍出来的边角更糊。证件上的小字要靠像素堆，拍照这一路直接要最高档。
        val previewSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(1920, 1440),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                ),
            )
            .build()
        val captureSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(4080, 3060),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                ),
            )
            .build()
        val preview = Preview.Builder()
            .setResolutionSelector(previewSelector)
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val imageCapture = ImageCapture.Builder()
            // 最高画质档：系统会做多帧降噪与更充分的处理，弱光下麻点少、边缘也保得住。
            // 代价是单张慢一点，但这里本来就靠连拍挑片，不差这点时间。
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(captureSelector)
            .setTargetRotation(displayRotation(context) ?: Surface.ROTATION_0)
            .build()
        runCatching {
            provider.unbindAll()
            provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                imageCapture,
            )
        }.onFailure {
            message = "相机打不开：${it.message}"
        }
        capture = imageCapture
        ready = true
        try {
            awaitCancellation()
        } finally {
            provider.unbindAll()
            capture = null
        }
    }

    DocsPageColumn(modifier.fillMaxSize()) {
        DevTopBar(title = "OCR", onMenu = onMenu)
        Spacer(Modifier.height(DocsLayout.headerToBody))
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(FathomRadius.card))
                .background(FathomColors.PanelDark),
            contentAlignment = Alignment.Center,
        ) {
            if (granted) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            }
            if (!ready) LoadingBlock("正在打开相机…")
            if (busy) LoadingBlock("连拍三张，正在挑最清楚的一张…")
        }
        Spacer(Modifier.height(FathomSpace.md))
        Text(
            text = message ?: "把文档放平、四个角留在画面内，按下拍照后可以拖动四角微调；也可以直接从相册选一张。",
            style = MaterialTheme.typography.bodySmall,
            color = if (message == null) FathomColors.Muted else FathomColors.Red,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(FathomSpace.md))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(
                text = "拍照",
                onClick = {
                    val camera = capture ?: return@FathomButton
                    if (busy) return@FathomButton
                    busy = true
                    message = null
                    val shots = (0 until BURST).map { File(context.cacheDir, "ocr_burst_$it.jpg") }
                    captureSharpest(
                        camera = camera,
                        files = shots,
                        worker = worker,
                        main = mainExecutor,
                        onPicked = { file ->
                            worker.execute {
                                val photo = runCatching { loadPhoto(file) }.getOrNull()
                                if (photo == null) {
                                    mainExecutor.execute {
                                        busy = false
                                        message = "照片读取失败"
                                    }
                                    return@execute
                                }
                                val quad = DocAligner.detect(context, photo)
                                    ?.takeIf { DocAligner.plausible(it) }
                                mainExecutor.execute {
                                    busy = false
                                    onCaptured(photo, quad)
                                }
                            }
                        },
                        onFailed = { reason ->
                            busy = false
                            message = "拍照失败：$reason"
                        },
                    )
                },
                modifier = Modifier.weight(1f),
                enabled = ready && !busy,
            )
            FathomButton(
                text = "选择图片",
                onClick = { if (!busy) picker.launch("image/*") },
                tone = FathomButtonTone.Secondary,
                modifier = Modifier.weight(1f),
                enabled = !busy,
            )
        }
        Spacer(Modifier.height(FathomSpace.xl))
    }
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

/** 连拍张数：三张足够覆盖一次手抖，再多只是让人多等。 */
private const val BURST = 3

/**
 * 建 ImageCapture 的时候预览还没挂到窗口上，`previewView.display` 是 null，
 * 直接取会永远拿到 ROTATION_0，横着拍出来的照片 EXIF 就是歪的。这里从窗口服务补一份。
 */
private fun displayRotation(context: Context): Int? {
    val display = if (android.os.Build.VERSION.SDK_INT >= 30) {
        context.display
    } else {
        @Suppress("DEPRECATION")
        (context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager)?.defaultDisplay
    }
    return display?.rotation
}

/**
 * 连拍 [files].size 张，挑最清楚的一张交给 [onPicked]，余下的直接删掉。
 *
 * 防抖不靠硬件稳定，靠「同一瞬间多拍几张、取最锐的那张」：按下快门那一下，
 * 总有一张落在手刚停住、抖动最小的帧上。判断只看短边 480 缩略图上的梯度能量，
 * 每张几毫秒，和整条识别链路比可以忽略。
 */
private fun captureSharpest(
    camera: ImageCapture,
    files: List<File>,
    worker: Executor,
    main: Executor,
    onPicked: (File) -> Unit,
    onFailed: (String) -> Unit,
) {
    var index = 0
    var best: File? = null
    var bestScore = -1.0

    fun shoot() {
        if (index >= files.size) {
            val winner = best
            if (winner == null) {
                onFailed("连一张都没拍成")
                return
            }
            files.forEach { if (it != winner) it.delete() }
            onPicked(winner)
            return
        }
        val file = files[index++]
        camera.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            worker,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                    val score = runCatching {
                        BitmapFactory.decodeFile(
                            file.path,
                            BitmapFactory.Options().apply { inSampleSize = 2 },
                        )
                    }.getOrNull()?.let { shot ->
                        DocImage.sharpness(shot).also { shot.recycle() }
                    } ?: 0.0
                    if (score > bestScore) {
                        bestScore = score
                        best = file
                    }
                    main.execute { shoot() }
                }

                override fun onError(exception: ImageCaptureException) {
                    // 单张失败不中止，接着拍下一张
                    main.execute { shoot() }
                }
            },
        )
    }
    shoot()
}

private suspend fun Context.cameraProvider(): ProcessCameraProvider =
    suspendCancellableCoroutine { continuation ->
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener(
            {
                runCatching { future.get() }
                    .onSuccess { if (continuation.isActive) continuation.resume(it) }
                    .onFailure { if (continuation.isActive) continuation.resumeWithException(it) }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

/**
 * 解 JPEG：先把边长压到 [DocImage.PHOTO_SIDE] 内再进内存，然后按 EXIF 摆正。
 * 不做这一步，4096×3072 的原图光解码就要 48MB。
 *
 * 这里用比出图上限大一档的边长：证件在照片里往往只占中间一小块，先把整张照片压到 2400
 * 再裁卡面，卡面只剩一千像素出头，笔画本来就细，怎么增强都回不来。留到 3200 再裁，
 * 卡面能拿到 1600 像素以上。
 */
private fun loadPhoto(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= DocImage.PHOTO_SIDE) sample *= 2
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = BitmapFactory.decodeFile(file.path, options) ?: return null
    val degrees = runCatching {
        val orientation = ExifInterface(file.path)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }.getOrDefault(0)
    val upright = DocImage.rotate(decoded, degrees)
    if (upright !== decoded) decoded.recycle()
    return upright
}

/**
 * 解相册里选的图（content:// URI）：口径与 [loadPhoto] 一致——先按边长挑采样率，再按 EXIF 摆正。
 * 用流解码，不落临时文件，也不需要读存储权限（系统选图器给的就是可读流）。
 */
private fun loadImage(context: Context, uri: Uri): Bitmap? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching {
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= DocImage.PHOTO_SIDE) sample *= 2
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = runCatching {
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull() ?: return null
    val degrees = runCatching {
        val orientation = resolver.openInputStream(uri)?.use { ExifInterface(it) }
            ?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            ?: ExifInterface.ORIENTATION_NORMAL
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }.getOrDefault(0)
    val upright = DocImage.rotate(decoded, degrees)
    if (upright !== decoded) decoded.recycle()
    return upright
}

/** 页面里到处要用的小工具：位图等比缩放后的可见区域（left, top, width, height，像素）。 */
internal fun fitRect(
    containerWidth: Float,
    containerHeight: Float,
    imageWidth: Int,
    imageHeight: Int,
): FloatArray {
    if (containerWidth <= 0f || containerHeight <= 0f || imageWidth <= 0 || imageHeight <= 0) {
        return floatArrayOf(0f, 0f, 1f, 1f)
    }
    val scale = min(containerWidth / imageWidth, containerHeight / imageHeight)
    val width = imageWidth * scale
    val height = imageHeight * scale
    return floatArrayOf((containerWidth - width) / 2f, (containerHeight - height) / 2f, width, height)
}
