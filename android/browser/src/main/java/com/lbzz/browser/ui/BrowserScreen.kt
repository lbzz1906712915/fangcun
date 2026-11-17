package com.lbzz.browser.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.view.ViewConfiguration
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerHandleWidth
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerToggle
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.R as GuardR
import com.lbzz.browser.R
import com.lbzz.browser.data.GuardApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 内置浏览器（原 openBrowserPage）。
 *
 * 口径照旧（2026-11-13 用户定）：单标签、暗色优先、首页=书签、退出即清历史、下载交电脑。
 * 界面这层是 Compose：页头/地址栏/书签卡自己画，网页本体用 [AndroidView] 挂真 WebView
 * （网页逻辑照旧：UA 伪装、新窗口弹层、表单提交抓账号、暗色注入、证书错误放行、下载交电脑）。
 *
 * 返回分两层：系统返回在网页里先退网页历史，退不动就关掉当前标签（其余标签留着）；
 * 页头房子默认只是收起网页、回书签首页，标签留在抽屉里，只有开了无痕模式才连同历史/表单一起清掉。
 * 书签首页不再挂返回钮：再按系统返回才退出 App。
 */
@Composable
fun BrowserScreen(
    startUrl: String? = null,
    /**
     * 这次是从别的 App 点链接进来的（方寸被设为系统默认浏览器）。
     * 只影响返回：网页里按返回＝退回原 App，不把用户按在自己的书签首页上。
     */
    external: Boolean = false,
    /** 重建后的 Activity 直接落在设置页（切主题重建时用，免得被弹回首页）。 */
    startInSettings: Boolean = false,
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
    // 书签图标：站点根 → 位图；抓不到记 null，列表用标题第一个字顶上
    val bookmarkIcons = remember { mutableStateMapOf<String, Bitmap?>() }

    // 地址输入历史：最多 6 条，落盘共用；输入框展开时当候选
    val inputPrefs = remember { context.getSharedPreferences("browser_input", Context.MODE_PRIVATE) }
    var inputHistory by remember { mutableStateOf(loadInputHistory(inputPrefs)) }

    // 地址栏与当前页
    var address by remember { mutableStateOf(TextFieldValue("")) }
    var addressFocused by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("") }
    var showingWeb by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    // 点下去先亮的那条线：还没确认是跳转，猜错就撤（与 loading 分开，撤的时候不等最短可见时间）
    var tapLoading by remember { mutableStateOf(false) }

    // 一次性提示（旧版是 Toast）
    var notice by remember { mutableStateOf<String?>(null) }

    // 弹层：书签编辑/删除、表单密码确认
    var editing by remember { mutableStateOf<BrowserBookmark?>(null) }
    var deleting by remember { mutableStateOf<BrowserBookmark?>(null) }
    var loginFound by remember { mutableStateOf<BrowserLogin?>(null) }

    // 标签页快照：抽屉就是标签列表（新窗口不再叠一层网页）
    var tabsInfo by remember { mutableStateOf<List<BrowserSession.TabInfo>>(emptyList()) }
    var activeTabId by remember { mutableStateOf(-1) }

    // 侧边栏与设置页：首页左上角那一个开关打开抽屉，抽屉底部居中就是「设置」
    var drawerOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(startInSettings) }

    val session = remember { BrowserSession(context, BrowserTheme.incognito) }

    // 新建标签后把光标直接送进地址栏：等一帧（这时页面已经切到网页态）再请求焦点
    val addressRequester = remember { FocusRequester() }
    var wantsAddressFocus by remember { mutableStateOf(false) }
    LaunchedEffect(wantsAddressFocus) {
        if (!wantsAddressFocus) return@LaunchedEffect
        withFrameNanos { }
        addressRequester.requestFocus()
        wantsAddressFocus = false
    }

    // 设置里翻无痕开关：会话当场换一整套标签（关掉无痕＝那批标签立即销毁，不等退出）
    LaunchedEffect(BrowserTheme.incognito) {
        session.setIncognito(BrowserTheme.incognito)
    }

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
        // 点下去就把加载条亮出来：等 WebView 的 onPageStarted 回调，黑屏那几百毫秒会完全没有反馈
        loading = true
        showingWeb = true
        session.load(url)
    }

    /** 记一条地址输入历史：同一条提到最前，超过 6 条就把最旧的挤掉（缓存里也只留 6 条）。 */
    fun rememberInput(url: String) {
        if (!url.startsWith("http")) return
        val next = (listOf(url) + inputHistory.filter { it != url }).take(MaxInputHistory)
        if (next == inputHistory) return
        inputHistory = next
        saveInputHistory(inputPrefs, next)
    }

    fun go(raw: String) {
        val url = browserUrlFor(raw)
        if (url.isEmpty()) {
            notice = "先输入网址或要搜的内容"
            return
        }
        rememberInput(url)
        openExact(url)
    }

    /** 把界面恢复成书签首页的样子（不动 WebView，标签由会话自己收）。 */
    fun backToBookmarks() {
        showingWeb = false
        currentUrl = ""
        loading = false
        tapLoading = false
        address = TextFieldValue("")
        pageTitle = ""
        // 页面摘掉时输入框不会再报一次失焦：这一位不归零，下次进网页的地址回填会被它挡掉
        addressFocused = false
    }

    fun parkHome() {
        session.park()
        backToBookmarks()
        focus.clearFocus()
    }

    /** 抽屉标题行那个加号：新建一个空白标签，光标直接落在地址栏。 */
    fun openBlankTab() {
        drawerOpen = false
        session.newTab()
        wantsAddressFocus = true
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
            if (url.isEmpty() || url.startsWith("http://") || url.startsWith("https://")) {
                currentUrl = url
                if (!addressFocused) address = TextFieldValue(url, TextRange(0))
            }
        }
        session.onLoading = { loading = it }
        session.onTapLoading = { tapLoading = it }
        session.onTitle = { title ->
            pageTitle = title
            if (title.isNotBlank() && !title.startsWith("http")) {
                session.web?.contentDescription = title
            }
        }
        session.onNotice = { notice = it }
        session.onLoginFound = { loginFound = it }
        session.onTabs = { list, active, inPage ->
            // 切了标签：地址栏归新页。上一页光标里留着的半截地址会把回填挡住
            if (active != activeTabId) {
                addressFocused = false
                focus.clearFocus()
            }
            tabsInfo = list
            activeTabId = active
            // 只有会话真的在网页态才翻页：收起（park）时后台标签刷新标题，不该把人拽回网页
            showingWeb = inPage && active >= 0
        }
        session.onEmpty = {
            backToBookmarks()
            focus.clearFocus()
        }
    }

    LaunchedEffect(Unit) {
        loadBookmarks()
    }

    // 书签图标：按站点各抓一次（浏览时已经抓到的那张直接用，不再下载）。抓不到就留空，列表用第一个字顶上
    LaunchedEffect(bookmarks, showingWeb) {
        for (site in bookmarks.mapNotNull { siteRootOf(it.url) }.distinct()) {
            // 刚在网页里抓到的图标（同站）直接拿走：回首页立刻是从网页带回来的那张
            val cached = session.cachedIcon(site)
            if (cached != null) {
                bookmarkIcons[site] = cached
                continue
            }
            if (bookmarkIcons.containsKey(site)) continue
            bookmarkIcons[site] = session.loadIcon(site)
        }
    }

    // 空闲预热 WebView 内核：书签首页先出图，再让一小会儿才建 WebView。
    // Chromium 的初始化和渲染进程都在主线程起，跟首帧抢就是"打开 App 慢半拍"的由来；
    // 预热只建内核（about:blank 拉起渲染进程），不进场、不碰地址栏与页面状态。
    // 预热完再把上次的普通标签恢复成列表（只记地址，点开才载入）。
    LaunchedEffect(Unit) {
        withFrameNanos { }      // 首帧已经提交
        delay(600)              // 书签卡与图标解码先落地
        session.warm(context)
        session.restoreTabs()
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

    // 进度条最短可见时间：刷新多半直接命中缓存，一帧就结束，3dp 的线等于没出现过
    var loadingShown by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) {
            loadingShown = true
        } else if (loadingShown) {
            delay(600)
            loadingShown = false
        }
    }

    // 离开浏览页就收掉 WebView（先按回书签首页口径清历史/表单，再销毁）
    DisposableEffect(Unit) {
        onDispose { session.close() }
    }

    // 返回优先级：先收抽屉，再退设置页，网页里先退历史；退不动就收起网页回书签首页。
    // 标签永远不因为"返回"被关掉——只有抽屉里的 X 和网页自己的 window.close 才关标签。
    BackHandler(enabled = drawerOpen || settingsOpen || showingWeb || external) {
        when {
            drawerOpen -> drawerOpen = false
            settingsOpen -> settingsOpen = false
            // 网页内还有上一级就先退一级（站外进来的也一样：点进去好几层了却直接退出 App 会很意外）
            session.canGoBack() -> session.goBack()
            external -> context.findActivity()?.finish()
            else -> parkHome()
        }
    }

    val bookmarked = currentUrl.isNotEmpty() && bookmarks.any { it.url == currentUrl }

    // 输入框展开时的候选：没敲字给最近 6 条，敲了字就按内容过滤（大小写不敏感）
    val suggestions = if (!addressFocused) {
        emptyList()
    } else {
        val q = address.text.trim()
        inputHistory
            .filter { q.isEmpty() || it.contains(q, ignoreCase = true) }
            .take(MaxInputHistory)
    }

    val screenWidth = LocalConfiguration.current.screenWidthDp.dp

    // 侧栏与方寸同一套标准：平板常驻展开（docked、可收起），手机浮层、默认收起；
    // 开合入口都是面板外沿的把手，页头不再放「标签页」按钮（2026-11-18 用户定）
    val wide = screenWidth >= FathomBreakpoint.tablet
    // 平板：常驻栏展开/收起；手机：浮层展开/收起。
    // 浏览器平板默认收起（2026-11-18 用户定）：网页优先吃满宽度，要看标签再点把手
    var sidebarOpen by remember { mutableStateOf(false) }
    val drawerWidth = FathomDrawerWidth.of(screenWidth)
    val openSettings = {
        drawerOpen = false
        settingsOpen = true
    }
    // 面板内容与脚栏抽一份：平板常驻栏与手机浮层共用，不写两遍
    val drawerContent: @Composable () -> Unit = {
        TabDrawer(
            tabs = tabsInfo,
            activeId = activeTabId,
            onPick = { id ->
                session.selectTab(id)
                drawerOpen = false
            },
            onClose = { id -> session.closeTab(id) },
            onHome = {
                drawerOpen = false
                parkHome()
            },
        )
    }

    Box(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            // 平板：常驻在内容左侧，默认展开；点把手收起后这一栏完全让出来，正文自己补满
            if (wide) {
                FathomDrawer(
                    visible = sidebarOpen,
                    onDismiss = { sidebarOpen = false },
                    side = FathomDrawerSide.Start,
                    width = drawerWidth,
                    docked = true,
                    toggle = FathomDrawerToggle.Handle,
                    onToggle = { sidebarOpen = !sidebarOpen },
                    onSettings = openSettings,
                    content = drawerContent,
                )
            }
            Box(Modifier.weight(1f).fillMaxSize()) {
                when {
                    showingWeb -> Column(
                        Modifier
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
                                // 点进输入框只把光标放到末尾：不选中、不清空，已经敲进去的内容原样留着
                                if (gained) {
                                    address = address.copy(selection = TextRange(address.text.length))
                                }
                            },
                            onGo = { go(address.text) },
                            // 手机上把手浮在页面最左，整排从它右边开始；平板侧栏常驻，不用让
                            startInset = FathomDrawerHandleWidth + FathomSpace.sm,
                            onAdd = if (currentUrl.isNotEmpty() && !bookmarked) {
                                { scope.launch { saveBookmark(null, currentUrl, pageTitle, "已加入书签") } }
                            } else null,
                            onReload = {
                                loading = true
                                session.reload()
                            },
                            onNewTab = { openBlankTab() },
                            notice = notice,
                            suggestions = suggestions,
                            onPickSuggestion = { go(it) },
                            focusRequester = addressRequester,
                        )
                        // 加载状态单独占页面区最上沿一行：WebView 是真实子 View，画在 Compose 内容之上，
                        // 贴着它画的进度条会被整块盖住——黑屏时什么都看不到，所以不能放进下面的 Box 里。
                        // 不做淡入：页面几百毫秒就到位时，淡入等于整段动画都被吃掉，用户看不到任何反应。
                        if (loadingShown || tapLoading) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp),
                                color = FathomColors.Accent,
                                trackColor = FathomColors.PanelDark,
                                strokeCap = StrokeCap.Butt,
                                gapSize = 0.dp,
                            )
                        }
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            AndroidView(
                                // 所有标签页的 WebView 都住在这个宿主里，切换只改可见性（不重挂、不重建）
                                factory = { ctx -> session.attachHost(ctx) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    else -> FathomPullRefresh(
                        refreshing = bookmarksLoading,
                        onRefresh = {
                            bookmarksLoading = true
                            scope.launch { loadBookmarks() }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .background(FathomColors.Bg)
                                .let { if (insetTop) it.statusBarsPadding() else it },
                        ) {
                            // 首页顶栏与网页页同一套：地址输入 + 最右新建标签，一整排，不再分两行
                            AddressStrip(
                                value = address,
                                onValueChange = { address = it },
                                onFocus = { focus ->
                                    val gained = focus && !addressFocused
                                    addressFocused = focus
                                    // 点进输入框只把光标放到末尾：不选中、不清空，已经敲进去的内容原样留着
                                    if (gained) {
                                        address = address.copy(selection = TextRange(address.text.length))
                                    }
                                },
                                onGo = { go(address.text) },
                                startInset = FathomDrawerHandleWidth + FathomSpace.sm,
                                onAdd = null,
                                onReload = null,
                                onNewTab = { openBlankTab() },
                                notice = notice,
                                suggestions = suggestions,
                                onPickSuggestion = { go(it) },
                                focusRequester = addressRequester,
                            )
                            Box(Modifier.fillMaxWidth().weight(1f)) {
                                BookmarkList(
                                    bookmarks = bookmarks,
                                    loading = bookmarksLoading,
                                    error = bookmarksError,
                                    icons = bookmarkIcons,
                                    onOpen = { openExact(it) },
                                    onLongPress = { editing = it },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 设置页盖在书签首页/网页之上：底层页面原地不动，WebView 不被拆掉重挂，
        // 返回时向右滑出（与方寸子页面同一个转场，2026-11-17 用户提）。
        FathomPageLayer(visible = settingsOpen) {
            BrowserSettingsPage(
                onBack = { settingsOpen = false },
                insetTop = insetTop,
            )
        }

        // 手机：浮层侧栏，默认收起；入口与平板同一套把手
        if (!wide) {
            FathomDrawer(
                visible = drawerOpen,
                onDismiss = { drawerOpen = false },
                side = FathomDrawerSide.Start,
                width = drawerWidth,
                toggle = FathomDrawerToggle.Handle,
                onToggle = { drawerOpen = !drawerOpen },
                onSettings = openSettings,
                content = drawerContent,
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
}

/** 抽屉里的标签列表：左上角是回书签首页，前面是网页图标，标题一行（网页 title），当前页高亮，右侧 X 关闭。 */
@Composable
private fun TabDrawer(
    tabs: List<BrowserSession.TabInfo>,
    activeId: Int,
    onPick: (Int) -> Unit,
    onClose: (Int) -> Unit,
    onHome: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        // 回书签首页：原来在页头的房子，挪到抽屉最左上角（不占页面顶栏那一格）
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = FathomSpace.xs,
                    top = FathomSpace.xs,
                    end = FathomSpace.lg,
                    bottom = FathomSpace.xxs,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphButton(R.drawable.ic_home, "书签首页", onHome)
            Spacer(Modifier.weight(1f))
            Text(
                text = "${tabs.size} 个标签页",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
        }
        if (tabs.isEmpty()) {
            Text(
                text = "暂无标签页",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
                modifier = Modifier.padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
            )
            return@Column
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = FathomSpace.sm,
                end = FathomSpace.sm,
                bottom = FathomSpace.md,
            ),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
        ) {
            items(tabs, key = { it.id }) { tab ->
                TabDrawerRow(
                    tab = tab,
                    active = tab.id == activeId,
                    onPick = { onPick(tab.id) },
                    onClose = { onClose(tab.id) },
                )
            }
        }
    }
}

@Composable
private fun TabDrawerRow(
    tab: BrowserSession.TabInfo,
    active: Boolean,
    onPick: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (active) FathomColors.AccentSoft else Color.Transparent)
            .clickable(role = Role.Button, onClick = onPick)
            .padding(
                start = FathomSpace.sm,
                end = FathomSpace.xxs,
                top = FathomSpace.xs,
                bottom = FathomSpace.xs,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TabFavicon(tab.icon)
        Text(
            // 网页标题；还没拿到标题（正在载入）就退化成域名，绝不把整条 URL 塞进来
            text = tab.title.ifBlank { browserHost(tab.url) ?: "空白页" },
            // 与会话抽屉同一个字号档：正文 13.5sp
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (active) FathomColors.AccentHi else FathomColors.FgSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = FathomSpace.md, end = FathomSpace.xs),
        )
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(FathomRadius.row))
                .clickable(role = Role.Button, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = "关闭标签",
                colorFilter = ColorFilter.tint(FathomColors.Muted),
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

/** 标签行前面的网页图标；网页没给 favicon 时落一个小圆点，不留空、也不假装有图。 */
@Composable
private fun TabFavicon(icon: Bitmap?) {
    val image = remember(icon) { icon?.asImageBitmap() }
    Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(18.dp),
            )
        } else {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(FathomColors.MutedDim),
            )
        }
    }
}

/**
 * 地址输入框的高度：38dp，与侧栏把手同高（2026-11-18 用户定）。
 *
 * 定死高度、文字上下居中，不再用垂直内边距撑——那样字号一改框高就跟着变。
 */
private val AddressFieldHeight = 38.dp

/** 地址栏横条（书签首页与网页页共用）：整页只有这一排操作，App 的返回钮就在这一排里。 */
@Composable
private fun AddressStrip(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onFocus: (Boolean) -> Unit,
    onGo: () -> Unit,
    /** 手机档页头最左要让出来的宽度：侧栏把手浮在那里，地址框从它右边开始。 */
    startInset: Dp,
    onAdd: (() -> Unit)?,
    onReload: (() -> Unit)?,
    /** 新建标签：整排最右端那个加号（刷新右边）。 */
    onNewTab: (() -> Unit)?,
    notice: String?,
    /** 输入框展开时的候选：最近输入的记录（空输入时全给，敲了字就按输入过滤）；空列表不展开。 */
    suggestions: List<String>,
    onPickSuggestion: (String) -> Unit,
    /** 新建标签后要把光标送进输入框。 */
    focusRequester: FocusRequester,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = FathomSpace.md + startInset,
                    top = FathomSpace.xs,
                    end = FathomSpace.md,
                    bottom = FathomSpace.xs,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
                    .focusRequester(focusRequester)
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
                    // 框高定死 38dp（与侧栏把手同高），文字上下居中；不再靠垂直内边距撑
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(AddressFieldHeight)
                            .clip(RoundedCornerShape(FathomRadius.row))
                            .background(FathomColors.PanelDark)
                            .padding(horizontal = FathomSpace.md),
                        contentAlignment = Alignment.CenterStart,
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
            // 新建标签固定压在最右端：一排里最后一个钮，位置不随书签/刷新有无而变
            if (onNewTab != null) GlyphButton(R.drawable.ic_tab_new, "新建标签", onNewTab)
        }
        // 输入时候选：空输入给最近 6 条，敲了字就按内容过滤。点一条直接打开
        if (suggestions.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FathomSpace.md, vertical = FathomSpace.xxs)
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(FathomColors.PanelDark),
            ) {
                suggestions.forEach { item ->
                    Text(
                        text = item,
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.FgSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onPickSuggestion(item) }
                            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm),
                    )
                }
            }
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
    icons: Map<String, Bitmap?>,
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
                    icon = icons[siteRootOf(bookmark.url)],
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
    icon: Bitmap?,
    wide: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val view = LocalView.current
    Row(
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
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookmarkMark(icon = icon, title = bookmark.title.ifBlank { bookmark.host })
        Column(Modifier.weight(1f).padding(start = FathomSpace.md)) {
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
}

/**
 * 书签前面的图标位：抓到 favicon 就画图，抓不到（或这个站根本没给）就用标题第一个字顶上。
 * 不画空白方块：没有图时文字标识一眼能认，也和抽屉里的标签行区分开。
 */
@Composable
private fun BookmarkMark(icon: Bitmap?, title: String) {
    val image = remember(icon) { icon?.asImageBitmap() }
    Box(
        Modifier
            .size(26.dp)
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.PanelDark),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(18.dp),
            )
        } else {
            Text(
                text = title.trim().take(1).uppercase(),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.FgSoft,
            )
        }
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

