package com.lbzz.servicemanager.ui.feature.files

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.shell.GuardShell
import com.lbzz.servicemanager.ui.feature.chat.ChatAttachments
import com.lbzz.servicemanager.ui.feature.reader.ReaderScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

/**
 * 文件页（原 page_files.xml + MainActivity.showFiles/buildFilesPage）。
 *
 * 布局与行为照旧：摘要行（项数/隐藏项/截断/读不了）+ 隐藏/排序/排布三枚小按钮、
 * 「↑ 回上级」+ 根目录快捷入口、列表↔网格两种排布、底部逐级可点的地址条、
 * 长按进入选择态后浮出的编辑操作栏（全选/引用/重命名/分享/下载/压缩/删除）。
 *
 * 网络一律走 [GuardApi]，路径与参数照抄旧实现：
 * GET /api/v1/files、POST /api/v1/files/{rename,delete,compress}、GET /api/v1/files/{zip-list,zip-entry}。
 *
 * 阅读页（文本/网页/图片/SVG/PDF/音频）是独立路由 `reader:<path>`；
 * 点开非 zip 文件时在页内叠一层阅读器（[ReaderScreen]），返回仍落回当前目录。
 * `.apk` 不进阅读器：拉原始字节后直接调系统安装器。
 */
@Composable
fun FilesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("file_view", android.content.Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    // 平板默认图标排布、手机默认列表排布（按最小宽度判断，避免手机横屏被误判成平板）
    val tablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
    var grid by remember { mutableStateOf(tablet) }
    var sortByName by remember { mutableStateOf(prefs.getBoolean("sort_by_name", false)) }
    var showHidden by remember { mutableStateOf(prefs.getBoolean("show_hidden", false)) }

    var path by remember { mutableStateOf("") }
    var home by remember { mutableStateOf("") }
    var parent by remember { mutableStateOf<String?>(null) }
    var roots by remember { mutableStateOf<List<FileRoot>>(emptyList()) }
    var rows by remember { mutableStateOf<List<FileRow>>(emptyList()) }
    var summary by remember { mutableStateOf("正在读取…") }
    var summaryTone by remember { mutableStateOf(FathomColors.MutedDim) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var loadedOnce by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    // 选择态：长按进入、清空选择退出（旧实现里 fileSelectMode 与 selectedPaths 同生共死）
    val selected = remember { mutableStateListOf<String>() }
    val selecting = selected.isNotEmpty()

    var renameTarget by remember { mutableStateOf<FileRow?>(null) }
    var deleteTargets by remember { mutableStateOf<List<FileRow>?>(null) }

    // zip 内预览：拉全量条目后按目录逐层浏览，点文本条目看正文
    var zipName by remember { mutableStateOf<String?>(null) }
    var zipPath by remember { mutableStateOf("") }
    var zipEntries by remember { mutableStateOf<List<ZipEntry>>(emptyList()) }
    var zipPrefix by remember { mutableStateOf("") }
    var zipEntryText by remember { mutableStateOf<Pair<String, String>?>(null) }

    var readerTarget by remember { mutableStateOf<FileRow?>(null) }

    var pathBarHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val rootScroll = rememberScrollState()

    val sorted = remember(rows, sortByName) { sortRows(rows, sortByName) }

    suspend fun load(target: String) {
        selected.clear()
        summary = "正在读取…"
        summaryTone = FathomColors.Muted
        loading = true
        try {
            val query = if (target.isEmpty()) "" else "&path=" + enc(target)
            val data = GuardApi.json("/api/v1/files?hidden=${if (showHidden) 1 else 0}$query")
            if (!data.optBoolean("ok")) {
                summary = data.optString("message", "读取失败")
                summaryTone = FathomColors.Red
            } else {
                path = data.optString("path")
                home = data.optString("home")
                parent = if (data.isNull("parent")) null else data.optString("parent")
                roots = parseRoots(data.optJSONArray("roots"))
                rows = parseRows(data.optJSONArray("entries"))
                summary = buildSummary(rows.size, data, showHidden)
                summaryTone = FathomColors.Muted
                if (rows.isNotEmpty()) {
                    // 只登记“下次布局从这里开始”，不等首帧：页面还没被测量时 scrollToItem 会一直挂起，
                    // 把 loading 卡在 true（中间转圈永不消失的根因）。
                    listState.requestScrollToItem(0)
                    gridState.requestScrollToItem(0)
                }
            }
        } catch (e: Exception) {
            summary = "读取失败：${e.message ?: "网络错误"}"
            summaryTone = FathomColors.Red
        } finally {
            // 取消、异常、正常返回都复位，加载态不许靠调用方收尾
            loading = false
            refreshing = false
            loadedOnce = true
        }
    }

    /** 发一次写请求；成功返回 null（调用方自行刷新），失败把原因写回摘要行（与旧 mutate 同口径）。 */
    suspend fun mutate(api: String, body: String): String? {
        summary = "正在处理…"
        summaryTone = FathomColors.Muted
        return try {
            val data = GuardApi.json(api, "POST", body)
            if (!data.optBoolean("ok", true)) throw IllegalStateException(data.optString("message", "处理失败"))
            null
        } catch (e: Exception) {
            val msg = e.message ?: "处理失败"
            summary = "失败：$msg"
            summaryTone = FathomColors.Red
            msg
        }
    }

    /** 点开一项文件：zip 拉全量条目进内层预览；其余交给阅读页（阅读页迁移完成前是占位页）。 */
    suspend fun openFile(row: FileRow) {
        val ext = row.name.substringAfterLast('.', "").lowercase()
        // APK 不进阅读器：拉原始字节落缓存后直接调起系统安装器（与旧口径一致）
        if (ext == "apk") {
            notice = "正在把「${row.name}」拉到手机…"
            notice = installApk(context, row)
            return
        }
        if (ext != "zip") {
            readerTarget = row
            return
        }
        try {
            val data = GuardApi.json("/api/v1/files/zip-list?path=" + enc(row.path))
            if (!data.optBoolean("ok")) {
                notice = "打不开 zip：" + data.optString("message").ifBlank { "回包异常" }
                return
            }
            val arr = data.optJSONArray("entries") ?: JSONArray()
            if (arr.length() == 0) {
                notice = "这个 zip 里没有文件"
                return
            }
            if (data.optBoolean("truncated")) notice = "条目太多，只能浏览前 2000 条"
            zipPath = row.path
            zipEntries = parseZipEntries(arr)
            zipPrefix = ""
            zipName = row.name
        } catch (e: Exception) {
            notice = "打不开 zip：${e.message ?: "网络错误"}"
        }
    }

    LaunchedEffect(Unit) { load(path) }
    // 回前台重读当前目录（旧 onResume 里的 files 分支）；首次加载还没完成时 resume 事件不重复拉
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (loadedOnce) scope.launch { load(path) }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2600)
            notice = null
        }
    }

    val row: FileRow? = readerTarget
    if (row != null) {
        // 页内二级页：阅读器铺满文件页（不走全局路由），返回落回当前目录，目录状态不丢
        ReaderScreen(
            path = row.path,
            onBack = { readerTarget = null },
            modifier = modifier,
            insetTop = insetTop,
        )
        return
    }

    GuardSubPage(
        title = "文件",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch { load(path) }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                // 摘要行 + 隐藏/排序/排布三枚小按钮
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = FathomSpace.pageEdge, top = FathomSpace.xxs, end = FathomSpace.pageEdge),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (loading) {
                        // 首次读/换目录：转圈跟着摘要行走，不再浮在列表中央
                        LoadingHint(summary, Modifier.weight(1f))
                    } else {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                            color = summaryTone,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.width(FathomSpace.md))
                    IconChip(
                        icon = if (showHidden) R.drawable.ic_eye else R.drawable.ic_eye_off,
                        description = if (showHidden) "隐藏隐藏文件" else "显示隐藏文件",
                        tint = if (showHidden) FathomColors.Green else FathomColors.Muted,
                        onClick = {
                            showHidden = !showHidden
                            prefs.edit().putBoolean("show_hidden", showHidden).apply()
                            scope.launch { load(path) }
                        },
                    )
                    Spacer(Modifier.width(FathomSpace.md))
                    IconChip(
                        icon = R.drawable.ic_sort,
                        description = if (sortByName) "当前按名称排序，点击切换为时间排序" else "当前按时间排序，点击切换为名称排序",
                        tint = if (sortByName) FathomColors.Green else FathomColors.Accent,
                        onClick = {
                            sortByName = !sortByName
                            prefs.edit().putBoolean("sort_by_name", sortByName).apply()
                        },
                    )
                    Spacer(Modifier.width(FathomSpace.md))
                    IconChip(
                        icon = if (grid) R.drawable.ic_layout_grid else R.drawable.ic_layout_list,
                        description = if (grid) "切换到列表布局" else "切换到网格布局",
                        tint = FathomColors.Accent,
                        onClick = { grid = !grid },
                    )
                }

                // 回上级（钉住不跟着滚）+ 同一尺寸的根目录快捷入口（可横向滚）
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = FathomSpace.pageEdge, top = FathomSpace.lg, end = FathomSpace.pageEdge),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val up = parent
                    if (up != null) {
                        IconChip(
                            icon = R.drawable.ic_arrow_up,
                            description = "回到上级目录",
                            tint = FathomColors.Muted,
                            onClick = { scope.launch { load(up) } },
                        )
                        Spacer(Modifier.width(FathomSpace.md))
                    }
                    Row(
                        Modifier
                            .weight(1f)
                            .horizontalScroll(rootScroll),
                        horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        roots.forEach { root ->
                            RootChip(
                                name = root.name,
                                on = root.path == path,
                                onClick = { scope.launch { load(root.path) } },
                            )
                        }
                    }
                }

                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(
                            start = FathomSpace.pageEdge,
                            top = FathomSpace.lg,
                            end = FathomSpace.pageEdge,
                        ),
                ) {
                    val bottomInset = pathBarHeight + 6.dp
                    if (grid) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 150.dp),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 10.dp,
                                top = 10.dp,
                                end = 10.dp,
                                bottom = bottomInset,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (sorted.isEmpty() && loading) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    LoadingBlock("正在读取目录…")
                                }
                            }
                            items(sorted, key = { it.path }) { item ->
                                FileCell(
                                    row = item,
                                    selecting = selecting,
                                    checked = item.path in selected,
                                    onClick = {
                                        if (selecting) {
                                            if (!selected.add(item.path)) selected.remove(item.path)
                                        } else if (item.dir) {
                                            scope.launch { load(item.path) }
                                        } else {
                                            scope.launch { openFile(item) }
                                        }
                                    },
                                    onLongClick = {
                                        selected.clear()
                                        selected.add(item.path)
                                    },
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = bottomInset),
                        ) {
                            if (sorted.isEmpty() && loading) {
                                item { LoadingBlock("正在读取目录…") }
                            }
                            items(sorted, key = { it.path }) { item ->
                                FileListRow(
                                    row = item,
                                    selecting = selecting,
                                    checked = item.path in selected,
                                    onClick = {
                                        if (selecting) {
                                            if (!selected.add(item.path)) selected.remove(item.path)
                                        } else if (item.dir) {
                                            scope.launch { load(item.path) }
                                        } else {
                                            scope.launch { openFile(item) }
                                        }
                                    },
                                    onLongClick = {
                                        selected.clear()
                                        selected.add(item.path)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 底部地址条：撑满一整排，每一段都可点，直接跳到该层目录；超出宽度可左右拖
            PathBar(
                path = path,
                home = home,
                onJump = { scope.launch { load(it) } },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = FathomSpace.pageEdge,
                        end = FathomSpace.pageEdge,
                        bottom = FathomSpace.md,
                    )
                    .onSizeChanged { pathBarHeight = with(density) { it.height.toDp() } },
            )

            if (selecting) {
                EditBar(
                    count = selected.size,
                    onSelectAll = {
                        if (selected.size == sorted.size) {
                            selected.clear()
                        } else {
                            selected.clear()
                            sorted.forEach { selected.add(it.path) }
                        }
                    },
                    onRefer = {
                        val files = sorted.filter { it.path in selected && !it.dir }
                        when {
                            files.isEmpty() -> notice = "目录不能引用，请选中文件"
                            ChatAttachments.items.size + files.size > ChatAttachments.MAX ->
                                notice = "一次最多引用 ${ChatAttachments.MAX} 个文件"
                            // 文件本来就在电脑上，附件条直接拿绝对路径挂，不走上传
                            else -> {
                                files.forEach { ChatAttachments.add(it.path, it.name) }
                                selected.clear()
                                GuardShell.goChat()
                            }
                        }
                    },
                    onRename = {
                        val only = if (selected.size == 1) sorted.firstOrNull { it.path == selected.first() } else null
                        if (only == null) {
                            notice = "重命名只能选中一项"
                        } else {
                            selected.clear()
                            renameTarget = only
                        }
                    },
                    onShare = {
                        val targets = sorted.filter { it.path in selected }
                        when {
                            targets.isEmpty() -> Unit
                            targets.any { it.dir } -> notice = "目录不能分享，请选中文件"
                            else -> {
                                selected.clear()
                                scope.launch { notice = shareToSystem(context, targets) }
                            }
                        }
                    },
                    onDownload = {
                        val targets = sorted.filter { it.path in selected }
                        when {
                            targets.isEmpty() -> Unit
                            targets.any { it.dir } -> notice = "目录不能下载，请选中文件"
                            else -> {
                                selected.clear()
                                notice = if (targets.size == 1) "正在下载「${targets[0].name}」…"
                                else "正在下载 ${targets.size} 个文件…"
                                scope.launch { notice = downloadToPhone(context, targets) }
                            }
                        }
                    },
                    onCompress = {
                        val targets = sorted.filter { it.path in selected }
                        if (targets.isNotEmpty()) scope.launch {
                            val failed = ArrayList<String>()
                            targets.forEach { t ->
                                mutate(
                                    "/api/v1/files/compress",
                                    JSONObject().put("path", t.path).toString(),
                                )?.let { failed.add("${t.name}：$it") }
                            }
                            load(path)
                            if (failed.isNotEmpty()) notice = "压缩失败：${failed.joinToString("、")}"
                        }
                    },
                    onDelete = {
                        val targets = sorted.filter { it.path in selected }
                        if (targets.isNotEmpty()) deleteTargets = targets
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = FathomSpace.xl,
                            end = FathomSpace.xl,
                            bottom = pathBarHeight + 18.dp,
                        ),
                )
            }

            val message = notice
            if (message != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = FathomSpace.xxl,
                            end = FathomSpace.xxl,
                            bottom = pathBarHeight + 18.dp + if (selecting) 52.dp else 0.dp,
                        )
                        .clip(RoundedCornerShape(FathomRadius.pill))
                        .background(FathomColors.Panel)
                        .padding(horizontal = FathomSpace.xl, vertical = FathomSpace.md),
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.FgSoft,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }

    // ---- 弹窗：重命名 / 批量删除 ----
    val renaming = renameTarget
    if (renaming != null) {
        RenameDialog(
            row = renaming,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                renameTarget = null
                if (name.isNotEmpty() && name != renaming.name) scope.launch {
                    val error = mutate(
                        "/api/v1/files/rename",
                        JSONObject().put("path", renaming.path).put("name", name).toString(),
                    )
                    if (error == null) load(path)
                }
            },
        )
    }

    val deleting = deleteTargets
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deleteTargets = null },
            title = {
                Text(
                    text = "删除 ${deleting.size} 项？",
                    style = MaterialTheme.typography.titleMedium,
                    color = FathomColors.White,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTargets = null
                    scope.launch {
                        val failed = ArrayList<String>()
                        deleting.forEach { t ->
                            mutate(
                                "/api/v1/files/delete",
                                JSONObject().put("path", t.path).toString(),
                            )?.let { failed.add("${t.name}：$it") }
                        }
                        load(path)
                        if (failed.isNotEmpty()) notice = "删除失败：${failed.joinToString("、")}"
                    }
                }) { Text("删除", color = FathomColors.Red) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargets = null }) { Text("取消", color = FathomColors.Muted) }
            },
            containerColor = FathomColors.Card,
        )
    }

    // ---- 弹窗：zip 内逐层浏览 + 条目正文 ----
    val zipping = zipName
    if (zipping != null) {
        val (dirs, files) = remember(zipEntries, zipPrefix) { zipLevel(zipEntries, zipPrefix) }
        ZipLevelDialog(
            zipName = zipping,
            prefix = zipPrefix,
            dirs = dirs,
            files = files,
            onUp = {
                val p = zipPrefix.trimEnd('/').substringBeforeLast('/', "")
                zipPrefix = if (p.isEmpty()) "" else "$p/"
            },
            onDir = { name -> zipPrefix = zipPrefix + name + "/" },
            onFile = { entry ->
                scope.launch {
                    try {
                        val data = GuardApi.json(
                            "/api/v1/files/zip-entry?path=" + enc(zipPath) + "&entry=" + enc(entry.full),
                        )
                        if (!data.optBoolean("ok")) {
                            notice = "读取失败：${data.optString("message").ifBlank { "回包异常" }}"
                        } else if (data.optString("kind") !in listOf("text", "html")) {
                            notice = data.optString("message", "这个文件不是文本，暂不显示内容")
                        } else {
                            val tail = if (data.optBoolean("truncated")) "\n\n…（超过 40 万字节已截断）" else ""
                            zipEntryText = entry.name to (data.optString("text") + tail)
                        }
                    } catch (e: Exception) {
                        notice = "读取失败：${e.message ?: "回包异常"}"
                    }
                }
            },
            onDismiss = {
                zipName = null
                zipEntries = emptyList()
                zipPrefix = ""
            },
        )
    }

    val entryText = zipEntryText
    if (entryText != null) {
        AlertDialog(
            onDismissRequest = { zipEntryText = null },
            title = {
                Text(
                    text = entryText.first,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FathomFonts.Mono),
                    color = FathomColors.White,
                )
            },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = entryText.second,
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.FgSoft,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { zipEntryText = null }) { Text("关闭", color = FathomColors.Muted) }
            },
            containerColor = FathomColors.Card,
        )
    }
}

