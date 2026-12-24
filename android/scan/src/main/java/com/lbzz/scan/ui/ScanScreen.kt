package com.lbzz.scan.ui

import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.FathomBarIndeterminate
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerToggle
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomSwipeRow
import com.lbzz.guard.components.FathomTopBar
import com.lbzz.guard.components.LocalFathomBackdrop
import com.lbzz.guard.components.fathomBackdropSource
import com.lbzz.guard.components.rememberFathomBackdrop
import com.lbzz.guard.components.R as GuardR
import com.lbzz.guard.update.FathomUpdateCard
import com.lbzz.scan.data.GuardApi
import com.lbzz.scan.data.PickedMedia
import com.lbzz.scan.data.ScanCache
import com.lbzz.scan.data.ScanJob
import io.github.sceneview.SceneView
import io.github.sceneview.rememberModelInstance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@Composable
fun ScanScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var jobs by remember { mutableStateOf<List<ScanJob>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var listError by remember { mutableStateOf<String?>(null) }
    var detailId by remember { mutableStateOf<String?>(null) }
    var drawerOpen by remember { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var lockedIds by remember { mutableStateOf(loadLockedJobs(context)) }

    var picked by remember { mutableStateOf<List<PickedMedia>>(emptyList()) }
    var detailLevel by remember { mutableStateOf("medium") }
    var scaleText by remember { mutableStateOf("") }
    var nameText by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    var uploadProgress by remember { mutableStateOf<Float?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeErr by remember { mutableStateOf(false) }
    var captureTarget by remember { mutableStateOf<Uri?>(null) }

    fun say(text: String, err: Boolean = false) {
        notice = text
        noticeErr = err
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val media = uris.mapNotNull { GuardApi.pickedMedia(context, it, videoHint = false) }
            picked = media
            if (media.isEmpty()) say("没有读取到选中的文件", true)
        }
    }
    val cameraPicker = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        val uri = captureTarget
        captureTarget = null
        if (ok && uri != null) {
            val media = GuardApi.pickedMedia(context, uri, videoHint = true)
            if (media != null) {
                picked = listOf(media)
            } else {
                say("读取录制文件失败", true)
            }
        }
    }

    fun startCapture() {
        try {
            val dir = File(context.cacheDir, "capture").apply { mkdirs() }
            val file = File(dir, "capture_${System.currentTimeMillis()}.mp4")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            captureTarget = uri
            cameraPicker.launch(uri)
        } catch (e: Exception) {
            say("打不开相机：${e.message ?: "未知错误"}", true)
        }
    }

    LaunchedEffect(refreshTick, detailId, settingsOpen) {
        while (true) {
            try {
                jobs = GuardApi.listJobs()
                listError = null
            } catch (e: Exception) {
                if (jobs.isEmpty()) listError = e.message ?: "连不上 Mac 上的方寸服务"
            }
            loading = false
            val active = jobs.any { it.status == "running" || it.status == "queued" }
            delay(if (active || detailId != null) 2500 else 12000)
        }
    }

    BackHandler(enabled = detailId != null) {
        detailId = null
        refreshTick++
    }
    BackHandler(enabled = detailId == null && settingsOpen) {
        settingsOpen = false
    }

    if (settingsOpen) {
        SettingsScreen(onBack = { settingsOpen = false })
        return
    }

    if (detailId != null) {
        val id = detailId!!
        DetailScreen(
            jobId = id,
            initial = jobs.firstOrNull { it.id == id },
            onBack = {
                detailId = null
                refreshTick++
            },
        )
        return
    }

    fun startUpload() {
        if (submitting) return
        if (picked.isEmpty()) {
            say("先选一段视频或至少 4 张照片", true)
            return
        }
        val videos = picked.count { it.isVideo }
        val photos = picked.size - videos
        if (videos == 0 && photos < 4) {
            say("照片至少 4 张；建议直接拍摄或选择视频", true)
            return
        }
        submitting = true
        uploadProgress = 0f
        scope.launch {
            try {
                val job = GuardApi.upload(
                    context = context,
                    files = picked,
                    detail = detailLevel,
                    scaleMm = scaleText.trim().toDoubleOrNull(),
                    name = nameText.trim(),
                    onProgress = { p -> uploadProgress = p },
                )
                uploadProgress = null
                submitting = false
                picked = emptyList()
                nameText = ""
                scaleText = ""
                notice = null
                refreshTick++
                detailId = job.id
            } catch (e: Exception) {
                uploadProgress = null
                submitting = false
                say(e.message ?: "上传失败", true)
            }
        }
    }

    fun toggleLock(jobId: String) {
        val next = if (jobId in lockedIds) lockedIds - jobId else lockedIds + jobId
        lockedIds = next
        saveLockedJobs(context, next)
    }

    fun deleteTask(jobId: String) {
        scope.launch {
            try {
                GuardApi.deleteJob(jobId)
                jobs = jobs.filter { it.id != jobId }
                if (jobId in lockedIds) {
                    val next = lockedIds - jobId
                    lockedIds = next
                    saveLockedJobs(context, next)
                }
                ScanCache.clearJob(context, jobId)
            } catch (e: Exception) {
                say(e.message ?: "删除失败", true)
            }
        }
    }

    val lockedJobs = jobs.filter { it.id in lockedIds }
    val activeCount = jobs.count { it.status == "running" || it.status == "queued" }
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val drawerWidth = FathomDrawerWidth.of(screenWidth)
    Box(Modifier.fillMaxSize()) {
        ScanHome(
            lockedJobs = lockedJobs,
            picked = picked,
            detailLevel = detailLevel,
            scaleText = scaleText,
            nameText = nameText,
            submitting = submitting,
            uploadProgress = uploadProgress,
            onPickFile = { filePicker.launch(arrayOf("video/*", "image/*")) },
            onCaptureVideo = { startCapture() },
            onClearPicked = {
                picked = emptyList()
            },
            onDetailLevel = { detailLevel = it },
            onScaleText = { scaleText = it },
            onNameText = { nameText = it },
            onSubmit = { startUpload() },
            onOpenPinned = { detailId = it },
        )
        FathomDrawer(
            visible = drawerOpen,
            onDismiss = { drawerOpen = false },
            side = FathomDrawerSide.Start,
            width = drawerWidth,
            toggle = FathomDrawerToggle.Handle,
            onToggle = { drawerOpen = !drawerOpen },
            onSettings = {
                drawerOpen = false
                settingsOpen = true
            },
            handleContent = { DrawerActiveCount(activeCount) },
            content = {
                DrawerTasks(
                    jobs = jobs,
                    lockedIds = lockedIds,
                    loading = loading,
                    error = listError,
                    onRetry = {
                        refreshTick++
                        loading = true
                    },
                    onOpen = { id ->
                        drawerOpen = false
                        detailId = id
                    },
                    onLockToggle = { id -> toggleLock(id) },
                    onDelete = { id -> deleteTask(id) },
                )
            },
        )
        FathomNoticeHost(
            text = notice,
            onDismiss = { notice = null },
            isError = noticeErr,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun DrawerTasks(
    jobs: List<ScanJob>,
    lockedIds: Set<String>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit,
    onLockToggle: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        when {
            loading && jobs.isEmpty() -> {
                Text(
                    text = "读取中…",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Muted,
                    modifier = Modifier.padding(
                        start = FathomSpace.xl,
                        end = FathomSpace.xl,
                        top = FathomSpace.xl,
                        bottom = FathomSpace.md,
                    ),
                )
            }
            error != null && jobs.isEmpty() -> {
                Column(
                    Modifier.padding(
                        start = FathomSpace.xl,
                        end = FathomSpace.xl,
                        top = FathomSpace.xl,
                        bottom = FathomSpace.md,
                    ),
                    verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
                ) {
                    Text(
                        text = "连不上 Mac：$error",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Red,
                    )
                    FathomButton(
                        text = "重试",
                        onClick = onRetry,
                        tone = FathomButtonTone.Secondary,
                        size = FathomButtonSize.Small,
                    )
                }
            }
            jobs.isEmpty() -> {
                Text(
                    text = "还没有任务",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Muted,
                    modifier = Modifier.padding(
                        start = FathomSpace.xl,
                        end = FathomSpace.xl,
                        top = FathomSpace.xl,
                        bottom = FathomSpace.md,
                    ),
                )
            }
            else -> {
                FathomSubPageList(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = FathomSpace.md,
                        end = FathomSpace.md,
                        top = FathomSpace.xl,
                        bottom = FathomSpace.huge,
                    ),
                ) {
                    items(jobs, key = { it.id }) { job ->
                        val locked = job.id in lockedIds
                        val active = job.status == "running" || job.status == "queued"
                        FathomSwipeRow(
                            locked = locked,
                            onLockToggle = { onLockToggle(job.id) },
                            onAction = { onDelete(job.id) },
                            active = false,
                            onClick = { onOpen(job.id) },
                        ) {
                            if (locked) {
                                Image(
                                    painter = painterResource(GuardR.drawable.ic_lock),
                                    contentDescription = "已锁定",
                                    modifier = Modifier.size(12.dp),
                                    colorFilter = ColorFilter.tint(FathomColors.Muted),
                                )
                                Spacer(Modifier.width(FathomSpace.xxs))
                            }
                            if (active) {
                                TaskActiveDot()
                                Spacer(Modifier.width(FathomSpace.xs))
                            }
                            Text(
                                text = job.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = FathomColors.FgSoft,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskActiveDot() {
    val pulse by rememberInfiniteTransition(label = "scanTaskDot").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(FathomDuration.breath, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "scanTaskDotPulse",
    )
    Box(
        Modifier
            .size(FathomSpace.sm)
            .graphicsLayer {
                val p = pulse
                val scale = 0.72f + 0.28f * p
                scaleX = scale
                scaleY = scale
                alpha = 0.45f + 0.55f * p
            }
            .background(FathomColors.Accent, CircleShape),
    )
}

@Composable
private fun DrawerActiveCount(count: Int) {
    val label = if (count > 99) "99+" else count.toString()
    AnimatedContent(
        targetState = label,
        transitionSpec = {
            (slideInVertically(tween(180)) { it } + fadeIn(tween(180, 60)))
                .togetherWith(slideOutVertically(tween(140)) { -it } + fadeOut(tween(140)))
        },
        label = "scanDrawerActiveCount",
        contentAlignment = Alignment.Center,
    ) { text ->
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.FgSoft,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private const val PREFS_SETTINGS = "scan_settings"
private const val KEY_LOCKED_JOBS = "locked_jobs"

private fun loadLockedJobs(context: Context): Set<String> =
    context.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
        .getStringSet(KEY_LOCKED_JOBS, emptySet())?.toSet() ?: emptySet()

private fun saveLockedJobs(context: Context, ids: Set<String>) {
    context.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
        .edit().putStringSet(KEY_LOCKED_JOBS, ids).apply()
}

@Composable
private fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var notice by remember { mutableStateOf<String?>(null) }
    FathomSubPage(title = "设置", onBack = onBack) { topInset ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(
                    start = FathomSpace.pageEdge,
                    end = FathomSpace.pageEdge,
                    top = topInset + FathomSpace.lg,
                    bottom = FathomSpace.huge,
                ),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.groupGap),
        ) {
            FathomCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(FathomSpace.xl),
                    verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
                ) {
                    Text(
                        text = "主题",
                        style = MaterialTheme.typography.titleSmall,
                        color = FathomColors.White,
                    )
                    Text(
                        text = "切换主题会重建当前页面；跟随系统会随系统深浅变化。",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Muted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
                        ScanThemeMode.entries.forEach { mode ->
                            FathomButton(
                                text = mode.label,
                                onClick = {
                                    if (ScanTheme.mode != mode) {
                                        ScanTheme.setMode(context, mode)
                                        (context as? Activity)?.recreate()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                tone = if (ScanTheme.mode == mode) FathomButtonTone.Primary else FathomButtonTone.Outline,
                                size = FathomButtonSize.Small,
                            )
                        }
                    }
                }
            }
            Text(
                text = "更新",
                style = MaterialTheme.typography.titleMedium,
                color = FathomColors.White,
                modifier = Modifier.padding(top = FathomSpace.sm),
            )
            FathomUpdateCard(onNotice = { notice = it })
            if (notice != null) {
                Text(
                    text = notice!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.FgSoft,
                )
            }
        }
    }
}

@Composable
private fun ScanHome(
    lockedJobs: List<ScanJob>,
    picked: List<PickedMedia>,
    detailLevel: String,
    scaleText: String,
    nameText: String,
    submitting: Boolean,
    uploadProgress: Float?,
    onPickFile: () -> Unit,
    onCaptureVideo: () -> Unit,
    onClearPicked: () -> Unit,
    onDetailLevel: (String) -> Unit,
    onScaleText: (String) -> Unit,
    onNameText: (String) -> Unit,
    onSubmit: () -> Unit,
    onOpenPinned: (String) -> Unit,
) {
    var topBarHeight by remember { mutableStateOf(0.dp) }
    val inheritedBackdrop = LocalFathomBackdrop.current
    val ownBackdrop = rememberFathomBackdrop()
    val backdrop = inheritedBackdrop ?: ownBackdrop
    Box(Modifier.fillMaxSize().background(FathomColors.Bg)) {
        FathomSubPageList(
            modifier = Modifier
                .fillMaxSize()
                .background(FathomColors.Bg)
                .fathomBackdropSource(backdrop),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                end = FathomSpace.pageEdge,
                top = topBarHeight + FathomSpace.lg,
                bottom = FathomSpace.huge,
            ),
        ) {
            item {
                FathomCard(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(FathomSpace.xl),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
                    ) {
                        Text(
                            text = "新建扫描",
                            style = MaterialTheme.typography.titleLarge,
                            color = FathomColors.White,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
                            FathomButton(
                                text = "选择文件",
                                onClick = onPickFile,
                                modifier = Modifier.weight(1f),
                                size = FathomButtonSize.Medium,
                            )
                            FathomButton(
                                text = "拍摄视频",
                                onClick = onCaptureVideo,
                                modifier = Modifier.weight(1f),
                                tone = FathomButtonTone.Secondary,
                                size = FathomButtonSize.Medium,
                            )
                        }
                        if (picked.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "已选 ${fmtMedia(picked)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = FathomColors.FgSoft,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                FathomButton(
                                    text = "清空",
                                    onClick = onClearPicked,
                                    tone = FathomButtonTone.Ghost,
                                    size = FathomButtonSize.Small,
                                )
                            }
                        }
                        OutlinedTextField(
                            value = scaleText,
                            onValueChange = onScaleText,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("已知最长边（毫米，可后填）", style = MaterialTheme.typography.labelMedium) },
                            placeholder = { Text("例如 185", style = MaterialTheme.typography.bodySmall) },
                            colors = fieldColors(),
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
                        ) {
                            Text(
                                text = "精度",
                                style = MaterialTheme.typography.labelMedium,
                                color = FathomColors.Muted,
                            )
                            listOf("reduced" to "快速", "medium" to "标准", "full" to "精细").forEach { (key, label) ->
                                FathomButton(
                                    text = label,
                                    onClick = { onDetailLevel(key) },
                                    tone = if (detailLevel == key) FathomButtonTone.Primary else FathomButtonTone.Outline,
                                    size = FathomButtonSize.Small,
                                )
                            }
                        }
                        OutlinedTextField(
                            value = nameText,
                            onValueChange = onNameText,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("任务名（可不填）", style = MaterialTheme.typography.labelMedium) },
                            placeholder = { Text("例如：桌子上的零件", style = MaterialTheme.typography.bodySmall) },
                            colors = fieldColors(),
                        )
                        if (uploadProgress != null) {
                            FathomBar(progress = uploadProgress, modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "上传中 ${(uploadProgress * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = FathomColors.Accent,
                            )
                        }
                        FathomButton(
                            text = if (submitting) "正在上传…" else "开始重建",
                            onClick = onSubmit,
                            modifier = Modifier.fillMaxWidth(),
                            size = FathomButtonSize.Large,
                            enabled = !submitting && picked.isNotEmpty(),
                        )
                    }
                }
            }

            if (lockedJobs.isNotEmpty()) {
                item {
                    Text(
                        text = "已锁定",
                        style = MaterialTheme.typography.titleMedium,
                        color = FathomColors.White,
                        modifier = Modifier.padding(top = FathomSpace.sm),
                    )
                }
                items(lockedJobs, key = { "pinned-${it.id}" }) { job ->
                    PinnedJobCard(job = job, onClick = { onOpenPinned(job.id) })
                }
            }
        }
        FathomTopBar(
            modifier = Modifier.align(Alignment.TopCenter),
            backdrop = backdrop,
            onHeightChanged = { topBarHeight = it },
        ) {}
    }
}

@Composable
private fun PinnedJobCard(job: ScanJob, onClick: () -> Unit) {
    FathomCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(FathomSpace.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(GuardR.drawable.ic_lock),
                contentDescription = "已锁定",
                modifier = Modifier.size(14.dp),
                colorFilter = ColorFilter.tint(FathomColors.Muted),
            )
            Spacer(Modifier.width(FathomSpace.sm))
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
            ) {
                Text(
                    text = job.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = pinnedSubtitle(job)
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun pinnedSubtitle(job: ScanJob): String = when (job.status) {
    "done" -> if (job.scaled) "尺寸 ${fmtDims(job.dims)} mm" else "未定标"
    "running" -> "${stageText(job.stage).ifBlank { "处理中" }} ${(job.progress.coerceIn(0.0, 1.0) * 100).roundToInt()}%"
    "queued" -> "排队中"
    "failed" -> "失败"
    else -> ""
}

@Composable
private fun DetailScreen(jobId: String, initial: ScanJob?, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember(jobId) { mutableStateOf(initial) }
    var error by remember(jobId) { mutableStateOf<String?>(null) }
    var notice by remember(jobId) { mutableStateOf<String?>(null) }
    var noticeErr by remember(jobId) { mutableStateOf(false) }
    var scaleText by remember(jobId) { mutableStateOf("") }
    var axis by remember(jobId) { mutableStateOf("max") }
    var scaling by remember(jobId) { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }

    fun say(text: String, err: Boolean = false) {
        notice = text
        noticeErr = err
    }

    LaunchedEffect(jobId) {
        while (true) {
            try {
                val fresh = GuardApi.getJob(jobId)
                job = fresh
                error = null
                if (fresh.status == "done" || fresh.status == "failed") break
            } catch (e: Exception) {
                if (job == null) error = e.message ?: "读取失败"
            }
            delay(2200)
        }
    }

    BackHandler(enabled = fullscreen) {
        fullscreen = false
    }

    val current = job
    if (fullscreen && current != null) {
        Box(
            Modifier
                .fillMaxSize()
                .background(FathomColors.Bg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm),
        ) {
            ModelViewer(
                job = current,
                fullScreen = true,
                onToggleFullscreen = { fullscreen = false },
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }

    Box(Modifier.fillMaxSize()) {
        FathomSubPage(title = job?.name ?: "任务", onBack = onBack) { topInset ->
            val j = job
            when {
                j == null -> {
                    Box(
                        Modifier.fillMaxSize().weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = error?.let { "读取失败：$it" } ?: "读取中…",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (error != null) FathomColors.Red else FathomColors.Muted,
                        )
                    }
                }
                j.status == "done" -> {
                    // 3D 预览固定在滚动区之外：垂直拖动模型时才不会被页面滚动抢走手势
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(
                                start = FathomSpace.pageEdge,
                                end = FathomSpace.pageEdge,
                                top = topInset + FathomSpace.lg,
                            ),
                    ) {
                        ModelViewer(
                            job = j,
                            fullScreen = false,
                            onToggleFullscreen = { fullscreen = true },
                        )
                        Spacer(Modifier.height(FathomSpace.md))
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(bottom = FathomSpace.huge),
                            verticalArrangement = Arrangement.spacedBy(FathomSpace.groupGap),
                        ) {
                            ScaleCard(
                                job = j,
                                scaleText = scaleText,
                                axis = axis,
                                scaling = scaling,
                                onScaleText = { scaleText = it },
                                onAxis = { axis = it },
                                onScale = {
                                    val mm = scaleText.trim().toDoubleOrNull()
                                    if (mm == null || mm <= 0) {
                                        say("请输入正数边长（毫米）", true)
                                    } else {
                                        scaling = true
                                        scope.launch {
                                            try {
                                                val updated = GuardApi.scaleJob(jobId, axis, mm)
                                                job = updated
                                                scaleText = ""
                                                notice = null
                                            } catch (e: Exception) {
                                                say(e.message ?: "定标失败", true)
                                            } finally {
                                                scaling = false
                                            }
                                        }
                                    }
                                },
                            )
                            ExportCard(
                                job = j,
                                onQuote = {
                                    scope.launch {
                                        try {
                                            val url = GuardApi.resultUrl(jobId)
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, url)
                                                putExtra(Intent.EXTRA_SUBJECT, j.name)
                                                setPackage("com.lbzz.servicemanager")
                                            }
                                            context.startActivity(intent)
                                        } catch (e: ActivityNotFoundException) {
                                            say("没有安装方寸", true)
                                        } catch (e: Exception) {
                                            say(e.message ?: "引用失败", true)
                                        }
                                    }
                                },
                                onStl = {
                                    scope.launch {
                                        enqueueDownload(context, guardPath(jobId, "model.stl"), "${safeName(jobId)}-model.stl", "application/octet-stream") { msg, err -> say(msg, err) }
                                    }
                                },
                            )
                        }
                    }
                }
                else -> {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(
                                start = FathomSpace.pageEdge,
                                end = FathomSpace.pageEdge,
                                top = topInset + FathomSpace.lg,
                                bottom = FathomSpace.huge,
                            ),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.groupGap),
                    ) {
                        DetailStatusCard(j)
                    }
                }
            }
        }
        FathomNoticeHost(
            text = notice,
            onDismiss = { notice = null },
            isError = noticeErr,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun DetailStatusCard(job: ScanJob) {
    FathomCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(FathomSpace.xl),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = statusTitle(job),
                    style = MaterialTheme.typography.titleSmall,
                    color = FathomColors.White,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = statusLabel(job),
                    style = MaterialTheme.typography.labelMedium,
                    color = statusColor(job),
                )
            }
            if (job.status == "running" || job.status == "queued") {
                FathomBar(
                    progress = job.progress.coerceIn(0.0, 1.0).toFloat(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = listOfNotNull(
                        stageText(job.stage).takeIf { it.isNotBlank() },
                        job.progress.takeIf { it > 0 }?.let { "${(it * 100).roundToInt()}%" },
                        job.message.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifBlank { "排队等待 Mac 处理…" },
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.FgSoft,
                )
            }
            if (job.status == "failed") {
                Text(
                    text = job.error.ifBlank { "重建失败" },
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Red,
                )
            }
        }
    }
}

