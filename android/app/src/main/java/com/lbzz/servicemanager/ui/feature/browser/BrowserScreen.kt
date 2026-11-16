package com.lbzz.servicemanager.ui.feature.browser

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.LoadingHint
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.findActivity
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLEncoder

/**
 * 内置浏览器（原 openBrowserPage）。
 *
 * 口径照旧（2026-11-13 用户定）：单标签、暗色优先、首页=书签、退出即清历史、下载交电脑。
 * 界面这层是 Compose：页头/地址栏/书签卡自己画，网页本体用 [AndroidView] 挂真 WebView
 * （网页逻辑一行不改：UA 伪装、新窗口弹层、表单提交抓账号、cookie/localStorage 跨设备同步、
 * 暗色注入、证书错误放行、下载交电脑）。
 *
 * 返回分两层：网页里返回先回书签首页（清历史、清表单、推一次登录态），书签首页再返回才退子页面。
 */
@Composable
fun BrowserScreen(
    onBack: () -> Unit,
    startUrl: String? = null,
    /**
     * 这次是从别的 App 点链接进来的（方寸被设为系统默认浏览器）。
     * 只影响返回：网页里按返回＝退回原 App，不把用户按在自己的书签首页上。
     */
    external: Boolean = false,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    // 书签首页数据
    var bookmarks by remember { mutableStateOf<List<BrowserBookmark>>(emptyList()) }
    var bookmarksLoading by remember { mutableStateOf(true) }
    var bookmarksError by remember { mutableStateOf<String?>(null) }

    // 地址栏与当前页
    var address by remember { mutableStateOf(TextFieldValue("")) }
    var addressFocused by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("") }
    var showingWeb by remember { mutableStateOf(false) }
    // 网页是否已经画出第一帧：没画出来之前盖一层「正在打开」，别让纯黑底充数
    var pageVisible by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    // 一次性提示（旧版是 Toast）
    var notice by remember { mutableStateOf<String?>(null) }

    // 弹层：书签编辑/删除、表单密码确认、新窗口
    var editing by remember { mutableStateOf<BrowserBookmark?>(null) }
    var deleting by remember { mutableStateOf<BrowserBookmark?>(null) }
    var loginFound by remember { mutableStateOf<BrowserLogin?>(null) }
    var popupWeb by remember { mutableStateOf<WebView?>(null) }

    val session = remember { BrowserSession(context) }

    suspend fun loadBookmarks() {
        bookmarksError = null
        runCatching {
            val root = GuardApi.json("/api/v1/browser/bookmarks")
            parseBookmarks(root.optJSONArray("items"))
        }.onSuccess { bookmarks = it; bookmarksLoading = false }
            .onFailure {
                bookmarksError = it.message ?: "网络错误"
                bookmarksLoading = false
            }
    }

    fun openExact(url: String) {
        if (url.isBlank()) return
        focus.clearFocus()
        currentUrl = url
        address = TextFieldValue(url, TextRange(0))
        pageError = null
        // 从书签首页进来才需要遮挡（此时页面区是空的）；站内换页时旧页面留着，不闪黑
        if (!showingWeb) pageVisible = false
        showingWeb = true
        session.load(url)
    }

    fun go(raw: String) {
        val url = browserUrlFor(raw)
        if (url.isEmpty()) {
            notice = "先输入网址或要搜的内容"
            return
        }
        openExact(url)
    }

    fun goHome() {
        session.goHome()
        showingWeb = false
        pageVisible = false
        currentUrl = ""
        pageError = null
        loading = false
        address = TextFieldValue("")
        pageTitle = ""
        focus.clearFocus()
    }

    suspend fun saveBookmark(id: String?, url: String, title: String, done: String) {
        try {
            val body = JSONObject().put("url", url).put("title", title.take(120))
            if (!id.isNullOrEmpty()) body.put("id", id)
            GuardApi.json("/api/v1/browser/bookmarks/save", "POST", body.toString())
            notice = done
            loadBookmarks()
        } catch (e: Exception) {
            notice = "加书签失败：${e.message ?: "网络错误"}"
        }
    }

    suspend fun deleteBookmark(bookmark: BrowserBookmark) {
        try {
            GuardApi.json(
                "/api/v1/browser/bookmarks/delete",
                "POST",
                JSONObject().put("id", bookmark.id).toString(),
            )
            loadBookmarks()
        } catch (e: Exception) {
            notice = "删除失败：${e.message ?: "网络错误"}"
        }
    }

    SideEffect {
        session.onAddress = { url ->
            // 只认真网页：about:blank / intent: 这类占位或外部协议不该占地址栏
            if (url.startsWith("http://") || url.startsWith("https://")) {
                currentUrl = url
                if (!addressFocused) address = TextFieldValue(url, TextRange(0))
            }
        }
        session.onLoading = { loading = it }
        session.onPaint = { pageVisible = it }
        session.onError = { pageError = it }
        session.onTitle = { title ->
            pageTitle = title
            if (title.isNotBlank() && !title.startsWith("http")) {
                session.web?.contentDescription = title
            }
        }
        session.onNotice = { notice = it }
        session.onLoginFound = { loginFound = it }
        session.onPopup = { popupWeb = it }
    }

    LaunchedEffect(Unit) {
        // 进浏览器就把 WebView 备好：点书签那一刻只等网页，不再等内核初始化
        session.warm(context)
        loadBookmarks()
    }

    // 站外点链接进来时 startUrl 会换（同一个浏览页又收到一条新链接）：
    // 直接让这个 WebView 载新地址，不重建页面。
    LaunchedEffect(startUrl) {
        startUrl?.takeIf { it.isNotBlank() }?.let { openExact(it) }
    }

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2600)
            notice = null
        }
    }

    // 退页前最后推一次登录态：用户可能登录完直接按返回
    DisposableEffect(Unit) {
        onDispose { session.close() }
    }

    // 返回分两种来源：自己点开的，网页里返回先回书签首页（清历史、清表单、推一次登录态），
    // 书签首页再返回才退子页面；从别的 App 点链接进来的（系统默认浏览器），
    // 返回＝退回那个 App——这正是浏览器该有的手感，不能把人按在自己的书签页里。
    BackHandler(enabled = showingWeb || external) {
        if (external) context.findActivity()?.finish() else goHome()
    }

    val bookmarked = currentUrl.isNotEmpty() && bookmarks.any { it.url == currentUrl }

    if (showingWeb) {
        Column(
            modifier
                .fillMaxSize()
                .background(FathomColors.Bg)
                .let { if (insetTop) it.statusBarsPadding() else it },
        ) {
            AddressStrip(
                value = address,
                onValueChange = { address = it },
                onFocus = { focus ->
                    val gained = focus && !addressFocused
                    addressFocused = focus
                    // 只在真的点进输入框时全选一次：地址栏回填时不动用户正在敲的内容
                    if (gained && address.text.isNotEmpty()) {
                        address = address.copy(selection = TextRange(0, address.text.length))
                    }
                },
                onGo = { go(address.text) },
                onBackHome = { goHome() },
                onAdd = if (currentUrl.isNotEmpty() && !bookmarked) {
                    { scope.launch { saveBookmark(null, currentUrl, pageTitle, "已加入书签") } }
                } else null,
                onReload = {
                    session.reload()
                    notice = "正在刷新…"
                },
                notice = notice,
            )
            Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(
                    // 会话里只有一个 WebView：进页时就建好，回书签不销毁，重新进网页直接复用
                    factory = { ctx -> session.ensureWeb(ctx) },
                    modifier = Modifier.fillMaxSize(),
                )
                // 首帧之前盖住页面区：纯黑底上看不出「在加载」，看着就像黑屏卡住。
                // 一旦页面画出来（onPageCommitVisible）就撤掉；出错时让错误文案顶上。
                if (!pageVisible && pageError == null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(FathomColors.Bg),
                        contentAlignment = Alignment.Center,
                    ) {
                        LoadingHint(
                            text = browserHost(currentUrl)?.let { "正在打开 $it" } ?: "正在打开",
                        )
                    }
                }
                // 加载条：2dp 细线贴内容区最上沿，只表示"在动"
                val loaderAlpha by animateFloatAsState(
                    targetValue = if (loading) 1f else 0f,
                    animationSpec = tween(FathomDuration.fade),
                    label = "browserLoader",
                )
                if (loaderAlpha > 0f) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .alpha(loaderAlpha),
                        color = FathomColors.Accent,
                        trackColor = Color.Transparent,
                        strokeCap = StrokeCap.Butt,
                        gapSize = 0.dp,
                    )
                }
                // 打不开时把原因写在页面里，别只闪一下提示
                pageError?.let { why ->
                    Text(
                        text = why,
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Muted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(FathomColors.Bg)
                            .padding(horizontal = FathomSpace.xxl, vertical = FathomSpace.xxl),
                    )
                }
            }
        }
    } else {
        GuardSubPage(
            title = "浏览器",
            onBack = onBack,
            modifier = modifier,
            insetTop = insetTop,
            actions = {
                GlyphButton(R.drawable.ic_refresh, "刷新书签") {
                    bookmarksLoading = true
                    scope.launch { loadBookmarks() }
                }
            },
            subHeader = {
                AddressStrip(
                    value = address,
                    onValueChange = { address = it },
                    onFocus = { focus ->
                        val gained = focus && !addressFocused
                        addressFocused = focus
                        if (gained && address.text.isNotEmpty()) {
                            address = address.copy(selection = TextRange(0, address.text.length))
                        }
                    },
                    onGo = { go(address.text) },
                    onBackHome = null,
                    onAdd = null,
                    onReload = null,
                    notice = notice,
                )
            },
        ) {
            BookmarkList(
                bookmarks = bookmarks,
                loading = bookmarksLoading,
                error = bookmarksError,
                onOpen = { openExact(it) },
                onLongPress = { editing = it },
            )
        }
    }

    val editingBookmark = editing
    if (editingBookmark != null) {
        BookmarkEditDialog(
            bookmark = editingBookmark,
            onSave = { title ->
                editing = null
                scope.launch { saveBookmark(editingBookmark.id, editingBookmark.url, title, "已保存书签") }
            },
            onDelete = {
                editing = null
                deleting = editingBookmark
            },
            onDismiss = { editing = null },
        )
    }

    val deletingBookmark = deleting
    if (deletingBookmark != null) {
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除书签「${deletingBookmark.title}」？", color = FathomColors.White) },
            text = { Text(deletingBookmark.url, color = FathomColors.Muted) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch { deleteBookmark(deletingBookmark) }
                }) { Text("删除", color = FathomColors.Red) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("取消", color = FathomColors.Muted) }
            },
            containerColor = FathomColors.Card,
        )
    }

    // 表单提交钩子抓到的账号密码：用户点「保存」才入密钥库（同站点覆盖更新）
    val login = loginFound
    if (login != null) {
        AlertDialog(
            onDismissRequest = {
                loginFound = null
                session.cancelSavePrompt()
            },
            title = { Text("保存 ${login.host} 的登录密码？", color = FathomColors.White) },
            text = {
                Text(
                    if (login.account.isNotBlank()) "账号：${login.account}" else "这条密码会存进密钥库，换设备也能用。",
                    color = FathomColors.FgSoft,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    loginFound = null
                    session.saveLogin(login)
                }) { Text("保存", color = FathomColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = {
                    loginFound = null
                    session.cancelSavePrompt()
                }) { Text("不保存", color = FathomColors.Muted) }
            },
            containerColor = FathomColors.Card,
        )
    }

    // 新窗口（window.open / target=_blank）：用真窗口承载子 WebView，window.opener 才保得住
    val popup = popupWeb
    if (popup != null) {
        Dialog(
            onDismissRequest = { popupWeb = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(Modifier.fillMaxSize().background(FathomColors.Bg)) {
                // 弹层被摘下来（关闭 / 退页）时统一销毁，避免留下一个还在跑的网页
                AndroidView(
                    factory = { popup },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { BrowserSession.destroyLater(it) },
                )
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(FathomSpace.sm)
                        .size(36.dp)
                        .clip(RoundedCornerShape(FathomRadius.row))
                        .background(FathomColors.Card)
                        .clickable(role = Role.Button) { popupWeb = null },
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = "关闭",
                        colorFilter = ColorFilter.tint(FathomColors.FgSoft),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** 地址栏横条（书签首页与网页页共用）：整页只有这一排操作，App 的返回钮就在这一排里。 */
@Composable
private fun AddressStrip(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onFocus: (Boolean) -> Unit,
    onGo: () -> Unit,
    onBackHome: (() -> Unit)?,
    onAdd: (() -> Unit)?,
    onReload: (() -> Unit)?,
    notice: String?,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.md, vertical = FathomSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBackHome != null) GlyphButton(R.drawable.ic_back, "书签首页", onBackHome)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = FathomColors.White),
                cursorBrush = SolidColor(FathomColors.Accent),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { onGo() }),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = FathomSpace.sm)
                    .onFocusChanged { onFocus(it.isFocused) }
                    // 有些输入法不吃 IME_ACTION_GO：回车键也当"前往"
                    .onPreviewKeyEvent { event ->
                        val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
                        if (enter && event.type == KeyEventType.KeyDown) {
                            onGo()
                            true
                        } else false
                    },
                decorationBox = { inner ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(FathomRadius.row))
                            .background(FathomColors.PanelDark)
                            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.md),
                    ) {
                        if (value.text.isEmpty()) {
                            Text(
                                text = "输入网址或搜索内容",
                                style = MaterialTheme.typography.bodySmall,
                                color = FathomColors.MutedDim,
                            )
                        }
                        inner()
                    }
                },
            )
            if (onAdd != null) GlyphButton(R.drawable.ic_plus, "加入书签", onAdd)
            if (onReload != null) GlyphButton(R.drawable.ic_refresh, "刷新", onReload)
        }
        if (notice != null) {
            Text(
                text = notice,
                style = MaterialTheme.typography.labelMedium,
                color = FathomColors.Accent,
                modifier = Modifier.padding(
                    start = FathomSpace.xxl,
                    end = FathomSpace.xxl,
                    bottom = FathomSpace.xs,
                ),
            )
        }
    }
}