private data class FileRow(
    val name: String,
    val path: String,
    val dir: Boolean,
    val meta: String,
    val icon: Int,
)

private data class FileRoot(val name: String, val path: String)

private data class ZipEntry(
    val full: String,
    val name: String,
    val dir: Boolean,
    val sizeText: String,
)

private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

private fun parseRoots(arr: JSONArray?): List<FileRoot> {
    if (arr == null) return emptyList()
    val out = ArrayList<FileRoot>(arr.length())
    for (i in 0 until arr.length()) {
        val r = arr.optJSONObject(i) ?: continue
        out.add(FileRoot(r.optString("name"), r.optString("path")))
    }
    return out
}

private fun parseRows(arr: JSONArray?): List<FileRow> {
    if (arr == null) return emptyList()
    val out = ArrayList<FileRow>(arr.length())
    for (i in 0 until arr.length()) {
        val e = arr.optJSONObject(i) ?: continue
        val dir = e.optBoolean("dir")
        val meta = if (dir) "目录 · " + e.optString("mtime") else e.optString("sizeText") + " · " + e.optString("mtime")
        out.add(
            FileRow(
                name = e.optString("name"),
                path = e.optString("path"),
                dir = dir,
                meta = meta,
                icon = iconFor(dir, e.optString("suffix")),
            ),
        )
    }
    return out
}