@Composable
private fun ScaleCard(
    job: ScanJob,
    scaleText: String,
    axis: String,
    scaling: Boolean,
    onScaleText: (String) -> Unit,
    onAxis: (String) -> Unit,
    onScale: () -> Unit,
) {
    FathomCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(FathomSpace.xl),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            Text(
                text = "尺寸与定标",
                style = MaterialTheme.typography.titleSmall,
                color = FathomColors.White,
            )
            Text(
                text = if (job.scaled) {
                    "${fmtDims(job.dims)} mm · 已按${axisLabel(job.axis)} ${fmtNum(job.scaleMm)} mm 定标"
                } else {
                    "${fmtDims(job.dims)}（未定标）"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.FgSoft,
            )
            OutlinedTextField(
                value = scaleText,
                onValueChange = onScaleText,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("实物边长（毫米）", style = MaterialTheme.typography.labelMedium) },
                placeholder = { Text("例如 185", style = MaterialTheme.typography.bodySmall) },
                colors = fieldColors(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
                listOf("max" to "最长边", "x" to "X 边", "y" to "Y 边", "z" to "Z 边").forEach { (key, label) ->
                    FathomButton(
                        text = label,
                        onClick = { onAxis(key) },
                        tone = if (axis == key) FathomButtonTone.Primary else FathomButtonTone.Outline,
                        size = FathomButtonSize.Small,
                    )
                }
            }
            FathomButton(
                text = if (scaling) "定标中…" else "按此尺寸定标",
                onClick = onScale,
                modifier = Modifier.fillMaxWidth(),
                enabled = !scaling,
                tone = FathomButtonTone.Secondary,
            )
        }
    }
}

