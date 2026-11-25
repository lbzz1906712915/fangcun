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
 * 「OCR」入口：拍照 → 框角 → 出图（可手动旋转）。
 *
 * 方向只手动调，不自动猜。裁切只把卡面摆正，照片里卡是正的，出图就是正的。自动判向
 * 试过并放弃：实测 ML Kit 对倒置汉字照样能认出一串常用字，四个方向按「常用搭配命中率」
 * 打出来是 23%/23%/25%/24%，分不开正反；猜错一次就把本来正常的图翻倒。
 * 所以页面上只留一个「左转」按钮（每点一次逆时针 90°，点两下就是 180°），拨到正为止。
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
                        // 必须兜住异常：裁切在 Default 线程池里跑，一旦抛出就会连带取消这个
                        // 组合作用域，busy 永远停在 true——界面表现就是「正在裁切…」一直转圈、
                        // 按钮再也点不动，而且日志里一条记录都没有（异常被协程吞掉）。
                        val plain = try {
                            withContext(Dispatchers.Default) {
                                val t0 = System.currentTimeMillis()
                                val bitmap = DocImage.warp(photo, quad)
                                Log.i(
                                    "DocScan",
                                    "裁切完成 ${System.currentTimeMillis() - t0}ms " +
                                        "源 ${photo.width}×${photo.height} 出 ${bitmap?.width}×${bitmap?.height}",
                                )
                                bitmap
                            }
                        } catch (e: Throwable) {
                            Log.e("DocScan", "裁切失败", e)
                            null
                        }
                        busy = false
                        if (plain == null) {
                            message = "裁切没成功，请点「重拍」再试一次"
                            onError("裁切失败：${photo.width}×${photo.height}")
                        } else {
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
    // 方向默认不动：裁切只把卡面摆正，照片里卡是正的，出图就是正的。
    // 自动判向试过并放弃——实测 ML Kit 对倒置汉字照样认出一串常用字，四个方向得分
    // 23%/23%/25%/24% 分不开正反，猜错反而把本来正常的图翻倒。只留手动旋转。
    var rotation by remember { mutableIntStateOf(0) }
    var showOriginal by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    // 结果走「文字」档：Sauvola 局部自适应二值化，白底黑字、保留表格线和印章。
    // 不再依赖识别框——字就是原图的字，只是被压黑、纸面被抹白，位置天然对齐。
    val enhanced by produceState<Bitmap?>(null, plain) {
        value = withContext(Dispatchers.Default) { DocImage.enhance(plain, EnhanceMode.Text) }
    }
    val shown by produceState<Bitmap?>(null, enhanced, rotation) {
        val base = enhanced
        value = if (base == null) null else withContext(Dispatchers.Default) { DocImage.rotate(base, rotation) }
    }
    // 对比用的原图跟着一起转到同一个方向，切来切去才看得出「只是字变清楚了」
    val original by produceState<Bitmap?>(null, plain, rotation) {
        value = withContext(Dispatchers.Default) { DocImage.rotate(plain, rotation) }
    }

    // 方向交给下面的按钮：不自动判、不自动转
    DocsPageColumn(Modifier.fillMaxSize()) {
        DevTopBar(title = "OCR", onMenu = onMenu)
        Spacer(Modifier.height(DocsLayout.headerToBody))
        val viewingOriginal = showOriginal
        PreviewPane(
            label = if (viewingOriginal) "原图" else "结果（白底黑字）",
            bitmap = if (viewingOriginal) original else shown,
            hint = "正在出图…",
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
            FathomChip(text = "左转", onClick = { rotation = (rotation + 270) % 360 })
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