/** zip-list 的条目：name 是包内完整路径，dir 标记目录条目。 */
private fun parseZipEntries(arr: JSONArray): List<ZipEntry> {
    val out = ArrayList<ZipEntry>(arr.length())
    for (i in 0 until arr.length()) {
        val e = arr.optJSONObject(i) ?: continue
        val full = e.optString("name")
        if (full.isEmpty()) continue
        out.add(ZipEntry(full = full, name = full, dir = e.optBoolean("dir"), sizeText = e.optString("sizeText")))
    }
    return out
}

/** 时间按最近修改在前；名称按目录优先后名称升序。排序只在本地调整当前目录，不改服务端数据。 */
private fun sortRows(rows: List<FileRow>, byName: Boolean): List<FileRow> {
    val cmp = Comparator<FileRow> { a, b ->
        if (a.dir != b.dir) return@Comparator if (a.dir) -1 else 1
        if (byName) return@Comparator a.name.compareTo(b.name, ignoreCase = true)
        b.meta.substringAfter("· ", "").compareTo(a.meta.substringAfter("· ", ""))
    }
    return rows.sortedWith(cmp)
}

private fun buildSummary(count: Int, data: JSONObject, showHidden: Boolean): String {
    val extra = ArrayList<String>()
    val hiddenCount = data.optInt("hiddenCount")
    if (hiddenCount > 0) extra.add(if (showHidden) "含 $hiddenCount 个隐藏项" else "已藏 $hiddenCount 个隐藏项")
    if (data.optBoolean("truncated")) extra.add("条目过多，只显示前 ${data.optInt("count")} 个")
    if (data.optInt("denied") > 0) extra.add("${data.optInt("denied")} 个读不了")
    val base = if (count == 0) "这个目录是空的" else "$count 项"
    return base + if (extra.isEmpty()) "" else " · " + extra.joinToString(" · ")
}