@Composable
private fun ExportCard(
    job: ScanJob,
    onQuote: () -> Unit,
    onStl: () -> Unit,
) {
    FathomCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(FathomSpace.xl),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            Text(
                text = "分享",
                style = MaterialTheme.typography.titleSmall,
                color = FathomColors.White,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
                FathomButton(
                    text = "引用到方寸",
                    onClick = onQuote,
                    modifier = Modifier.weight(1f),
                    size = FathomButtonSize.Small,
                )
                FathomButton(
                    text = "下载 STL",
                    onClick = onStl,
                    modifier = Modifier.weight(1f),
                    tone = FathomButtonTone.Secondary,
                    size = FathomButtonSize.Small,
                )
            }
        }
    }
}

@Composable
private fun ModelViewer(
    job: ScanJob,
    fullScreen: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showImages by remember(job.id) { mutableStateOf(false) }
    var localFile by remember(job.id, job.updatedAt) { mutableStateOf(ScanCache.cachedModel(context, job)) }
    var loadErr by remember(job.id, job.updatedAt) { mutableStateOf<String?>(null) }
    var sceneReady by remember(job.id, job.updatedAt) { mutableStateOf(false) }

    LaunchedEffect(job.id, job.updatedAt) {
        if (localFile?.isFile == true) return@LaunchedEffect
        try {
            localFile = ScanCache.ensureModel(context, job)
            loadErr = null
        } catch (e: Exception) {
            loadErr = e.message ?: "模型下载失败"
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        val viewerModifier = if (fullScreen) {
            Modifier.fillMaxWidth().weight(1f)
        } else {
            Modifier.fillMaxWidth().height(320.dp)
        }
        Box(
            viewerModifier
                .clip(RoundedCornerShape(FathomRadius.card))
                .background(FathomColors.CardInner),
        ) {
            if (showImages) {
                ImageTurntable(jobId = job.id, modifier = Modifier.fillMaxSize())
            } else {
                val path = localFile?.absolutePath
                if (path != null) {
                    key(path) {
                        SceneView(modifier = Modifier.fillMaxSize()) {
                            val instance = rememberModelInstance(modelLoader, "file://$path")
                            if (instance != null) {
                                ModelNode(modelInstance = instance, scaleToUnits = 1.0f)
                                androidx.compose.runtime.SideEffect { sceneReady = true }
                            }
                        }
                    }
                    if (!sceneReady) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(FathomColors.CardInner),
                            contentAlignment = Alignment.Center,
                        ) {
                            LoadingHint("模型加载中…")
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        LoadingHint(loadErr ?: "模型加载中…", isError = loadErr != null)
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (showImages) "左右拖动旋转" else "单指旋转 · 双指缩放",
                style = MaterialTheme.typography.labelMedium,
                color = FathomColors.Muted,
                modifier = Modifier.weight(1f),
            )
            if (onToggleFullscreen != null) {
                FathomButton(
                    text = if (fullScreen) "退出全屏" else "全屏",
                    onClick = onToggleFullscreen,
                    tone = FathomButtonTone.Ghost,
                    size = FathomButtonSize.Small,
                )
            }
            FathomButton(
                text = if (showImages) "3D 引擎" else "图片预览",
                onClick = { showImages = !showImages },
                tone = FathomButtonTone.Ghost,
                size = FathomButtonSize.Small,
            )
        }
    }
}

@Composable
private fun ImageTurntable(jobId: String, modifier: Modifier) {
    val context = LocalContext.current
    var frames by remember(jobId) { mutableStateOf<List<ImageBitmap>>(emptyList()) }
    var index by remember(jobId) { mutableIntStateOf(0) }
    var err by remember(jobId) { mutableStateOf<String?>(null) }

    LaunchedEffect(jobId) {
        try {
            val loaded = withContext(Dispatchers.IO) {
                (0 until 16).mapNotNull { i ->
                    ScanCache.ensurePreview(context, jobId, i)?.asImageBitmap()
                }
            }
            frames = loaded
            if (loaded.isEmpty()) err = "这个任务没有预览图"
        } catch (e: Exception) {
            err = e.message ?: "预览图加载失败"
        }
    }

    val current = if (frames.isEmpty()) null else frames[index % frames.size]
    Box(modifier, contentAlignment = Alignment.Center) {
        if (current != null) {
            Image(
                bitmap = current,
                contentDescription = "模型预览",
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(frames.size) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            change.consume()
                            if (frames.isNotEmpty()) {
                                val step = (dragAmount / 12f).roundToInt()
                                index = ((index - step) % frames.size + frames.size) % frames.size
                            }
                        }
                    },
                contentScale = ContentScale.Fit,
            )
        } else {
            LoadingHint(err ?: "预览图加载中…", isError = err != null)
        }
    }
}

