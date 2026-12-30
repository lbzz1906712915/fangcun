package com.lbzz.guard.components.files

import android.app.Activity
import android.content.ClipData
import android.content.ContextWrapper
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.webkit.MimeTypeMap
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.lbzz.guard.components.FathomBarIndeterminate
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.R
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipPadding
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomIconButtonSlot
import androidx.compose.foundation.lazy.items
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomNoticeState
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSlider
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomText
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.MarkdownView
import com.lbzz.guard.components.SheetTable
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.guard.components.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 文件打开器：按扩展名分流到各条腿，格式只在这里认一次。
 *
 * - 文本：等宽正文可选中，可进编辑态写回；markdown 按 Markdown 渲染；HTML 交给浏览器 App；
 * - Word（.docx）：守护把正文摊成 HTML，只读，不给编辑钮；
 * - 表格（.xlsx 等）：守护解析好的表头 + 行，多工作表给一行切换钮；
 * - PDF：走 raw 接口流式落 cacheDir 后分页渲染（要打印就走分享面板里的系统打印项）；
 * - 音频：MediaPlayer 流式播 raw，prepared 即自动播，退场 release；
 * - 视频：Media3 ExoPlayer 直接播 raw，带内置播放/暂停/拖动条，退场 release；
 * - 图片 / SVG：raw（SVG 走守护侧预览位图）落 cache 后采样解码，捏合/双击/拖拽缩放；
 * - 三维模型（stl/obj/ply/3mf/glb/gltf）：raw 落 cache 后交给宿主传入的 modelPane 渲染
 *   （Filament/SceneView 放 App 侧，不把引擎塞进每个宿主；没传就如实提示不支持）；
 * - XML：根标签是 `<vector>` 的自己解析自己画，其余照文本读；
 * - 目录：正文里的目录链接落这里，列出来点哪个进哪个。
 *
 * 页头与外壳见 FathomFileScreen：这里只画内容区，页头动作通过 [FathomFileOpenerState] 的
 * canEdit / canShare 与 toggleEdit / share 摆出来，格式逻辑只有这一份。
 */
