package com.lbzz.componentlibrary.files

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lbzz.componentlibrary.AppIntents
import com.lbzz.guard.update.GuardChannel
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.files.FathomFileScreen
import com.lbzz.guard.components.files.WINDOWS_DRIVES_PATH
import com.lbzz.guard.components.files.fileNameOf
import com.lbzz.guard.components.files.isWindowsPath
import com.lbzz.guard.components.files.parentPathOf
import com.lbzz.guard.components.files.pathSeparatorOf
import com.lbzz.guard.components.FathomButtonTone
import androidx.activity.compose.BackHandler
import com.lbzz.componentlibrary.docs.DocsApi
import com.lbzz.componentlibrary.docs.DocsPageColumn
import com.lbzz.componentlibrary.docs.DevHeaderRow
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomGlassSurface
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.LocalFathomBackdrop
import com.lbzz.guard.components.fathomBackdropSource
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.runCatchingCancellable
import com.lbzz.componentlibrary.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

/**
 * 文件页（原 page_files.xml + MainActivity.showFiles/buildFilesPage）。
 *
 * 布局与行为照旧：页头只有返回 + 「项数/隐藏数」+ 隐藏/排序/排布三枚小按钮（不摆「文件」标题）、
 * 「↑ 回上级」+ 根目录快捷入口、列表↔网格两种排布、底部逐级可点的地址条、
 * 长按进入选择态后浮出的编辑操作栏（全选/引用/重命名/分享/下载/压缩/删除）。
 *
 * 网络一律走 [DocsApi]，路径与参数照抄旧实现：
 * GET /api/v1/files、POST /api/v1/files/{rename,delete,compress}、GET /api/v1/files/{zip-list,zip-entry}。
 *
 * 阅读页（文本/网页/图片/SVG/PDF/音频）是独立路由 `reader:<path>`；
 * 点开非 zip 文件时在页内叠一层预览页（[FathomFileScreen]），返回仍落回当前目录。
 * `.apk` 不进阅读器：拉原始字节后直接调系统安装器。
 */