private fun iconFor(dir: Boolean, suffix: String): Int {
    if (dir) return R.drawable.ic_file_dir
    return when (suffix) {
        ".md", ".markdown" -> R.drawable.ic_file_doc
        ".png", ".jpg", ".jpeg", ".gif", ".webp", ".heic", ".heif", ".avif", ".bmp", ".tif", ".tiff", ".ico", ".svg" -> R.drawable.ic_file_image
        ".mp4", ".mov", ".m4a" -> R.drawable.ic_file_media
        ".mp3", ".wav", ".flac" -> R.drawable.ic_file_media
        ".zip", ".tar", ".gz", ".dmg", ".apk", ".pkg" -> R.drawable.ic_file_zip
        ".json", ".yaml", ".yml", ".toml", ".py", ".js", ".ts", ".kt", ".java", ".sh", ".html", ".css" -> R.drawable.ic_file_code
        else -> R.drawable.ic_file_doc
    }
}

/** 地址条节点：显示名 → 该层绝对路径，由外到内（家目录收成 ~）。 */
private fun pathNodes(path: String, home: String): List<Pair<String, String>> {
    val segs = path.split('/').filter { it.isNotEmpty() }
    val homeSegs = home.split('/').filter { it.isNotEmpty() }
    val underHome = homeSegs.isNotEmpty() && segs.size >= homeSegs.size &&
        segs.subList(0, homeSegs.size) == homeSegs
    val nodes = ArrayList<Pair<String, String>>()
    if (underHome) {
        nodes.add("~" to home)
        for (i in homeSegs.size until segs.size) {
            nodes.add(segs[i] to "/" + segs.subList(0, i + 1).joinToString("/"))
        }
    } else {
        nodes.add("/" to "/")
        for (i in segs.indices) {
            nodes.add(segs[i] to "/" + segs.subList(0, i + 1).joinToString("/"))
        }
    }
    return nodes
}

