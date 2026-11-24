package com.lbzz.componentlibrary.ocr

import android.graphics.Bitmap
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.docs.DevTopBar
import com.lbzz.componentlibrary.docs.DocsLayout
import com.lbzz.componentlibrary.docs.DocsPageColumn
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.rememberFathomNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 「OCR」入口：拍照 → 框角 → 出图 + 识别文字。
 *
 * 方向不自动猜：实测文字行投影分不出 0°/180°，PP-OCR 的行方向分类器在已知正立行上
 * 只有 0.56，Apple Vision 四个方向都能认出五六十个汉字。桌上一张卡本来就怎么摆都合法，
 * 所以这里跟扫描类 App 一样，给用户四个旋转，而不是赌一个方向。
 */
private sealed interface ScanStage {
    data object Camera : ScanStage
    data class Crop(val photo: Bitmap, val quad: FloatArray) : ScanStage
    data class Result(val plain: Bitmap, val photo: Bitmap, val quad: FloatArray) : ScanStage
}

@Composable
internal fun DocScanScreen(
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val notice = rememberFathomNotice()
    var stage by remember { mutableStateOf<ScanStage>(ScanStage.Camera) }

    BackHandler(enabled = stage !is ScanStage.Camera) {
        stage = when (val current = stage) {
            is ScanStage.Result -> ScanStage.Crop(current.photo, current.quad)
            else -> ScanStage.Camera
        }
    }

    Box(modifier.fillMaxSize()) {
        when (val current = stage) {
            ScanStage.Camera -> CameraStage(
                onCaptured = { photo, quad ->
                    stage = ScanStage.Crop(photo, quad ?: defaultQuad())
                },
                onMenu = onMenu,
            )

            is ScanStage.Crop -> CropStage(
                photo = current.photo,
                quad = current.quad,
                onQuad = { stage = ScanStage.Crop(current.photo, it) },
                onRetake = { stage = ScanStage.Camera },
                onCropped = { plain -> stage = ScanStage.Result(plain, current.photo, current.quad) },
                onMenu = onMenu,
                onError = { notice.show(it, true) },
            )

            is ScanStage.Result -> ResultStage(
                plain = current.plain,
                onBackToCrop = { stage = ScanStage.Crop(current.photo, current.quad) },
                onRetake = { stage = ScanStage.Camera },
                onMenu = onMenu,
                onNotice = { text, isError -> notice.show(text, isError) },
            )
        }
        FathomNoticeHost(notice, Modifier.align(Alignment.BottomCenter))
    }
}

/** 没检测到边缘时的兜底框：留 10% 边距，用户自己拖。 */
private fun defaultQuad(): FloatArray =
    floatArrayOf(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f)

/**
 * 框角：原图上拖四个角，确认后才裁。
 *
 * 为什么不在裁完的图上调：裁完就是矩形，再拖角没有意义；先看整张照片才知道卡套外缘在哪儿。
 */
@Composable
private fun CropStage(
    photo: Bitmap,
    quad: FloatArray,
    onQuad: (FloatArray) -> Unit,
    onRetake: () -> Unit,
    onCropped: (Bitmap) -> Unit,
    onMenu: () -> Unit,
    onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    // 自动找边成功还是退回兜底框，直接写在提示里：用户一眼能看出是「没找到」还是「框歪了」
    var message by remember(quad) {
        mutableStateOf(
            if (quad.contentEquals(defaultQuad())) {
                "没自动找到纸的边缘，拖动四个圆点对齐纸的四个角"
            } else {
                "已按纸边自动框好，点「开始识别」；不准可以拖角微调"
            },
        )
    }

    DocsPageColumn(Modifier.fillMaxSize()) {
        DevTopBar(title = "OCR", onMenu = onMenu)
        Spacer(Modifier.height(DocsLayout.headerToBody))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Muted,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(FathomSpace.sm))
        Box(Modifier.fillMaxWidth().weight(1f)) {
            QuadEditor(
                bitmap = photo,
                quad = quad,
                onQuad = onQuad,
                modifier = Modifier.fillMaxSize(),
            )
            if (busy) LoadingBlock("正在裁切…")
        }
        Spacer(Modifier.height(FathomSpace.md))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(
                text = "重拍",
                onClick = onRetake,
                tone = FathomButtonTone.Secondary,
                size = FathomButtonSize.Medium,
                enabled = !busy,
            )
            FathomButton(
                text = "开始识别",
                onClick = {
                    if (busy) return@FathomButton
                    busy = true
                    message = "正在裁切…"
                    scope.launch {
                        val plain = withContext(Dispatchers.Default) { DocImage.warp(photo, quad) }
                        busy = false
                        if (plain == null) {
                            message = "框选区域太小，把四个角拉开一点"
                            onError("框选区域太小")
                        } else {
                            // 留一条尺寸日志：出问题（比例、分辨率）时不用再猜是哪一步缩的
                            Log.i("DocScan", "裁切 ${photo.width}×${photo.height} → ${plain.width}×${plain.height}")
                            onCropped(plain)
                        }
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = !busy,
            )
        }
        Spacer(Modifier.height(FathomSpace.xl))
    }
}