/** 一排里的图标钮：34dp 触区、无底框、按下有缩放反馈（照抄旧 browserBarButton）。 */
@Composable
private fun GlyphButton(iconRes: Int, desc: String, onClick: () -> Unit) {
    Box(
        Modifier
            .padding(start = FathomSpace.xs)
            .size(34.dp)
            .clip(RoundedCornerShape(FathomRadius.row))
            .clickable(role = Role.Button) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = desc,
            colorFilter = ColorFilter.tint(FathomColors.FgSoft),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 书签表：手机整行列表，平板（≥600dp）按 220dp 门槛铺成小卡片，最多 4 列（照抄 flowColumns 口径）。 */
@Composable
private fun BookmarkList(
    bookmarks: List<BrowserBookmark>,
    loading: Boolean,
    error: String?,
    onOpen: (String) -> Unit,
    onLongPress: (BrowserBookmark) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth.value >= 600f
        val cols = if (wide) (maxWidth.value / 220f).toInt().coerceIn(2, 4) else 1
        if (loading) {
            LoadingHint(
                "正在读取书签…",
                Modifier.padding(
                    start = FathomSpace.lg + FathomSpace.xs,
                    top = FathomSpace.lg,
                    end = FathomSpace.lg + FathomSpace.xs,
                ),
            )
            return@BoxWithConstraints
        }
        val hint = when {
            error != null -> "书签读取失败：$error"
            bookmarks.isEmpty() -> "还没有书签。在网页里点右上角「＋」把当前页存进来，书签存在电脑上、多设备共用。"
            else -> null
        }
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
                modifier = Modifier.padding(
                    start = FathomSpace.lg + FathomSpace.xs,
                    top = FathomSpace.lg,
                    end = FathomSpace.lg + FathomSpace.xs,
                ),
            )
            return@BoxWithConstraints
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(cols),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = if (wide) FathomSpace.lg + FathomSpace.xs else FathomSpace.lg,
                top = FathomSpace.md,
                end = if (wide) FathomSpace.lg + FathomSpace.xs else FathomSpace.lg,
                bottom = FathomSpace.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(if (wide) FathomSpace.xs else FathomSpace.sm),
            horizontalArrangement = Arrangement.spacedBy(if (wide) FathomSpace.xs else FathomSpace.sm),
        ) {
            items(bookmarks, key = { it.id.ifBlank { it.url } }) { bookmark ->
                BookmarkCell(
                    bookmark = bookmark,
                    wide = wide,
                    onClick = { onOpen(bookmark.url) },
                    onLongClick = { onLongPress(bookmark) },
                )
            }
        }
    }
}