@Composable
fun FathomFileOpener(
    state: FathomFileOpenerState,
    modifier: Modifier = Modifier,
    modelPane: (@Composable (FathomFileOpenerState, Modifier) -> Unit)? = null,
) {
    val readingScroll = rememberScrollState()
    LaunchedEffect(state.path, state.mode, state.sheet) { state.load() }
    DisposableEffect(state.path) { onDispose { state.release() } }

    Column(modifier.fillMaxWidth().imePadding()) {
        Box(Modifier.fillMaxSize()) {
            when (state.mode) {
                // 目录链接（正文里点开 `…/voice-try/` 这种）：列出来，点哪个进哪个
                ReaderMode.Directory -> when (val doc = state.doc) {
                    is DocState.Loading -> LoadingBlock("正在读取目录…")
                    is DocState.Failed -> FailureHint(doc.message)
                    is DocState.Dir -> DirPane(
                        state = doc,
                        onOpen = { entry ->
                            state.goPath(entry.path + if (entry.dir) pathSeparatorOf(entry.path) else "")
                        },
                        modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                    )
                    else -> FailureHint("这个目录读不出来")
                }
                ReaderMode.Audio -> AudioPane(
                    state = state,
                    modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                )
                ReaderMode.Video -> VideoPane(
                    state = state,
                    modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                )
                ReaderMode.Image -> ImagePane(state = state, modifier = Modifier.fillMaxSize())
                // SVG 走守护侧预览位图，端上同一条「图片预览」腿（见 ImagePane）
                ReaderMode.Svg -> ImagePane(state = state, modifier = Modifier.fillMaxSize(), svg = true)
                ReaderMode.Model -> if (modelPane != null) {
                    modelPane(state, Modifier.fillMaxSize())
                } else {
                    FailureHint("当前 App 不支持三维模型预览")
                }
                // 安卓矢量图（<vector>）直接渲成位图看形状，其余 XML 照文本读
                ReaderMode.Xml -> XmlPane(
                    state = state,
                    scroll = readingScroll,
                    modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                )
                ReaderMode.Document -> when (val doc = state.doc) {
                    is DocState.Loading -> LoadingBlock("正在读取文档…")
                    is DocState.Failed -> FailureHint(doc.message)
                    is DocState.Pdf -> PdfPane(state = doc, modifier = Modifier.fillMaxSize())
                    // Word 只读：守护侧已排好 HTML，这里就是网页那张脸，不给编辑钮
                    is DocState.Word -> WebPane(
                        mime = "text/html",
                        data = doc.html,
                        modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                    )
                    is DocState.Body -> if (state.editing) {
                        EditorPane(
                            value = state.draft,
                            onValueChange = { state.draft = it },
                            // 只留上边距：卡片一直铺到屏幕底边，底部不再露出页面底色那条黑带；
                            // 下边距挪进卡片内部，最后一行照样留在手势条上方
                            modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                        )
                    } else {
                        ReadingPane(
                            body = doc,
                            scroll = readingScroll,
                            onLink = { url -> state.goLink(url, doc.text) },
                            // 同编辑态：卡片贴到底，底部不露页面底色
                            modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                        )
                    }
                    is DocState.Table -> SheetPane(
                        state = doc,
                        onPickSheet = { state.pickSheet(it) },
                        modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                    )
                    // 正文里的目录链接没带尾斜杠时走这里：内容接口回 not-a-file，改列目录
                    is DocState.Dir -> DirPane(
                        state = doc,
                        onOpen = { entry ->
                            state.goPath(entry.path + if (entry.dir) pathSeparatorOf(entry.path) else "")
                        },
                        modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                    )
                }
            }
            // 悬浮提示：组件库统一出口，贴屏幕下方居中，出现消失都不占布局、不推动正文
            FathomNoticeHost(
                state = state.notice,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/**
 * 打开器的状态：页头要摆什么按钮、点了之后做什么都在这里，内容区由 [FathomFileOpener] 画。
 *
 * 用 [rememberFathomFileOpener] 创建；换文件（[path] 变了）会换一份新状态，旧的那份自己清缓存。
 */
class FathomFileOpenerState internal constructor(
    /** 当前打开的文件在电脑上的路径；目录带尾斜杠。 */
    val path: String,
    private val context: Context,
    private val scope: CoroutineScope,
    internal val notice: FathomNoticeState,
) {
    internal lateinit var source: FathomFileSource
    internal var openPath: ((String) -> Unit)? = null
    internal var openLink: ((String, String) -> Unit)? = null

    /** 页头标题：文件名，目录取最后一级；Windows 路径同时认 `\`。 */
    val name: String = fileNameOf(path).ifBlank { path }

    private val ext: String = name.substringAfterLast('.', "").lowercase()

    internal val mode: ReaderMode = when {
        // 目录（正文里的目录链接都带尾斜杠）：列文件，点一个再进对应的阅读/播放页
        path.endsWith("/") || path.endsWith("\\") -> ReaderMode.Directory
        ext in VIDEO_EXTS -> ReaderMode.Video
        ext in AUDIO_EXTS -> ReaderMode.Audio
        ext in IMAGE_EXTS -> ReaderMode.Image
        ext in SVG_EXTS -> ReaderMode.Svg
        ext in MODEL_EXTS -> ReaderMode.Model
        ext in XML_EXTS -> ReaderMode.Xml
        else -> ReaderMode.Document
    }

    internal var doc by mutableStateOf<DocState>(DocState.Loading)
    private var pdfCache by mutableStateOf<File?>(null)
    internal var editing by mutableStateOf(false)
    internal var draft by mutableStateOf(TextFieldValue(""))
    internal var saving by mutableStateOf(false)
    internal var sharing by mutableStateOf(false)

    // xlsx 多工作表：记住用户选的那一张（空 = 第一张），点 chips 换表即重新取
    internal var sheet by mutableStateOf<String?>(null)

    /** 正文可编辑（文本 / markdown）：页头可以摆编辑钮。 */
    val canEdit: Boolean get() = mode == ReaderMode.Document && doc is DocState.Body

    /** 能分享（文档、图片、SVG、三维模型）：页头可以摆分享钮。 */
    val canShare: Boolean get() =
        mode == ReaderMode.Document || mode == ReaderMode.Image ||
            mode == ReaderMode.Svg || mode == ReaderMode.Model

    val isEditing: Boolean get() = editing
    val isSaving: Boolean get() = saving
    val isSharing: Boolean get() = sharing

    /** 编辑与保存是同一颗钮：未进编辑态点一下进编辑态，再点一下保存并回阅读态。 */
    fun toggleEdit() {
        val body = doc as? DocState.Body ?: return
        if (!editing) {
            // 只带原文进编辑态：不给 selection，也不抢焦点——光标等用户自己点
            draft = TextFieldValue(body.text)
            editing = true
            return
        }
        saving = true
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatchingCancellable {
                    source.post(
                        "/api/v1/files/write",
                        JSONObject().put("path", path).put("content", draft.text),
                    )
                }
            }
            saving = false
            saved.onSuccess {
                doc = DocState.Body(draft.text, body.markdown)
                editing = false
                notice.show("已保存")
            }.onFailure {
                notice.show(it.message ?: "保存失败", isError = true)
            }
        }
    }

    /** 分享：落一份原始文件到 cacheDir/share/，交 FileProvider 换成 content URI 递给系统。 */
    fun share() {
        if (sharing) return
        sharing = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatchingCancellable { downloadRawForShare() } }
            sharing = false
            result.onSuccess { (uri, mime) ->
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching { context.startActivity(Intent.createChooser(send, "分享 $name")) }
                    .onFailure {
                        notice.show("分享失败：${it.message ?: "没有可接收的应用"}", isError = true)
                    }
            }.onFailure {
                notice.show("分享失败：${it.message ?: "未知错误"}", isError = true)
            }
        }
    }

    internal suspend fun load() {
        if (mode != ReaderMode.Document && mode != ReaderMode.Directory) return
        val result = if (mode == ReaderMode.Directory) loadDirectory(path) else loadDocument(path, sheet)
        pdfCache?.let { old -> if (old !== result.cache) runCatching { old.delete() } }
        pdfCache = result.cache
        doc = result.state
    }

    /** 退场统一清缓存：PDF 副本删掉，图片副本由各自的 pane 自己收。 */
    internal fun release() {
        pdfCache?.let { runCatching { it.delete() } }
        pdfCache = null
    }

    internal fun pickSheet(picked: String) {
        val current = (doc as? DocState.Table)?.sheet
        if (picked != current) {
            sheet = picked
            doc = DocState.Loading
        }
    }

    internal fun goPath(target: String) {
        openPath?.invoke(target)
    }

    internal fun goLink(url: String, text: String) {
        val custom = openLink
        if (custom != null) custom(url, text) else openExternalLink(context, url)
    }

    /**
     * 目录走 `/api/v1/files?path=…`（列清单）：正文里的目录链接以前落进阅读页，
     * 落到 `/files/content` 上回「这是一个目录」，点了就是一句报错。
     */
    private suspend fun loadDirectory(target: String): DocResult {
        val query = "/api/v1/files?path=" + URLEncoder.encode(target, "UTF-8")
        val root = withContext(Dispatchers.IO) {
            runCatchingCancellable { source.json(query) }
        }.getOrElse { return DocResult(DocState.Failed("读取目录失败：${it.message ?: "未知错误"}")) }
        if (!root.optBoolean("ok")) {
            return DocResult(DocState.Failed(root.optString("message").ifBlank { "读取目录失败" }))
        }
        val array = root.optJSONArray("entries")
        val entries = buildList {
            for (i in 0 until (array?.length() ?: 0)) {
                val item = array?.optJSONObject(i) ?: continue
                add(
                    DirEntry(
                        name = item.optString("name"),
                        path = item.optString("path"),
                        dir = item.optBoolean("dir"),
                        sizeText = item.optString("sizeText"),
                        mtime = item.optString("mtime"),
                    ),
                )
            }
        }
        return DocResult(DocState.Dir(entries, root.optString("path", target)))
    }

    /** 文本 / 表格 / Word / PDF 走内容接口；音频、图片、SVG 不走它（按扩展名提前分流）。 */
    internal suspend fun loadDocument(target: String, sheetName: String? = null): DocResult {
        val query = "/api/v1/files/content?path=" + URLEncoder.encode(target, "UTF-8") +
            if (sheetName.isNullOrBlank()) "" else "&sheet=" + URLEncoder.encode(sheetName, "UTF-8")
        val root = try {
            withContext(Dispatchers.IO) { source.json(query) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 目录被当成文件读时接口回 400「这是一个目录」；老写法可能没带尾斜杠，落回目录清单。
            if (e.message?.contains("这是一个目录") == true) {
                return loadDirectory(target.trimEnd('/', '\\') + pathSeparatorOf(target))
            }
            return DocResult(DocState.Failed("读取失败：${e.message ?: "未知错误"}"))
        }

        if (!root.optBoolean("ok")) {
            // 目录被当成文件读：正文里老写法可能没带尾斜杠，落回目录清单而不是一句「这是一个目录」
            if (root.optString("error") == "not-a-file" || root.optString("message") == "这是一个目录") {
                return loadDirectory(target.trimEnd('/', '\\') + pathSeparatorOf(target))
            }
            return DocResult(DocState.Failed(root.optString("message").ifBlank { "读取失败" }))
        }
        return when (root.optString("kind")) {
            "pdf" -> {
                val streamed = runCatching {
                    withContext(Dispatchers.IO) {
                        val file = downloadRawPdf(target)
                        val pdf = measurePdfFile(context, file)
                        if (pdf == null) runCatching { file.delete() }
                        pdf
                    }
                }.getOrNull()
                if (streamed != null) {
                    DocResult(streamed, streamed.file)
                } else if (root.optString("url").isNotBlank()) {
                    DocResult(DocState.Failed("读取 PDF 失败，请检查与守护的连接"))
                } else {
                    // 老守护仍回 base64：兼容旧版本，新链路走上面的 raw 流式。
                    val bytes = runCatching { Base64.decode(root.optString("data"), Base64.DEFAULT) }.getOrNull()
                    if (bytes == null || bytes.isEmpty()) {
                        DocResult(DocState.Failed(root.optString("message", "PDF 暂不支持预览")))
                    } else {
                        val pdf = withContext(Dispatchers.IO) { measurePdf(context, bytes) }
                        if (pdf == null) {
                            DocResult(DocState.Failed("PDF 预览失败：无法读取页数"))
                        } else {
                            DocResult(pdf, pdf.file)
                        }
                    }
                }
            }
            "text" -> DocResult(
                DocState.Body(
                    text = root.optString("text"),
                    markdown = root.optBoolean("markdown"),
                ),
            )
            "html" -> {
                val opened = openHtmlInBrowser(context, target, { source.baseUrl() }, source.deviceId, source.authToken)
                DocResult(
                    DocState.Failed(
                        if (opened) "HTML 文件已交给浏览器打开" else "未连接守护程序，打不开 HTML 文件",
                    ),
                )
            }
            "docx" -> {
                val page = root.optString("html")
                if (page.isBlank()) {
                    DocResult(DocState.Failed(root.optString("message", "Word 文档读不出内容")))
                } else {
                    DocResult(DocState.Word(page))
                }
            }
            "table" -> {
                val array = root.optJSONArray("rows")
                val rows = buildList {
                    for (i in 0 until (array?.length() ?: 0)) {
                        val row = array?.optJSONArray(i) ?: continue
                        add(buildList { for (j in 0 until row.length()) add(row.optString(j, "")) })
                    }
                }
                val head = root.optJSONArray("header")
                val header = buildList { for (i in 0 until (head?.length() ?: 0)) add(head?.optString(i, "") ?: "") }
                val sheetArray = root.optJSONArray("sheets")
                val sheets = buildList { for (i in 0 until (sheetArray?.length() ?: 0)) add(sheetArray?.optString(i, "") ?: "") }
                DocResult(
                    DocState.Table(
                        header = header,
                        rows = rows,
                        sheets = sheets.filter { it.isNotBlank() },
                        sheet = root.optString("sheet"),
                        totalRows = if (root.isNull("totalRows")) null else root.optInt("totalRows"),
                        totalCols = root.optInt("totalCols"),
                        droppedRows = root.optInt("droppedRows"),
                        droppedCols = root.optInt("droppedCols"),
                    ),
                )
            }
            else -> DocResult(DocState.Failed(root.optString("message", "这个文件不是文本")))
        }
    }

    /** 字节流连接：矢量图先让守护侧截成 PNG（2048 宽，够放大两倍不糊），位图照旧走 raw。 */
    internal suspend fun openRaw(target: String, preview: Boolean = false): HttpURLConnection {
        val base = source.baseUrl() ?: throw IllegalStateException("未连接守护程序")
        val encoded = URLEncoder.encode(target, "UTF-8")
        val url = if (preview) {
            "$base/api/v1/files/preview?width=2048&path=$encoded"
        } else {
            "$base/api/v1/files/raw?path=$encoded"
        }
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 3000
        conn.readTimeout = 60000
        conn.setRequestProperty("X-Device-ID", source.deviceId)
        if (source.authToken.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${source.authToken}")
        // 二进制回包不与后续 JSON 请求共用连接
        conn.setRequestProperty("Connection", "close")
        return conn
    }

    /** 落一份图片副本到 cacheDir；失败时把半截文件删掉，不留垃圾。 */
    internal suspend fun downloadRawImage(target: String, suffix: String, preview: Boolean = false): File {
        val conn = openRaw(target, preview)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException(rawErrorMessage(conn, code))
            val tmp = File.createTempFile(
                "reader-img-",
                if (suffix.isBlank()) ".img" else ".$suffix",
                context.cacheDir,
            )
            try {
                conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it, 8192) } }
            } catch (e: Exception) {
                runCatching { tmp.delete() }
                throw e
            }
            return tmp
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /**
     * 把当前文件原样流式落到 cacheDir 的临时文件（大文件、二进制预览如三维模型用）。
     * 走 raw 接口，不把整份文件读进内存/JSON；调用方用完自己删，失败不留半截文件。
     */
    suspend fun downloadRawFile(suffix: String): File {
        val conn = openRaw(path)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException(rawErrorMessage(conn, code))
            val clean = suffix.trimStart('.').ifBlank { "bin" }
            val file = File.createTempFile("preview-", ".$clean", context.cacheDir)
            try {
                conn.inputStream.use { input -> file.outputStream().use { input.copyTo(it, 8192) } }
            } catch (e: Exception) {
                runCatching { file.delete() }
                throw e
            }
            return file
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /** 流式下载 PDF 到 cacheDir：走 raw 接口，不把整份 PDF 读进内存/JSON。 */
    internal suspend fun downloadRawPdf(target: String): File {
        val conn = openRaw(target)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException(rawErrorMessage(conn, code))
            val file = File(context.cacheDir, "preview-${System.currentTimeMillis()}.pdf")
            try {
                conn.inputStream.use { input -> file.outputStream().use { input.copyTo(it, 8192) } }
            } catch (e: Exception) {
                runCatching { file.delete() }
                throw e
            }
            return file
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /** 分享用：从 raw 接口落一份原始文件到 cacheDir/share/，交 FileProvider 换成 content URI。 */
    private suspend fun downloadRawForShare(): Pair<Uri, String> {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val copy = File(dir, name.ifBlank { "file" })
        val conn = openRaw(path)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException(rawErrorMessage(conn, code))
            conn.inputStream.use { input -> copy.outputStream().use { input.copyTo(it, 8192) } }
        } finally {
            runCatching { conn.disconnect() }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        return uri to mime
    }
}

/**
 * 创建打开器状态：换文件（[path] 变）就换一份新状态，缓存各自清。
 *
 * [source] 是各 App 自己的连接层；[onOpenPath] 接目录项与正文里的本地文件链接（不给就只在本页看）；
 * [onOpenLink] 接正文里的链接，参数是（链接、当前正文全文）——裸文件名要靠正文里的目录补全时用得上；
 * 不给就只把 http(s) 交给系统，其余不落任何位置。
 */
@Composable
fun rememberFathomFileOpener(
    path: String,
    source: FathomFileSource,
    onOpenPath: (String) -> Unit = {},
    onOpenLink: ((String, String) -> Unit)? = null,
): FathomFileOpenerState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notice = rememberFathomNotice()
    val state = remember(path) { FathomFileOpenerState(path, context, scope, notice) }
    // 回调与连接层每次重组都换新实例：直接写进状态，不用它们当 remember 的键
    state.source = source
    state.openPath = onOpenPath
    state.openLink = onOpenLink
    return state
}

internal enum class ReaderMode { Document, Directory, Audio, Video, Image, Svg, Model, Xml }

internal sealed interface DocState {
    data object Loading : DocState

    data class Failed(val message: String) : DocState

    /** 目录：正文里点开的目录链接落到这里，列出来后点哪个再进对应的阅读/播放页。 */
    data class Dir(val entries: List<DirEntry>, val path: String) : DocState

    data class Body(val text: String, val markdown: Boolean) : DocState

    /** 表格：守护解析好的表头 + 行；sheets 多于一张时页面给一行切换钮。 */
    data class Table(
        val header: List<String>,
        val rows: List<List<String>>,
        val sheets: List<String>,
        val sheet: String,
        val totalRows: Int?,
        val totalCols: Int,
        val droppedRows: Int,
        val droppedCols: Int,
    ) : DocState

    data class Pdf(
        val file: File,
        val pageCount: Int,
        val pageWidth: Int,
        val pageHeight: Int,
    ) : DocState

    /** Word：守护摊好的整页 HTML，只读；不放编辑态（写回 HTML 会毁掉 .docx 包）。 */
    data class Word(val html: String) : DocState
}

internal data class DocResult(val state: DocState, val cache: File? = null)

/** 目录里的一项：列出来给用户点，目录带尾斜杠进下一层。 */
internal data class DirEntry(
    val name: String,
    val path: String,
    val dir: Boolean,
    val sizeText: String,
    val mtime: String,
)

/** 文本/markdown 正文区：等宽、可选中、1.8 倍行距。 */
@Composable
private fun ReadingPane(
    body: DocState.Body,
    scroll: ScrollState,
    onLink: (String) -> Unit,
    modifier: Modifier,
) {
    when {
        body.markdown -> Column(
            modifier
                .clip(RoundedCornerShape(FathomRadius.row))
                .background(FathomColors.CardInner)
                // 正文溢出上下界都渐隐，卡片内部用卡片底色接住
                .fathomOverflowFade(scroll, color = FathomColors.CardInner)
                .verticalScroll(scroll)
                // 同编辑态：底部 32dp 留给手势条
                .padding(
                    start = FathomSpace.lg,
                    top = FathomSpace.lg,
                    end = FathomSpace.lg,
                    bottom = FathomSpace.huge,
                ),
        ) {
            MarkdownView(body.text, onLink = onLink)
        }
        else -> Box(
            modifier
                .clip(RoundedCornerShape(FathomRadius.row))
                .background(FathomColors.CardInner)
                .fathomOverflowFade(scroll, color = FathomColors.CardInner),
        ) {
            SelectionContainer {
                Text(
                    text = body.text,
                    style = readerTextStyle(),
                    color = FathomColors.FgSoft,
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        // 同编辑态：底部 32dp 留给手势条
                        .padding(
                            start = FathomSpace.lg,
                            top = FathomSpace.lg,
                            end = FathomSpace.lg,
                            bottom = FathomSpace.huge,
                        ),
                )
            }
        }
    }
}

/** 表格预览：守护解析好的表头 + 行交给 [SheetTable]，多工作表时上面给一行切换钮。 */
@Composable
private fun SheetPane(
    state: DocState.Table,
    onPickSheet: (String) -> Unit,
    modifier: Modifier,
) {
    Column(modifier) {
        if (state.sheets.size > 1) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = FathomSpace.pageEdge, end = FathomSpace.pageEdge, bottom = FathomSpace.md),
            ) {
                // 工作表名可能很长：整行横滑，不折行也不省略到认不出
                state.sheets.forEach { name ->
                    FathomChip(
                        text = name,
                        tone = if (name == state.sheet) FathomChipTone.Accent else FathomChipTone.Neutral,
                        padding = FathomChipPadding.Normal,
                        onClick = { onPickSheet(name) },
                        modifier = Modifier.padding(end = FathomSpace.sm),
                    )
                }
            }
        }
        SheetTable(
            header = state.header,
            rows = state.rows,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = FathomSpace.pageEdge),
        )
        // 规模与截断如实写出来：看的人得知道手上是不是全表
        val summary = buildString {
            if (state.totalRows != null) {
                // totalRows 含表头（第一行就是表头），数据行要减 1
                append("共 ${(state.totalRows - 1).coerceAtLeast(0)} 行 × ${state.totalCols} 列")
                if (state.droppedRows > 0) append("，仅显示前 ${state.rows.size} 行")
                if (state.droppedCols > 0) append("，仅显示前 ${state.header.size} 列")
            } else {
                // 文件太大只读了一段：真实总行数没数到底，不能报个数骗人
                append("已读 ${state.rows.size} 行 × ${state.header.size} 列，文件更大，后面还有内容未显示")
            }
        }
        Text(
            text = summary,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.Muted,
            modifier = Modifier.padding(
                start = FathomSpace.pageEdge,
                end = FathomSpace.pageEdge,
                top = FathomSpace.md,
                bottom = FathomSpace.xxl,
            ),
        )
    }
}