@Composable
private fun LoadingHint(text: String, isError: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (!isError) {
            FathomBarIndeterminate(Modifier.width(120.dp))
            Spacer(Modifier.height(FathomSpace.sm))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) FathomColors.Red else FathomColors.Muted,
        )
    }
}

private suspend fun enqueueDownload(
    context: android.content.Context,
    path: String,
    fileName: String,
    mime: String,
    onResult: (String, Boolean) -> Unit,
) {
    try {
        val url = GuardApi.fileUrl(path)
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(fileName)
            .setDescription("扫描模型")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setMimeType(mime)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        val dm = context.getSystemService(DownloadManager::class.java)
        dm.enqueue(request)
    } catch (e: Exception) {
        onResult(e.message ?: "下载失败", true)
    }
}

@Composable
private fun fieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = FathomColors.White,
    unfocusedTextColor = FathomColors.White,
    focusedContainerColor = FathomColors.CardInner,
    unfocusedContainerColor = FathomColors.CardInner,
    cursorColor = FathomColors.Accent,
    focusedBorderColor = FathomColors.Accent,
    unfocusedBorderColor = FathomColors.Border,
    focusedLabelColor = FathomColors.Accent,
    unfocusedLabelColor = FathomColors.Muted,
    focusedPlaceholderColor = FathomColors.MutedDim,
    unfocusedPlaceholderColor = FathomColors.MutedDim,
)