/** 一条书签：手机整行（两行文字），平板定高小卡片。长按编辑/删除。 */
@Composable
private fun BookmarkCell(
    bookmark: BrowserBookmark,
    wide: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val view = LocalView.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.Card)
            .combinedClickable(
                onClick = {
                    Haptics.tap(view)
                    onClick()
                },
                onLongClick = {
                    Haptics.longPress(view)
                    onLongClick()
                },
            )
            .then(
                if (wide) Modifier.heightIn(min = 64.dp) else Modifier,
            )
            .padding(
                horizontal = if (wide) FathomSpace.lg else FathomSpace.lg + FathomSpace.xs,
                vertical = if (wide) FathomSpace.md else FathomSpace.sm + FathomSpace.xxs,
            ),
    ) {
        Text(
            text = bookmark.title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
            color = FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = bookmark.host,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.MutedDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = FathomSpace.xxs),
        )
    }
}

/** 长按书签：改名字（同一条 id 覆盖更新）或删除。 */
@Composable
private fun BookmarkEditDialog(
    bookmark: BrowserBookmark,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(bookmark.id) { mutableStateOf(bookmark.title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑书签", color = FathomColors.White) },
        text = {
            Column {
                BasicTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = FathomColors.White),
                    cursorBrush = SolidColor(FathomColors.Accent),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FathomRadius.row))
                                .background(FathomColors.PanelDark)
                                .padding(horizontal = FathomSpace.md, vertical = FathomSpace.md),
                        ) {
                            if (title.isEmpty()) {
                                Text(
                                    text = "书签名称",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = FathomColors.MutedDim,
                                )
                            }
                            inner()
                        }
                    },
                )
                Text(
                    text = bookmark.url,
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = FathomSpace.sm),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title.trim().ifBlank { bookmark.host }) }) {
                Text("保存", color = FathomColors.Accent)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Text("删除", color = FathomColors.Red) }
                TextButton(onClick = onDismiss) { Text("取消", color = FathomColors.Muted) }
            }
        },
        containerColor = FathomColors.Card,
    )
}