/** 编辑态：整张卡片就是输入框；进来不抢焦点、不定位光标，点哪儿才在哪儿插入。 */
@Composable
private fun EditorPane(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier,
) {
    Box(
        modifier
            .background(FathomColors.CardInner, RoundedCornerShape(FathomRadius.row))
            .verticalScroll(rememberScrollState())
            // 卡片贴到屏幕底：底部 32dp 留给手势条，最后一行不贴边
            .padding(
                start = FathomSpace.lg,
                top = FathomSpace.lg,
                end = FathomSpace.lg,
                bottom = FathomSpace.huge,
            ),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = readerTextStyle().copy(color = FathomColors.FgSoft),
            cursorBrush = SolidColor(FathomColors.Accent),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = "文件正文编辑" },
        )
    }
}

@Composable
private fun readerTextStyle() = MaterialTheme.typography.bodySmall.copy(
    fontFamily = FathomFonts.Mono,
    fontSize = FathomText.micro.sp,
    lineHeight = FathomText.micro.sp * 1.8f,
)

/** Word 排版页用的 WebView 壳：只读，JS 与文件/内容访问一律关。 */
@Composable
private fun WebPane(mime: String, data: String, modifier: Modifier) {
    val holder = remember { WebViewHolder() }
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(FathomColors.Bg.toArgb())
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                // 双指缩放走 WebView 原生手势；不放缩放按钮，也不拦手势
                settings.setSupportZoom(true)
                // 宽内容横向可滑：让页面自己的 viewport 生效，且不自动缩到屏宽
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = false
                isHorizontalScrollBarEnabled = true
                webViewClient = WebViewClient()
                holder.view = this
            }
        },
    )
    LaunchedEffect(data, mime) {
        holder.view?.loadDataWithBaseURL(null, data, mime, "utf-8", null)
    }
    DisposableEffect(Unit) {
        onDispose {
            holder.view?.let {
                runCatching { it.loadUrl("about:blank") }
                runCatching { it.destroy() }
            }
            holder.view = null
        }
    }
}