/** 站点根（协议＋主机＋端口）：`https://a.com/x?y` → `https://a.com`；图标缓存与 favicon 兜底都按它归并。 */
private fun siteRootOf(url: String): String? = try {
    val u = URL(url)
    if (u.protocol == "http" || u.protocol == "https") "${u.protocol}://${u.authority}" else null
} catch (_: Exception) {
    null
}


/** 输入框口径（2026-11-13 用户定）：像地址就直接跳，否则用 Google 搜（2026-11-17 从必应改）。 */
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
        else -> "https://www.google.com/search?q=" + URLEncoder.encode(s, "UTF-8")
    }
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

/** 普通标签的存档键：地址 + 网页图标，无痕标签永远不进来。 */
private const val KeyTabs = "normal_tabs"

/** 恢复上限：存档再长也只恢复这么多，别让一次冷启动建出一摞 WebView。 */
private const val MaxRestoredTabs = 8

/** 标签存档格式版本：v2 起图标带"同源保证"，v1 存档里的图标一律不认（可能张冠李戴）。 */
private const val ArchiveVersion = 2

/** 站点图标的磁盘缓存：重启后书签列表与标签抽屉不用重抓，先闪一下首字／圆点再换图。 */
private const val PrefsIcons = "browser_icons"
private const val KeyIconCache = "site_icons"