// ---- 数据与口径 ----

private data class BrowserBookmark(val id: String, val url: String, val title: String) {
    val host: String get() = browserHost(url) ?: url
}

private data class BrowserLogin(val host: String, val account: String, val secret: String)

private fun parseBookmarks(arr: JSONArray?): List<BrowserBookmark> {
    if (arr == null) return emptyList()
    val out = ArrayList<BrowserBookmark>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val url = o.optString("url")
        if (url.isEmpty()) continue
        out.add(
            BrowserBookmark(
                id = o.optString("id"),
                url = url,
                title = o.optString("title").ifBlank { url },
            ),
        )
    }
    return out
}

private fun browserHost(url: String): String? = try {
    Uri.parse(url).host?.lowercase()?.removePrefix("www.")
} catch (_: Exception) {
    null
}

private fun browserOrigin(url: String): String? {
    return try {
        val u = Uri.parse(url)
        val host = u.host?.lowercase()?.removePrefix("www.") ?: return null
        val scheme = if (u.scheme == "http") "http" else "https"
        "$scheme://$host"
    } catch (_: Exception) {
        null
    }
}

/** 认证提供方：Google 相关一律不注入/不推送（cookie 与设备+单次授权绑定，复制只会造出半个会话）。 */
private fun isAuthProviderHost(host: String): Boolean {
    val h = host.lowercase()
    return h == "google.com" || h.endsWith(".google.com") ||
        h == "googleapis.com" || h.endsWith(".googleapis.com") ||
        h == "accounts.google.cn" || h.endsWith(".gstatic.com")
}

/** 输入框口径（2026-11-13 用户定）：像地址就直接跳，否则用必应搜。 */
private fun browserUrlFor(raw: String): String {
    val s = raw.trim()
    if (s.isEmpty()) return ""
    if (s.startsWith("https://") || s.startsWith("http://")) return s
    // 其它 scheme（file:/javascript:/intent:）一律不当地址，走搜索，避免网页被本地协议带跑
    val ip = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$")
    val local = Regex("^localhost(:\\d+)?(/.*)?$", RegexOption.IGNORE_CASE)
    val host = Regex("^([a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(:\\d+)?(/.*)?$")
    return when {
        ip.matches(s) || local.matches(s) -> "http://$s"
        host.matches(s) -> "https://$s"
        else -> "https://www.bing.com/search?q=" + URLEncoder.encode(s, "UTF-8")
    }
}

private fun jsStringResult(cb: String?): String = try {
    JSONTokener(cb ?: "null").nextValue() as? String ?: ""
} catch (_: Exception) {
    ""
}

/** 填表：只赋值 + 派发 input/change（框架表单才认），绝不 submit。 */
private fun browserFillJs(account: String, secret: String): String {
    val u = JSONObject.quote(account)
    val p = JSONObject.quote(secret)
    return "(function(u,p){try{" +
        "function set(el,v){var d=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');" +
        "if(d&&d.set)d.set.call(el,v);else el.value=v;" +
        "el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}" +
        "function fill(){var pw=document.querySelector('input[type=password]');if(!pw)return 'nopw';" +
        "if(pw.value)return 'ok';" +
        "var f=pw.form||document;" +
        "var list=[].slice.call(f.querySelectorAll('input')).filter(function(e){" +
        "return e.type!=='password'&&e.offsetParent!==null&&(e.type==='text'||e.type==='email'||e.type==='tel'||e.type==='');});" +
        "if(u&&list.length&&!list[0].value)set(list[0],u);set(pw,p);return 'ok';}" +
        "if(fill()==='ok')return 'ok';" +
        "var n=0;var t=setInterval(function(){n++;if(fill()==='ok'||n>=16)clearInterval(t);},500);" +
        "return 'pending';}catch(e){return 'err';}})($u,$p)"
}

/** 表单提交钩子：提交那一刻把账号密码通过 prompt 私有前缀送回 App。 */
private fun browserSaveHookJs(): String =
    "(function(){try{if(window.__guardSaveHook)return;window.__guardSaveHook=true;" +
        "document.addEventListener('submit',function(ev){" +
        "try{var f=ev.target;if(!f||f.tagName!=='FORM')return;" +
        "var p=f.querySelector('input[type=password]');if(!p||!p.value)return;" +
        "if(window.__guardSaveSent)return;window.__guardSaveSent=true;" +
        "var u='';var c=[].slice.call(f.querySelectorAll('input')).filter(function(e){" +
        "return e.type!=='password'&&e.offsetParent!==null&&(e.type==='text'||e.type==='email'||e.type==='tel');});" +
        "if(c.length)u=c[0].value||'';" +
        "prompt('__guard_save__'+JSON.stringify({u:u,p:p.value}));" +
        "}catch(e){}},true);}catch(e){}})()"

/** 暗色兜底：只对白底页面反色，已自带暗色的站点不重复处理。 */
private fun browserDarkJs(): String =
    "(function(){try{" +
        "var el=document.body||document.documentElement;" +
        "var bg=getComputedStyle(el).backgroundColor||'';" +
        "var m=bg.match(/(\\d+)[,\\s]+(\\d+)[,\\s]+(\\d+)/);" +
        "var lum=m?(0.299*+m[1]+0.587*+m[2]+0.114*+m[3])/255:1;" +
        "if(lum<0.5)return;" +
        "var s=document.getElementById('__guard_dark');" +
        "if(!s){s=document.createElement('style');s.id='__guard_dark';" +
        "(document.head||document.documentElement).appendChild(s);}" +
        "s.textContent='html{filter:invert(1) hue-rotate(180deg)!important;background:#000!important}" +
        "img,video,picture,canvas,iframe,[style*=\"background-image\"]{filter:invert(1) hue-rotate(180deg)!important}';" +
        "}catch(e){}})()"