private class WebViewHolder { var view: WebView? = null }

/** 音频播放面板：进页 prepareAsync 后自动播，进度每 500ms 刷一次。 */
@Composable
private fun AudioPane(state: FathomFileOpenerState, modifier: Modifier) {
    val path = state.path
    val name = state.name
    val player = remember(path) { MediaPlayer() }
    var playing by remember(path) { mutableStateOf(false) }
    var duration by remember(path) { mutableIntStateOf(0) }
    var position by remember(path) { mutableIntStateOf(0) }
    var status by remember(path) { mutableStateOf("正在准备…") }
    var scrubbing by remember(path) { mutableStateOf(false) }
    // 失败后能重来一次：解码器报错时 MediaPlayer 已进错误态，同一实例 start 不回来
    var attempt by remember(path) { mutableIntStateOf(0) }
    val trouble = remember(status, playing, duration) {
        status.isNotBlank() && status != "正在准备…" && !playing && duration == 0
    }

    DisposableEffect(player) {
        onDispose {
            runCatching { player.reset() }
            runCatching { player.release() }
        }
    }

    LaunchedEffect(player, attempt) {
        status = "正在准备…"
        runCatching { player.reset() }
        // baseUrl 里可能含探活请求，必须离开主线程再取
        val base = withContext(Dispatchers.IO) { state.source.baseUrl() }
        if (base == null) {
            status = "未连接守护程序，无法播放"
            return@LaunchedEffect
        }
        runCatching {
            // MediaPlayer 自带 HTTP 客户端，发不了 X-Device-ID 头：设备标识改走 device_id 查询参数
            val url = "$base/api/v1/files/raw?path=" + URLEncoder.encode(path, "UTF-8") +
                "&device_id=" + URLEncoder.encode(state.source.deviceId, "UTF-8") +
                state.source.authToken.takeIf { it.isNotBlank() }?.let { "&token=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
            player.setDataSource(url)
            player.setOnPreparedListener { mp ->
                duration = mp.duration
                position = 0
                mp.start()
                playing = true
                status = ""
            }
            player.setOnCompletionListener { mp ->
                playing = false
                position = 0
                runCatching { mp.seekTo(0) }
            }
            player.setOnErrorListener { _, what, extra ->
                playing = false
                duration = 0
                // MediaPlayer 把「取不到文件」也报成解码器错误（what=1）；只有 what=100 才是真的解不了
                status = when {
                    what == MediaPlayer.MEDIA_ERROR_UNSUPPORTED || what == MediaPlayer.MEDIA_ERROR_MALFORMED ->
                        "这个音频解不了（格式不支持）"
                    extra == -1004 || extra == -110 ->
                        "文件取不到（可能已删除，或守护没连上）"
                    else -> "播放失败（错误 $what/$extra）"
                }
                true
            }
            player.prepareAsync()
        }.onFailure { status = "无法播放：${it.message}" }
    }

    LaunchedEffect(playing, scrubbing) {
        while (playing) {
            if (!scrubbing) {
                runCatching { position = player.currentPosition }
            }
            delay(500)
        }
    }

    Column(
        modifier.padding(
            start = FathomSpace.pageEdge,
            end = FathomSpace.pageEdge,
            bottom = FathomSpace.xxl,
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(FathomColors.CardInner, RoundedCornerShape(FathomRadius.row))
                .padding(
                    start = FathomSpace.lg,
                    end = FathomSpace.lg,
                    top = FathomSpace.lg,
                    bottom = FathomSpace.md,
                ),
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.FgSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = FathomSpace.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FathomIconButtonSlot(
                    contentDescription = if (playing) "暂停" else "播放",
                    onClick = {
                        // 失败态下 MediaPlayer 已进错误态，start 回不来：点播放等同重来一次
                        if (trouble) {
                            attempt++
                        } else {
                            runCatching {
                                if (player.isPlaying) {
                                    player.pause()
                                    playing = false
                                } else {
                                    player.start()
                                    playing = true
                                }
                            }
                        }
                    },
                    edge = 44.dp,
                    tint = FathomColors.Accent,
                ) { tint, _ ->
                    Text(
                        text = if (playing) "❚❚" else "▶",
                        style = MaterialTheme.typography.labelLarge,
                        color = tint,
                    )
                }
                Text(
                    text = if (status.isNotBlank()) status else "${fmtMs(position)} / ${fmtMs(duration)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                    color = FathomColors.Muted,
                    modifier = Modifier.padding(start = FathomSpace.lg),
                )
                if (trouble) {
                    FathomButton(
                        text = "重试",
                        onClick = { attempt++ },
                        tone = FathomButtonTone.Secondary,
                        size = FathomButtonSize.Small,
                        modifier = Modifier.padding(start = FathomSpace.md),
                    )
                }
            }
            FathomSlider(
                value = position.coerceIn(0, duration.coerceAtLeast(1)).toFloat(),
                onValueChange = { next ->
                    scrubbing = true
                    position = next.toInt()
                    runCatching { player.seekTo(position) }
                },
                onValueChangeFinished = { scrubbing = false },
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                modifier = Modifier.fillMaxWidth().padding(top = FathomSpace.sm),
            )
        }
    }
}

