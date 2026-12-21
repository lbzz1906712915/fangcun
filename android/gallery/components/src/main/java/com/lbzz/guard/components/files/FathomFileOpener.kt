package com.lbzz.guard.components.files

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.webkit.MimeTypeMap
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipPadding
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomListCard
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
 * - 文本：等宽正文可选中，可进编辑态写回；markdown 按 Markdown 渲染；HTML 走 WebView；
 * - Word（.docx）：守护把正文摊成 HTML，只读，不给编辑钮；
 * - 表格（.xlsx 等）：守护解析好的表头 + 行，多工作表给一行切换钮；
 * - PDF：接口回 base64，落 cacheDir 后分页渲染（要打印就走分享面板里的系统打印项）；
 * - 音频：MediaPlayer 流式播 raw，prepared 即自动播，退场 release；
 * - 图片 / SVG：raw（SVG 走守护侧预览位图）落 cache 后采样解码，捏合/双击/拖拽缩放；
 * - XML：根标签是 `<vector>` 的自己解析自己画，其余照文本读；
 * - 目录：正文里的目录链接落这里，列出来点哪个进哪个。
 *
 * 页头与外壳见 FathomFileScreen：这里只画内容区，页头动作通过 [FathomFileOpenerState] 的
 * canEdit / canShare 与 toggleEdit / share 摆出来，格式逻辑只有这一份。
 */