/** 磁盘缓存上限：按最近使用留这么多站，多了从最旧的开始丢。 */
private const val MaxCachedIcons = 120

/** 地址输入历史上限：输入框展开最多列这么多条，缓存里也只留这么多条（多的最旧的直接丢）。 */
private const val MaxInputHistory = 6

/** 读地址输入历史（最近在前）。存坏的当没有，不让一条脏数据把输入框卡死。 */
private fun loadInputHistory(prefs: android.content.SharedPreferences): List<String> =
    runCatching {
        val raw = prefs.getString("recent", null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length())
            .mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
    }.getOrDefault(emptyList()).take(MaxInputHistory)

private fun saveInputHistory(prefs: android.content.SharedPreferences, list: List<String>) {
    val arr = JSONArray()
    list.take(MaxInputHistory).forEach { arr.put(it) }
    prefs.edit().putString("recent", arr.toString()).apply()
}

/** 让网页把 favicon 画成 32px 的 PNG 交回来：ICO 这类格式内核能解，BitmapFactory 解不了。 */
private const val IconGrabJs =
    "(function(){" +
    "if(window.__fathomIcon!==undefined)return;" +
    "window.__fathomIcon='';" +
    "function finish(c){try{var d=c.getContext('2d').getImageData(0,0,32,32).data;var ok=false;" +
    "for(var i=3;i<d.length;i+=4){if(d[i]>8){ok=true;break}}" +
    "if(ok)window.__fathomIcon=c.toDataURL('image/png');}catch(e){}}" +
    "function paint(im){var w=im.naturalWidth||0,h=im.naturalHeight||0;if(!w||!h){w=256;h=256;}" +
    "var c=document.createElement('canvas');c.width=32;c.height=32;" +
    "var x=c.getContext('2d');var k=Math.min(32/w,32/h);" +
    "x.drawImage(im,(32-w*k)/2,(32-h*k)/2,w*k,h*k);finish(c);}" +
    "function grab(u){if(!u)return;" +
    "if(/\\.svg(\\?|#|$)/i.test(u)){" +
    "fetch(u).then(function(r){return r.text()}).then(function(t){" +
    "if(!/width\\s*=/.test(t.slice(0,400)))t=t.replace(/<svg/i,'<svg width=\"256\" height=\"256\"');" +
    "var im=new Image();im.onload=function(){paint(im)};" +
    "im.src=URL.createObjectURL(new Blob([t],{type:'image/svg+xml'}));}).catch(function(){});" +
    "return;}" +
    "var i2=new Image();i2.onload=function(){paint(i2)};i2.src=u;}" +
    "var l=document.querySelector(\"link[rel~='icon'],link[rel='shortcut icon'],link[rel='apple-touch-icon']\");" +
    "grab(l&&l.href?l.href:(location.origin+'/favicon.ico'));" +
    "})()"