@Composable
private fun ResultStage(
    plain: Bitmap,
    onBackToCrop: () -> Unit,
    onRetake: () -> Unit,
    onMenu: () -> Unit,
    onNotice: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rotation by remember { mutableIntStateOf(0) }
    var detecting by remember { mutableStateOf(true) }
    var showOriginal by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    // 结果走「文字」档：Sauvola 局部自适应二值化，白底黑字、保留表格线和印章。
    // 不再依赖识别框——字就是原图的字，只是被压黑、纸面被抹白，位置天然对齐。
    val enhanced by produceState<Bitmap?>(null, plain) {
        value = withContext(Dispatchers.Default) { DocImage.enhance(plain, EnhanceMode.Text) }
    }
    // 判断方向用「增强」档：灰阶上认字比二值图稳
    val grayBase by produceState<Bitmap?>(null, plain) {
        value = withContext(Dispatchers.Default) { DocImage.enhance(plain, EnhanceMode.Gray) }
    }
    val shown by produceState<Bitmap?>(null, enhanced, rotation) {
        val base = enhanced
        value = if (base == null) null else withContext(Dispatchers.Default) { DocImage.rotate(base, rotation) }
    }
    // 对比用的原图跟着一起转到同一个方向，切来切去才看得出「只是字变清楚了」
    val original by produceState<Bitmap?>(null, plain, rotation) {
        value = withContext(Dispatchers.Default) { DocImage.rotate(plain, rotation) }
    }

    // 自动转正：横拍、倒拍都能自己摆到文字朝上的方向；认不出来就保持原样
    LaunchedEffect(grayBase) {
        val base = grayBase ?: return@LaunchedEffect
        val detected = withContext(Dispatchers.Default) {
            runCatching { OcrEngine.detectRotation(base) }.getOrDefault(0)
        }
        if (detected != 0) rotation = detected
        detecting = false
    }

    DocsPageColumn(Modifier.fillMaxSize()) {
        DevTopBar(title = "OCR", onMenu = onMenu)
        Spacer(Modifier.height(DocsLayout.headerToBody))
        val viewingOriginal = showOriginal
        PreviewPane(
            label = if (viewingOriginal) "原图" else "结果（白底黑字）",
            bitmap = when {
                detecting -> null
                viewingOriginal -> original
                else -> shown
            },
            hint = if (detecting) "正在判断方向…" else "正在出图…",
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
        Spacer(Modifier.height(FathomSpace.sm))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(1f))
            FathomChip(
                text = "原图",
                tone = if (showOriginal) FathomChipTone.Accent else FathomChipTone.Neutral,
                onClick = { showOriginal = !showOriginal },
            )
            FathomChip(text = "旋转 90°", onClick = { rotation = (rotation + 90) % 360 })
        }
        Spacer(Modifier.height(FathomSpace.md))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(
                text = "重拍",
                onClick = onRetake,
                tone = FathomButtonTone.Secondary,
                enabled = !saving,
            )
            FathomButton(
                text = "回上一页",
                onClick = onBackToCrop,
                tone = FathomButtonTone.Secondary,
                enabled = !saving,
            )
            FathomButton(
                text = "存为 PDF",
                onClick = {
                    if (saving) return@FathomButton
                    val base = shown
                    if (base == null) {
                        onNotice("图片还没出来", true)
                        return@FathomButton
                    }
                    // 直接导这张白底黑字图：字就是原图的字，没有重打，不会有字号错位
                    saving = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val pdf = DocExport.savePdf(context, base)
                                // 排查用：同一张「进算法之前」的裁剪图另存一份 PNG（临时，定位完删）
                                val src = runCatching { DocExport.saveSource(context, plain) }.getOrNull()
                                if (src == null) pdf else "$pdf（另存原图 $src）"
                            }
                        }
                        saving = false
                        result.onSuccess { onNotice("已存到 $it", false) }
                            .onFailure { onNotice("保存失败：${it.message}", true) }
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = !saving && shown != null,
            )
        }
        Spacer(Modifier.height(FathomSpace.xl))
    }
}