@Composable
fun FathomFileOpener(state: FathomFileOpenerState, modifier: Modifier = Modifier) {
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
                        onOpen = { entry -> state.goPath(entry.path + if (entry.dir) "/" else "") },
                        modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                    )
                    else -> FailureHint("这个目录读不出来")
                }
                ReaderMode.Audio -> AudioPane(
                    state = state,
                    modifier = Modifier.fillMaxSize().padding(top = FathomSpace.md),
                )
                ReaderMode.Image -> ImagePane(state = state, modifier = Modifier.fillMaxSize())
                // SVG 走守护侧预览位图，端上同一条「图片预览」腿（见 ImagePane）
                ReaderMode.Svg -> ImagePane(state = state, modifier = Modifier.fillMaxSize(), svg = true)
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
                        javaScript = false,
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
                        onOpen = { entry -> state.goPath(entry.path + if (entry.dir) "/" else "") },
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
    internal val path: String,
    private val context: Context,
    private val scope: CoroutineScope,
    internal val notice: FathomNoticeState,
) {
    internal lateinit var source: FathomFileSource
    internal var openPath: ((String) -> Unit)? = null
    internal var openLink: ((String, String) -> Unit)? = null

    /** 页头标题：文件名，目录取最后一级。 */
    val name: String = path.trimEnd('/').substringAfterLast('/').ifBlank { path }

    private val ext: String = name.substringAfterLast('.', "").lowercase()

    internal val mode: ReaderMode = when {
        // 目录（正文里的目录链接都带尾斜杠）：列文件，点一个再进对应的阅读/播放页
        path.endsWith("/") -> ReaderMode.Directory
        ext in AUDIO_EXTS -> ReaderMode.Audio
        ext in IMAGE_EXTS -> ReaderMode.Image
        ext in SVG_EXTS -> ReaderMode.Svg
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

    /** 正文可编辑（文本 / HTML / markdown）：页头可以摆编辑钮。 */
    val canEdit: Boolean get() = mode == ReaderMode.Document && doc is DocState.Body

    /** 能分享（文档、图片、SVG）：页头可以摆分享钮。 */
    val canShare: Boolean get() =
        mode == ReaderMode.Document || mode == ReaderMode.Image || mode == ReaderMode.Svg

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
                runCatching {
                    source.post(
                        "/api/v1/files/write",
                        JSONObject().put("path", path).put("content", draft.text),
                    )
                }
            }
            saving = false
            saved.onSuccess {
                doc = DocState.Body(draft.text, body.html, body.markdown)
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
            val result = withContext(Dispatchers.IO) { runCatching { downloadRawForShare() } }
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
            runCatching { source.json(query) }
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

    /** 文本 / 表格 / HTML / Word / PDF 走内容接口；音频、图片、SVG 不走它（按扩展名提前分流）。 */
    internal suspend fun loadDocument(target: String, sheetName: String? = null): DocResult {
        val query = "/api/v1/files/content?path=" + URLEncoder.encode(target, "UTF-8") +
            if (sheetName.isNullOrBlank()) "" else "&sheet=" + URLEncoder.encode(sheetName, "UTF-8")
        val root = withContext(Dispatchers.IO) {
            runCatching { source.json(query) }
        }.getOrElse { return DocResult(DocState.Failed("读取失败：${it.message ?: "未知错误"}")) }

        if (!root.optBoolean("ok")) {
            // 目录被当成文件读：正文里老写法可能没带尾斜杠，落回目录清单而不是一句「这是一个目录」
            if (root.optString("error") == "not-a-file") return loadDirectory(target.trimEnd('/') + "/")
            return DocResult(DocState.Failed(root.optString("message").ifBlank { "读取失败" }))
        }
        return when (root.optString("kind")) {
            "pdf" -> {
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
            "text", "html" -> DocResult(
                DocState.Body(
                    text = root.optString("text"),
                    html = root.optString("kind") == "html",
                    markdown = root.optBoolean("markdown"),
                ),
            )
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

internal enum class ReaderMode { Document, Directory, Audio, Image, Svg, Xml }

internal sealed interface DocState {
    data object Loading : DocState

    data class Failed(val message: String) : DocState

    /** 目录：正文里点开的目录链接落到这里，列出来后点哪个再进对应的阅读/播放页。 */
    data class Dir(val entries: List<DirEntry>, val path: String) : DocState

    data class Body(val text: String, val html: Boolean, val markdown: Boolean) : DocState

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

/** 文本/网页正文区：等宽、可选中、1.8 倍行距。 */
@Composable
private fun ReadingPane(
    body: DocState.Body,
    scroll: ScrollState,
    onLink: (String) -> Unit,
    modifier: Modifier,
) {
    when {
        body.html -> WebPane(
            mime = "text/html",
            data = body.text,
            javaScript = true,
            modifier = modifier,
        )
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

/** HTML 用的 WebView 壳：JS 按用途开关，文件/内容访问一律关。 */
@Composable
private fun WebPane(mime: String, data: String, javaScript: Boolean, modifier: Modifier) {
    val holder = remember { WebViewHolder() }
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(FathomColors.Bg.toArgb())
                settings.javaScriptEnabled = javaScript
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
                "&device_id=" + URLEncoder.encode(state.source.deviceId, "UTF-8")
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

/**
 * 图片预览：raw 落 cache 再采样解码，退场删文件＋回收位图。
 *
 * SVG 也走这一条：[svg] = true 时字节来自 /api/v1/files/preview——守护侧已把矢量图
 * 截成 PNG。端上只有「图片预览」一套看图逻辑（见 [ZoomableImage]），不再为 SVG 单开
 * 一条 WebView 腿：那套原生手势缩小后不居中，还会跟外层翻页抢手势。
 */
@Composable
private fun ImagePane(state: FathomFileOpenerState, modifier: Modifier, svg: Boolean = false) {
    val path = state.path
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(null) }
    var cacheFile by remember(path) { mutableStateOf<File?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }

    LaunchedEffect(path, svg) {
        runCatching {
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
    Column(modifier.verticalScroll(rememberScrollState())) {
        state.entries.forEach { entry ->
            FathomListCard(
                title = entry.name + if (entry.dir) "/" else "",
                subtitle = when {
                    entry.dir -> "目录"
                    entry.mtime.isNotBlank() -> "${entry.sizeText} · ${entry.mtime}"
                    else -> entry.sizeText
                },
                onClick = { onOpen(entry) },
                modifier = Modifier.padding(bottom = FathomSpace.sm),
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
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(descriptor)
            val count = renderer.pageCount
            val first = renderer.openPage(0)
            val width = first.width
            val height = first.height
            first.close()
            DocState.Pdf(file, count, width, height)
        } finally {
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
        }
    } catch (_: Exception) {
        runCatching { file.delete() }
        null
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

private val AUDIO_EXTS = setOf("mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "amr", "wma")
private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "bmp", "gif", "webp", "ico", "heic", "heif", "avif", "tif", "tiff")
private val SVG_EXTS = setOf("svg")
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