/** 从 Compose 的 Context 包装链里取宿主 Activity，用来切全屏方向与系统栏。 */
private fun Context.findHostActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * 视频预览：Media3 ExoPlayer 流式播 raw，覆盖 MP4/MOV/MKV/WebM/AVI/FLV/WMV/TS 等主流视频扩展名，
 * 具体解码取决于系统与 Media3 内置解码器；播放失败给出原因并可重试。
 * 进度条贴视频最底部，右下角是全屏切换（横屏并隐藏系统栏，退出恢复）。
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoPane(
    state: FathomFileOpenerState,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val path = state.path
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val exo = remember(path) {
        ExoPlayer.Builder(context)
            // 在线播放要边下边播：起播等 1.5 秒缓冲，播放中最多向前缓冲 30 秒
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(15_000, 30_000, 1_500, 3_000)
                    .build(),
            )
            .build()
    }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var playing by remember(path) { mutableStateOf(false) }
    var buffering by remember(path) { mutableStateOf(true) }
    var duration by remember(path) { mutableIntStateOf(0) }
    var position by remember(path) { mutableIntStateOf(0) }
    var buffered by remember(path) { mutableIntStateOf(0) }
    var scrubbing by remember(path) { mutableStateOf(false) }
    var attempt by remember(path) { mutableIntStateOf(0) }
    var fullscreen by remember(path) { mutableStateOf(false) }
    // 进全屏前记住宿主原本的方向，退出时按原方向恢复（原来竖屏就回竖屏）。
    val savedOrientation = remember(path) { mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) }

    DisposableEffect(exo) {
        onDispose { runCatching { exo.release() } }
    }

    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                playing = false
                buffering = false
                val reason = if (e.errorCodeName.startsWith("ERROR_CODE_IO")) {
                    "读取视频流失败，请检查与守护的连接"
                } else {
                    "系统或内置解码器不支持该格式"
                }
                error = "这个视频播放失败（${e.errorCodeName}）：$reason"
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> buffering = true
                    Player.STATE_READY -> {
                        buffering = false
                        error = null
                        val d = exo.duration
                        if (d > 0 && d <= Int.MAX_VALUE) duration = d.toInt()
                    }
                    Player.STATE_ENDED -> {
                        playing = false
                        buffering = false
                        if (duration > 0) {
                            position = duration
                            buffered = duration
                        }
                    }
                    Player.STATE_IDLE -> buffering = false
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        exo.addListener(listener)
        onDispose { exo.removeListener(listener) }
    }

    LaunchedEffect(exo, attempt, path) {
        error = null
        buffering = true
        position = 0
        buffered = 0
        duration = 0
        exo.stop()
        exo.clearMediaItems()
        val base = withContext(Dispatchers.IO) { state.source.baseUrl() }
        if (base == null) {
            error = "未连接守护程序，无法播放视频"
            return@LaunchedEffect
        }
        val url = "$base/api/v1/files/raw?path=" + URLEncoder.encode(path, "UTF-8") +
            "&device_id=" + URLEncoder.encode(state.source.deviceId, "UTF-8") +
            state.source.authToken.takeIf { it.isNotBlank() }?.let { "&token=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
        runCatching {
            exo.setMediaItem(MediaItem.fromUri(url))
            exo.prepare()
            exo.playWhenReady = true
        }.onFailure { error = "无法播放视频：${it.message ?: "未知错误"}" }
    }

    // 暂停/起播缓冲时也读缓冲位置，进度条上的已缓冲段才跟得上真实下载进度
    LaunchedEffect(exo, scrubbing) {
        while (true) {
            if (!scrubbing) {
                position = exo.currentPosition.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                buffered = exo.bufferedPosition.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                val d = exo.duration
                if (d > 0 && d <= Int.MAX_VALUE) duration = d.toInt()
            }
            delay(300)
        }
    }

    fun restoreWindow() {
        val restore = savedOrientation.intValue
        if (restore != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            activity?.requestedOrientation = restore
        }
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.show(WindowInsetsCompat.Type.systemBars())
    }

    DisposableEffect(fullscreen) {
        if (fullscreen) {
            val window = activity?.window
            val original = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            savedOrientation.intValue = if (original != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                original
            } else if (activity?.resources?.configuration?.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
            controller?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (fullscreen) restoreWindow()
        }
    }

    // 直接全屏播放：竖屏时整页黑底铺满，点全屏切横屏并隐藏系统栏，退出恢复原方向。
    val exitFullscreen: () -> Unit = {
        if (fullscreen) {
            restoreWindow()
            fullscreen = false
        }
    }
    val toggleFullscreen: () -> Unit = {
        if (fullscreen) exitFullscreen() else fullscreen = true
    }

    val togglePlay: () -> Unit = {
        if (error != null) {
            attempt++
        } else if (exo.isPlaying) {
            exo.pause()
        } else {
            if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0)
            exo.play()
        }
    }
    val scrub: (Float) -> Unit = { next ->
        scrubbing = true
        position = next.toInt()
        runCatching { exo.seekTo(position.toLong()) }
    }

    Box(modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
        VideoStage(
            title = state.name,
            exo = exo,
            error = error,
            playing = playing,
            buffering = buffering,
            position = position,
            duration = duration,
            buffered = buffered,
            scrubbing = scrubbing,
            onTogglePlay = togglePlay,
            onScrub = scrub,
            onScrubFinished = { scrubbing = false },
            onRetry = { attempt++ },
            fullscreen = fullscreen,
            onToggleFullscreen = toggleFullscreen,
            onBack = onBack,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoStage(
    title: String,
    exo: ExoPlayer,
    error: String?,
    playing: Boolean,
    buffering: Boolean,
    position: Int,
    duration: Int,
    buffered: Int,
    scrubbing: Boolean,
    onTogglePlay: () -> Unit,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onRetry: () -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier,
) {
    val ink = androidx.compose.ui.graphics.Color.White
    val shade = androidx.compose.ui.graphics.Color.Black
    val message = error
    var controlsVisible by remember(exo) { mutableStateOf(true) }
    // 每次操作都刷新这个计数，自动隐藏的延时会重新计时，不会在拖进度条中途把控制层收走
    var interactionTick by remember(exo) { mutableIntStateOf(0) }
    val chromeVisible = message != null || controlsVisible
    val safeDuration = duration.coerceAtLeast(1)

    LaunchedEffect(chromeVisible, playing, scrubbing, interactionTick, message) {
        if (chromeVisible && playing && !scrubbing && message == null) {
            delay(3500)
            controlsVisible = false
        }
    }
    LaunchedEffect(playing) {
        if (!playing) controlsVisible = true
    }

    Box(modifier.background(shade)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setShutterBackgroundColor(Color.BLACK)
                    keepScreenOn = true
                    player = exo
                }
            },
            update = { view -> if (view.player !== exo) view.player = exo },
            modifier = Modifier.fillMaxSize(),
        )
        // 点画面切换控制层显隐；出错时控制层常驻，点空白不再把返回钮也藏掉
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(exo, message) {
                    detectTapGestures(
                        onTap = {
                            if (message == null) {
                                controlsVisible = !controlsVisible
                                interactionTick++
                            }
                        },
                    )
                },
        )

        if (message != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(shade.copy(alpha = 0.78f))
                    .padding(horizontal = FathomSpace.xxxl),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(FathomRadius.card))
                        .background(ink.copy(alpha = 0.08f))
                        .border(1.dp, ink.copy(alpha = 0.12f), RoundedCornerShape(FathomRadius.card))
                        .padding(horizontal = FathomSpace.xxl, vertical = FathomSpace.xxl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PlayerAlertBadge(Modifier.size(48.dp))
                    Text(
                        text = "播放失败",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = ink,
                        modifier = Modifier.padding(top = FathomSpace.md),
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = ink.copy(alpha = 0.70f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = FathomSpace.xs),
                    )
                    FathomIconButtonSlot(
                        contentDescription = "重试",
                        onClick = onRetry,
                        modifier = Modifier.padding(top = FathomSpace.lg).width(88.dp),
                        edge = 40.dp,
                        shape = FathomButtonShape.Pill,
                        background = ink,
                        tint = shade,
                        glass = false,
                    ) { tint, _ ->
                        Text(
                            text = "重试",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = tint,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(FathomDuration.fade)),
            exit = fadeOut(tween(FathomDuration.fade)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                shade.copy(alpha = 0.78f),
                                shade.copy(alpha = 0.30f),
                                shade.copy(alpha = 0f),
                            ),
                        ),
                    )
                    .statusBarsPadding()
                    .padding(start = FathomSpace.md, end = FathomSpace.xl, top = FathomSpace.sm, bottom = FathomSpace.xxl),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                onBack?.let { back ->
                    FathomIconButtonSlot(
                        contentDescription = "返回",
                        onClick = {
                            interactionTick++
                            back()
                        },
                        edge = 42.dp,
                        shape = FathomButtonShape.Circle,
                        background = shade.copy(alpha = 0.38f),
                        tint = ink,
                        glass = false,
                    ) { tint, _ ->
                        PlayerBackGlyph(tint, Modifier.size(20.dp))
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = if (onBack != null) FathomSpace.md else FathomSpace.xs),
                )
            }
        }

        AnimatedVisibility(
            visible = message == null && buffering,
            enter = fadeIn(tween(FathomDuration.fade)),
            exit = fadeOut(tween(FathomDuration.fade)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            FathomBarIndeterminate(
                modifier = Modifier.width(120.dp),
                color = ink,
                trackColor = ink.copy(alpha = 0.22f),
                thickness = 3.dp,
            )
        }

        AnimatedVisibility(
            visible = message == null && controlsVisible && !playing && !buffering,
            enter = fadeIn(tween(FathomDuration.fade)) + scaleIn(
                initialScale = 0.88f,
                animationSpec = tween(FathomDuration.fade),
            ),
            exit = fadeOut(tween(FathomDuration.fade)) + scaleOut(
                targetScale = 0.88f,
                animationSpec = tween(FathomDuration.fade),
            ),
            modifier = Modifier.align(Alignment.Center),
        ) {
            FathomIconButtonSlot(
                contentDescription = "播放",
                onClick = {
                    interactionTick++
                    onTogglePlay()
                },
                edge = 72.dp,
                shape = FathomButtonShape.Circle,
                background = ink.copy(alpha = 0.92f),
                tint = shade,
                glass = false,
            ) { tint, _ ->
                Icon(
                    painter = painterResource(R.drawable.ic_play),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(30.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = message == null && controlsVisible,
            enter = fadeIn(tween(FathomDuration.fade)),
            exit = fadeOut(tween(FathomDuration.fade)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                shade.copy(alpha = 0f),
                                shade.copy(alpha = 0.48f),
                                shade.copy(alpha = 0.92f),
                            ),
                        ),
                    )
                    .navigationBarsPadding()
                    .padding(top = FathomSpace.huge),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = FathomSpace.xl, end = FathomSpace.xl, bottom = FathomSpace.md),
                ) {
                    PlayerProgressBar(
                        value = position.coerceIn(0, safeDuration).toFloat(),
                        buffered = buffered.coerceIn(0, safeDuration).toFloat(),
                        valueRange = 0f..safeDuration.toFloat(),
                        scrubbing = scrubbing,
                        onValueChange = { next ->
                            interactionTick++
                            onScrub(next)
                        },
                        onValueChangeFinished = {
                            interactionTick++
                            onScrubFinished()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = FathomSpace.xxs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        interactionTick++
                                        onTogglePlay()
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                                contentDescription = if (playing) "暂停" else "播放",
                                tint = ink,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                        Text(
                            text = fmtMs(position.coerceIn(0, safeDuration)),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFamily = FathomFonts.Mono,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = ink,
                            maxLines = 1,
                            modifier = Modifier.padding(start = FathomSpace.md),
                        )
                        Text(
                            text = " / ${fmtMs(duration.coerceAtLeast(0))}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FathomFonts.Mono),
                            color = ink.copy(alpha = 0.58f),
                            maxLines = 1,
                        )
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier
                                .size(48.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        interactionTick++
                                        onToggleFullscreen()
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (fullscreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen,
                                ),
                                contentDescription = if (fullscreen) "退出全屏" else "全屏",
                                tint = ink,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerBackGlyph(tint: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 2.dp.toPx()
        val midY = size.height * 0.5f
        val chevronX = size.width * 0.36f
        val tipX = size.width * 0.14f
        drawLine(
            color = tint,
            start = Offset(chevronX, size.height * 0.18f),
            end = Offset(tipX, midY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(tipX, midY),
            end = Offset(chevronX, size.height * 0.82f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(tipX, midY),
            end = Offset(size.width * 0.84f, midY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun PlayerAlertBadge(modifier: Modifier = Modifier) {
    val ink = androidx.compose.ui.graphics.Color.White
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        drawCircle(color = ink.copy(alpha = 0.14f), radius = size.minDimension / 2f, center = Offset(cx, cy))
        val stroke = 2.dp.toPx()
        drawLine(
            color = ink,
            start = Offset(cx, size.height * 0.28f),
            end = Offset(cx, size.height * 0.56f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawCircle(color = ink, radius = stroke * 0.62f, center = Offset(cx, size.height * 0.72f))
    }
}

/** 视频进度条：细轨 + 缓冲段 + 白色进度/拖点；两端留出拖点半径，点按或横拖都能定位。 */
@Composable
private fun PlayerProgressBar(
    value: Float,
    buffered: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    scrubbing: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val thumbPad = 7.dp
    fun valueAt(x: Float, width: Int, pad: Float): Float {
        val trackWidth = (width - pad * 2).coerceAtLeast(1f)
        val fraction = ((x - pad) / trackWidth).coerceIn(0f, 1f)
        return valueRange.start + fraction * span
    }
    Canvas(
        modifier = modifier
            .height(34.dp)
            .pointerInput(span, valueRange) {
                val pad = thumbPad.toPx()
                detectTapGestures { offset ->
                    onValueChange(valueAt(offset.x, size.width, pad))
                    onValueChangeFinished()
                }
            }
            .pointerInput(span, valueRange) {
                val pad = thumbPad.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { offset -> onValueChange(valueAt(offset.x, size.width, pad)) },
                    onDragEnd = { onValueChangeFinished() },
                    onDragCancel = { onValueChangeFinished() },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        onValueChange(valueAt(change.position.x, size.width, pad))
                    },
                )
            },
    ) {
        val ink = androidx.compose.ui.graphics.Color.White
        val pad = thumbPad.toPx()
        val cy = size.height / 2f
        val trackWidth = (size.width - pad * 2).coerceAtLeast(1f)
        val trackH = (if (scrubbing) 5.dp else 4.dp).toPx()
        val radius = CornerRadius(trackH / 2f, trackH / 2f)
        val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
        val bufferedFraction = ((buffered - valueRange.start) / span).coerceIn(0f, 1f)
        drawRoundRect(
            color = ink.copy(alpha = 0.22f),
            topLeft = Offset(pad, cy - trackH / 2f),
            size = Size(trackWidth, trackH),
            cornerRadius = radius,
        )
        if (bufferedFraction > 0f) {
            drawRoundRect(
                color = ink.copy(alpha = 0.36f),
                topLeft = Offset(pad, cy - trackH / 2f),
                size = Size(trackWidth * bufferedFraction, trackH),
                cornerRadius = radius,
            )
        }
        if (fraction > 0f) {
            drawRoundRect(
                color = ink,
                topLeft = Offset(pad, cy - trackH / 2f),
                size = Size(trackWidth * fraction, trackH),
                cornerRadius = radius,
            )
        }
        val thumbX = pad + trackWidth * fraction
        drawCircle(
            color = ink.copy(alpha = if (scrubbing) 0.26f else 0.18f),
            radius = (if (scrubbing) 11.dp else 9.dp).toPx(),
            center = Offset(thumbX, cy),
        )
        drawCircle(
            color = ink,
            radius = (if (scrubbing) 7.dp else 5.5.dp).toPx(),
            center = Offset(thumbX, cy),
        )
    }
}

/**
 * 图片预览：raw 落 cache 再采样解码，退场删文件＋回收位图。
 *
 * SVG 也走这一条：[svg] = true 时字节来自 /api/v1/files/preview——守护侧已把矢量图
 * 截成 PNG。端上只有「图片预览」一套看图逻辑（见 [ZoomableImage]），不再为 SVG 单开
 * 一条 WebView 腿：那套原生手势缩小后不居中，还会跟外层翻页抢手势。
 */
@Composable
internal fun ImagePane(state: FathomFileOpenerState, modifier: Modifier, svg: Boolean = false) {
    val path = state.path
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(null) }
    var cacheFile by remember(path) { mutableStateOf<File?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }

    LaunchedEffect(path, svg) {
        runCatchingCancellable {
            withContext(Dispatchers.IO) {
                val suffix = if (svg) "png" else path.substringAfterLast('.', "").lowercase()
                val file = state.downloadRawImage(path, suffix, preview = svg)
                file to decodePreviewBitmap(file)
            }
        }.onSuccess { pair ->
            val file = pair.first
            val decoded = pair.second
            cacheFile = file
            if (decoded == null) {
                error = "无法解码这张图片（文件损坏，或这台设备的系统解码器不支持该格式）"
            } else {
                bitmap = decoded
            }
        }.onFailure {
            error = "图片加载失败：${it.message ?: "未知错误"}"
        }
    }

    DisposableEffect(path) {
        onDispose {
            cacheFile?.let { runCatching { it.delete() } }
            bitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    when {
        error != null -> FailureHint(error!!, modifier)
        bitmap == null -> LoadingBlock("正在加载图片…")
        else -> ZoomableImage(bitmap = bitmap!!, modifier = modifier)
    }
}

/**
 * XML 预览：根标签是 `<vector>` 的安卓矢量图自己解析、自己画（见 VectorXml.kt），
 * 其余 XML（布局、清单、配置）照文本读，不为它们单开一条腿。
 */
@Composable
private fun XmlPane(state: FathomFileOpenerState, scroll: ScrollState, modifier: Modifier) {
    val path = state.path
    var doc by remember(path) { mutableStateOf<DocState>(DocState.Loading) }
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(null) }
    var reason by remember(path) { mutableStateOf<String?>(null) }

    LaunchedEffect(path) {
        val result = state.loadDocument(path)
        doc = result.state
        val body = result.state as? DocState.Body
        if (body == null) return@LaunchedEffect
        when (val parsed = withContext(Dispatchers.Default) { parseVectorXml(body.text) }) {
            is VectorParse.Ok -> {
                reason = null
                bitmap = withContext(Dispatchers.Default) { renderVectorBitmap(parsed.spec, VECTOR_PREVIEW_PX) }
            }
            is VectorParse.Failed -> {
                bitmap = null
                reason = parsed.reason
            }
            VectorParse.NotVector -> {
                bitmap = null
                reason = null
            }
        }
    }

    DisposableEffect(path) {
        onDispose { bitmap?.let { if (!it.isRecycled) it.recycle() } }
    }

    when (val current = doc) {
        is DocState.Loading -> LoadingBlock("正在读取文件…")
        is DocState.Failed -> FailureHint(current.message, modifier)
        else -> {
            val image = bitmap
            if (image != null) {
                ZoomableImage(bitmap = image, modifier = modifier)
            } else if (current is DocState.Body) {
                // 是矢量图但没画出来：把原因摆在正文上面，别让人以为「本来就该是文本」
                Column(modifier) {
                    reason?.let { hint ->
                        Text(
                            text = "矢量图没画出来：$hint",
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.Muted,
                            modifier = Modifier.padding(
                                horizontal = FathomSpace.pageEdge,
                                vertical = FathomSpace.sm,
                            ),
                        )
                    }
                    ReadingPane(
                        body = current,
                        scroll = scroll,
                        onLink = { url -> state.goLink(url, current.text) },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            } else {
                FailureHint("这个 XML 读不出来", modifier)
            }
        }
    }
}

/** 缩放边界：可略缩、可放大 12 倍，拖拽只要求图心不出屏。 */
@Composable
private fun ZoomableImage(bitmap: Bitmap, modifier: Modifier) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    var scale by remember(bitmap) { mutableStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    var flingJob by remember(bitmap) { mutableStateOf<Job?>(null) }

    fun clamp(next: Offset, zoom: Float): Offset {
        val maxX = (box.width * (zoom - 1f) / 2f).coerceAtLeast(0f)
        val maxY = (box.height * (zoom - 1f) / 2f).coerceAtLeast(0f)
        return Offset(next.x.coerceIn(-maxX, maxX), next.y.coerceIn(-maxY, maxY))
    }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val next = (scale * zoomChange).coerceIn(0.5f, 12f)
        scale = next
        offset = clamp(offset + panChange, next)
    }

    // 松手后按速度继续滑一段：手指停了画面不该立刻钉住；撞到边就停
    fun startFling(velocity: Offset) {
        flingJob?.cancel()
        if (velocity.getDistance() < FLING_MIN_SPEED) return
        flingJob = scope.launch {
            var v = velocity
            var last = 0L
            while (v.getDistance() > FLING_MIN_SPEED) {
                val now = withFrameNanos { it }
                val dt = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                val next = clamp(offset + v * dt, scale)
                if (next == offset) break
                offset = next
                v *= kotlin.math.exp(-FLING_FRICTION * dt)
            }
        }
    }

    Box(
        modifier
            .clipToBounds()
            .onSizeChanged { box = it }
            .pointerInput(bitmap) {
                // 只看不碰：走 Initial 通道旁观手指速度，捏合/拖拽照旧交给 transformable
                awaitPointerEventScope {
                    val samples = ArrayList<Pair<Long, Offset>>()
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val changes = event.changes
                        if (changes.any { it.pressed }) {
                            flingJob?.cancel()
                            val centroid = changes.fold(Offset.Zero) { acc, c -> acc + c.position } /
                                changes.size.toFloat()
                            val now = changes.first().uptimeMillis
                            if (samples.isNotEmpty() && now - samples.last().first > 100L) samples.clear()
                            samples.add(now to centroid)
                            if (samples.size > 16) samples.removeAt(0)
                        } else if (samples.isNotEmpty()) {
                            val velocity = estimateFlingVelocity(samples)
                            samples.clear()
                            startFling(velocity)
                        }
                    }
                }
            }
            .pointerInput(bitmap) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                            offset = clamp(offset, 2.5f)
                        }
                    },
                )
            }
            .transformable(state = transformState),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = image,
            contentDescription = "图片预览（可捏合缩放，双击放大）",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )
    }
}

/** PDF：每页独立 renderer＋fd，目标宽上限 1080 防大屏扫描件吃内存。 */
@Composable
private fun PdfPane(state: DocState.Pdf, modifier: Modifier) {
    AndroidView(
        modifier = modifier.background(FathomColors.Bg),
        factory = { ctx ->
            PdfPageView(ctx).apply {
                setSource(
                    PdfPageView.PageSource { index, targetWidth, callback ->
                        var descriptor: ParcelFileDescriptor? = null
                        var renderer: PdfRenderer? = null
                        var page: PdfRenderer.Page? = null
                        try {
                            descriptor = ParcelFileDescriptor.open(state.file, ParcelFileDescriptor.MODE_READ_ONLY)
                            renderer = PdfRenderer(descriptor)
                            page = renderer.openPage(index)
                            val target = targetWidth.coerceAtMost(1080).coerceAtLeast(360)
                            val zoom = target.toFloat() / page.width
                            val width = (page.width * zoom).toInt().coerceAtLeast(1)
                            val height = (page.height * zoom).toInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            callback(bmp)
                        } catch (_: Exception) {
                            callback(null)
                        } finally {
                            runCatching { page?.close() }
                            runCatching { renderer?.close() }
                            runCatching { descriptor?.close() }
                        }
                    },
                    state.pageCount,
                    state.pageWidth,
                    state.pageHeight,
                )
            }
        },
    )
}

@Composable
private fun FailureHint(message: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Red,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = FathomSpace.pageEdge),
        )
    }
}

/** 目录清单：一行一项，点一下进对应文件（音频直接播、图片直接看、文本进阅读）。 */
@Composable
private fun DirPane(state: DocState.Dir, onOpen: (DirEntry) -> Unit, modifier: Modifier) {
    if (state.entries.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                text = "这个目录是空的",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        }
        return
    }
    FathomSubPageList(modifier = modifier) {
        items(state.entries, key = { it.path }) { entry ->
            FathomListCard(
                title = entry.name + if (entry.dir) "/" else "",
                subtitle = when {
                    entry.dir -> "目录"
                    entry.mtime.isNotBlank() -> "${entry.sizeText} · ${entry.mtime}"
                    else -> entry.sizeText
                },
                onClick = { onOpen(entry) },
            )
        }
    }
}