/** zip 内的一层：prefix 之后的下一段是目录就进目录，是文件就预览。 */
private fun zipLevel(entries: List<ZipEntry>, prefix: String): Pair<List<String>, List<ZipEntry>> {
    val dirs = sortedSetOf(String.CASE_INSENSITIVE_ORDER)
    val files = ArrayList<ZipEntry>()
    for (e in entries) {
        if (!e.full.startsWith(prefix)) continue
        val rest = e.full.removePrefix(prefix).trimStart('/')
        if (rest.isEmpty()) continue
        val head = rest.substringBefore('/')
        if (rest.contains('/') || e.dir) dirs.add(head) else files.add(e.copy(name = head))
    }
    return dirs.toList() to files
}

@Composable
private fun IconChip(
    icon: Int,
    description: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    padding: Dp = FathomSpace.sm,
) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(FathomSpace.md))
            .background(FathomColors.CardInner)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(size - padding * 2),
        )
    }
}

@Composable
private fun RootChip(name: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            // 字号可调：胶囊只给最小高度，放大字号时跟着长，不裁字
            .heightIn(min = 28.dp)
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(if (on) FathomColors.Accent else FathomColors.Panel)
            .clickable(onClick = onClick)
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.xxs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodySmall,
            color = if (on) FathomColors.AccentInk else FathomColors.Muted,
            maxLines = 1,
        )
    }
}