@Composable
fun FilesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** 进页直接落的目录（仪表盘「文件」卡落在 `~/Project/.tmp`）；空串走守护默认落点。 */
    initialPath: String = "",
    /** 外部（别的 App「打开方式」）指定要打开的文件；打开后回调 [onOpenHandled] 清掉。 */
    openPath: String = "",
    onOpenHandled: () -> Unit = {},
) {
    val context = LocalContext.current
    val lite = GuardChannel.isLite(context)
    val prefs = remember { context.getSharedPreferences("file_view", android.content.Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    // 平板默认图标排布、手机默认列表排布（按最小宽度判断，避免手机横屏被误判成平板）
    val tablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
    var grid by remember { mutableStateOf(tablet) }
    var sortByName by remember { mutableStateOf(prefs.getBoolean("sort_by_name", false)) }
    var showHidden by remember { mutableStateOf(prefs.getBoolean("show_hidden", false)) }

    var path by remember { mutableStateOf(initialPath) }
    var home by remember { mutableStateOf("") }
    var volumeName by remember { mutableStateOf("") }
    var volumePath by remember { mutableStateOf("") }
    var parent by remember { mutableStateOf<String?>(null) }
    var roots by remember { mutableStateOf<List<FileRoot>>(emptyList()) }
    var rows by remember { mutableStateOf<List<FileRow>>(emptyList()) }
    var summary by remember { mutableStateOf("正在读取…") }
    var summaryTone by remember { mutableStateOf(FathomColors.MutedDim) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var loadedOnce by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var uploading by remember { mutableStateOf(false) }

    // 选择态：长按进入、清空选择退出（旧实现里 fileSelectMode 与 selectedPaths 同生共死）
    val selected = remember { mutableStateListOf<String>() }
    // 取一份普通集合快照给格子读：格子不订阅 selected 列表本身，
    // 否则勾选任意一项，整片列表/宫格里所有可见格子都跟着重组（2026-11-23 查到的重复渲染）
    val selectedSet = selected.toSet()
    val selecting = selectedSet.isNotEmpty()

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
    // 批量操作栏两排，高度跟着字号变，量出来给提示挂让位，不写死
    var editBarHeight by remember { mutableStateOf(0.dp) }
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
            val data = DocsApi.files("/api/v1/files?hidden=${if (showHidden) 1 else 0}$query")
            if (!data.optBoolean("ok")) {
                summary = data.optString("message", "读取失败")
                summaryTone = FathomColors.Red
            } else {
                path = data.optString("path")
                home = data.optString("home")
                volumeName = data.optString("volumeName")
                volumePath = data.optString("volumePath")
                parent = if (data.isNull("parent")) null else data.optString("parent")
                roots = parseRoots(data.optJSONArray("roots"))
                rows = parseRows(data.optJSONArray("entries"))
                summary = buildSummary(rows.size, data)
                summaryTone = FathomColors.Muted
                if (rows.isNotEmpty()) {
                    // 只登记“下次布局从这里开始”，不等首帧：页面还没被测量时 scrollToItem 会一直挂起，
                    // 把 loading 卡在 true（中间转圈永不消失的根因）。
                    listState.requestScrollToItem(0)
                    gridState.requestScrollToItem(0)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 页面走了 / 又发了一次 load：这是取消不是失败，别把取消的话写成错误摘要
            throw e
        } catch (e: Exception) {
            summary = "读取失败：${e.message ?: "网络错误"}"
            summaryTone = FathomColors.Red
        } finally {
            // 被取消的那一次不回来收尾：否则会把后发那次刚置上的加载态抹掉
            if (currentCoroutineContext().isActive) {
                loading = false
                refreshing = false
                loadedOnce = true
            }
        }
    }

    /** 发一次写请求；成功返回 null（调用方自行刷新），失败把原因写回摘要行（与旧 mutate 同口径）。 */
    suspend fun mutate(api: String, body: String): String? {
        summary = "正在处理…"
        summaryTone = FathomColors.Muted
        return try {
            val data = DocsApi.files(api, "POST", body)
            if (!data.optBoolean("ok", true)) throw IllegalStateException(data.optString("message", "处理失败"))
            null
        } catch (e: CancellationException) {
            throw e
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
            val data = DocsApi.files("/api/v1/files/zip-list?path=" + enc(row.path))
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notice = "打不开 zip：${e.message ?: "网络错误"}"
        }
    }

    // 格子的点击/长按只建一份并记住：格子参数全是稳定值，父层重组时不必整片重画
    val onRowClick: (FileRow) -> Unit = remember(scope) {
        { item ->
            if (selected.isNotEmpty()) {
                if (!selected.add(item.path)) selected.remove(item.path)
            } else if (item.dir) {
                scope.launch { load(item.path) }
            } else {
                scope.launch { openFile(item) }
            }
        }
    }
    val onRowLongClick: (FileRow) -> Unit = remember(scope) {
        { item ->
            selected.clear()
            selected.add(item.path)
        }
    }

    // 手机 → 电脑：系统文件器多选，逐个原样传给守护（落 ~/Project/.tmp/，重名自动加时分秒）
    val pickFiles = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            uploading = true
            notice = if (uris.size == 1) {
                "正在把「${displayNameOf(context, uris[0]) ?: "文件"}」传到电脑…"
            } else {
                "正在把 ${uris.size} 个文件传到电脑…"
            }
            notice = uploadToComputer(context, uris)
            uploading = false
            // 落点就是 ~/Project/.tmp/：正在看那个目录时传完立刻能看到
            load(path)
        }
    }

    // 外部指定要打开的文件（别的 App「打开方式」选 AI资产，或开页前已登记）：
    // 先落到它所在目录，再进阅读器。只挂在 openPath 上，不能把 load() 会改的状态当 key——
    // 那样一调 load 就把本 effect 自己取消掉（平板实测：文件传上去了，页面停在目录没进阅读器）。
    // 回报 [onOpenHandled] 放最后：它会把 openPath 清空、并取消本 effect 的剩余部分。
    val openedFor = remember { mutableStateOf("") }
    LaunchedEffect(openPath) {
        val want = openPath
        if (want.isBlank() || openedFor.value == want) return@LaunchedEffect
        openedFor.value = want
        val dir = parentPathOf(want)
        if (dir.isNotEmpty() && dir != path) load(dir)
        val hit = rows.firstOrNull { it.path == want }
        if (hit != null) openFile(hit) else notice = "找不到这个文件：${fileNameOf(want)}"
        onOpenHandled()
    }

    LaunchedEffect(Unit) { load(path) }
    // 站外点链接进来：先退回目录，好让页面顶部的「下载到电脑」条露出来
    // （不然正开着阅读页时，条被阅读页整页盖住，人根本看不到）
    LaunchedEffect(AppIntents.pendingLink) {
        if (AppIntents.pendingLink != null) readerTarget = null
    }
    // 站外分享/「打开方式」把文件传到电脑后（Activity 里做的，不经过本页）：
    // 正在看 ~/Project/.tmp/ 就自动重读，不用手动下拉
    var seenUploads by remember { mutableStateOf(AppIntents.uploads) }
    LaunchedEffect(AppIntents.uploads) {
        if (AppIntents.uploads != seenUploads) {
            seenUploads = AppIntents.uploads
            load(path)
        }
    }
    // 回前台重读当前目录（旧 onResume 里的 files 分支）；首次加载还没完成时 resume 事件不重复拉
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (loadedOnce) scope.launch { load(path) }
    }
    // 退场动画期间阅读页内容不能立刻清空，留一份最后打开的那条
    var keptRow by remember { mutableStateOf<FileRow?>(null) }
    LaunchedEffect(readerTarget) { if (readerTarget != null) keptRow = readerTarget }
    val row: FileRow? = readerTarget

    val linkPending = AppIntents.pendingLink != null
    Box(modifier.fillMaxSize()) {
        FathomSubPage(
            title = "文件",
            onBack = onBack,
            titleContent = {
                if (loading) {
                    LoadingHint(summary)
                } else {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                        color = summaryTone,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            actions = {
                // 手机 → 电脑：系统文件器里选文件，传进电脑 ~/Project/.tmp/（2026-11-26 用户定）
                IconChip(
                    icon = R.drawable.ic_upload,
                    description = "上传手机文件到电脑",
                    tint = FathomColors.Accent,
                    background = null,
                    onClick = {
                        if (uploading) {
                            notice = "上一批还在传，稍等…"
                        } else {
                            runCatching { pickFiles.launch(arrayOf("*/*")) }
                                .onFailure { notice = "打不开系统文件选择器：${it.message ?: "未知错误"}" }
                        }
                    },
                )
                Spacer(Modifier.width(FathomSpace.md))
                // 隐藏/排序/排布三枚小按钮留在右侧
                IconChip(
                    icon = if (showHidden) R.drawable.ic_eye else R.drawable.ic_eye_off,
                    description = if (showHidden) "隐藏隐藏文件" else "显示隐藏文件",
                    tint = if (showHidden) FathomColors.Green else FathomColors.Muted,
                    background = null,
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
                    background = null,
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
                    background = null,
                    onClick = { grid = !grid },
                )
            },
            refreshing = refreshing,
            onRefresh = {
                refreshing = true
                scope.launch { load(path) }
            },
            modifier = Modifier.fillMaxSize(),
        ) { topInset ->
            Column(Modifier.fillMaxSize().navigationBarsPadding().padding(top = topInset)) {
                if (linkPending && !lite) {
                    // 站外点链接进来（「打开方式」选了 AI资产）：一条待办，问一句要不要下载到电脑。
                    // AI资产不当浏览器：链接只交给守护代抓，落 ~/Project/.tmp/，与「浏览器」App 同一接口。
                    // 精简版（Windows）没有浏览器代下接口，不显示这条入口。
                    LinkDownloadBar(
                        onNotice = { notice = it },
                        modifier = Modifier.padding(
                            start = FathomSpace.pageEdge,
                            top = FathomSpace.md,
                            end = FathomSpace.pageEdge,
                        ),
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize()) {
                        // 回上级（钉住不跟着滚）+ 根目录快捷入口（可横向滚）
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
                                // 目录列表左右留一点空白，不再贴屏幕边
                                .padding(top = FathomSpace.lg),
                        ) {
                            val bottomInset = pathBarHeight + 6.dp
                            if (grid) {
                                LazyVerticalGrid(
                                    columns = GridCells.Adaptive(minSize = 150.dp),
                                    state = gridState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        start = FathomSpace.lg,
                                        top = 10.dp,
                                        end = FathomSpace.lg,
                                        bottom = bottomInset,
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
                                    verticalArrangement = Arrangement.spacedBy(FathomSpace.subPageList),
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
                                            checked = item.path in selectedSet,
                                            onClick = onRowClick,
                                            onLongClick = onRowLongClick,
                                        )
                                    }
                                }
                            } else {
                                FathomSubPageList(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        start = FathomSpace.lg,
                                        end = FathomSpace.lg,
                                        bottom = bottomInset,
                                    ),
                                ) {
                                    if (sorted.isEmpty() && loading) {
                                        item { LoadingBlock("正在读取目录…") }
                                    }
                                    items(sorted, key = { it.path }) { item ->
                                        FileListRow(
                                            row = item,
                                            selecting = selecting,
                                            checked = item.path in selectedSet,
                                            onClick = onRowClick,
                                            onLongClick = onRowLongClick,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 底部地址条：完整路径自动换行，最外层是挂载盘，节点间用斜线连接；每段可点跳转
                    PathBar(
                        path = path,
                        home = home,
                        volumeName = volumeName,
                        volumePath = volumePath,
                        onJump = { scope.launch { load(it) } },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            // 底部地址条左右留与列表一致的空白
                            .padding(start = FathomSpace.lg, end = FathomSpace.lg, bottom = FathomSpace.md)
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
                                )
                                .onSizeChanged { editBarHeight = with(density) { it.height.toDp() } },
                        )
                    }

                    // 提示走组件库唯一出口：底部居中、让过路径栏（多选时再让过批量操作栏）
                    FathomNoticeHost(
                        text = notice,
                        onDismiss = { notice = null },
                        modifier = Modifier.align(Alignment.BottomCenter),
                        // 让过路径栏 + 操作栏真实高度（+ 面板自身离路径栏那 18dp 与一档间距），大字号下也对
                        extraBottom = pathBarHeight + if (selecting) editBarHeight + 30.dp else 0.dp,
                    )
                    }
                }
            }
        }

        // 页内二级页（阅读器）：叠在目录上的一层，返回落回当前目录，目录状态不丢
        FathomPageLayer(
            visible = row != null,
            predictiveBack = if (row != null) ({ readerTarget = null }) else null,
        ) {
            keptRow?.let { target ->
                FathomFileScreen(
                    path = target.path,
                    source = remember(context) { docsFileSource(context) },
                    onBack = { readerTarget = null },
                )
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
        FathomDialog(
            onDismiss = { deleteTargets = null },
            title = "删除 ${deleting.size} 项？",
            message = "删除后不能从 App 里恢复。",
            confirm = FathomDialogAction("删除", tone = FathomButtonTone.Danger) {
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
            },
            cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent) {
                deleteTargets = null
            },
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
                        val data = DocsApi.files(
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
                    } catch (e: CancellationException) {
                        throw e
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
        FathomDialog(
            onDismiss = { zipEntryText = null },
            title = entryText.first,
            titleMono = true,
            cancel = FathomDialogAction("关闭", tone = FathomButtonTone.Transparent) {
                zipEntryText = null
            },
        ) {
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
        }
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
        val mtime = e.optString("mtime")
        val meta = if (dir) listOf("目录", mtime).filter { it.isNotBlank() }.joinToString(" · ")
        else e.optString("sizeText") + " · " + mtime
        out.add(
            FileRow(
                name = e.optString("name"),
                path = e.optString("path"),
                dir = dir,
                meta = meta,
                icon = iconFor(dir, e.optString("suffix").lowercase()),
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

/** 头排摘要：只报两个数——本目录几项、其中几项是隐藏的（格式「19项 隐6项」） */
private fun buildSummary(count: Int, data: JSONObject): String {
    val parts = ArrayList<String>()
    parts.add("${count}项")
    val hiddenCount = data.optInt("hiddenCount")
    if (hiddenCount > 0) parts.add("隐${hiddenCount}项")
    // 罕见截断/读不了照实补在后面，别让「项数看着不对」没人解释
    if (data.optBoolean("truncated")) parts.add("已截断")
    if (data.optInt("denied") > 0) parts.add("${data.optInt("denied")}个读不了")
    return parts.joinToString(" ")
}

private fun iconFor(dir: Boolean, suffix: String): Int {
    if (dir) return R.drawable.ic_file_dir
    return when (suffix) {
        ".exe", ".msi", ".bat", ".cmd", ".com", ".scr", ".dll", ".sys", ".reg" -> R.drawable.ic_file_exe
        ".apk", ".aab" -> R.drawable.ic_file_apk
        ".pdf" -> R.drawable.ic_file_pdf
        ".doc", ".docx", ".rtf", ".odt" -> R.drawable.ic_file_word
        ".xls", ".xlsx", ".xlsm", ".xlsb", ".xltx", ".xltm", ".xlam", ".csv", ".tsv", ".tab", ".ods", ".fods" -> R.drawable.ic_file_sheet
        ".ppt", ".pptx", ".odp" -> R.drawable.ic_file_slides
        ".mp3", ".wav", ".flac", ".aac", ".m4a", ".ogg", ".opus", ".wma" -> R.drawable.ic_file_audio
        ".mp4", ".m4v", ".mov", ".mkv", ".webm", ".avi", ".flv", ".f4v", ".wmv", ".asf",
        ".mpg", ".mpeg", ".mpe", ".vob", ".ogv", ".3gp", ".3g2", ".m2ts", ".mts",
        ".rm", ".rmvb", ".divx", ".xvid", ".mj2", ".mjp2",
        -> R.drawable.ic_file_video
        ".png", ".jpg", ".jpeg", ".gif", ".webp", ".heic", ".heif", ".avif", ".bmp", ".tif", ".tiff", ".ico", ".svg" -> R.drawable.ic_file_image
        ".zip", ".tar", ".gz", ".tgz", ".bz2", ".xz", ".7z", ".rar" -> R.drawable.ic_file_zip
        ".dmg", ".iso", ".img", ".pkg" -> R.drawable.ic_disk
        ".json", ".yaml", ".yml", ".toml", ".ini", ".cfg", ".conf", ".env", ".properties",
        ".py", ".js", ".mjs", ".ts", ".tsx", ".jsx", ".kt", ".kts", ".java", ".c", ".h",
        ".cpp", ".hpp", ".cs", ".go", ".rs", ".rb", ".php", ".swift", ".sh", ".bash", ".zsh",
        ".ps1", ".lua", ".sql", ".html", ".htm", ".css", ".scss", ".vue", ".svelte", ".gradle",
        -> R.drawable.ic_file_code
        else -> R.drawable.ic_file_doc
    }
}

/**
 * 地址条节点：显示名 → 该层绝对路径，由外到内。
 * Mac 从挂载盘根起完整展开（Macintosh HD → Users → mac → …），Windows 从「电脑 → X盘」起；
 * 两套分支互不影响。
 */
private fun isWindowsFilesPath(path: String, home: String): Boolean =
    isWindowsPath(path) || isWindowsPath(home) || path == WINDOWS_DRIVES_PATH

private fun pathNodes(
    path: String,
    home: String,
    volumeName: String,
    volumePath: String,
): List<Pair<String, String>> {
    if (isWindowsFilesPath(path, home)) return windowsPathNodes(path, home)
    val rootPath = volumePath.trim().trimEnd('/').ifEmpty { "/" }
    val rootName = volumeName.trim().ifEmpty {
        if (rootPath == "/") "Macintosh HD" else rootPath.substringAfterLast('/').ifBlank { "/" }
    }
    val nodes = ArrayList<Pair<String, String>>()
    nodes.add(rootName to rootPath)
    val rawPath = path.trim().ifEmpty { "/" }
    val rel = when {
        rootPath == "/" -> rawPath.trimStart('/')
        rawPath == rootPath -> ""
        rawPath.startsWith("$rootPath/") -> rawPath.removePrefix("$rootPath/")
        else -> rawPath.trimStart('/')
    }
    var acc = if (rootPath == "/") "" else rootPath
    rel.split('/').filter { it.isNotEmpty() }.forEach { seg ->
        acc = if (acc.isEmpty()) "/$seg" else "$acc/$seg"
        nodes.add(seg to acc)
    }
    return nodes
}

private fun windowsPathNodes(path: String, home: String): List<Pair<String, String>> {
    if (path == WINDOWS_DRIVES_PATH) return listOf("电脑" to WINDOWS_DRIVES_PATH)
    val normPath = path.replace('/', '\\')
    val drive = if (normPath.length >= 2 && normPath[1] == ':') normPath.take(2) else ""
    val segs = if (drive.isNotEmpty()) normPath.drop(2).split('\\').filter { it.isNotEmpty() }
    else normPath.split('\\').filter { it.isNotEmpty() }
    val nodes = ArrayList<Pair<String, String>>()
    nodes.add("电脑" to WINDOWS_DRIVES_PATH)
    if (drive.isNotEmpty()) {
        var acc = "$drive\\"
        nodes.add("${drive[0].uppercase()}盘" to acc)
        for (seg in segs) {
            acc = acc.trimEnd('\\') + "\\" + seg
            nodes.add(seg to acc)
        }
    } else {
        var acc = "\\"
        for (seg in segs) {
            acc = acc.trimEnd('\\') + "\\" + seg
            nodes.add(seg to acc)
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
    /** 传 null 就是不要实底面：按钮自己切玻璃，只留雾。画在玻璃面板里时用这一档。 */
    background: Color? = FathomColors.CardInner,
) {
    FathomIconButtonSlot(
        contentDescription = description,
        onClick = onClick,
        modifier = modifier,
        edge = size,
        shape = FathomButtonShape.Square,
        // null 落到组件库那一档「面」：按钮自己走玻璃，不再铺实心方块
        background = background ?: FathomColors.Panel,
        tint = tint,
    ) { fg, _ ->
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(size - padding * 2),
        )
    }
}

@Composable
private fun RootChip(name: String, on: Boolean, onClick: () -> Unit) {
    FathomChip(
        text = name,
        // 字号可调：胶囊只给最小高度，放大字号时跟着长，不裁字
        modifier = Modifier.heightIn(min = 28.dp),
        color = if (on) FathomColors.AccentInk else FathomColors.Muted,
        background = if (on) FathomColors.Accent else FathomColors.Panel,
        padH = FathomSpace.lg,
        padV = FathomSpace.xxs,
        textStyle = MaterialTheme.typography.bodySmall,
        onClick = onClick,
    )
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
    onClick: (FileRow) -> Unit,
    onLongClick: (FileRow) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (checked) FathomColors.Track else Color.Transparent)
            .combinedClickable(onClick = { onClick(row) }, onLongClick = { onLongClick(row) })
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
    onClick: (FileRow) -> Unit,
    onLongClick: (FileRow) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(if (checked) FathomColors.Track else FathomColors.Card)
            .combinedClickable(onClick = { onClick(row) }, onLongClick = { onLongClick(row) })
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PathBar(
    path: String,
    home: String,
    volumeName: String,
    volumePath: String,
    onJump: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nodes = remember(path, home, volumeName, volumePath) { pathNodes(path, home, volumeName, volumePath) }
    val isWindows = isWindowsFilesPath(path, home)
    // 路径条压在目录列表上，是玻璃该待的地方（2026-11-23 用户定）：模糊+雾+断光边，
    // 不支持原生模糊的机器退回原来的实底 CardInner，版式不变
    FathomGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(FathomRadius.row),
        fallback = FathomColors.CardInner,
    ) {
        FlowRow(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
            horizontalArrangement = Arrangement.Start,
            verticalArrangement = Arrangement.Center,
        ) {
            nodes.forEachIndexed { index, node ->
                val last = index == nodes.lastIndex
                val tone = when {
                    last -> FathomColors.White
                    index == 0 -> FathomColors.FgSoft
                    else -> FathomColors.Muted
                }
                Row(
                    Modifier.heightIn(min = 30.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier
                            .heightIn(min = 28.dp)
                            .clip(RoundedCornerShape(FathomSpace.sm))
                            .then(
                                if (node.second.isBlank()) Modifier
                                else Modifier.clickable(onClick = { onJump(node.second) }),
                            )
                            .padding(horizontal = FathomSpace.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (index == 0 && !isWindows) {
                            Icon(
                                painter = painterResource(R.drawable.ic_disk),
                                contentDescription = null,
                                tint = tone,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(FathomSpace.xs))
                        }
                        Text(
                            text = node.first,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FathomFonts.Mono,
                                fontWeight = if (last) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = tone,
                            maxLines = 1,
                        )
                    }
                    if (!last) {
                        Text(
                            text = if (isWindows) "\\" else "/",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                            color = FathomColors.MutedDim,
                            modifier = Modifier.padding(horizontal = 1.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EditBar(
    count: Int,
    onSelectAll: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onCompress: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 一排到底（2026-11-26 用户定）：左边只报「N 项」，右边六个小按钮紧跟其后。
    // 面板压在文件列表上，是玻璃该待的地方：模糊+雾+断光边，不支持模糊时退回实底 Panel。
    FathomGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(FathomRadius.pill),
        panel = true,
        fallback = FathomColors.Panel,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$count 项",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = FathomFonts.Mono,
                    fontWeight = FontWeight.Bold,
                ),
                color = FathomColors.FgSoft,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            EditChip(R.drawable.ic_check_square, "全选", FathomColors.FgSoft, onSelectAll)
            EditChip(R.drawable.ic_pencil, "重命名", FathomColors.Accent, onRename)
            EditChip(R.drawable.ic_share, "分享", FathomColors.Accent, onShare)
            EditChip(R.drawable.ic_download, "下载到手机", FathomColors.Accent, onDownload)
            EditChip(R.drawable.ic_archive, "压缩", FathomColors.Accent, onCompress)
            EditChip(R.drawable.ic_trash, "删除", FathomColors.Red, onDelete)
        }
    }
}

@Composable
private fun EditChip(icon: Int, description: String, tint: Color, onClick: () -> Unit) {
    IconChip(
        icon = icon,
        description = description,
        tint = tint,
        onClick = onClick,
        // 六个挤一排，钮做小一档：30dp 边长、16dp 图标
        size = 30.dp,
        padding = 7.dp,
        // 面板本身是玻璃，里面的小钮也跟着切玻璃，不再铺一层实心方块
        background = null,
    )
}

@Composable
private fun RenameDialog(
    row: FileRow,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val name = rememberTextFieldState(row.name)
    val keyboard = LocalSoftwareKeyboardController.current
    FathomDialog(
        onDismiss = onDismiss,
        title = "重命名",
        confirm = FathomDialogAction("确定") { onConfirm(name.text.toString().trim()) },
        cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent, onClick = onDismiss),
    ) {
        FathomInput(
            state = name,
            placeholder = "新的文件名",
            maxLines = 1,
            // 弹窗面板是实色，输入框也跟着走实底，玻璃在独立窗口里取不到下层画面
            glass = false,
            onImeSend = {
                keyboard?.hide()
                onConfirm(name.text.toString().trim())
            },
        )
    }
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
    FathomDialog(
        onDismiss = onDismiss,
        title = if (prefix.isEmpty()) zipName else "$zipName · ${prefix.trimEnd('/').substringAfterLast('/')}",
        titleMono = true,
        cancel = FathomDialogAction("关闭", tone = FathomButtonTone.Transparent, onClick = onDismiss),
    ) {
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
    }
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
                copy.outputStream().use { out -> DocsApi.download(t.path, out) }
                uris.add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy))
            } catch (e: CancellationException) {
                throw e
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
                            DocsApi.download(t.path, out)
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
                    out.outputStream().use { stream -> DocsApi.download(t.path, stream) }
                    where = out.parent.orEmpty()
                }
                done++
            } catch (e: CancellationException) {
                throw e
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
            file.outputStream().use { out -> DocsApi.download(row.path, out) }
        }
    } catch (e: CancellationException) {
        runCatching { file.delete() }
        throw e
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

/** 系统文件器给的 content URI 取显示名；取不到回 null，由调用方自己兜底。 */
private fun displayNameOf(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver
        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
}.getOrNull()?.substringAfterLast('/')?.takeIf { it.isNotBlank() }

/**
 * 手机 → 电脑：选中的 content URI 逐个落缓存，再流式交给守护写进电脑 `~/Project/.tmp/`。
 *
 * 重名由守护加时分秒后缀，这里不管；只汇总成功数与第一条错误，一次称手报完。
 * 缓存副本放 `cacheDir/upload/`，传给守护后立刻删，别攒着占手机空间。
 */
private suspend fun uploadToComputer(context: Context, uris: List<Uri>): String {
    val dir = File(context.cacheDir, "upload").apply { mkdirs() }
    var done = 0
    var lastPath = ""
    var firstError: String? = null
    withContext(Dispatchers.IO) {
        for (uri in uris) {
            try {
                val name = displayNameOf(context, uri) ?: "upload-${System.currentTimeMillis()}"
                val temp = File(dir, name)
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { out -> input.copyTo(out, 8192) }
                    } ?: throw IllegalStateException("读不到这个文件")
                    lastPath = DocsApi.upload(name, temp)
                    done++
                } finally {
                    runCatching { temp.delete() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (firstError == null) firstError = e.message ?: "未知错误"
            }
        }
    }
    return when {
        done == 0 -> "上传失败：${firstError ?: "没有可上传的文件"}"
        firstError != null -> "已传 $done/${uris.size} 个到 .tmp，失败：$firstError"
        uris.size == 1 -> "已传到电脑 .tmp/${fileNameOf(lastPath)}"
        else -> "已传 $done 个到电脑 .tmp/"
    }
}

/**
 * 「下载到电脑」条：别的 App 点链接、在「打开方式」里选了「AI资产·下载到电脑」时挂在页头下方。
 *
 * AI资产不渲染网页、也不当浏览器：链接进来只是一件待办——点一下让守护去抓，
 * 落电脑 `~/Project/.tmp/`，回执与「浏览器」App 里点下载完全同一套（同一接口、同一句提示）。
 * 抓完自动收条；失败只把原因留在页面上，条不动，方便再点一次。
 */
@Composable
private fun LinkDownloadBar(onNotice: (String) -> Unit, modifier: Modifier = Modifier) {
    val url = AppIntents.pendingLink ?: return
    var busy by remember(url) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val host = remember(url) { Uri.parse(url).host.orEmpty().ifBlank { url } }

    fun grab() {
        if (busy) return
        busy = true
        scope.launch {
            runCatchingCancellable {
                // 守护侧限公网 80/443、128MB/60s，同步等结果，读超时放到 75 秒
                DocsApi.json(
                    "/api/v1/browser/download",
                    "POST",
                    JSONObject().put("url", url).toString(),
                    readTimeoutMs = 75_000,
                )
            }.onSuccess { r ->
                val name = r.optString("name").ifBlank { "文件" }
                val days = r.optInt("expiresDays", 0)
                onNotice("已存到电脑 .tmp/$name" + if (days > 0) "（$days 天后自动清理）" else "")
                AppIntents.dismissLink()
            }.onFailure { e ->
                onNotice("下载失败：${e.message ?: "网络错误"}")
            }
            busy = false
        }
    }

    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.Panel.copy(alpha = 0.95f))
            .clickable(enabled = !busy) { grab() }
            .padding(start = FathomSpace.lg, end = FathomSpace.xs, top = FathomSpace.sm, bottom = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_download),
            contentDescription = null,
            tint = FathomColors.Accent,
            modifier = Modifier.size(FathomSpace.xl),
        )
        Spacer(Modifier.width(FathomSpace.md))
        Column(Modifier.weight(1f)) {
            Text(
                text = if (busy) "正在交给电脑下载…" else "下载到电脑",
                style = MaterialTheme.typography.labelLarge,
                color = FathomColors.White,
            )
            Text(
                text = host,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FathomIconButtonSlot(
            contentDescription = "不下载了",
            onClick = { AppIntents.dismissLink() },
            edge = FathomSpace.huge,
            background = Color.Transparent,
            tint = FathomColors.Muted,
        ) { tint, _ ->
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(FathomSpace.xl),
            )
        }
    }
}