private fun storageDumpJs(): String =
    "(function(){try{var o={};for(var i=0;i<localStorage.length;i++){" +
        "var k=localStorage.key(i);o[k]=localStorage.getItem(k);}return JSON.stringify(o);}catch(e){return '{}';}})()"

/**
 * 浏览器会话：WebView 本体、客户端回调、登录态与站点状态同步、下载、密钥库填充。
 *
 * 与旧 openBrowserPage 一一对应，只是把 UI 通知换成回调（由 Compose 侧落成状态）。
 * 不注入任何 JS 桥：@JavascriptInterface 等于把设备能力开给任意网页。
 */
private class BrowserSession(
    private val context: Context,
) {
    /** 会话自己的作用域：退页那一下的最后一次凭证推送不能跟着组合一起被取消。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var onAddress: (String) -> Unit = {}
    var onLoading: (Boolean) -> Unit = {}
    /** 网页首帧画出来了没有：Compose 侧据此撤掉「正在打开」的遮挡。 */
    var onPaint: (Boolean) -> Unit = {}
    var onError: (String?) -> Unit = {}
    var onTitle: (String) -> Unit = {}
    var onNotice: (String) -> Unit = {}
    var onLoginFound: (BrowserLogin) -> Unit = {}
    var onPopup: (WebView?) -> Unit = {}

    var web: WebView? = null
        private set
    var currentUrl: String = ""
        private set

    /** 还没建好 WebView 时先记下地址：建好那一刻补上，点书签不会因为抢跑而丢地址。 */
    private var pendingUrl: String? = null

    private val SAVE_PROMPT_PREFIX = "__guard_save__"
    private var savePromptOpen = false
    private val savedSignatures = HashSet<String>()

    // 登录态跨设备：cookie 与 localStorage 各一份"本机/远端已对齐"的账
    private val cookieKnown = HashMap<String, String>()
    private val cookieChecked = HashSet<String>()
    private val cookieInjectedAt = HashMap<String, Long>()
    private val storageChecked = HashSet<String>()
    private val storageKnown = HashMap<String, String>()

    // 密钥库：主动填充（只有宿主域名对上条目才动作）
    private var vaultSession: String? = null
    private var vaultSessionAt = 0L
    private var vaultItems: JSONArray = JSONArray()
    private var vaultInFlight = false
    private val vaultQueriedAt = HashMap<String, Long>()
    private val vaultFilledHosts = HashSet<String>()

    // ---- WebView 本体 ----

    @Suppress("DEPRECATION")
    private fun newWeb(ctx: Context): WebView {
        val w = WebView(ctx)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // 任意网页都不该读本机文件
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            // 登录完"不跳转"多半是新窗口被丢掉：单标签里由 onCreateWindow 接成本页弹层
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = true
            // 伪装成 Android Chrome：默认 UA 带 "; wv" 与 "Version/4.0"，
            // Google 的 OAuth 会一眼识别成内嵌浏览器并拒绝登录
            userAgentString = "Mozilla/5.0 (Linux; Android " + Build.VERSION.RELEASE +
                "; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        }
        w.setBackgroundColor(FathomColors.Bg.toArgb())
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                w.settings.forceDark = WebSettings.FORCE_DARK_ON
            } catch (_: Throwable) {
            }
        }
        return w
    }

    /** 进浏览器先建一次（提前建好内核与渲染进程），点书签那一刻不再现建。 */
    fun warm(ctx: Context) {
        ensureWeb(ctx)
    }

    /** 全浏览器只有一个 WebView：回书签页不销毁，再进网页直接复用，省掉每次重建的黑屏。 */
    fun ensureWeb(ctx: Context): WebView {
        web?.let { return it }
        val w = newWeb(ctx)
        web = w
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                if (isHttp(url)) return false          // 留在本页
                openExternal(url)                      // mailto/tel/intent… 交系统
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                onError(null)
                onLoading(true)
                // about:blank 是回书签首页时自己载的占位页，不许顶进地址栏
                url?.takeIf { isHttp(it) }?.let {
                    currentUrl = it
                    onAddress(it)
                }
            }

            /** 首帧真的画出来了：Compose 那边据此撤掉「正在打开」的遮挡。
             *  只在这一步放行，onPageStarted 不放行——站内跳页时旧页面得继续留在屏幕上。 */
            override fun onPageCommitVisible(view: WebView?, url: String?) {
                if (url == null || !isHttp(url)) return
                onPaint(true)
            }

            /** SPA 换路由（pushState）不触发 onPageFinished：登录成功往往就是这一步，
             *  不在这里补一次推送，登录态永远同步不出去。 */
            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                url?.let {
                    syncCookiesOut(it)
                    dumpAndPushStorage(it, view)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                onLoading(false)
                // about:blank 是回书签首页时的占位页：不进地址栏、不同步，等真页面
                val real = url?.takeIf { isHttp(it) } ?: return
                // 兜底放行遮挡：极少数页面不打 commit 回调，加载结束也必须把页面交出来
                onPaint(true)
                currentUrl = real
                onAddress(real)
                autoFill(real)
                applyDark(view)
                installSaveHook(view)
                syncCookiesOut(real)
                syncSiteStorage(real, view)
                // 登录常发生在加载完成之后（XHR）：4 秒、10 秒各补推一次
                view?.postDelayed({ syncCookiesOut(real); dumpAndPushStorage(real, view) }, 4_000L)
                view?.postDelayed({ syncCookiesOut(real); dumpAndPushStorage(real, view) }, 10_000L)
            }

            /** 证书有问题（自签、链不全、被代理改写）也照常打开：用户明确不要"不安全"警告。
             *  安全边界由"只在局域网/自己的设备上用"承担，不靠浏览器拦住用户。 */
            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?,
            ) {
                handler?.proceed()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                onLoading(false)
                // 只报主框架失败，子资源失败是常态
                if (request?.isForMainFrame != true) return
                val why = error?.description?.toString().orEmpty()
                onError("打不开：${why.ifBlank { "网络错误" }}\n${request.url}")
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            /** 新窗口开成真正的子窗口：OAuth 弹窗靠 window.opener.postMessage 交回结果，
             *  把地址搬到本页等于把 opener 关系拆了，用户看到的就是"授权完了不跳回"。 */
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                // 只认真人点出来的弹窗；页面自己弹的（广告、追踪）直接丢掉
                if (!isUserGesture) return false
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val child = newWeb(context)
                child.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        v: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val url = request?.url?.toString() ?: return false
                        if (isHttp(url)) return false       // 弹窗自己走
                        openExternal(url)
                        return true
                    }
                }
                child.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView?) {
                        // 关窗即摘弹层；WebView 本体交给 Compose 在 onRelease 里销毁
                        onPopup(null)
                    }
                }
                transport.webView = child
                resultMsg.sendToTarget()
                onPopup(child)
                return true
            }

            /** 表单钩子把账号密码塞进 prompt 的私有前缀送回：不用 @JavascriptInterface，
             *  而且这里必弹确认框，用户不点「保存」就不落库。 */
            override fun onJsPrompt(
                view: WebView?,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: JsPromptResult?,
            ): Boolean {
                result?.confirm("")            // 先放行页面：别把用户的登录提交卡住
                val msg = message.orEmpty()
                if (!msg.startsWith(SAVE_PROMPT_PREFIX)) return true
                if (savePromptOpen) return true
                val payload = try {
                    JSONObject(msg.removePrefix(SAVE_PROMPT_PREFIX))
                } catch (_: Exception) {
                    return true
                }
                val host = browserHost(url.orEmpty()) ?: return true
                val account = payload.optString("u")
                val secret = payload.optString("p")
                if (secret.isEmpty()) return true
                savePromptOpen = true
                val sig = signatureOf(host, account, secret)
                scope.launch {
                    var same = savedSignatures.contains(sig)
                    if (!same) {
                        runCatching {
                            val token = vaultToken()
                            if (token != null) {
                                val list = GuardApi.json("/api/v1/vault/items")
                                    .optJSONArray("items") ?: JSONArray()
                                vaultItems = list
                                val meta = vaultFindItem(host)
                                if (meta != null) {
                                    val full = GuardApi.json(
                                        "/api/v1/vault/item",
                                        "POST",
                                        JSONObject().put("id", meta.optString("id"))
                                            .put("token", token).toString(),
                                    ).optJSONObject("item")
                                    same = full != null &&
                                        full.optString("account") == account &&
                                        full.optString("secret") == secret
                                }
                            }
                        }
                    }
                    if (same) {
                        savedSignatures.add(sig)
                        savePromptOpen = false
                    } else {
                        onLoginFound(BrowserLogin(host, account, secret))
                    }
                }
                return true
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                // 标题只做无障碍说明与书签默认名，不往输入框里写内容
                (title ?: "").takeIf { it.isNotBlank() && !it.startsWith("http") }?.let { onTitle(it) }
            }
        }
        // 下载交电脑：走 /api/v1/browser/download（守护侧限公网 80/443、128MB/60s），落 ~/AI/.tmp/
        w.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                onNotice("这类链接（blob/data）没法交给电脑下载")
                return@setDownloadListener
            }
            if (mimeType?.startsWith("text/html") == true && contentDisposition == null) {
                return@setDownloadListener   // 网页自己打开的内容不当下载
            }
            onNotice("已交给电脑下载…")
            scope.launch {
                runCatching {
                    GuardApi.json(
                        "/api/v1/browser/download",
                        "POST",
                        JSONObject().put("url", url).toString(),
                        readTimeoutMs = 75_000,
                    )
                }.onSuccess { r ->
                    val name = r.optString("name").ifBlank { "文件" }
                    val days = r.optInt("expiresDays", 0)
                    onNotice("已存到电脑 .tmp/$name" + if (days > 0) "（$days 天后自动清理）" else "")
                }.onFailure { e ->
                    onNotice("下载失败：${e.message ?: "网络错误"}")
                }
            }
        }
        // 点书签抢在建好之前的那一下：这里补上，地址不丢
        pendingUrl?.let { u ->
            pendingUrl = null
            load(u)
        }
        return w
    }

    fun load(url: String) {
        currentUrl = url
        val w = web
        if (w == null) {
            pendingUrl = url          // WebView 还没建好（极少数抢跑）：建好那一刻补上
            return
        }
        w.loadUrl(url)
        syncCookiesIn(url, w)
    }

    fun reload() {
        val w = web ?: return
        w.reload()
        if (currentUrl.isNotEmpty()) syncCookiesOut(currentUrl)
    }

    /** 回书签首页：载空白、清历史、清表单，并把最新凭证推上去（等同退出这次浏览）。
     *  WebView 本体留着复用——每次都重建等于每次都要等一遍内核初始化，那才是"黑屏一阵"。 */
    fun goHome() {
        if (currentUrl.isNotEmpty()) {
            syncCookiesOut(currentUrl)
            dumpAndPushStorage(currentUrl, web)
        }
        currentUrl = ""
        onError(null)
        onLoading(false)
        onPaint(false)
        vaultFilledHosts.clear()   // 关掉网页等于重开，下次进同一站点还要再填一次
        cookieChecked.clear()      // 下次进浏览器重新对齐一次，另一台刚登录的站点也能补上
        storageChecked.clear()
        web?.let {
            try {
                it.stopLoading()
                it.loadUrl("about:blank")
                it.clearHistory()
                it.clearFormData()
            } catch (_: Exception) {
            }
        }
    }

    /** 退页：先按回首页的口径推一次凭证，再挑个安全时机销毁 WebView。 */
    fun close() {
        goHome()
        web?.let { destroyLater(it) }
        web = null
    }

    // ---- 密钥库 ----

    /** 会话令牌：8 分钟内复用（服务端 10 分钟过期）。 */
    private suspend fun vaultToken(): String? {
        val now = System.currentTimeMillis()
        vaultSession?.let { if (now - vaultSessionAt < 8 * 60_000) return it }
        val tok = runCatching {
            GuardApi.json("/api/v1/vault/token", "POST", JSONObject().toString()).optString("token")
        }.getOrDefault("")
        if (tok.isEmpty()) {
            vaultSession = null
            return null
        }
        vaultSession = tok
        vaultSessionAt = now
        return tok
    }

    /** host 支持多个域名（逗号/分号/空格/竖线分隔）：同站不同域名只存一条密码。 */
    private fun vaultFindItem(host: String): JSONObject? {
        for (i in 0 until vaultItems.length()) {
            val it = vaultItems.optJSONObject(i) ?: continue
            val names = it.optString("host").lowercase()
                .split(',', ';', '|', ' ', '\n')
                .map { h -> h.trim().removePrefix("www.") }
                .filter { h -> h.isNotEmpty() }
            if (names.any { h -> host == h || host.endsWith(".$h") }) return it
        }
        return null
    }

    /** 页面加载完自动填一次：只有宿主域名跟条目对上才动作（填完不提交、不点登录）。 */
    private fun autoFill(url: String) {
        val host = browserHost(url) ?: return
        if (host in vaultFilledHosts) return
        if (vaultInFlight) return
        // 同一站点 3 秒内不重复查：SPA 一次跳转会触发多次 onPageFinished
        val now = System.currentTimeMillis()
        if (now - (vaultQueriedAt[host] ?: 0L) < 3_000L) return
        vaultQueriedAt[host] = now
        val w = web ?: return
        vaultInFlight = true
        scope.launch {
            try {
                val token = vaultToken() ?: return@launch
                vaultItems = GuardApi.json("/api/v1/vault/items").optJSONArray("items") ?: JSONArray()
                val meta = vaultFindItem(host) ?: return@launch
                val item = GuardApi.json(
                    "/api/v1/vault/item",
                    "POST",
                    JSONObject().put("id", meta.optString("id")).put("token", token).toString(),
                ).optJSONObject("item") ?: return@launch
                vaultFilledHosts.add(host)
                applyVaultItem(w, item, host)
            } catch (_: Exception) {
                // 未连接 / 隧道来源被拒（密钥面只走局域网）：静默跳过，不打扰看网页
            } finally {
                vaultInFlight = false
            }
        }
    }

    private fun applyVaultItem(w: WebView, item: JSONObject, host: String) {
        val kind = item.optString("kind").lowercase()
        val secret = item.optString("secret").trim()
        val account = item.optString("account")
        if (secret.isEmpty()) return
        if (kind == "cookie") {
            if (injectVaultCookies(host, secret)) w.reload()
        } else {
            w.evaluateJavascript(browserFillJs(account, secret), null)
        }
    }

    /** cookie 条目：把登录态写进 CookieManager（很多站点只认会话，不认密码框）。 */
    private fun injectVaultCookies(host: String, cookie: String): Boolean {
        val cm = CookieManager.getInstance()
        val base = "https://$host/"
        val existing = try {
            cm.getCookie(base).orEmpty()
        } catch (_: Exception) {
            ""
        }
        var changed = false
        for (piece in cookie.split(';')) {
            val kv = piece.trim()
            val eq = kv.indexOf('=')
            if (eq <= 0 || kv.length > 4_000) continue
            if (existing.contains(kv)) continue
            cm.setCookie(base, "$kv; path=/; Secure; SameSite=Lax")
            changed = true
        }
        if (changed) cm.flush()
        return changed
    }

    /** 保存确认后落库：命中已有条目就沿用它的名字/域名/种类（一条密码可能绑着多个域名）。 */
    fun saveLogin(login: BrowserLogin) {
        scope.launch {
            try {
                val token = vaultToken()
                if (token == null) {
                    onNotice("保存失败：密钥库未连接")
                    return@launch
                }
                val list = GuardApi.json("/api/v1/vault/items").optJSONArray("items") ?: JSONArray()
                var meta: JSONObject? = null
                for (i in 0 until list.length()) {
                    val it = list.optJSONObject(i) ?: continue
                    val names = it.optString("host").lowercase().split(',', ';', '|', ' ', '\n')
                        .map { h -> h.trim().removePrefix("www.") }
                    if (names.any { h -> h == login.host || login.host.endsWith(".$h") }) {
                        meta = it
                        break
                    }
                }
                val body = JSONObject()
                    .put("token", token)
                    .put("name", meta?.optString("name")?.ifBlank { login.host } ?: login.host)
                    .put("kind", meta?.optString("kind")?.ifBlank { "password" } ?: "password")
                    .put("host", meta?.optString("host")?.ifBlank { login.host } ?: login.host)
                    .put("account", login.account)
                    .put("secret", login.secret)
                    .put("note", meta?.optString("note")?.ifBlank { "浏览器登录时记住" } ?: "浏览器登录时记住")
                meta?.optString("id")?.takeIf { it.isNotEmpty() }?.let { body.put("id", it) }
                GuardApi.json("/api/v1/vault/item/save", "POST", body.toString())
                savedSignatures.add(signatureOf(login.host, login.account, login.secret))
                vaultFilledHosts.remove(login.host)
                onNotice("已保存 ${login.host} 的账号密码")
            } catch (e: Exception) {
                onNotice("保存失败：${e.message ?: "网络错误"}")
            } finally {
                savePromptOpen = false
            }
        }
    }

    fun cancelSavePrompt() {
        savePromptOpen = false
    }

    // ---- cookie / localStorage 跨设备同步 ----

    private fun syncCookiesOut(url: String) {
        val host = browserHost(url) ?: return
        if (isAuthProviderHost(host)) return
        val cookie = try {
            // __Host-/__Secure- 系不做跨设备同步
            CookieManager.getInstance().getCookie(url).orEmpty()
                .split(';').map { it.trim() }
                .filter { it.contains('=') && !it.startsWith("__Host-") && !it.startsWith("__Secure-") }
                .joinToString("; ")
        } catch (_: Exception) {
            ""
        }
        if (cookie.isEmpty() || cookieKnown[host] == cookie) return
        // 刚注入完就回推，会把另一台的旧值盖回服务端
        if (System.currentTimeMillis() - (cookieInjectedAt[host] ?: 0L) < 10_000L) return
        cookieKnown[host] = cookie
        scope.launch {
            runCatching {
                GuardApi.json(
                    "/api/v1/browser/cookies",
                    "POST",
                    JSONObject().put("host", host).put("cookie", cookie).toString(),
                )
            }
        }
    }

    fun syncCookiesIn(url: String, w: WebView) {
        val host = browserHost(url) ?: return
        if (isAuthProviderHost(host)) return
        if (!cookieChecked.add(host)) return          // 同一次访问只对齐一次，避免重载循环
        scope.launch {
            runCatching {
                val r = GuardApi.json(
                    "/api/v1/browser/cookies?host=" + URLEncoder.encode(host, "UTF-8"),
                )
                val cookie = r.optString("cookie")
                if (cookie.isEmpty()) return@runCatching
                val cm = CookieManager.getInstance()
                val local = try {
                    cm.getCookie("https://$host/").orEmpty()
                } catch (_: Exception) {
                    ""
                }
                if (local == cookie) return@runCatching
                // 逐条写回。CookieManager 只给 name=value，拿不到原 cookie 的 Secure/Domain/Expires；
                // 这里按 https 补 Secure、补 SameSite=Lax，www/裸域都写一份，否则带 __Host- 前缀
                // 或 Secure 的会话 cookie 会被 Chromium 直接丢掉。
                val parent = host.split('.').takeLast(2).joinToString(".")
                val canDomain = parent != host && parent.count { it == '.' } == 1
                for (piece in cookie.split(';')) {
                    val kv = piece.trim()
                    val eq = kv.indexOf('=')
                    if (eq <= 0 || kv.length > 4_000) continue
                    // __Host-/__Secure- 是源绑定与安全绑定的 cookie：复制出来只会是"半个会话"
                    if (kv.startsWith("__Host-") || kv.startsWith("__Secure-")) continue
                    cm.setCookie("https://$host/", "$kv; path=/; Secure; SameSite=Lax")
                    cm.setCookie("https://www.$host/", "$kv; path=/; Secure; SameSite=Lax")
                    cm.setCookie("http://$host/", "$kv; path=/")
                    if (canDomain) {
                        cm.setCookie("https://$host/", "$kv; path=/; Domain=.$parent; Secure; SameSite=Lax")
                    }
                }
                cm.flush()
                cookieKnown[host] = cookie
                cookieInjectedAt[host] = System.currentTimeMillis()
                w.reload()      // 补上登录态后重载一次，页面直接是已登录状态
            }
        }
    }

    private fun syncSiteStorage(url: String, w: WebView?) {
        val origin = browserOrigin(url) ?: return
        if (isAuthProviderHost(browserHost(url) ?: "")) return
        val web = w ?: return
        if (!storageChecked.add(origin)) return
        val dump = storageDumpJs()
        // 登录常常是 XHR，不触发导航：加载完 3 秒再 dump 一次，才能拿到登录后的快照
        web.postDelayed({
            if (!storageChecked.contains(origin)) return@postDelayed
            web.evaluateJavascript(dump) { again ->
                val latest = jsStringResult(again)
                if (latest.length > 2 && latest != storageKnown[origin]) pushSiteStorage(origin, latest)
            }
        }, 3_000L)
        web.evaluateJavascript(dump) { cb ->
            val local = jsStringResult(cb)
            scope.launch {
                runCatching {
                    val r = GuardApi.json(
                        "/api/v1/browser/storage?origin=" + URLEncoder.encode(origin, "UTF-8"),
                    )
                    val remote = r.optString("data")
                    when {
                        remote.isNotEmpty() && remote != local -> {
                            // 远端是另一台刚登录后的快照：注回去再重载一次
                            val js = "(function(){try{var d=JSON.parse(" +
                                JSONObject.quote(remote) + ");" +
                                "for(var k in d){try{localStorage.setItem(k,d[k]);}catch(e){}}}catch(e){}})()"
                            web.evaluateJavascript(js) {
                                storageKnown[origin] = remote
                                web.reload()
                            }
                        }
                        local.length > 2 && local != remote -> pushSiteStorage(origin, local)
                    }
                }
            }
        }
    }

    /** 只取当前页的 localStorage 推上去（不做"远端比本机新就注入"那套，避免来回重载）。 */
    private fun dumpAndPushStorage(url: String, w: WebView?) {
        val origin = browserOrigin(url) ?: return
        if (isAuthProviderHost(browserHost(url) ?: "")) return
        val web = w ?: return
        web.evaluateJavascript(storageDumpJs()) { cb ->
            val data = jsStringResult(cb)
            if (data.length > 2) pushSiteStorage(origin, data)
        }
    }

    private fun pushSiteStorage(origin: String, data: String) {
        if (storageKnown[origin] == data) return
        storageKnown[origin] = data
        scope.launch {
            runCatching {
                GuardApi.json(
                    "/api/v1/browser/storage",
                    "POST",
                    JSONObject().put("origin", origin).put("data", data).toString(),
                )
            }
        }
    }

    // ---- 页面注入 ----

    private fun installSaveHook(w: WebView?) {
        w?.evaluateJavascript(browserSaveHookJs(), null)
    }

    private fun applyDark(w: WebView?) {
        w?.evaluateJavascript(browserDarkJs(), null)
    }

    private fun isHttp(url: String): Boolean {
        val scheme = try {
            Uri.parse(url).scheme?.lowercase()
        } catch (_: Exception) {
            null
        }
        return scheme == "http" || scheme == "https"
    }

    /** 非 http(s) 一律交系统；打不开就明说，不静默失败。 */
    private fun openExternal(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            onNotice("没有能打开这个链接的应用")
        }
    }

    private fun signatureOf(host: String, account: String, secret: String): String =
        "$host|$account|$secret"

    companion object {
        /** 等 Compose 把 AndroidView 摘下来再销毁：附着状态下 destroy 会报"仍在附着"。 */
        fun destroyLater(w: WebView) {
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    w.stopLoading()
                } catch (_: Exception) {
                }
                try {
                    w.destroy()
                } catch (_: Exception) {
                }
            }, 240L)
        }
    }
}