@Composable
private fun CheckBoxMark(checked: Boolean) {
    Box(
        Modifier
            .size(18.dp)
            .clip(RoundedCornerShape(FathomSpace.xs))
            .background(if (checked) FathomColors.Accent else FathomColors.Track),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Text(
                text = "✓",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = FathomColors.AccentInk,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileListRow(
    row: FileRow,
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (checked) FathomColors.Track else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = FathomSpace.xs, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            CheckBoxMark(checked)
            Spacer(Modifier.width(10.dp))
        }
        Icon(
            painter = painterResource(row.icon),
            contentDescription = null,
            tint = FathomColors.Muted,
            modifier = Modifier.size(FathomSpace.xxl),
        )
        Column(
            Modifier
                .weight(1f)
                .padding(start = 11.dp),
        ) {
            Text(
                text = row.name,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = row.meta,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = FathomSpace.xxs),
            )
        }
        Box(
            Modifier
                .padding(start = FathomSpace.md)
                .size(14.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (row.dir) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = FathomColors.MutedDim,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileCell(
    row: FileRow,
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(if (checked) FathomColors.Track else FathomColors.Card)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (selecting) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) { CheckBoxMark(checked) }
        }
        Icon(
            painter = painterResource(row.icon),
            contentDescription = null,
            tint = FathomColors.FgSoft,
            modifier = Modifier
                .padding(top = FathomSpace.sm)
                .size(22.dp),
        )
        Text(
            text = row.name,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = FathomSpace.sm),
        )
    }
}