private fun guardPath(jobId: String, name: String) = "/api/v1/model3d/jobs/$jobId/file/$name"

private fun safeName(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

private fun mediaSummary(photos: Int, videos: Int): String {
    val parts = ArrayList<String>(2)
    if (videos > 0) parts.add("$videos 段视频")
    if (photos > 0) parts.add("$photos 张照片")
    return if (parts.isEmpty()) "无素材" else parts.joinToString(" · ")
}

private fun fmtMedia(list: List<PickedMedia>): String {
    val videos = list.count { it.isVideo }
    val photos = list.size - videos
    return "${mediaSummary(photos, videos)} · ${fmtBytes(list.sumOf { it.size })}"
}

private fun jobSummary(job: ScanJob): String = mediaSummary(job.photos, job.videos)

private fun fmtBytes(n: Long): String = when {
    n >= 1024L * 1024 -> "%.1fMB".format(n / 1024.0 / 1024.0)
    n >= 1024 -> "%.0fKB".format(n / 1024.0)
    else -> "${n}B"
}

private fun fmtNum(v: Double): String = when {
    v >= 100 -> "%.0f".format(v)
    v >= 10 -> "%.1f".format(v)
    else -> "%.2f".format(v)
}

private fun fmtDims(dims: List<Double>): String {
    if (dims.size != 3) return "—"
    return dims.joinToString(" × ") { fmtNum(it) }
}

private fun fmtElapsed(ms: Long): String {
    val s = (ms / 1000).toInt()
    return if (s < 60) "$s 秒" else "${s / 60} 分 ${s % 60} 秒"
}

private fun fmtTime(iso: String): String {
    val t = iso.indexOf('T')
    if (t < 0 || iso.length < t + 6) return iso
    val date = if (iso.length >= 10) iso.substring(5, 10) else ""
    return "$date ${iso.substring(t + 1, t + 6)}".trim()
}

private fun stageText(stage: String): String = when (stage) {
    "queued" -> "排队中"
    "extracting" -> "分析视频并选帧"
    "preparing" -> "准备图像"
    "preprocessing" -> "预处理"
    "alignment" -> "图像对齐"
    "pointcloud" -> "生成点云"
    "mesh" -> "生成网格"
    "texture" -> "贴图"
    "optimization" -> "优化模型"
    "converting" -> "导出模型文件"
    "done" -> "已完成"
    "failed" -> "失败"
    else -> stage
}

private fun statusLabel(job: ScanJob): String = when (job.status) {
    "done" -> "已完成"
    "failed" -> "失败"
    "running" -> stageText(job.stage).ifBlank { "处理中" }
    else -> "排队中"
}

private fun statusTitle(job: ScanJob): String = when (job.status) {
    "done" -> "模型已生成"
    "failed" -> "重建失败"
    "running" -> "Mac 正在重建"
    else -> "排队等待 Mac"
}

private fun statusColor(job: ScanJob): Color = when (job.status) {
    "done" -> FathomColors.Green
    "failed" -> FathomColors.Red
    "running" -> FathomColors.Accent
    else -> FathomColors.Muted
}

private fun axisLabel(axis: String): String = when (axis) {
    "x" -> " X 边"
    "y" -> " Y 边"
    "z" -> " Z 边"
    else -> "最长边"
}