// ---- 数据面：raw 与内容接口 ----

private fun rawErrorMessage(conn: HttpURLConnection, code: Int): String = try {
    JSONObject(conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "")
        .optString("message", "HTTP $code")
} catch (_: Exception) {
    "HTTP $code"
}

/** 两条腿解码：BitmapFactory 按 2048px 上限采样；认不出的格式（heic/heif/avif/tif/tiff）走 ImageDecoder（API 28+）。 */
private fun decodePreviewBitmap(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= PREVIEW_MAX_PX ||
            bounds.outHeight / (sample * 2) >= PREVIEW_MAX_PX
        ) {
            sample *= 2
        }
        BitmapFactory.decodeFile(
            file.path,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )?.let { return it }
    }
    if (Build.VERSION.SDK_INT < 28) return null
    return try {
        ImageDecoder.decodeBitmap(
            ImageDecoder.createSource(file),
            object : ImageDecoder.OnHeaderDecodedListener {
                override fun onHeaderDecoded(
                    decoder: ImageDecoder,
                    info: ImageDecoder.ImageInfo,
                    source: ImageDecoder.Source,
                ) {
                    val width = info.size.width
                    val height = info.size.height
                    val zoom = minOf(1f, PREVIEW_MAX_PX.toFloat() / maxOf(width, height).toFloat())
                    decoder.setTargetSize(
                        (width * zoom).toInt().coerceAtLeast(1),
                        (height * zoom).toInt().coerceAtLeast(1),
                    )
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_DEFAULT)
                }
            },
        )
    } catch (_: Exception) {
        null
    }
}