/**
 * 图片格：上面一行小标题，下面撑满的一格图；[bitmap] 为空时显示 [hint]。
 */
@Composable
private fun PreviewPane(
    label: String,
    bitmap: Bitmap?,
    modifier: Modifier = Modifier,
    hint: String = "正在出图…",
) {
    Column(modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.Muted,
        )
        Spacer(Modifier.height(FathomSpace.sm))
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(FathomRadius.card))
                .background(FathomColors.PanelDark),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap == null) {
                LoadingBlock(hint)
            } else {
                // 图按宽度铺满，纵向可滚：以前是 ContentScale.Fit 塞进这一格，
                // 图的比例和格子不一致时四周就空出一圈（看着像给结果加了白边）。
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Image(
                        bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                        contentDescription = label,
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.FillWidth,
                    )
                }
            }
        }
    }
}

/**
 * 四角拖拽：画面按 `ContentScale.Fit` 摆，圆点半径 10dp、触区 36dp（手指比圆点大得多）。
 * 归一化坐标存 0–1，与位图尺寸解耦，所以在不同屏幕上拖的都是同一份数据。
 */
@Composable
private fun QuadEditor(
    bitmap: Bitmap,
    quad: FloatArray,
    onQuad: (FloatArray) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val handleRadius = with(density) { 10.dp.toPx() }
    val touchRadius = with(density) { 36.dp.toPx() }
    val lineWidth = with(density) { 2.dp.toPx() }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    var active by remember { mutableIntStateOf(-1) }
    // 拖拽手势只启一次（key 是位图）：回调里必须读「当前」的四点，
    // 否则捕获的是第一帧的旧值，第二次拖动就会跳回原位。
    val currentQuad by rememberUpdatedState(quad)
    val putQuad by rememberUpdatedState(onQuad)

    Canvas(
        modifier.pointerInput(bitmap) {
            detectDragGestures(
                onDragStart = { offset ->
                    val rect = fitRect(size.width.toFloat(), size.height.toFloat(), bitmap.width, bitmap.height)
                    var best = -1
                    var bestDistance = touchRadius
                    for (index in 0 until 4) {
                        val x = rect[0] + currentQuad[index * 2] * rect[2]
                        val y = rect[1] + currentQuad[index * 2 + 1] * rect[3]
                        val distance = abs(x - offset.x) + abs(y - offset.y)
                        if (distance < bestDistance) {
                            bestDistance = distance
                            best = index
                        }
                    }
                    active = best
                },
                onDragEnd = { active = -1 },
                onDragCancel = { active = -1 },
                onDrag = { change, _ ->
                    val index = active
                    if (index < 0) return@detectDragGestures
                    val rect = fitRect(size.width.toFloat(), size.height.toFloat(), bitmap.width, bitmap.height)
                    val nx = ((change.position.x - rect[0]) / rect[2]).coerceIn(0f, 1f)
                    val ny = ((change.position.y - rect[1]) / rect[3]).coerceIn(0f, 1f)
                    val updated = currentQuad.copyOf()
                    updated[index * 2] = nx
                    updated[index * 2 + 1] = ny
                    putQuad(updated)
                },
            )
        },
    ) {
        val rect = fitRect(size.width, size.height, bitmap.width, bitmap.height)
        drawImage(
            image = image,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(bitmap.width, bitmap.height),
            dstOffset = IntOffset(rect[0].roundToInt(), rect[1].roundToInt()),
            dstSize = IntSize(rect[2].roundToInt(), rect[3].roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
        fun point(index: Int) = Offset(
            rect[0] + quad[index * 2] * rect[2],
            rect[1] + quad[index * 2 + 1] * rect[3],
        )
        val path = Path().apply {
            val first = point(0)
            moveTo(first.x, first.y)
            for (index in 1 until 4) {
                val next = point(index)
                lineTo(next.x, next.y)
            }
            close()
        }
        drawPath(path, color = FathomColors.Accent, style = Stroke(width = lineWidth, cap = StrokeCap.Round))
        for (index in 0 until 4) {
            val dot = point(index)
            drawCircle(FathomColors.Accent, radius = handleRadius, center = dot)
            drawCircle(FathomColors.PanelDark, radius = handleRadius * 0.45f, center = dot)
        }
    }
}