@Composable
private fun PathBar(
    path: String,
    home: String,
    onJump: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val nodes = remember(path, home) { pathNodes(path, home) }
    LaunchedEffect(path, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(horizontal = FathomSpace.sm)
            .horizontalScroll(scroll),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        nodes.forEachIndexed { index, node ->
            if (index > 0) {
                Text(
                    text = "/",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                    color = FathomColors.Border,
                    modifier = Modifier.padding(horizontal = 1.dp),
                )
            }
            Box(
                Modifier
                    .heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(FathomSpace.sm))
                    .clickable(onClick = { onJump(node.second) })
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = node.first,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                    color = if (index == nodes.lastIndex) FathomColors.FgSoft else FathomColors.Muted,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun EditBar(
    count: Int,
    onSelectAll: () -> Unit,
    onRefer: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onCompress: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.Panel.copy(alpha = 0.95f))
            .padding(horizontal = 14.dp, vertical = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "已选 $count 项",
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = FathomFonts.Mono,
                fontWeight = FontWeight.Bold,
            ),
            color = FathomColors.FgSoft,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        IconChip(
            icon = R.drawable.ic_check_square,
            description = "全选",
            tint = FathomColors.FgSoft,
            onClick = onSelectAll,
            size = 32.dp,
            padding = 7.dp,
        )
        EditChip(R.drawable.ic_quote, "引用到聊天", FathomColors.Accent, onRefer)
        EditChip(R.drawable.ic_pencil, "重命名", FathomColors.Accent, onRename)
        EditChip(R.drawable.ic_share, "分享", FathomColors.Accent, onShare)
        EditChip(R.drawable.ic_download, "下载到手机", FathomColors.Accent, onDownload)
        EditChip(R.drawable.ic_archive, "压缩", FathomColors.Accent, onCompress)
        EditChip(R.drawable.ic_trash, "删除", FathomColors.Red, onDelete)
    }
}

@Composable
private fun EditChip(icon: Int, description: String, tint: Color, onClick: () -> Unit) {
    Spacer(Modifier.width(FathomSpace.sm))
    IconChip(
        icon = icon,
        description = description,
        tint = tint,
        onClick = onClick,
        size = 32.dp,
        padding = 7.dp,
    )
}

@Composable
private fun RenameDialog(
    row: FileRow,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(row.path) { mutableStateOf(row.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("重命名", style = MaterialTheme.typography.titleMedium, color = FathomColors.White)
        },
        text = {
            BasicTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = FathomColors.White,
                    fontFamily = FathomFonts.Mono,
                ),
                cursorBrush = SolidColor(FathomColors.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(FathomColors.CardInner)
                    .padding(horizontal = FathomSpace.lg, vertical = 10.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.trim()) }) { Text("确定", color = FathomColors.Accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = FathomColors.Muted) }
        },
        containerColor = FathomColors.Card,
    )
}

@Composable
private fun ZipLevelDialog(
    zipName: String,
    prefix: String,
    dirs: List<String>,
    files: List<ZipEntry>,
    onUp: () -> Unit,
    onDir: (String) -> Unit,
    onFile: (ZipEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (prefix.isEmpty()) zipName else "$zipName · ${prefix.trimEnd('/').substringAfterLast('/')}",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
            )
        },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (prefix.isNotEmpty()) {
                    ZipLine("↑ 上一级", FathomColors.Muted, onUp)
                }
                dirs.forEach { dir -> ZipLine("▸ $dir/", FathomColors.FgSoft) { onDir(dir) } }
                files.forEach { file ->
                    ZipLine("${file.name}  ${file.sizeText}", FathomColors.FgSoft) { onFile(file) }
                }
            }
        },
        confirmButton = {},
        containerColor = FathomColors.Card,
    )
}