/** PDF 落盘 + 量页数/首页尺寸；任一步失败都把副本删掉，不留 preview-*.pdf。 */
private fun measurePdf(context: Context, bytes: ByteArray): DocState.Pdf? {
    val file = File(context.cacheDir, "preview-${System.currentTimeMillis()}.pdf")
    return try {
        file.writeBytes(bytes)
        measurePdfFile(context, file)
    } catch (_: Exception) {
        runCatching { file.delete() }
        null
    }
}

/** 已经落在本地的 PDF：只量页数/首页尺寸，文件交给 PdfPane 缓存，失败由调用方删。 */
private fun measurePdfFile(context: Context, file: File): DocState.Pdf? {
    var descriptor: ParcelFileDescriptor? = null
    var renderer: PdfRenderer? = null
    return try {
        descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        renderer = PdfRenderer(descriptor)
        val count = renderer.pageCount
        val first = renderer.openPage(0)
        val width = first.width
        val height = first.height
        first.close()
        DocState.Pdf(file, count, width, height)
    } catch (_: Exception) {
        runCatching { file.delete() }
        null
    } finally {
        runCatching { renderer?.close() }
        runCatching { descriptor?.close() }
    }
}

private fun fmtMs(ms: Int): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return if (total >= 3600) {
        "%d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
    } else {
        "%d:%02d".format(total / 60, total % 60)
    }
}