/**
 * 存档一条 = 地址 + 网页图标（PNG 的 base64；没拿到图标就只存地址）。
 *
 * `v` 是存档格式版本：v2 起才保证"图与会话里那一站同源"。更早的存档里可能有跨站贴错的图
 * （旧版抓图回调没校验文档地址），读的时候直接丢掉它们的图标，地址照旧恢复。
 */
private fun encodeArchive(items: List<Pair<String, Bitmap?>>): String {
    val arr = JSONArray()
    items.forEach { (url, icon) ->
        val obj = JSONObject().put("u", url).put("v", ArchiveVersion)
        icon?.let { bmp -> bitmapToBase64(bmp)?.let { obj.put("i", it) } }
        arr.put(obj)
    }
    return arr.toString()
}

/** 读存档：也认早期「纯地址字符串」的老格式；顺手滤掉非 http 的条目。 */
private fun decodeArchive(raw: String): List<Pair<String, Bitmap?>> {
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val obj = arr.optJSONObject(i)
        val url = if (obj != null) obj.optString("u") else arr.optString(i)
        if (!url.startsWith("http://") && !url.startsWith("https://")) return@mapNotNull null
        val icon = obj?.optString("i")?.takeIf { it.isNotEmpty() && obj.optInt("v") >= ArchiveVersion }
            ?.let { base64ToBitmap(it) }
        url to icon
    }
}

private fun bitmapToBase64(bitmap: Bitmap): String? = runCatching {
    // 抽屉里只有 18dp，按 64px 封顶存：有的站点 favicon 是 192px 大图，原样存会把 prefs 撑胖
    val scaled = if (maxOf(bitmap.width, bitmap.height) > 64) {
        val ratio = 64f / maxOf(bitmap.width, bitmap.height)
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    } else {
        bitmap
    }
    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
    Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}.getOrNull()