@Composable
private fun ZipLine(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FathomFonts.Mono),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomSpace.sm))
            .clickable(onClick = onClick)
            .padding(vertical = FathomSpace.md, horizontal = FathomSpace.xs),
    )
}

/**
 * 分享选中文件到系统面板（微信等在面板里当接收方）。
 *
 * 电脑上的文件手机侧没有本地副本，只能先按原始字节落一份 `cacheDir/share/` 的副本，
 * 再交 FileProvider 换成 content URI；副本由每日缓存清扫按整个 `share/` 目录回收。
 */
private suspend fun shareToSystem(context: Context, targets: List<FileRow>): String {
    val dir = File(context.cacheDir, "share").apply { mkdirs() }
    val uris = ArrayList<Uri>()
    var firstError: String? = null
    withContext(Dispatchers.IO) {
        for (t in targets) {
            try {
                val copy = File(dir, t.name)
                copy.outputStream().use { out -> GuardApi.download(t.path, out) }
                uris.add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy))
            } catch (e: Exception) {
                if (firstError == null) firstError = e.message ?: "未知错误"
            }
        }
    }
    if (uris.isEmpty()) return "分享失败：${firstError ?: "没有可分享的文件"}"
    val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
        type = "*/*"
        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0])
        else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching { context.startActivity(Intent.createChooser(send, "分享 ${uris.size} 个文件")) }
        .fold(
            { "已交给系统面板：${uris.size} 个文件" },
            { "分享失败：${it.message ?: "没有可接收的应用"}" },
        )
}

/**
 * 下载到手机：Android 10+ 落系统「下载」目录（免存储权限、同名由系统自动改名），
 * 更低版本落 App 外部私有目录并报真实路径——与旧实现同口径，不为此申请存储权限。
 */
private suspend fun downloadToPhone(context: Context, targets: List<FileRow>): String =
    withContext(Dispatchers.IO) {
        var done = 0
        var where = "下载"
        var firstError: String? = null
        for (t in targets) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, t.name)
                        put(MediaStore.Downloads.MIME_TYPE, mimeOf(t.name))
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = context.contentResolver
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("系统下载目录不可写")
                    try {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            GuardApi.download(t.path, out)
                        } ?: throw IllegalStateException("系统下载目录不可写")
                        context.contentResolver.update(
                            uri,
                            ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                            null,
                            null,
                        )
                    } catch (e: Exception) {
                        runCatching { context.contentResolver.delete(uri, null, null) }
                        throw e
                    }
                    where = "下载"
                } else {
                    val dir = context.getExternalFilesDir(null) ?: throw IllegalStateException("没有可写目录")
                    val out = File(dir, t.name)
                    out.outputStream().use { stream -> GuardApi.download(t.path, stream) }
                    where = out.parent.orEmpty()
                }
                done++
            } catch (e: Exception) {
                if (firstError == null) firstError = e.message ?: "未知错误"
            }
        }
        when {
            done == 0 -> "下载失败：${firstError ?: "未知错误"}"
            firstError != null -> "已下载 $done/${targets.size} 个，失败：$firstError"
            targets.size == 1 -> "已下载到$where：${targets[0].name}"
            else -> "已下载到$where：$done 个文件"
        }
    }

private fun mimeOf(name: String): String =
    MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"

/**
 * 文件页点开 .apk：守护 `files/raw` 拉原始字节落缓存 → FileProvider → 系统安装器。
 *
 * 未授予「安装未知来源应用」时先把用户送到授权页，不静默失败；授权回来再点一次即可。
 */
private suspend fun installApk(context: Context, row: FileRow): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        !context.packageManager.canRequestPackageInstalls()
    ) {
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        return "请先允许本应用安装未知来源应用，返回后再次点开 APK"
    }
    val file = File(context.cacheDir, "install-${System.currentTimeMillis()}.apk")
    try {
        withContext(Dispatchers.IO) {
            file.outputStream().use { out -> GuardApi.download(row.path, out) }
        }
    } catch (e: Exception) {
        runCatching { file.delete() }
        return "下载失败：${e.message ?: "未知错误"}"
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
        data = uri
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
    }
    return runCatching { context.startActivity(intent); "已打开安装器" }
        .getOrElse { "无法安装：${it.message ?: "未知错误"}" }
}