private val VIDEO_EXTS = setOf(
    "mp4", "m4v", "mov", "mkv", "webm", "avi", "flv", "f4v", "wmv", "asf",
    "mpg", "mpeg", "mpe", "vob", "ogv", "3gp", "3g2", "m2ts", "mts",
    "rm", "rmvb", "divx", "xvid", "mj2", "mjp2",
)
private val AUDIO_EXTS = setOf("mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "amr", "wma")
private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "bmp", "gif", "webp", "ico", "heic", "heif", "avif", "tif", "tiff")
private val SVG_EXTS = setOf("svg")
private val MODEL_EXTS = setOf("stl", "obj", "ply", "3mf", "glb", "gltf")
private val XML_EXTS = setOf("xml")
/**
 * 松手速度：取离松手 120ms 内最早的采样与最后一个采样算；
 * 停手再抬起不算甩动（窗口里只剩最后一个采样）。
 */
private fun estimateFlingVelocity(samples: List<Pair<Long, Offset>>): Offset {
    if (samples.size < 2) return Offset.Zero
    val last = samples.last()
    val first = samples.firstOrNull { last.first - it.first <= 120L } ?: return Offset.Zero
    if (first === last) return Offset.Zero
    val dt = (last.first - first.first) / 1000f
    if (dt <= 0f) return Offset.Zero
    return (last.second - first.second) / dt
}

private const val PREVIEW_MAX_PX = 2048
// 惯性：低于这个速度就不再滑；衰减系数越小滑得越远
private const val FLING_MIN_SPEED = 150f
private const val FLING_FRICTION = 2.2f
private const val VECTOR_PREVIEW_PX = 1024