private fun base64ToBitmap(raw: String): Bitmap? = runCatching {
    val bytes = Base64.decode(raw, Base64.NO_WRAP)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()

/**
 * 浏览器会话：WebView 本体、客户端回调、下载、密钥库填充。
 *
 * 与旧 openBrowserPage 一一对应，只是把 UI 通知换成回调（由 Compose 侧落成状态）。
 * 不注入任何 JS 桥：@JavascriptInterface 等于把设备能力开给任意网页。
 */
private class BrowserSession(
    private val context: Context,
    incognitoMode: Boolean = false,
) {
    /**
     * 当前标签集合是不是「无痕」。
     *
     * 无痕标签只在内存里活着：不写盘、不参与恢复，无痕会话一结束（关掉开关、关掉 App）
     * 整批销毁——不靠"退出时去删"，那个时机根本靠不住，进程随时没了。
     */
    var incognito: Boolean = incognitoMode
        private set

    /** 普通标签的存档（地址 + 网页图标）；无痕标签永远不进来。 */
    private val prefs = context.getSharedPreferences("browser_tabs", Context.MODE_PRIVATE)
    private var savedArchive: String = ""

    /**
     * 网页已收起、人在书签首页。这时后台标签的加载/标题/地址回调一律不碰界面，
     * 否则一个后台页加载完成就会把用户从书签首页拽回网页。
     */
    private var parked = false

    /** 恢复存档时让 [openTab] 不要顺手把第一个标签激活（激活就会去载入页面）。 */
    private var restoring = false

    /** 会话自己的作用域：退页那一下的最后一次凭证推送不能跟着组合一起被取消。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var onAddress: (String) -> Unit = {}
    var onLoading: (Boolean) -> Unit = {}
    /** 点下去先亮、猜错再撤的那条加载线：与 [onLoading] 分开，撤的时候不必等最短可见时间。 */
    var onTapLoading: (Boolean) -> Unit = {}
    var onTitle: (String) -> Unit = {}
    var onNotice: (String) -> Unit = {}
    var onLoginFound: (BrowserLogin) -> Unit = {}
    /** 标签列表（含当前是哪一个、会话是否在网页态）变了：抽屉与页头照它画。 */
    var onTabs: (List<TabInfo>, Int, Boolean) -> Unit = { _, _, _ -> }
    /** 最后一个标签被关掉：界面该回书签首页了。 */
    var onEmpty: () -> Unit = {}

    /** 当前标签的 WebView：界面与大多数操作都只认这一个。 */
    val web: WebView?
        get() = tabs.firstOrNull { it.id == activeId }?.web

    /** 已经发出、还没提交完成的这次导航地址：刷新要靠它，不能靠 WebView 的"上一份文档"。 */
    private var navigating: String? = null

    /** 手指抬起来那一刻先亮加载条：猜这一下是不是跳转，猜错就撤（见 [probeTap]）。 */
    private var tapProbe: Runnable? = null

    /**
     * 用户导航票据：每发生一次"人要走"的动作（点链接、地址栏、返回、回书签页）就 +1。
     *
     * 密钥库填充是异步回来的，落地时如果票据变了，说明用户已经往下走了，
     * 就别再往旧页面上动作（2026-11-17 实测：异步回填把刚点出去的新导航掐掉）。
     */
    private var navTicket = 0

    /** 真加载的重启兜底：拦截到跳转后最多等这么久，页面还没开始加载就把加载条撤掉。 */
    private var loadingWatchdog: Runnable? = null

    /**
     * 点一下就把加载条亮出来，不等 `onPageStarted`。
     *
     * WebView 的 `onPageStarted` 要等主框架真正发出请求才回调：页面用 JS 拼地址、
     * 走测量跳转、或者只是首包慢，这几百毫秒到几秒里界面完全没有反馈，
     * 用户的感觉就是"点了没反应，半天才跳"。所以抬手指就先亮，真开始加载就交接给它；
     * 猜错（点的是输入框、按钮、纯文字）就按 [TAP_PROBE_MS] 撤掉，不留一条常亮的线。
     */
    private fun probeTap() {
        if (navigating != null) return          // 已经在等页面，别重复亮
        clearTapProbe()
        onTapLoading(true)
        val w = web ?: return
        val undo = Runnable {
            tapProbe = null
            onTapLoading(false)                 // 猜错：这一下不是跳转，撤掉
        }
        tapProbe = undo
        w.postDelayed(undo, TAP_PROBE_MS)
    }

    /** 拨掉"猜的加载条"：真加载接手时它已经被 [onLoading] 顶上了，所以这里一律撤。 */
    private fun clearTapProbe() {
        tapProbe?.let { web?.removeCallbacks(it) }
        tapProbe = null
        onTapLoading(false)
    }

    /**
     * 已经确定要跳了（`shouldOverrideUrlLoading` 拦到 http 跳转）：把加载条从"猜"转成"真"。
     *
     * 这一步比 `onPageStarted` 早：点下去到主框架真正发出请求之间还可能隔着几百毫秒，
     * 期间加载条不能灭。留一个兜底，万一这次跳转被中途掐掉，不会让加载条一直挂着。
     */
    private fun beginNavFeedback() {
        clearTapProbe()
        onLoading(true)
        if (loadingWatchdog != null) return
        val w = web ?: return
        val guard = Runnable {
            loadingWatchdog = null
            if (navigating == null) onLoading(false)
        }
        loadingWatchdog = guard
        w.postDelayed(guard, FEEDBACK_TIMEOUT_MS)
    }

    private fun cancelNavFeedbackWatchdog() {
        loadingWatchdog?.let { web?.removeCallbacks(it) }
        loadingWatchdog = null
    }

    private val SAVE_PROMPT_PREFIX = "__guard_save__"
    private var savePromptOpen = false
    private val savedSignatures = HashSet<String>()

    // 密钥库：主动填充（只有宿主域名对上条目才动作）
    private var vaultSession: String? = null
    private var vaultSessionAt = 0L
    private var vaultItems: JSONArray = JSONArray()
    private var vaultInFlight = false
    private val vaultQueriedAt = HashMap<String, Long>()
    private val vaultFilledHosts = HashSet<String>()

    /** 网页图标：同一域名只取一次（抽屉里同站的几个标签共用一张）；null 也记着，表示查过、没有。 */
    private val hostIcons = HashMap<String, Bitmap?>()
    private val iconLoading = HashMap<Int, String>()

    /** 磁盘上的站点图标（`站点 -> base64`）：懒加载一次，写回时整份落盘。 */
    private val iconStore by lazy { context.getSharedPreferences(PrefsIcons, Context.MODE_PRIVATE) }
    private val iconDisk = LinkedHashMap<String, String>()
    private var iconDiskLoaded = false

    /** 磁盘缓存里解不出来的站：记一笔，别每次画列表都重试。 */
    private val iconDiskMisses = HashSet<String>()

    /** 书签图标抓过但没有的站点：翻来翻去不重复打空枪。 */
    private val iconMisses = HashSet<String>()

    // ---- WebView 本体 ----

    private fun newWeb(ctx: Context): WebView {
        val w = WebView(ctx)
        // Compose 的 AndroidView 默认按 WRAP_CONTENT 把子 View 挂进来，WebView 第一次量到的高度是 0，
        // Chromium 就按这个 0 定死了布局视口——网页里的 100vh/vh 全算成 0，整页高度塌成一片黑。
        // 显式给 MATCH_PARENT，视口才拿到真实高度（实测：给了 728px，不给是 0）。
        w.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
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
            // 登录完"不跳转"多半是新窗口被丢掉：由 onCreateWindow 接成新标签（WebView 传不了 opener，
            // 但至少窗口是真的、页面能跑完）
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = true
            // 网页正文按 CSS 16px 起步，App 正文是 13.5sp：压到 84% 两边才一样大。
            // 系统与 App 字号倍率走 Configuration.fontScale，两边同比例放大，这里只补差值
            textZoom = WEB_TEXT_ZOOM
            // 伪装成 Android Chrome：默认 UA 带 "; wv" 与 "Version/4.0"，
            // Google 的 OAuth 会一眼识别成内嵌浏览器并拒绝登录
            userAgentString = "Mozilla/5.0 (Linux; Android " + Build.VERSION.RELEASE +
                "; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        }
        w.setBackgroundColor(FathomColors.Bg.toArgb())
        // 网页深浅跟 App 走：浅色主题必须显式关掉系统强制反色，否则 WebView 仍会把白底页面弄黑。
        // 33 起 forceDark 失效，改用 algorithmic darkening 同名开关
        val dark = BrowserTheme.dark
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                w.settings.setAlgorithmicDarkeningAllowed(dark)
            } catch (_: Throwable) {
            }
        } else if (Build.VERSION.SDK_INT >= 29) {
            try {
                w.settings.forceDark =
                    if (dark) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF
            } catch (_: Throwable) {
            }
        }
        return w
    }

    /**
     * 空闲预热：只把内核与渲染进程拉起来（载 about:blank 占位），不进场。
     *
     * 已经在看网页时什么都不做——否则会把用户正在读的页面顶掉。
     */
    fun warm(ctx: Context) {
        if (tabs.isNotEmpty() || spare != null) return
        spare = newWeb(ctx).also { it.loadUrl("about:blank") }
    }

    /**
     * Compose 网页区的宿主：一个 FrameLayout，所有标签页的 WebView 都住在这里。
     *
     * 切换标签只改可见性——不重挂、不重建，网页的滚动位置和 JS 状态都留着。
     */
    fun attachHost(ctx: Context): ViewGroup {
        val frame = FrameLayout(ctx)
        frame.layoutParams = matchParent()
        host = frame
        if (activeId < 0) openTab(ctx, activate = true)
        tabs.forEach { t ->
            if (t.web.parent !== frame) {
                (t.web.parent as? ViewGroup)?.removeView(t.web)
                frame.addView(t.web, matchParent())
            }
            val on = t.id == activeId && t.incognito == incognito
            t.web.visibility = if (on) View.VISIBLE else View.GONE
        }
        return frame
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT,
        FrameLayout.LayoutParams.MATCH_PARENT,
    )

    /** 只有"当前集合的当前页"才允许动界面；网页收起在书签首页时（[parked]）一律不动。 */
    private fun isActive(tab: Tab) = tab.id == activeId && tab.incognito == incognito && !parked

    /** 抽屉里的一行标签：标题、地址、网页图标，不把 WebView 交出去。 */
    class TabInfo(val id: Int, val title: String, val url: String, val icon: Bitmap?)

    private class Tab(val id: Int, val web: WebView, val incognito: Boolean) {
        var title: String = ""
        var url: String = ""
        var navigating: String? = null
        /** 网页图标（favicon）：网页自己报上来的那一张，没报就留空。 */
        var icon: Bitmap? = null
        /**
         * [icon] 是哪一站的图。
         *
         * 不能拿 `tab.url` 当"图属于谁"来比：`load()` 一进新地址就先把 `tab.url` 改掉，
         * `onPageStarted` 里再比 `next` 与 `tab.url` 永远相等，换站的图标清不掉，
         * 新页就顶着上一站的图标。所以图自己记一个站名，谁画的写谁。
         */
        var iconSite: String? = null
        /** 重启恢复出来的标签先记着地址、不载入：点开那一刻才发请求。 */
        var pending: String? = null
        /** 谁开出来的（window.open / target=_blank）：关掉这一页就回它。 */
        var openerId: Int = -1
    }

    private val tabs = ArrayList<Tab>()
    private var activeId = -1
    private var nextTabId = 1
    private var host: ViewGroup? = null

    /** 回书签首页时留下的那一个 WebView：下次进网页直接复用，省掉一遍内核初始化。 */
    private var spare: WebView? = null

    /**
     * 一个新标签 = 一个真 WebView。新窗口（window.open / target=_blank）也走这里。
     *
     * 注意：WebView 的弹窗子窗口拿不到 window.opener（实测为 null，Chromium 不跨窗口传），
     * 所以不指望"授权完跳回原页"这一手；能保住的是"—关掉子页就回开它的那一个标签"。
     */
    private fun openTab(ctx: Context, activate: Boolean, openerId: Int = -1): Tab {
        val tab = Tab(nextTabId++, takeWeb(ctx), incognito)
        tab.openerId = openerId
        tabs.add(tab)
        wire(tab)
        host?.let { h ->
            (tab.web.parent as? ViewGroup)?.removeView(tab.web)
            h.addView(tab.web, matchParent())
        }
        val on = activate || (activeId < 0 && !restoring)
        tab.web.visibility = if (on) View.VISIBLE else View.GONE
        if (on) {
            parked = false
            setActive(tab.id)
        } else publishTabs()
        return tab
    }

    private fun takeWeb(ctx: Context): WebView = spare?.also {
        spare = null
    } ?: newWeb(ctx)

    /** 标签列表变了（新开/关闭/切页/标题变）：把快照交给 Compose，抽屉照着画。 */
    private fun publishTabs() {
        val list = tabs.asSequence()
            .filter { it.incognito == incognito }
            .map { t ->
                val url = t.url.ifBlank { t.pending.orEmpty() }
                TabInfo(t.id, t.title, url, liveIcon(t, url))
            }
            .toList()
        onTabs(list, activeId, !parked)
        persistTabs()
    }

    /**
     * 普通标签的存档：地址 + 网页图标，无痕标签永远不进这个文件。
     *
     * 图标也要存：重启后标签是「待载入」的，页面没请求过就没有 favicon 可报，
     * 不存的话抽屉里一整排全变成小圆点。
     *
     * 无痕会话里不写盘：那一批标签根本不该在磁盘上留痕，也不需要退出时去删。
     */
    private fun persistTabs() {
        if (incognito) return
        if (restoring) return   // 恢复过程中不写：那时列表还是半截的
        val items = tabs.asSequence()
            .filter { !it.incognito }
            .map { t ->
                val url = t.url.ifBlank { t.pending.orEmpty() }
                url to liveIcon(t, url)
            }
            .filter { (url, _) -> isHttp(url) }
            .take(MaxRestoredTabs)
            .toList()
        val json = encodeArchive(items)
        if (json == savedArchive) return
        savedArchive = json
        prefs.edit().putString(KeyTabs, json).apply()
    }

    /**
     * 恢复上次的普通标签：只建标签、地址与图标，不预先载入（点开才发请求）。
     * 冷启动就落在无痕模式时不做——那一批标签属于普通会话，等切回去再恢复。
     */
    fun restoreTabs() {
        if (incognito) return
        if (tabs.any { !it.incognito }) return
        val raw = prefs.getString(KeyTabs, null) ?: return
        val entries = decodeArchive(raw)
        if (entries.isEmpty()) return
        savedArchive = raw
        restoring = true
        entries.forEach { (url, icon) ->
            openTab(context, activate = false).apply {
                this.url = url
                this.icon = icon
                this.iconSite = icon?.let { siteRootOf(url) }
                pending = url
            }
        }
        restoring = false
        // 不替用户挑"当前页"：首页点书签就该新开一个，别把恢复出来的那一页顶掉
        activeId = -1
        parked = true
        publishTabs()
    }

    /**
     * 翻无痕开关：切到的是一整套独立标签集合。
     *
     * 关掉无痕＝结束这次无痕会话——那批标签连同页面状态一起销毁，一条不留；
     * 它们本来就只在内存里，所以"关掉 App 就自动没了"是进程销毁自带的，不靠退出钩子。
     */
    fun setIncognito(on: Boolean) {
        if (on == incognito) return
        incognito = on
        if (on) {
            activeId = tabs.lastOrNull { it.incognito }?.id ?: -1
        } else {
            val doomed = tabs.filter { it.incognito }
            tabs.removeAll(doomed.toSet())
            doomed.forEach { t ->
                host?.removeView(t.web)
                destroyLater(t.web)
            }
            activeId = tabs.lastOrNull { !it.incognito }?.id ?: -1
            if (activeId < 0) restoreTabs()
        }
        parked = true
        tabs.forEach { it.web.visibility = View.GONE }
        clearTapProbe()
        cancelNavFeedbackWatchdog()
        onLoading(false)
        onAddress("")
        onTitle("")
        publishTabs()
    }

    /** 切到某个标签：改可见性，并把地址、标题、加载状态整体换成这一页的。 */
    fun selectTab(id: Int) {
        val tab = tabs.firstOrNull { it.id == id } ?: return
        if (id == activeId && !parked) return
        // 空白标签＝首页：切过去就停在书签页，不摆一块空 WebView
        if (isBlankTab(tab)) {
            parkOnTab(id)
            return
        }
        parked = false
        setActive(id)
    }

    /** 还没有地址的标签就是"空白页"：它由书签首页代理，绝不单独摆一块空 WebView。 */
    private fun isBlankTab(tab: Tab) = tab.url.isBlank() && tab.pending.isNullOrBlank()

    /** 新开一个空白标签：落在当前集合（普通/无痕）里、界面留在书签首页，地址栏空着等输入。 */
    fun newTab() {
        // 首页本身就是空白页：已经停在首页、当前页还是空标签时，再点一次不该凭空多出第二个首页
        if (parked && tabs.any { it.id == activeId && isBlankTab(it) }) return
        val tab = openTab(context, activate = false)
        parkOnTab(tab.id)
    }

    /** 把界面收到书签首页，并把 [id] 记成当前标签（空白标签、切到空白页都走这里）。 */
    private fun parkOnTab(id: Int) {
        activeId = id
        parked = true
        tabs.forEach { it.web.visibility = View.GONE }
        clearTapProbe()
        cancelNavFeedbackWatchdog()
        onLoading(false)
        onAddress("")
        onTitle("")
        publishTabs()
    }

    private fun setActive(id: Int) {
        activeId = id
        tabs.forEach { t ->
            t.web.visibility = if (t.id == id) View.VISIBLE else View.GONE
        }
        val tab = tabs.firstOrNull { it.id == id }
        // 收起在书签首页时只换"后台当前页"，别把地址栏/标题/加载条改成这一页的
        if (parked) {
            publishTabs()
            return
        }
        clearTapProbe()
        cancelNavFeedbackWatchdog()
        onLoading(tab?.navigating != null)
        onAddress(tab?.url.orEmpty())
        onTitle(tab?.title.orEmpty())
        // 恢复出来的标签到这一刻才真正载入
        tab?.pending?.let { url ->
            tab.pending = null
            tab.navigating = url
            tab.url = url
            onLoading(true)
            tab.web.loadUrl(url)
        }
        publishTabs()
    }

    /** 关掉一个标签：销毁它的 WebView；关的是当前页就切到隔壁，全没了就回书签首页。 */
    fun closeTab(id: Int) {
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx < 0) return
        // 同一个集合里的排位：关掉当前页后要退到它隔壁那一个
        val pos = tabs.take(idx).count { it.incognito == tabs[idx].incognito }
        val tab = tabs.removeAt(idx)
        host?.removeView(tab.web)
        destroyLater(tab.web)
        if (activeId != id) {
            publishTabs()
            return
        }
        activeId = -1
        // 这一页是 window.open 开出来的就回开它的那一个，否则退到同一集合的隔壁
        val siblings = tabs.filter { it.incognito == tab.incognito }
        val next = siblings.firstOrNull { it.id == tab.openerId }
            ?: siblings.getOrNull(pos.coerceAtMost(siblings.lastIndex))
        if (next != null) {
            // 隔壁是空白标签就停在书签首页，别为了一个空页把界面翻到网页态
            if (isBlankTab(next)) parkOnTab(next.id) else setActive(next.id)
            return
        }
        clearTapProbe()
        cancelNavFeedbackWatchdog()
        onLoading(false)
        onAddress("")
        onTitle("")
        publishTabs()
        onEmpty()
    }

    /** 给一个标签的 WebView 装客户端：回调都认住自己的 tab，只有当前页才动界面。 */
    private fun wire(tab: Tab) {
        val w = tab.web
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                if (isHttp(url)) {
                    tab.navigating = url
                    if (isActive(tab)) {
                        // 已经确定要跳：票据推进一格（后台同步从此不许 reload），加载条转成"真"
                        navTicket++
                        beginNavFeedback()
                    }
                    return false                        // 留在本页
                }
                openExternal(url)                      // mailto/tel/intent… 交系统
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (isActive(tab)) {
                    clearTapProbe()                 // 真加载接手，加载条改由 onLoading 管
                    cancelNavFeedbackWatchdog()     // 已经在加载了，兜底不用管了
                    onLoading(true)
                }
                // about:blank 是预热/回首页的占位页，不许顶进地址栏与标签标题
                url?.takeIf { isHttp(it) }?.let { next ->
                    // 换站就换图标：上一页的图不能跟到新页。比的是"图属于哪一站"（iconSite），
                    // 不是 tab.url——load() 进来时 tab.url 已经是新地址了
                    if (siteRootOf(next) != tab.iconSite) clearTabIcon(tab)
                    tab.url = next
                    if (isActive(tab)) onAddress(next)
                    publishTabs()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (isActive(tab)) {
                    clearTapProbe()
                    cancelNavFeedbackWatchdog()
                    onLoading(false)
                }
                // about:blank 是回书签首页时的占位页：不进地址栏、不同步，等真页面
                val real = url?.takeIf { isHttp(it) } ?: return
                tab.navigating = null
                tab.url = real
                if (isActive(tab)) onAddress(real)
                publishTabs()
                autoFill(tab, real)
                if (!tab.incognito) installSaveHook(view)
                ensureIcon(tab, view, real)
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
                if (isActive(tab)) {
                    clearTapProbe()
                    cancelNavFeedbackWatchdog()
                    onLoading(false)
                }
                // 只报主框架失败，子资源失败是常态
                if (request?.isForMainFrame != true) return
                tab.navigating = null
                // 主框架打不开：收起回书签首页并说明原因，不给用户留一块黑屏或空白
                if (!isActive(tab)) return
                val why = error?.description?.toString().orEmpty()
                onNotice("打不开：${why.ifBlank { "网络错误" }}")
                park()
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            /** 新窗口开成新标签：真人点出来的才接，广告弹窗丢掉。 */
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                if (!isUserGesture) return false
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val child = openTab(context, activate = true, openerId = tab.id)
                transport.webView = child.web
                resultMsg.sendToTarget()
                return true
            }

            /** 网页自己 window.close()：把对应标签关掉，别留一个空白页在列表里。 */
            override fun onCloseWindow(window: WebView?) {
                closeTab(tab.id)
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
                // 标题只做标签名与书签默认名，不往输入框里写内容
                val clean = (title ?: "").takeIf { it.isNotBlank() && !it.startsWith("http") }
                    ?: return
                tab.title = clean
                if (isActive(tab)) onTitle(clean)
                publishTabs()
            }

            /** 网页图标（favicon）：抽屉里每行标签前面那一张小图。硬件位图不能直接拷，退化成同一个引用。 */
            override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                val bitmap = icon ?: return
                // 回调可能晚到：只收当前页这个站的图标，旧页的图标不许盖到新页上
                val site = siteRootOf(tab.url) ?: return
                if (siteRootOf(view?.url.orEmpty()) != site) return
                // 已经在跳去别的站：这张图多半是上一页迟到的，收进来就会盖错站点
                if (tab.navigating?.let { siteRootOf(it) }?.let { it != site } == true) return
                val copy = runCatching {
                    bitmap.copy(bitmap.config ?: Bitmap.Config.ARGB_8888, false)
                }.getOrNull() ?: bitmap
                setTabIcon(tab, site, copy)
                cacheIcon(tab, site, copy)
                publishTabs()
            }
        }
        // 点一下就亮加载条：等 onPageStarted 会让人以为"点了没反应"。只观察，不消费事件。
        // 手指移动超过 touchSlop（滚动）或按住超过 350ms（长按/选字）都不算"点"。
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var downAt = 0L
        w.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    downAt = SystemClock.uptimeMillis()
                }
                MotionEvent.ACTION_UP -> {
                    val quick = SystemClock.uptimeMillis() - downAt <= TAP_MAX_MS
                    val still = abs(e.x - downX) <= slop && abs(e.y - downY) <= slop
                    if (quick && still) probeTap()
                }
            }
            false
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
    }

    /** 打开地址：落在当前标签；还没有标签就新开一个。 */
    fun load(url: String) {
        navTicket++
        parked = false
        val tab = tabs.firstOrNull { it.id == activeId } ?: openTab(context, activate = true)
        tab.pending = null
        tab.navigating = url
        tab.url = url
        tab.web.loadUrl(url)
        publishTabs()
        onAddress(url)
        onLoading(true)
    }

    fun reload() {
        val tab = tabs.firstOrNull { it.id == activeId } ?: return
        // 恢复出来还没载入过的标签：刷新＝把存档的地址载进来
        tab.pending?.let { url ->
            tab.pending = null
            tab.navigating = url
            tab.url = url
            tab.web.loadUrl(url)
            onLoading(true)
            return
        }
        // 这次导航还没提交完时不能调 reload()：它重载的是"上一份已提交的文档"——
        // 预热留下的是 about:blank，搜索中途点刷新就会把新地址丢掉、退回空白页，
        // 看上去就是"刷新变成了停止"。重发目标地址才是真的刷新。
        val inflight = tab.navigating
        if (inflight != null) tab.web.loadUrl(inflight) else tab.web.reload()
    }

    /** 当前页还有上一级吗：系统返回靠它决定是退网页还是收起网页。 */
    fun canGoBack(): Boolean =
        tabs.firstOrNull { it.id == activeId }?.web?.canGoBack() == true

    /**
     * 网页内的上一级：退一步历史。
     *
     * 页头房子不走这里——那是"收起网页回书签首页"，见 [park]。
     */
    fun goBack() {
        val tab = tabs.firstOrNull { it.id == activeId } ?: return
        if (!tab.web.canGoBack()) return
        navTicket++
        tab.web.goBack()
    }

    /**
     * 收起网页回书签首页：标签一个都不关，WebView 留在内存里待命。
     *
     * 这是"回首页"的唯一口径——标签只有人点 X（或网页自己 window.close）才会关，
     * 关掉 App 时整批跟着进程一起没了，所以不需要、也不该有"退出时去删"的动作。
     */
    fun park() {
        parked = true
        tabs.forEach { it.web.visibility = View.GONE }
        clearTapProbe()
        cancelNavFeedbackWatchdog()
        onLoading(false)
        publishTabs()
    }

    /** 退页：所有标签与备用 WebView 一起销毁（无痕标签没有任何落盘的东西，进程一走就干净）。 */
    fun close() {
        val all = tabs.toList()
        tabs.clear()
        activeId = -1
        all.forEach { t ->
            host?.removeView(t.web)
            destroyLater(t.web)
        }
        spare?.let { destroyLater(it) }
        spare = null
        host = null
    }

    // ---- 网页图标 ----

    /**
     * 网页图标：不是每个站都会走 [WebChromeClient.onReceivedIcon]——SVG 图标、图标由脚本后插、
     * 只给 ICO（BitmapFactory 根本解不了 ICO）都拿不到。所以让网页自己动手：
     * 把图标画进 canvas 转成 PNG 再交回来，内核认得的格式它都认得。
     *
     * 拿到的图按站点缓存，同一站点只做一次；挂在标签上，跟着普通标签一起进存档。
     */
    private fun ensureIcon(tab: Tab, view: WebView?, url: String) {
        val site = iconKey(url) ?: return
        // 图已经属于这一站就别再抓；图上带的站名对不上＝上一页的残留，继续往下抓新的
        if (tab.icon != null && tab.iconSite == site) return
        if (siteRootOf(tab.url) != site) return
        // 重启前抓过的站先用磁盘里那张，别为一个图再跑一趟网络
        (hostIcons[site] ?: diskIcon(site))?.let { cached ->
            setTabIcon(tab, site, cached)
            publishTabs()
            return
        }
        if (hostIcons.containsKey(site)) return    // 这一站查过、确实没有图
        val web = view ?: return
        // 同一个站已经在抓了就不重复抓；换站了就换成新这一趟（旧的那趟自己会退场）
        if (iconLoading[tab.id] == site) return
        iconLoading[tab.id] = site
        web.evaluateJavascript(IconGrabJs, null)
        waitIcon(tab, web, site, 0)
    }

    /**
     * 图标是异步画出来的：隔一会儿问一次 `window.__fathomIcon`，问几次还没有就走下载兜底。
     *
     * 连 `location.href` 一起问：抓图是异步的，页面可能已经跳到别的站。只带图的话，
     * 上一站的慢回调会被贴到这一站头上——表现就是"访问 B 之后 A 的图标被 B 覆盖，再也回不来"。
     */
    private fun waitIcon(tab: Tab, web: WebView, site: String, attempt: Int) {
        if (iconLoading[tab.id] != site) return    // 已经换站，这一趟作废
        if (tab.icon != null && tab.iconSite == site) {
            iconLoading.remove(tab.id)
            return
        }
        web.evaluateJavascript("[location.href,window.__fathomIcon||'']") { raw ->
            val pair = runCatching { JSONArray(raw) }.getOrNull()
            val page = pair?.optString(0).orEmpty()
            val drawn = pair?.optString(1).orEmpty()
            // 图不是这个文档画的：这一趟作废，一个字节都不许进站点缓存
            if (page.isNotEmpty() && siteRootOf(page) != site) {
                if (iconLoading[tab.id] == site) iconLoading.remove(tab.id)
                return@evaluateJavascript
            }
            if (drawn.startsWith("data:image")) {
                scope.launch {
                    val bmp = withContext(Dispatchers.IO) {
                        runCatching { fetchIcon(drawn) }.getOrNull()
                    }
                    storeIcon(tab, site, bmp)
                }
                return@evaluateJavascript
            }
            if (attempt < 4) {
                scope.launch {
                    delay(600)
                    waitIcon(tab, web, site, attempt + 1)
                }
                return@evaluateJavascript
            }
            // 页面这套走不通（图标在没开 CORS 的 CDN，canvas 被污染）：直接下载站点根下的 favicon.ico
            scope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    runCatching { fetchIcon("$site/favicon.ico") }.getOrNull()
                }
                storeIcon(tab, site, bmp)
            }
        }
    }

    /** 图标落地前再校一次站点：页面已经换走就整张丢掉，缓存与标签都不许被跨站的图占住。 */
    private fun storeIcon(tab: Tab, site: String, bmp: Bitmap?) {
        if (iconLoading[tab.id] == site) iconLoading.remove(tab.id)
        if (bmp == null) return
        if (siteRootOf(tab.url) != site) return
        cacheIcon(tab, site, bmp)
        setTabIcon(tab, site, bmp)
        publishTabs()
    }

    /** 给标签落一张图，同时记下它属于哪一站：站名对不上就整张不认。 */
    private fun setTabIcon(tab: Tab, site: String, bmp: Bitmap) {
        if (siteRootOf(tab.url) != site) return
        tab.icon = bmp
        tab.iconSite = site
    }

    /** 清掉标签上的图标与它的站名：换站时用，宁可暂时没有图，也不留上一站的图。 */
    private fun clearTabIcon(tab: Tab) {
        tab.icon = null
        tab.iconSite = null
    }

    /** 这个标签当前能对外显示的图标：只认"属于它当前这一站"的那张，别的站一律不显示。 */
    private fun liveIcon(tab: Tab, url: String): Bitmap? {
        val site = siteRootOf(url) ?: return null
        return tab.icon?.takeIf { tab.iconSite == site }
    }

    // ---- 图标磁盘缓存 ----

    /** 读一遍磁盘缓存（`站点 -> base64`）：第一次用到图标时才读，一个会话只读一次。 */
    private fun loadIconDisk() {
        if (iconDiskLoaded) return
        iconDiskLoaded = true
        val raw = iconStore.getString(KeyIconCache, null) ?: return
        runCatching { JSONArray(raw) }.getOrNull()?.let { arr ->
            for (i in 0 until arr.length()) {
                val pair = arr.optJSONArray(i) ?: continue
                val site = pair.optString(0)
                val b64 = pair.optString(1)
                if (site.isNotEmpty() && b64.isNotEmpty()) iconDisk[site] = b64
            }
        }
    }

    /**
     * 磁盘缓存里这一站的图：解开后顺手放进内存缓存。
     *
     * 磁盘是"上次抓到的"，内存是"这次确认过的"——内存里有就用内存的，
     * 否则才回磁盘找；解不出来的记一笔（[iconDiskMisses]），不每次重试。
     */
    private fun diskIcon(site: String): Bitmap? {
        hostIcons[site]?.let { return it }
        loadIconDisk()
        if (site in iconDiskMisses) return null
        val b64 = iconDisk[site] ?: return null
        val bmp = runCatching { base64ToBitmap(b64) }.getOrNull()
        if (bmp == null) {
            iconDiskMisses.add(site)
            return null
        }
        hostIcons[site] = bmp
        return bmp
    }

    /**
     * 落一张图：写内存缓存，同时写磁盘（无痕页的图不落盘）。
     *
     * 磁盘用 `[站点, base64]` 数组存，顺序当 LRU：同一站重抓就挪到末尾，
     * 超过 [MaxCachedIcons] 从头部丢最旧的，别让这份缓存无限长。
     */
    private fun cacheIcon(tab: Tab?, site: String, bmp: Bitmap) {
        hostIcons[site] = bmp
        if (tab?.incognito == true) return
        val b64 = bitmapToBase64(bmp) ?: return
        loadIconDisk()
        iconDisk.remove(site)
        iconDisk[site] = b64
        while (iconDisk.size > MaxCachedIcons) {
            val oldest = iconDisk.keys.firstOrNull() ?: break
            iconDisk.remove(oldest)
        }
        val arr = JSONArray()
        iconDisk.forEach { (s, b) -> arr.put(JSONArray().put(s).put(b)) }
        iconStore.edit().putString(KeyIconCache, arr.toString()).apply()
    }

    /** 同站图标缓存的键：协议＋主机＋端口（`192.168.1.9:8080` 与不带端口的是两套图标）。 */
    private fun iconKey(url: String): String? = siteRootOf(url)

    /** 书签列表用：这个站点浏览时已经抓到的图标（内存优先，其次磁盘缓存，同一张图不重复下）。 */
    fun cachedIcon(url: String): Bitmap? {
        val site = siteRootOf(url) ?: return null
        return hostIcons[site] ?: diskIcon(site)
    }

    /**
     * 书签列表用：抓一个站点的图标。浏览过就直接给缓存里的那张，没有才下 `站点根/favicon.ico`。
     * 下不到也记一笔（[iconMisses]），列表刷新不重复打空枪；界面那边用标题第一个字顶上。
     */
    suspend fun loadIcon(url: String): Bitmap? {
        val site = siteRootOf(url) ?: return null
        hostIcons[site]?.let { return it }
        diskIcon(site)?.let { return it }
        if (site in iconMisses) return null
        val bmp = withContext(Dispatchers.IO) {
            runCatching { fetchIcon("$site/favicon.ico") }.getOrNull()
        }
        if (bmp != null) cacheIcon(null, site, bmp) else iconMisses.add(site)
        return bmp
    }

    /** 取一张图标：`data:` 直接解 base64，http(s) 就去下载；解不出来返回 null（界面留小圆点）。 */
    private fun fetchIcon(raw: String): Bitmap? {
        val data = raw.trim()
        if (data.startsWith("data:")) {
            val comma = data.indexOf(',')
            if (comma < 0) return null
            val head = data.substring(0, comma)
            val payload = data.substring(comma + 1)
            val bytes = if (head.contains("base64")) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                payload.toByteArray()
            }
            return decodeIcon(bytes)
        }
        if (!data.startsWith("http")) return null
        val conn = URL(data).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 4000
            conn.readTimeout = 4000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            conn.inputStream.use { decodeIcon(it.readBytes()) }
        } finally {
            conn.disconnect()
        }
    }

    /** 图标文件本来就小；超过 512KB 的不是图标，直接放弃，不当成可以随便解的大图。 */
    private fun decodeIcon(bytes: ByteArray): Bitmap? {
        if (bytes.size < 32 || bytes.size > 512 * 1024) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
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
    private fun autoFill(tab: Tab, url: String) {
        // 无痕会话不碰密码库：不留痕，也不在无痕页里把账号密码填出来
        if (tab.incognito) return
        val host = browserHost(url) ?: return
        if (host in vaultFilledHosts) return
        if (vaultInFlight) return
        // 同一站点 3 秒内不重复查：SPA 一次跳转会触发多次 onPageFinished
        val now = System.currentTimeMillis()
        if (now - (vaultQueriedAt[host] ?: 0L) < 3_000L) return
        vaultQueriedAt[host] = now
        val w = tab.web
        vaultInFlight = true
        val ticket = navTicket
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
                // 用户已经点走了：填表/注 cookie 都等到下一次加载，别在这里 reload 掐他
                if (navTicket != ticket) {
                    return@launch
                }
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
            // 只写进 CookieManager：cookie 必须在页面脚本跑之前就在，这里补进去要等下一次
            // 请求才生效。为了它 reload 一次，等于用户刚打开的页面自己刷掉——不做。
            injectVaultCookies(host, secret)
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

    // ---- 页面注入 ----

    private fun installSaveHook(w: WebView?) {
        w?.evaluateJavascript(browserSaveHookJs(), null)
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
        /** 猜错的加载条活多久：太短看不出来，太长会让人觉得"卡了"。 */
        private const val TAP_PROBE_MS = 420L

        /** 拦截到跳转后，真加载最多迟到这么久；再不来就说明这次跳转被掐了，撤掉加载条。 */
        private const val FEEDBACK_TIMEOUT_MS = 8_000L

        /** 按下到抬起超过这么久就不算"点"（长按、选字、拖拽取词）。 */
        private const val TAP_MAX_MS = 350L

        /**
         * 网页字号对齐 App 正文：CSS 正文按 16px 算，App 正文 [FathomText.body] 是 13.5sp，
         * 13.5/16 ≈ 84%。系统与 App 字号倍率走资源层 fontScale，网页与 App 同比例放大，这里只补差值。
         */
        private const val WEB_TEXT_ZOOM = 84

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
