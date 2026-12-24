package com.lbzz.browser.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.MediaStore
import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.lbzz.guard.components.FathomBackdrop
import com.lbzz.guard.components.FathomBarIndeterminate
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.AnimatedNumber
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerHandleWidth
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerToggle
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomPopupAction
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.FathomSwipeRow
import com.lbzz.guard.components.FathomTopBar
import com.lbzz.guard.components.LocalFathomBackdrop
import com.lbzz.guard.components.fathomBackdropSource
import com.lbzz.guard.components.rememberFathomBackdrop
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.Motion
import com.lbzz.guard.components.pressFeedback
import com.lbzz.guard.components.R as GuardR
import com.lbzz.browser.R
import com.lbzz.browser.data.BrowserHistory
import com.lbzz.browser.data.DownloadService
import com.lbzz.browser.data.DownloadTask
import com.lbzz.browser.data.GuardApi
import com.lbzz.browser.data.H5App
import com.lbzz.browser.data.H5Apps
import com.lbzz.browser.data.HistoryEntry
import com.lbzz.browser.data.InstallPackages
import com.lbzz.browser.data.PhoneDownload
import com.lbzz.browser.data.PhoneDownloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class WebFileChooserRequest(
    val mimes: List<String>,
    val multiple: Boolean,
    val capture: Boolean,
)

private fun normalizeChooserMimes(raw: List<String>): List<String> {
    val out = LinkedHashSet<String>()
    for (item in raw) {
        val base = item.trim().lowercase().substringBefore(';')
        if (base.isEmpty() || base == "*/*" || base == "*") continue
        val mapped = when {
            base.startsWith(".") -> when (base) {
                ".pdf" -> "application/pdf"
                ".jpg", ".jpeg" -> "image/jpeg"
                ".png" -> "image/png"
                ".gif" -> "image/gif"
                ".webp" -> "image/webp"
                ".bmp" -> "image/bmp"
                ".txt" -> "text/plain"
                ".mp4" -> "video/mp4"
                ".doc" -> "application/msword"
                ".docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                else -> ""
            }
            base.contains("/") -> base
            else -> ""
        }
        if (mapped.isNotEmpty()) out.add(mapped)
    }
    return out.toList()
}

private fun chooserAllowsImages(mimes: List<String>): Boolean =
    mimes.isEmpty() || mimes.any { it == "image/*" || it.startsWith("image/") }

// 系统相机拍完把方向写在 EXIF 里，WebView 预览和网页识别都不一定按它摆正：
// 这里直接把像素转成手机当时拍下的正立方向，回给网页前就摆正、去掉方向依赖。
private fun normalizeCameraPhoto(file: File) {
    runCatching {
        val exif = ExifInterface(file.absolutePath)
        val orientation = exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
        if (orientation == ExifInterface.ORIENTATION_NORMAL ||
            orientation == ExifInterface.ORIENTATION_UNDEFINED
        ) {
            return
        }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> {
                bitmap.recycle()
                return
            }
        }
        val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (upright !== bitmap) bitmap.recycle()
        FileOutputStream(file).use { out ->
            upright.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
        upright.recycle()
        runCatching {
            ExifInterface(file.absolutePath).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                saveAttributes()
            }
        }
    }
}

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
    /** 桌面长按图标「扫一扫」：进页面直接开扫码页。 */
    startScan: Boolean = false,
    /** 这次扫码请求已经兑现（宿主据此清掉一次性标记，重建时不再弹一遍）。 */
    onStartScanHandled: (() -> Unit)? = null,
    /** 下载中的通知点进来：进页面直接落到「下载」子页面。 */
    startDownloads: Boolean = false,
    /** 这次下载页请求已经兑现（宿主据此清掉一次性标记）。 */
    onStartDownloadsHandled: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val view = LocalView.current

    // 全屏：地址条与系统栏都让开，网页独占整屏；返回键或右上角浮钮退出
    var immersive by remember { mutableStateOf(false) }

    // 书签首页数据
    // 书签与「应用」清单都留一份上次成功拿到的本地缓存：隧道不通时先摆缓存里的
    // 那一份，不能把列表清空成"读取失败"（2026-12-14 用户定）。
    val panelCache = remember { context.getSharedPreferences("browser_cache", Context.MODE_PRIVATE) }
    fun cachedBookmarks(): List<BrowserBookmark> = runCatching {
        parseBookmarks(JSONObject(panelCache.getString("bookmarks", "") ?: "").optJSONArray("items"))
    }.getOrDefault(emptyList())
    var bookmarks by remember { mutableStateOf(cachedBookmarks()) }
    // 有缓存就直接显示，不能让"正在读取书签…"盖住已经能看的那一屏
    var bookmarksLoading by remember { mutableStateOf(bookmarks.isEmpty()) }
    var bookmarksError by remember { mutableStateOf<String?>(null) }
    // 书签图标：站点根 → 位图；抓不到记 null，列表用标题第一个字顶上
    val bookmarkIcons = remember { mutableStateMapOf<String, Bitmap?>() }

    // ---- 「应用」栏：方寸的 H5 扩展搬到浏览器，从侧栏顶部进（2026-12-14 用户定）----
    // 清单来自守护 /api/v1/h5/tools；下载＝落本机离线包；点开＝在标签页里跑同一个 H5 页面。
    var apps by remember { mutableStateOf(H5Apps.cached(context)) }
    var appsBusy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var appsMarked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var appsDeleting by remember { mutableStateOf(false) }
    var appsDeleteDialog by remember { mutableStateOf(false) }
    var appsDownloaded by remember { mutableStateOf<Set<String>>(emptySet()) }
    var appsUpdatable by remember { mutableStateOf<Set<String>>(emptySet()) }
    var appsError by remember { mutableStateOf<String?>(null) }
    // 应用页要相机而权限还没给：先等系统授权框，回来后按这一位决定绑前/后置
    var pendingCameraFront by remember { mutableStateOf<Boolean?>(null) }

    // 地址输入历史：最多 6 条，落盘共用；输入框展开时当候选
    val inputPrefs = remember { context.getSharedPreferences("browser_input", Context.MODE_PRIVATE) }
    var inputHistory by remember { mutableStateOf(loadInputHistory(inputPrefs)) }

    // 地址栏与当前页
    var address by remember { mutableStateOf(TextFieldValue("")) }
    var addressFocused by remember { mutableStateOf(false) }
    // 地址条右端的按钮抽屉：一颗颗玻璃圆钮画在页面层（BrowserActionOverlay），不放进顶栏；
    // 锚点与根坐标都由布局量回来。
    var actionsOpen by remember { mutableStateOf(false) }
    var actionItems by remember { mutableStateOf<List<FathomPopupAction>>(emptyList()) }
    // 打开抽屉那一刻给网页区域拍的快照（每颗按钮一块裁图）：WebView 是平台视图，Haze 采不到，
    // 按钮玻璃改用这块快照当录区才糊得出网页画面，不再是一块实底圆片
    var actionSlices by remember { mutableStateOf<List<ImageBitmap>>(emptyList()) }
    var actionCaptureToken by remember { mutableStateOf(0) }
    var pageOrigin by remember { mutableStateOf(Offset.Zero) }
    var pageSize by remember { mutableStateOf(IntSize.Zero) }
    // 网页页顶栏实测高度（含状态栏）：按钮抽屉从顶栏下边缘往下让一档，不贴着顶栏
    var webTopBarHeight by remember { mutableStateOf(0.dp) }
    var currentUrl by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("") }
    var showingWeb by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    // 点下去先亮的那条线：还没确认是跳转，猜错就撤（与 loading 分开，撤的时候不等最短可见时间）

    // 一次性提示：走全 App 统一的屏幕下侧提示条（FathomNoticeHost），
    // 地址栏下方不再留占版面的提示块（2026-11-28 用户定）。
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
    // 锁定的标签：锁住后左滑到底也不删（2026-12-14 用户定），只在本次会话内记着
    var lockedTabs by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var settingsOpen by remember { mutableStateOf(startInSettings) }
    // 书签首页当前摆哪一屏：历史与应用从侧栏顶部直接进（2026-12-14 用户定），
    // 首页本身只剩书签与下载，不再往下叠两条折叠栏。
    var homePanel by remember { mutableStateOf(HomePanel.Bookmarks) }
    // 扫一扫：书签首页右上角那颗钮 / 桌面长按图标都进这里，整页盖在浏览页之上
    var scanOpen by remember { mutableStateOf(false) }

    // 桌面快捷方式进来的扫码请求只兑现一次：兑完立刻让宿主清零，切主题重建不会又弹一次
    LaunchedEffect(startScan) {
        if (startScan) {
            scanOpen = true
            onStartScanHandled?.invoke()
        }
    }

    // ---- 下载：文件直接落手机「下载」目录，主页「下载」折叠框按台账列（2026-11-20 用户定）----
    // 没有下载时整块折叠框不出现；长按进多选，删除连文件一起删。
    var phoneDownloads by remember { mutableStateOf<List<PhoneDownload>>(emptyList()) }
    var downloadMarked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var taskMarked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var downloadBusy by remember { mutableStateOf(false) }
    var downloadDeleting by remember { mutableStateOf(false) }
    // 正在下的任务由下载服务发布：列表与通知栏画同一份进度，下完自动从列表消失
    val downloadTasks by PhoneDownloads.tasks.collectAsState()

    // ---- 历史：只留 48 小时，无痕不记（2026-11-20 用户定）----
    // 从侧栏顶部进（2026-12-14 用户定）：没有记录就空着；长按进多选，可批量删。
    var historyItems by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var historyMarked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var historyBusy by remember { mutableStateOf(false) }
    var historyDeleting by remember { mutableStateOf(false) }

    val session = remember { BrowserSession(context, BrowserTheme.incognito) }
    val pageBackdrop = rememberFathomBackdrop()

    // 全屏开关落到系统栏：进入时藏状态栏/导航栏（下滑可临时唤出），退出或离开页面时还回去
    LaunchedEffect(immersive) {
        val activity = context.findActivity() ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(activity.window, view)
        if (immersive) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            val activity = context.findActivity() ?: return@onDispose
            WindowCompat.getInsetsController(activity.window, view)
                .show(WindowInsetsCompat.Type.systemBars())
        }
    }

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
            GuardApi.json("/api/v1/browser/bookmarks")
        }.onSuccess { root ->
            bookmarks = parseBookmarks(root.optJSONArray("items"))
            // 每次成功拿到就更新缓存：下次连不上隧道时摆的就是这一份
            panelCache.edit().putString("bookmarks", root.toString()).apply()
            bookmarksLoading = false
        }.onFailure {
            // 拿不到就走缓存：手上有条目就照常显示，不报错、更不清空
            if (bookmarks.isEmpty()) bookmarks = cachedBookmarks()
            bookmarksError = if (bookmarks.isEmpty()) it.message ?: "网络错误" else null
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
        immersive = false
        currentUrl = ""
        loading = false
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

    /** 侧栏下方的常驻入口：历史 / 应用 / 下载各占一屏，进之前先把网页收起、选择态清掉。 */
    fun openPanel(panel: HomePanel) {
        drawerOpen = false
        historyMarked = emptySet()
        downloadMarked = emptySet()
        taskMarked = emptySet()
        appsMarked = emptySet()
        parkHome()
        homePanel = panel
    }

    /** 地址条上的下载入口：回书签页并切到下载屏（没有下载时这颗钮不出现）。 */
    fun gotoDownloads() {
        drawerOpen = false
        downloadMarked = emptySet()
        taskMarked = emptySet()
        homePanel = HomePanel.Downloads
        parkHome()
    }

    // 通知栏「正在下载」点进来：不管当前在网页还是别的子页面，一律落到下载屏
    LaunchedEffect(startDownloads) {
        if (startDownloads) {
            openPanel(HomePanel.Downloads)
            phoneDownloads = PhoneDownloads.load(context)
            onStartDownloadsHandled?.invoke()
        }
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

    // ---- 「应用」栏：清单、下载、移除、打开 ----

    /**
     * 本机状态对一遍：谁已下载、谁该更新。
     *
     * 「已下载」只认 `index.html` 在不在（没下全不算）；「可更新」是服务端 version
     * 与本机内容指纹对不上——算指纹要读完整个包（视线焦点 40MB），所以整段放 IO。
     */
    suspend fun refreshAppState(list: List<H5App> = apps) {
        val snapshot = list
        val (done, stale) = withContext(Dispatchers.IO) {
            val done = snapshot.filter { H5Apps.downloaded(context, it.plugin) }
                .map { it.plugin }.toSet()
            val stale = snapshot.filter { app ->
                app.plugin in done && app.version.isNotEmpty() &&
                    H5Apps.localVersion(context, app.plugin)?.let { it != app.version } == true
            }.map { it.plugin }.toSet()
            done to stale
        }
        appsDownloaded = done
        appsUpdatable = stale
    }

    suspend fun loadApps() {
        try {
            val list = H5Apps.list(context)
            apps = list
            appsError = null
            refreshAppState(list)
        } catch (e: Exception) {
            // 拿不到就走缓存：手上有清单就照常显示，不报错、更不清空
            if (apps.isEmpty()) apps = H5Apps.cached(context)
            appsError = if (apps.isEmpty()) e.message ?: "网络错误" else null
            refreshAppState()
        }
    }

    fun downloadApp(app: H5App) {
        if (app.plugin in appsBusy) return
        appsBusy = appsBusy + app.plugin
        scope.launch {
            try {
                val base = GuardApi.base() ?: throw IllegalStateException("未连接守护程序")
                H5Apps.pull(context, base, app.plugin)
                notice = "「${app.name}」已下载到本机"
                refreshAppState()
            } catch (e: Exception) {
                notice = "下载失败：${e.message ?: "网络错误"}"
            } finally {
                appsBusy = appsBusy - app.plugin
            }
        }
    }

    fun removeApp(app: H5App) {
        if (app.plugin in appsBusy) return
        appsBusy = appsBusy + app.plugin
        scope.launch {
            try {
                H5Apps.remove(context, app, apps)
                notice = "已卸载「${app.name}」的本机副本"
                refreshAppState()
            } catch (e: Exception) {
                notice = "卸载失败：${e.message ?: "网络错误"}"
            } finally {
                appsBusy = appsBusy - app.plugin
            }
        }
    }

    /**
     * 点开应用：本机有离线包就在标签页里跑守护那一份页面（拦截器优先回本机文件）。
     * 没下载就先下——省得用户点一下只得到"没下载"的提示。
     */
    fun openApp(app: H5App) {
        if (app.plugin !in appsDownloaded) {
            downloadApp(app)
            return
        }
        scope.launch {
            // 清单里已经算出「本机副本对不上守护那份」就先拉新的再开：离线包不自动跟新的话，
            // 守护侧改了页面，手机上永远还是旧的那份（只有点「更新」才会动）
            if (app.plugin in appsUpdatable) {
                try {
                    val base = GuardApi.lastBase() ?: GuardApi.base()
                        ?: throw IllegalStateException("未连接守护程序")
                    H5Apps.pull(context, base, app.plugin)
                    refreshAppState()
                } catch (e: Exception) {
                    notice = "「${app.name}」没更到最新：${e.message ?: "网络错误"}"
                }
            }
            // 已下载的包全在本机：优先用上次连通的来源打开，省掉两次探测的超时等待；
            // 从没连过才现探一次（字节从头到尾都被拦截器接管，页面资源不出网）
            val base = GuardApi.lastBase() ?: GuardApi.base()
            if (base == null) {
                notice = "还没连上过守护程序，应用页打不开"
                return@launch
            }
            openExact(
                "$base/h5/${app.plugin}/index.html?device_id=${GuardApi.deviceId()}" +
                    "&theme=${if (BrowserTheme.dark) "dark" else "light"}",
            )
        }
    }

    /** 应用行：选择态里点一下切换勾选，平时点一下打开/下载。 */
    fun openOrMarkApp(app: H5App) {
        if (appsMarked.isNotEmpty()) {
            appsMarked = if (app.plugin in appsMarked) appsMarked - app.plugin else appsMarked + app.plugin
            return
        }
        openApp(app)
    }

    fun markApp(app: H5App) {
        appsMarked = appsMarked + app.plugin
    }

    fun deleteMarkedApps() {
        val targets = apps.filter { it.plugin in appsMarked }
        if (targets.isEmpty() || appsDeleting) return
        appsDeleting = true
        scope.launch {
            try {
                var failed = 0
                for (app in targets) {
                    runCatching { H5Apps.remove(context, app, apps) }.onFailure { failed++ }
                }
                notice = if (failed == 0) {
                    "已删除 ${targets.size} 个应用的本机副本"
                } else {
                    "删掉了 ${targets.size - failed} 个，失败 $failed 个"
                }
                appsMarked = emptySet()
                refreshAppState()
            } catch (e: Exception) {
                notice = "删除失败：${e.message ?: "未知错误"}"
            } finally {
                appsDeleting = false
                appsDeleteDialog = false
            }
        }
    }

    /** 装安装包：没开「安装未知应用」就跳到设置页，开完回来再点一次即可。 */
    fun installPackage(item: PhoneDownload) {
        if (!InstallPackages.canInstall(context)) {
            notice = "请先允许「安装未知应用」，返回后再点一次安装包"
            InstallPackages.openSettings(context)
            return
        }
        if (!InstallPackages.install(context, item)) {
            notice = "安装器没打开「${item.name}」：文件可能已被移走"
        }
    }

    /**
     * 点一条下载：选择态里是切换勾选，平时是交给系统按类型打开。
     * 安装包直接拉系统安装器；「安装未知应用」还没开就先带去设置页。
     */
    fun openOrMarkDownload(item: PhoneDownload) {
        if (downloadMarked.isNotEmpty() || taskMarked.isNotEmpty()) {
            downloadMarked = if (item.id in downloadMarked) downloadMarked - item.id
            else downloadMarked + item.id
            return
        }
        if (InstallPackages.isApk(item)) {
            installPackage(item)
            return
        }
        if (!PhoneDownloads.open(context, item)) {
            notice = "打不开「${item.name}」：手机上可能没有能打开它的应用"
        }
    }

    fun markDownload(item: PhoneDownload) {
        downloadMarked = downloadMarked + item.id
    }

    /** 正在下/已暂停的一行：选择态里点一下切换勾选，平时点一下暂停或继续。 */
    fun openOrMarkTask(item: DownloadTask) {
        if (downloadMarked.isNotEmpty() || taskMarked.isNotEmpty()) {
            taskMarked = if (item.id in taskMarked) taskMarked - item.id else taskMarked + item.id
            return
        }
        DownloadService.toggle(context, item.id)
    }

    fun markTask(item: DownloadTask) {
        taskMarked = taskMarked + item.id
    }

    fun deleteMarkedDownloads() {
        val targets = phoneDownloads.filter { it.id in downloadMarked }
        val taskIds = downloadTasks.filter { it.id in taskMarked }.map { it.id }
        if ((targets.isEmpty() && taskIds.isEmpty()) || downloadBusy) return
        downloadBusy = true
        scope.launch {
            try {
                val failed = if (targets.isNotEmpty()) PhoneDownloads.delete(context, targets) else emptyList()
                if (taskIds.isNotEmpty()) DownloadService.cancel(context, taskIds)
                val parts = buildList {
                    if (taskIds.isNotEmpty()) add("已取消 ${taskIds.size} 个下载")
                    if (targets.isNotEmpty()) {
                        if (failed.isEmpty()) add("已删除 ${targets.size} 个文件")
                        else if (failed.size == targets.size) add("删除失败：${failed.first()}")
                        else add("删掉了 ${targets.size - failed.size} 个，失败：${failed.joinToString("、")}")
                    }
                }
                notice = parts.joinToString("；")
                downloadMarked = emptySet()
                taskMarked = emptySet()
                phoneDownloads = PhoneDownloads.load(context)
            } catch (e: Exception) {
                notice = "删除失败：${e.message ?: "未知错误"}"
            } finally {
                downloadBusy = false
                downloadDeleting = false
            }
        }
    }

    /** 历史：点一条＝切回网页并打开它；多选态下点一下＝切换勾选。 */
    fun openOrMarkHistory(item: HistoryEntry) {
        if (historyMarked.isNotEmpty()) {
            historyMarked = if (item.url in historyMarked) historyMarked - item.url
            else historyMarked + item.url
            return
        }
        openExact(item.url)
    }

    fun markHistory(item: HistoryEntry) {
        historyMarked = historyMarked + item.url
    }

    fun deleteMarkedHistory() {
        val targets = historyMarked
        if (targets.isEmpty() || historyBusy) return
        historyBusy = true
        scope.launch {
            try {
                BrowserHistory.remove(context, targets)
                historyItems = BrowserHistory.load(context)
                notice = "已删除 ${targets.size} 条历史"
                historyMarked = emptySet()
            } catch (e: Exception) {
                notice = "删除失败：${e.message ?: "未知错误"}"
            } finally {
                historyBusy = false
                historyDeleting = false
            }
        }
    }

    // 应用页要相机而权限还没给：先弹系统授权框，回来后按这一位绑前/后置
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val front = pendingCameraFront
        pendingCameraFront = null
        if (granted) {
            if (front != null) session.bindCamera(front)
        } else {
            notice = "未授予相机权限，应用拿不到画面"
        }
    }

    // 网页表单选文件：按 accept 过滤类型；图片/拍照输入在系统选择器里带拍照入口。
    var pendingChooser by remember { mutableStateOf<WebFileChooserRequest?>(null) }
    var cameraOutput by remember { mutableStateOf<File?>(null) }

    val fileResult = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        pendingChooser = null
        val shot = cameraOutput
        cameraOutput = null
        if (shot != null && shot.isFile && shot.length() > 0) normalizeCameraPhoto(shot)
        val uris = ArrayList<Uri>()
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val clip = data?.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) clip.getItemAt(i)?.uri?.let { uris.add(it) }
            } else {
                data?.data?.let { uris.add(it) }
            }
            if (uris.isEmpty() && shot != null && shot.isFile && shot.length() > 0) {
                runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shot)
                }.getOrNull()?.let { uris.add(it) }
            }
        }
        if (uris.isEmpty() || (shot != null && uris.none { it.toString().contains(shot.name) })) {
            shot?.delete()
        }
        session.acceptFiles(uris)
    }

    fun createCameraShot(): Pair<File, Uri>? {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmssSSS", Locale.US).format(Date())
        val file = File(dir, "IMG-$stamp.jpg")
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return null
        cameraOutput = file
        return file to uri
    }

    fun cameraIntent(file: File, uri: Uri): Intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
        putExtra(MediaStore.EXTRA_OUTPUT, uri)
        clipData = ClipData.newRawUri("camera", uri)
        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun launchCameraOnly() {
        val shot = createCameraShot()
        if (shot == null) {
            pendingChooser = null
            session.acceptFiles(emptyList())
            notice = "照片存不进来：FileProvider 没配好"
            return
        }
        val (file, uri) = shot
        runCatching { fileResult.launch(cameraIntent(file, uri)) }.onFailure {
            cameraOutput = null
            file.delete()
            pendingChooser = null
            session.acceptFiles(emptyList())
            notice = "打不开相机：${it.message ?: "没有可用的相机 App"}"
        }
    }

    fun launchFileChooser(req: WebFileChooserRequest, withCamera: Boolean) {
        val mimes = req.mimes
        val content = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (mimes.size == 1 && !mimes[0].endsWith("/*")) mimes[0] else "*/*"
            if (mimes.isNotEmpty()) putExtra(Intent.EXTRA_MIME_TYPES, mimes.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, req.multiple)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val initial = ArrayList<Intent>()
        if (withCamera && chooserAllowsImages(mimes)) {
            createCameraShot()?.let { (file, uri) -> initial.add(cameraIntent(file, uri)) }
        }
        val chooser = Intent.createChooser(content, "选择文件").apply {
            if (initial.isNotEmpty()) putExtra(Intent.EXTRA_INITIAL_INTENTS, initial.toTypedArray())
        }
        try {
            fileResult.launch(chooser)
        } catch (_: ActivityNotFoundException) {
            cameraOutput?.delete()
            cameraOutput = null
            pendingChooser = null
            session.acceptFiles(emptyList())
            notice = "没有可用的文件选择器"
        }
    }

    val chooserCameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val req = pendingChooser
        if (req == null) return@rememberLauncherForActivityResult
        if (req.capture) {
            if (granted) {
                launchCameraOnly()
            } else {
                pendingChooser = null
                session.acceptFiles(emptyList())
                notice = "没给相机权限，无法拍照"
            }
        } else {
            launchFileChooser(req, withCamera = granted)
        }
    }

    SideEffect {
        session.onFileChooser = { rawTypes, multiple, capture ->
            val mimes = normalizeChooserMimes(rawTypes)
            val req = WebFileChooserRequest(mimes, multiple, capture)
            pendingChooser = req
            val needCamera = chooserAllowsImages(mimes)
            if (needCamera && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                chooserCameraPermission.launch(Manifest.permission.CAMERA)
            } else if (capture && needCamera) {
                launchCameraOnly()
            } else {
                launchFileChooser(req, withCamera = needCamera)
            }
        }
        session.onAddress = { url ->
            // 只认真网页：about:blank / intent: 这类占位或外部协议不该占地址栏
            if (url.isEmpty() || url.startsWith("http://") || url.startsWith("https://")) {
                currentUrl = url
                if (!addressFocused) address = TextFieldValue(url, TextRange(0))
            }
        }
        session.onLoading = { loading = it }
        session.onTitle = { title ->
            pageTitle = title
            if (title.isNotBlank() && !title.startsWith("http")) {
                session.web?.contentDescription = title
            }
        }
        session.onNotice = { notice = it }
        // 历史：普通标签访问一页就落一条，标题晚到再补；无痕标签会话层就不回这里
        session.onVisit = { url, title ->
            scope.launch {
                BrowserHistory.record(context, url, title)
                historyItems = BrowserHistory.load(context)
            }
        }
        session.onRetitle = { url, title ->
            scope.launch {
                BrowserHistory.retitle(context, url, title)
                historyItems = BrowserHistory.load(context)
            }
        }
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
        // 应用页（GuardNative 桥）要相机：权限在这层拿，拿到再让会话去绑 CameraX
        session.onCameraRequest = { front ->
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA,
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                session.bindCamera(front)
            } else {
                pendingCameraFront = front
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
        }
    }

    LaunchedEffect(Unit) {
        loadBookmarks()
        loadApps()
        phoneDownloads = PhoneDownloads.load(context)
        historyItems = BrowserHistory.load(context)
    }

    // 下载服务下完/失败不发界面提示（2026-11-28 用户定：下载的进度与结果只在通知栏说），
    // 这里只顺手重读台账
    LaunchedEffect(Unit) {
        PhoneDownloads.events.collect {
            phoneDownloads = PhoneDownloads.load(context)
        }
    }

    // 书签图标：先把磁盘缓存整批铺上（重启后不必等网络），剩下的站点再各抓一次。
    // 以前是一站一站串行等：第一个站没缓存就卡在网络请求上，后面的图全靠排队，
    // 看起来就是"书签列表早就出来了、图标过一会儿才一个个冒出来"。
    LaunchedEffect(bookmarks, showingWeb) {
        val urls = bookmarks.map { it.url }.distinct()
        if (urls.isEmpty()) return@LaunchedEffect
        session.primeIcons(urls).forEach { (site, bmp) -> bookmarkIcons[site] = bmp }
        val missing = urls.mapNotNull { siteRootOf(it) }.distinct()
            .filter { it !in bookmarkIcons }
        if (missing.isEmpty()) return@LaunchedEffect
        supervisorScope {
            for (site in missing) {
                launch {
                    bookmarkIcons[site] = session.loadIcon(site)
                }
            }
        }
    }

    // 空闲预热 WebView 内核：书签首页先出图，再让一小会儿才建 WebView。
    // Chromium 的初始化和渲染进程都在主线程起，跟首帧抢就是"打开 App 慢半拍"的由来；
    // 预热只建内核（about:blank 拉起渲染进程），不进场、不碰地址栏与页面状态。
    // 预热完再把上次的普通标签恢复成列表（只记地址，点开才载入）。
    LaunchedEffect(Unit) {
        withFrameNanos { }      // 首帧已经提交
        // 上次离开时停在网页上：直接接回那一页（不先停书签首页、也不等预热延迟）
        val resume = startUrl.isNullOrBlank() && !startInSettings && !startScan && !startDownloads
        if (resume && session.hasResumablePage()) {
            session.restoreTabs()
        } else {
            delay(600)              // 书签卡与图标解码先落地
            session.warm(context)
            session.restoreTabs(resume = resume)
        }
    }

    // 站外点链接进来时 startUrl 会换（同一个浏览页又收到一条新链接）：
    // 直接让这个 WebView 载新地址，不重建页面。
    LaunchedEffect(startUrl) {
        startUrl?.takeIf { it.isNotBlank() }?.let { openExact(it) }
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

    // 返回优先级：先收抽屉/选择态与历史、应用屏，再退设置页，网页里先退历史；
    // 退不动就收起网页回书签首页。标签永远不因为"返回"被关掉——只有抽屉里的 X
    // 和网页自己的 window.close 才关标签。
    BackHandler(enabled = drawerOpen || settingsOpen || downloadMarked.isNotEmpty() || taskMarked.isNotEmpty() || historyMarked.isNotEmpty() || appsMarked.isNotEmpty() || homePanel != HomePanel.Bookmarks || showingWeb || external || immersive) {
        when {
            immersive -> immersive = false
            drawerOpen -> drawerOpen = false
            downloadMarked.isNotEmpty() || taskMarked.isNotEmpty() -> {
                downloadMarked = emptySet()
                taskMarked = emptySet()
            }
            historyMarked.isNotEmpty() -> historyMarked = emptySet()
            appsMarked.isNotEmpty() -> appsMarked = emptySet()
            settingsOpen -> settingsOpen = false
            // 历史/应用屏先退回书签首页，再按一次才退出
            homePanel != HomePanel.Bookmarks -> homePanel = HomePanel.Bookmarks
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

    val density = LocalDensity.current
    /**
     * 点地址条右端箭头：先给即将长出按钮的那块网页区域拍一张快照，再把按钮抽屉展开。
     * 快照用 PixelCopy 从窗口整帧取（含 WebView），失败或超时就退回无快照的玻璃底。
     */
    fun showActionDrawer(items: List<FathomPopupAction>) {
        val n = items.size
        if (n == 0) return
        val token = ++actionCaptureToken
        fun reveal(slices: List<ImageBitmap>) {
            if (token != actionCaptureToken) return
            actionSlices = slices
            actionItems = items
            actionsOpen = true
        }
        val edgePx = with(density) { ActionButtonEdge.roundToPx() }
        val gapPx = with(density) { ActionButtonGap.roundToPx() }
        val insetPx = with(density) { FathomSpace.md.roundToPx() }
        val columnPx = edgePx * n + gapPx * (n - 1)
        val originX = pageOrigin.x.roundToInt()
        val originY = pageOrigin.y.roundToInt()
        val left = pageSize.width - edgePx - insetPx
        val top = with(density) { webTopBarHeight.roundToPx() } + insetPx
        val window = context.findActivity()?.window
        val bitmap = runCatching {
            Bitmap.createBitmap(edgePx, columnPx, Bitmap.Config.ARGB_8888)
        }.getOrNull()
        if (window == null || bitmap == null || pageSize.width <= 0 || left < 0 || top < 0) {
            reveal(emptyList())
            return
        }
        val source = android.graphics.Rect(originX + left, originY + top, originX + left + edgePx, originY + top + columnPx)
        runCatching {
            PixelCopy.request(window, source, bitmap, { result ->
                if (result != PixelCopy.SUCCESS) {
                    reveal(emptyList())
                } else {
                    val step = edgePx + gapPx
                    val slices = (0 until n).mapNotNull { i ->
                        runCatching {
                            Bitmap.createBitmap(bitmap, 0, i * step, edgePx, edgePx).asImageBitmap()
                        }.getOrNull()
                    }
                    reveal(slices)
                }
            }, Handler(Looper.getMainLooper()))
        }.onFailure { reveal(emptyList()) }
    }

    val screenWidth = LocalConfiguration.current.screenWidthDp.dp

    // 侧栏开合入口都是面板外沿的把手，页头不再放「标签页」按钮（2026-11-18 用户定）
    val wide = screenWidth >= FathomBreakpoint.tablet
    // 侧栏不分手机平板，统一是压在页面上的玻璃浮层（2026-11-22 用户定）：
    // 网页与书签页从玻璃底下透上来，页面也不被侧栏挤掉一列宽度。
    // 默认收起：网页优先吃满宽度，要看标签再点把手
    val drawerWidth = FathomDrawerWidth.of(screenWidth)
    val openSettings = {
        drawerOpen = false
        settingsOpen = true
    }
    // 面板内容与脚栏抽一份：手机与平板浮层共用，不写两遍
    val drawerContent: @Composable () -> Unit = {
        TabDrawer(
            tabs = tabsInfo,
            activeId = activeTabId,
            lockedIds = lockedTabs,
            onPick = { id ->
                session.selectTab(id)
                drawerOpen = false
            },
            onClose = { id ->
                lockedTabs = lockedTabs - id
                session.closeTab(id)
            },
            onLockToggle = { id ->
                lockedTabs = if (id in lockedTabs) lockedTabs - id else lockedTabs + id
            },
            onHome = {
                drawerOpen = false
                homePanel = HomePanel.Bookmarks
                parkHome()
            },
            // 首页右上角那颗「新建标签」挪到侧栏右上角（2026-11-23 用户定）
            onNewTab = { openBlankTab() },
            // 历史 / 应用 / 下载常驻在侧栏下方，和方寸侧栏的固定入口同一个位置（2026-12-14 用户定）
            historyCount = historyItems.size,
            appsCount = apps.size,
            // 下载：在下的也算进读数；一个都没有就显示 0（2026-12-14 用户定）
            downloadsCount = phoneDownloads.size + downloadTasks.size,
            onHistory = { openPanel(HomePanel.History) },
            onApps = {
                openPanel(HomePanel.Apps)
                scope.launch { refreshAppState() }
            },
            onDownloads = {
                openPanel(HomePanel.Downloads)
                scope.launch { phoneDownloads = PhoneDownloads.load(context) }
            },
        )
    }

    // 不挂左右滑动换页（2026-12-07 用户定）：网页里的横滑模块（轮播、表格、代码块）会被抢成
    // 前进/后退，前进后退只走地址条与系统返回。
    CompositionLocalProvider(LocalFathomBackdrop provides pageBackdrop) {
    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned {
                pageOrigin = it.positionInWindow()
                pageSize = it.size
            },
    ) {
        // 离开网页页或进全屏时收起操作面板，免得浮层留在书签首页/全屏上面
        LaunchedEffect(showingWeb, immersive) {
            if (!showingWeb || immersive) actionsOpen = false
        }
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                when {
                    showingWeb -> Column(
                        Modifier
                            .fillMaxSize()
                            .background(FathomColors.Bg),
                    ) {
                        // 全屏时不占地址条这一行：整屏都交给网页
                        if (!immersive) {
                            FathomTopBar(
                                backdrop = pageBackdrop,
                                statusBarInset = insetTop,
                                onHeightChanged = { webTopBarHeight = it },
                            ) {
                                // 地址栏与加载条叠在同一个 Box 里：进度条贴下沿、不占布局高度，
                                // 加载开始/结束时页面区不再被顶一下（以前它是 Column 里的一行，会推挤内容）。
                                Box(Modifier.fillMaxWidth()) {
                                    AddressStrip(
                                    value = address,
                                    onValueChange = { address = it },
                                    onFocus = { focus ->
                                        addressFocused = focus
                                    },
                                    // 读的永远是"此刻"的地址，不是组合时捕获的旧值
                                    onSelectAll = {
                                        if (address.text.isNotEmpty()) {
                                            address = address.copy(selection = TextRange(0, address.text.length))
                                        }
                                    },
                                    onGo = { go(address.text) },
                                    // 把手浮在页面最左，整排从它右边开始（平板也是浮层，同样要让）
                                    startInset = FathomDrawerHandleWidth + FathomSpace.sm,
                                    onAdd = if (currentUrl.isNotEmpty() && !bookmarked) {
                                        { scope.launch { saveBookmark(null, currentUrl, pageTitle, "已加入书签") } }
                                    } else null,
                                    onReload = {
                                        loading = true
                                        session.reload()
                                    },
                                    onFullscreen = {
                                        // 进全屏先把侧栏收掉，免得把手压在网页上
                                        drawerOpen = false
                                        focus.clearFocus()
                                        immersive = true
                                    },
                                    onDownloads = if (phoneDownloads.isNotEmpty()) {
                                        { gotoDownloads() }
                                    } else null,
                                    onNewTab = null,
                                    // 扫一扫只挂在书签首页那一排（网页页这一格留给地址栏，不再放新建标签）
                                    onScan = null,
                                    compactActions = !wide,
                                    actionsOpen = actionsOpen,
                                    onShowActions = { items, _ -> showActionDrawer(items) },
                                    onDismissActions = { actionsOpen = false },
                                    suggestions = suggestions,
                                    onPickSuggestion = { go(it) },
                                    focusRequester = addressRequester,
                                )
                                // 悬浮细线：只画进度本身，没有轨道底色，也不占一行高度。
                                // 不做淡入：页面几百毫秒就到位时，淡入等于整段动画都被吃掉。
                                if (loadingShown) {
                                    FathomBarIndeterminate(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .align(Alignment.BottomCenter),
                                        color = FathomColors.Accent,
                                        trackColor = Color.Transparent,
                                        thickness = 3.dp,
                                    )
                                }
                                }
                            }
                        }
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            AndroidView(
                                // 所有标签页的 WebView 都住在这个宿主里，切换只改可见性（不重挂、不重建）。
                                // 网页页不挂下拉刷新：网页里往下滚经常被当成下拉手势，误触刷新（用户 2026-12-13 定）。
                                // 刷新走地址栏那颗重载钮。
                                factory = { ctx -> session.attachHost(ctx) },
                                // 网页页不挂下拉刷新：网页里往下滚经常被当成下拉手势，误触刷新（用户 2026-12-13 定）。
                                // 刷新走地址栏那颗重载钮。
                                modifier = Modifier.fillMaxSize(),
                            )
                            // 全屏没有地址条了，右上角留一颗小浮钮专门退出（返回键也认）
                            if (immersive) {
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 10.dp, end = 12.dp)
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(FathomRadius.row))
                                        .background(FathomColors.PanelDark.copy(alpha = 0.72f))
                                        .clickable(role = Role.Button) { immersive = false },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.ic_fullscreen_exit),
                                        contentDescription = "退出全屏",
                                        colorFilter = ColorFilter.tint(FathomColors.FgSoft),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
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
                        var homeTopBarHeight by remember { mutableStateOf(0.dp) }
                        Box(Modifier.fillMaxSize().background(FathomColors.Bg)) {
                            // 书签网格铺满整屏，从顶栏玻璃底下滚过去
                            BookmarkList(
                                bookmarks = bookmarks,
                                loading = bookmarksLoading,
                                error = bookmarksError,
                                icons = bookmarkIcons,
                                onOpen = { openExact(it) },
                                onLongPress = { editing = it },
                                topInset = homeTopBarHeight,
                                backdrop = pageBackdrop,
                                insetTop = insetTop,
                            )
                                // 历史 / 应用 / 下载都是整页子页面：走组件库页面层，
                                // 按住返回时缩成纸卡露出书签页（2026-12-14 用户定）
                                FathomPageLayer(
                                    visible = homePanel == HomePanel.History,
                                    predictiveBack = if (homePanel == HomePanel.History && historyMarked.isEmpty()) {
                                        ({ homePanel = HomePanel.Bookmarks })
                                    } else null,
                                ) {
                                    Box(Modifier.fillMaxSize().padding(top = homeTopBarHeight)) {
                                        HistoryPanel(
                                            history = historyItems,
                                            marked = historyMarked,
                                            busy = historyBusy,
                                            onOpen = { openOrMarkHistory(it) },
                                            onMark = { markHistory(it) },
                                            onSelectAll = {
                                                historyMarked = if (historyMarked.size == historyItems.size) {
                                                    emptySet()
                                                } else {
                                                    historyItems.map { it.url }.toSet()
                                                }
                                            },
                                            onDelete = { historyDeleting = true },
                                            onCancel = { historyMarked = emptySet() },
                                        )
                                    }
                                }
                                FathomPageLayer(
                                    visible = homePanel == HomePanel.Apps,
                                    predictiveBack = if (homePanel == HomePanel.Apps && appsMarked.isEmpty()) {
                                        ({ homePanel = HomePanel.Bookmarks })
                                    } else null,
                                ) {
                                    Box(Modifier.fillMaxSize().padding(top = homeTopBarHeight)) {
                                        AppsPanel(
                                            apps = apps,
                                            busy = appsBusy,
                                            deleting = appsDeleting,
                                            marked = appsMarked,
                                            downloaded = appsDownloaded,
                                            updatable = appsUpdatable,
                                            error = appsError,
                                            onOpen = { openOrMarkApp(it) },
                                            onMark = { markApp(it) },
                                            onDownload = { downloadApp(it) },
                                            onRemove = { removeApp(it) },
                                            onSelectAll = {
                                                appsMarked = if (appsMarked.size == apps.size) {
                                                    emptySet()
                                                } else {
                                                    apps.map { it.plugin }.toSet()
                                                }
                                            },
                                            onDelete = { appsDeleteDialog = true },
                                            onCancel = { appsMarked = emptySet() },
                                        )
                                    }
                                }
                                FathomPageLayer(
                                    visible = homePanel == HomePanel.Downloads,
                                    predictiveBack = if (homePanel == HomePanel.Downloads &&
                                        downloadMarked.isEmpty() && taskMarked.isEmpty()
                                    ) {
                                        ({ homePanel = HomePanel.Bookmarks })
                                    } else null,
                                ) {
                                    Box(Modifier.fillMaxSize().padding(top = homeTopBarHeight)) {
                                        DownloadsPanel(
                                            downloads = phoneDownloads,
                                            tasks = downloadTasks,
                                            marked = downloadMarked,
                                            taskMarked = taskMarked,
                                            busy = downloadBusy,
                                            onOpen = { openOrMarkDownload(it) },
                                            onMark = { markDownload(it) },
                                            onToggleTask = { openOrMarkTask(it) },
                                            onMarkTask = { markTask(it) },
                                            onSelectAll = {
                                                val allSelected = downloadMarked.size == phoneDownloads.size &&
                                                    taskMarked.size == downloadTasks.size
                                                if (allSelected) {
                                                    downloadMarked = emptySet()
                                                    taskMarked = emptySet()
                                                } else {
                                                    downloadMarked = phoneDownloads.map { it.id }.toSet()
                                                    taskMarked = downloadTasks.map { it.id }.toSet()
                                                }
                                            },
                                            onDelete = { downloadDeleting = true },
                                            onCancel = {
                                                downloadMarked = emptySet()
                                                taskMarked = emptySet()
                                            },
                                        )
                                    }
                                }
                            FathomTopBar(
                                modifier = Modifier.align(Alignment.TopCenter),
                                backdrop = pageBackdrop,
                                statusBarInset = insetTop,
                                onHeightChanged = { homeTopBarHeight = it },
                            ) {
                                AddressStrip(
                                    value = address,
                                    onValueChange = { address = it },
                                    onFocus = { focus ->
                                        addressFocused = focus
                                    },
                                    onSelectAll = {
                                        if (address.text.isNotEmpty()) {
                                            address = address.copy(selection = TextRange(0, address.text.length))
                                        }
                                    },
                                    onGo = { go(address.text) },
                                    startInset = FathomDrawerHandleWidth + FathomSpace.sm,
                                    onAdd = null,
                                    onReload = null,
                                    onFullscreen = null,
                                    onDownloads = null,
                                    onNewTab = null,
                                    onScan = {
                                        focus.clearFocus()
                                        scanOpen = true
                                    },
                                    compactActions = !wide,
                                    suggestions = suggestions,
                                    onPickSuggestion = { go(it) },
                                    focusRequester = addressRequester,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 地址条右端箭头的按钮抽屉：照方寸聊天框的工具抽屉，一颗按钮一块自己的圆玻璃往下排，
        // 不共套一块玻璃面板；画在页面层，玻璃才采得到页面画面。
        BrowserActionOverlay(
            open = actionsOpen && actionItems.isNotEmpty(),
            actions = actionItems,
            slices = actionSlices,
            topInset = webTopBarHeight,
            pageOrigin = pageOrigin,
            pageWidthPx = pageSize.width,
            onDismiss = {
                actionCaptureToken++
                actionsOpen = false
            },
        )

        // 设置页盖在书签首页/网页之上：底层页面原地不动，WebView 不被拆掉重挂，
        // 返回时向右滑出（与方寸子页面同一个转场，2026-11-17 用户提）。
        // 返回手势按住时的纸卡预览走组件库同一套口径（2026-12-02 用户定）；上面还有
        // 遮罩/选择态时让给普通返回，别抢它的优先级。
        val settingsPredictive = settingsOpen && !immersive && !drawerOpen &&
            downloadMarked.isEmpty() && taskMarked.isEmpty() && historyMarked.isEmpty() &&
            appsMarked.isEmpty()
        FathomPageLayer(
            visible = settingsOpen,
            predictiveBack = if (settingsPredictive) ({ settingsOpen = false }) else null,
        ) {
            BrowserSettingsPage(
                insetTop = insetTop,
                onDesktopModeChange = { session.applyUserAgent() },
                onNotice = { notice = it },
            )
        }

        // 扫一扫：整页盖上来（桌面长按「扫一扫」与首页右上角那颗钮都走这里），
        // 扫到链接就用同一套导航打开；返回由页面层接管——结果卡存在时先收结果卡（ScanPage 自己拦），
        // 否则按住返回直接看到整页缩成纸卡的预览，松手才退出。
        FathomPageLayer(
            visible = scanOpen,
            predictiveBack = if (scanOpen) ({ scanOpen = false }) else null,
        ) {
            ScanPage(
                insetTop = insetTop,
                onOpen = { url ->
                    scanOpen = false
                    drawerOpen = false
                    go(url)
                },
            )
        }

        // 删除下载：确认后取消进行中的任务、删掉已下完的文件（多选时一次删完）
        if (downloadDeleting) {
            DownloadDeleteDialog(
                count = downloadMarked.size + taskMarked.size,
                onConfirm = { deleteMarkedDownloads() },
                onDismiss = { downloadDeleting = false },
            )
        }

        // 删除历史：只清记录，不碰文件与书签
        if (historyDeleting) {
            HistoryDeleteDialog(
                count = historyMarked.size,
                onConfirm = { deleteMarkedHistory() },
                onDismiss = { historyDeleting = false },
            )
        }

        // 删除应用：只清本机离线副本，需要时还能重新下载
        if (appsDeleteDialog) {
            AppsDeleteDialog(
                count = appsMarked.size,
                onConfirm = { deleteMarkedApps() },
                onDismiss = { appsDeleteDialog = false },
            )
        }

        // 手机与平板同一个浮层侧栏，默认收起；子页面（设置、扫码这类）按规范不挂侧栏与把手
        if (!settingsOpen && !scanOpen && !immersive) {
            FathomDrawer(
                visible = drawerOpen,
                onDismiss = { drawerOpen = false },
                side = FathomDrawerSide.Start,
                width = drawerWidth,
                toggle = FathomDrawerToggle.Handle,
                onToggle = { drawerOpen = !drawerOpen },
                onSettings = openSettings,
                content = drawerContent,
                handleContent = { DrawerTabCount(tabsInfo.size) },
            )
        }

        // 一句话提示走屏幕下侧的统一出口（2026-11-28 用户定）：
        // 这里只弹临时结果，不占地址条高度；下载的进度与结果只在通知栏说。
        FathomNoticeHost(
            text = notice,
            onDismiss = { notice = null },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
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
        FathomDialog(
            onDismiss = { deleting = null },
            title = "删除书签「${deletingBookmark.title}」？",
            message = deletingBookmark.url,
            confirm = FathomDialogAction("删除", tone = FathomButtonTone.Danger) {
                deleting = null
                scope.launch { deleteBookmark(deletingBookmark) }
            },
            cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent) {
                deleting = null
            },
        )
    }

    // 表单提交钩子抓到的账号密码：用户点「保存」才入密钥库（同站点覆盖更新）
    val login = loginFound
    if (login != null) {
        FathomDialog(
            onDismiss = {
                loginFound = null
                session.cancelSavePrompt()
            },
            title = "保存 ${login.host} 的登录密码？",
            message = if (login.account.isNotBlank()) {
                "账号：${login.account}"
            } else {
                "这条密码会存进密钥库，换设备也能用。"
            },
            confirm = FathomDialogAction("保存") {
                loginFound = null
                session.saveLogin(login)
            },
            cancel = FathomDialogAction("不保存", tone = FathomButtonTone.Transparent) {
                loginFound = null
                session.cancelSavePrompt()
            },
        )
    }
    }
}

/** 抽屉里的标签列表：左上角是回书签首页，前面是网页图标，标题一行（网页 title），当前页高亮，右侧 X 关闭。 */
/**
 * 侧栏把手上的标签数：只显示数字，数字变的时候上下滚一格换掉。
 *
 * 不画框也不加底色，直接落在把手上；超过 99 就写「99+」。
 */
@Composable
private fun DrawerTabCount(count: Int) {
    val label = if (count > 99) "99+" else count.toString()
    AnimatedContent(
        targetState = label,
        transitionSpec = {
            (slideInVertically(tween(180)) { it } + fadeIn(tween(180, 60)))
                .togetherWith(slideOutVertically(tween(140)) { -it } + fadeOut(tween(140)))
        },
        label = "drawerTabCount",
        contentAlignment = Alignment.Center,
    ) { text ->
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = FathomColors.FgSoft,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun TabDrawer(
    tabs: List<BrowserSession.TabInfo>,
    activeId: Int,
    lockedIds: Set<Int>,
    onPick: (Int) -> Unit,
    onClose: (Int) -> Unit,
    onLockToggle: (Int) -> Unit,
    onHome: () -> Unit,
    onNewTab: () -> Unit,
    historyCount: Int,
    appsCount: Int,
    downloadsCount: Int,
    onHistory: () -> Unit,
    onApps: () -> Unit,
    onDownloads: () -> Unit,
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
            // 侧栏右上角的新建标签：首页顶栏那一格让给扫一扫之后，新标签从这里开
            GlyphButton(R.drawable.ic_tab_new, "新建标签", onNewTab)
        }
        val tabListState = rememberLazyListState()
        if (tabs.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Text(
                    text = "暂无标签页",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
                )
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().fathomOverflowFade(tabListState),
                state = tabListState,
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
                        locked = tab.id in lockedIds,
                        onPick = { onPick(tab.id) },
                        onClose = { onClose(tab.id) },
                        onLockToggle = { onLockToggle(tab.id) },
                    )
                }
            }
        }
        // 常驻入口钉在侧栏下方（2026-12-14 用户定）：历史 / 应用 / 下载各一行，
        // 图标 + 名称 + 数量，不套卡片底——与方寸侧栏的固定入口同一套画法。
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.xs, vertical = FathomSpace.xs),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
        ) {
            DrawerEntry(
                icon = R.drawable.ic_history,
                label = "历史",
                count = historyCount,
                onClick = onHistory,
            )
            DrawerEntry(
                icon = R.drawable.ic_apps,
                label = "应用",
                count = appsCount,
                onClick = onApps,
            )
            DrawerEntry(
                icon = R.drawable.ic_download,
                label = "下载",
                count = downloadsCount,
                onClick = onDownloads,
                // 没下载也要显示 0：这一格是常驻入口，读数不能时有时无
                showZero = true,
            )
        }
    }
}

/** 侧栏下方的一格常驻入口：图标 + 名称 + 数量，整行可点，不套卡片底。 */
@Composable
private fun DrawerEntry(
    icon: Int,
    label: String,
    count: Int,
    onClick: () -> Unit,
    showZero: Boolean = false,
) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .pressFeedback(interaction)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = FathomColors.Accent),
                role = Role.Button,
            ) {
                Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(icon),
            contentDescription = null,
            colorFilter = ColorFilter.tint(FathomColors.Muted),
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = FathomSpace.sm),
        )
        if (showZero || count > 0) {
            AnimatedNumber(
                value = if (count > 99) "99+" else "$count",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
        }
    }
}

/**
 * 侧栏里的一行标签：点开这一页，右滑切锁定、左滑删除（2026-12-14 用户定：
 * 右侧不再挂关闭钮，删除就是左滑；锁定与删除同一套手势，走组件库 [FathomSwipeRow]）。
 */
@Composable
private fun TabDrawerRow(
    tab: BrowserSession.TabInfo,
    active: Boolean,
    locked: Boolean,
    onPick: () -> Unit,
    onClose: () -> Unit,
    onLockToggle: () -> Unit,
) {
    FathomSwipeRow(
        locked = locked,
        onLockToggle = onLockToggle,
        onAction = onClose,
        active = active,
        onClick = onPick,
    ) {
        // 锁标贴在行首：锁住的标签左滑到底也不删
        if (locked) {
            Image(
                painter = painterResource(GuardR.drawable.ic_lock),
                contentDescription = "已锁定",
                modifier = Modifier.size(12.dp),
                colorFilter = ColorFilter.tint(FathomColors.Muted),
            )
            Spacer(Modifier.width(FathomSpace.xxs))
        }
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
                .padding(start = FathomSpace.md),
        )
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

/** 地址条右端按钮抽屉里的一颗圆钮：与方寸聊天框工具抽屉同档（32dp 圆钮、18dp 图标、竖排间距 8dp）。 */
private val ActionButtonEdge = FathomSpace.huge
private val ActionButtonIcon = 18.dp
private val ActionButtonGap = FathomSpace.md

/**
 * 地址栏横条（书签首页与网页页共用）：整页只有这一排操作，App 的返回钮就在这一排里。
 * 手机档书签/刷新收进最右「＋」左边的向下箭头盒子里，平板平铺（2026-11-18 用户定）。
 */
@Composable
private fun AddressStrip(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onFocus: (Boolean) -> Unit,
    /** 进焦点时把输入框内容全选：点一下就能整体覆盖，不用手动划选。 */
    onSelectAll: () -> Unit,
    onGo: () -> Unit,
    /** 手机档页头最左要让出来的宽度：侧栏把手浮在那里，地址框从它右边开始。 */
    startInset: Dp,
    onAdd: (() -> Unit)?,
    onReload: (() -> Unit)?,
    /** 地址条下拉菜单里的「全屏」：只有网页页给，首页传 null。 */
    onFullscreen: (() -> Unit)?,
    /** 地址条下拉菜单里的「下载」：回首页并展开下载栏；没有下载时调用方传 null（就不出现）。 */
    onDownloads: (() -> Unit)?,
    /** 新建标签：整排最右端那个加号（其余操作都在它左边）。 */
    onNewTab: (() -> Unit)?,
    /** 扫一扫：书签首页整排最右端（新建标签挪去侧栏后由它占这一格）。 */
    onScan: (() -> Unit)?,
    /**
     * 手机档把书签/刷新这些普通操作收进一个向下箭头盒子里，点开才在地址条下方展开；
     * 平板一排够宽，照旧平铺（2026-11-18 用户定）。
     */
    compactActions: Boolean,
    /** 手机档操作面板是否展开；状态由页面根持有，面板画在页面层的玻璃浮层里。 */
    actionsOpen: Boolean = false,
    /** 点向下箭头：把这组操作与箭头的窗口坐标交给页面根去摆玻璃面板。 */
    onShowActions: (List<FathomPopupAction>, Rect) -> Unit = { _, _ -> },
    onDismissActions: () -> Unit = {},
    /** 输入框展开时的候选：最近输入的记录（空输入时全给，敲了字就按输入过滤）；空列表不展开。 */
    suggestions: List<String>,
    onPickSuggestion: (String) -> Unit,
    /** 新建标签后要把光标送进输入框。 */
    focusRequester: FocusRequester,
) {
    // 点进地址栏就全选，之后再点就取消全选、光标落到点击处（2026-11-19 用户定）。
    // 首次点击时 BasicTextField 自己的定位晚于 onFocusChanged，只写一次会被当场折成一根光标，
    // 所以进焦点后先选一次，等一小会儿再补一次（这时点击自己的定位已经落地）。
    // 已聚焦状态下的点击不进这里，不拦也不重选。
    var fieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(fieldFocused) {
        if (!fieldFocused) return@LaunchedEffect
        onSelectAll()
        withFrameNanos { }
        delay(60)
        onSelectAll()
    }
    // 手机档的「操作盒子」：向下箭头管开合，展开的按钮落在地址条下面（平板走平铺，不用这个）
    val hasActions = onAdd != null || onReload != null || onFullscreen != null || onDownloads != null
    // 输入时候选一出来就收起盒子，免得两块浮层上下叠着
    LaunchedEffect(suggestions.isNotEmpty()) {
        if (suggestions.isNotEmpty()) onDismissActions()
    }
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
                    .onFocusChanged {
                        fieldFocused = it.isFocused
                        onFocus(it.isFocused)
                    }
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
                            // 输入框只认自己那段文字：点框里没字的空白处也该进焦点（并全选）。
                            // 只在没聚焦时补一次聚焦，且不消费手势——已聚焦后的点击一律交给输入框
                            // 自己处理：取消全选、光标落到点击处（2026-11-19 用户定）。
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        if (event.type == PointerEventType.Press && !fieldFocused) {
                                            focusRequester.requestFocus()
                                        }
                                    }
                                }
                            }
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
            // 普通操作：手机收进向下箭头盒子，平板平铺；新建标签永远压在最右端
            if (hasActions) {
                if (compactActions) {
                    // 展开的按钮走页面根的按钮抽屉（BrowserActionOverlay），这里只留向下箭头当锚点：
                    // 一颗颗小玻璃圆钮从箭头下沿往下排，不共套一块玻璃面板。
                    var anchor by remember { mutableStateOf(Rect.Zero) }
                    val actions = buildList {
                        if (onAdd != null) {
                            add(FathomPopupAction(R.drawable.ic_bookmark, "加入书签") { onAdd() })
                        }
                        if (onReload != null) {
                            add(FathomPopupAction(R.drawable.ic_refresh, "刷新") { onReload() })
                        }
                        if (onDownloads != null) {
                            add(FathomPopupAction(R.drawable.ic_download, "下载") { onDownloads() })
                        }
                        if (onFullscreen != null) {
                            add(FathomPopupAction(R.drawable.ic_fullscreen, "全屏") { onFullscreen() })
                        }
                    }
                    Box(
                        Modifier
                            .padding(start = FathomSpace.xs)
                            .onGloballyPositioned { anchor = it.boundsInWindow() }
                            .size(34.dp)
                            .clip(RoundedCornerShape(FathomRadius.row))
                            .background(FathomColors.PanelDark)
                            .clickable(role = Role.Button) {
                                if (actionsOpen) {
                                    onDismissActions()
                                } else if (anchor.width > 0f && actions.isNotEmpty()) {
                                    onShowActions(actions, anchor)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_chevron_down),
                            contentDescription = if (actionsOpen) "收起操作" else "更多操作",
                            colorFilter = ColorFilter.tint(
                                if (actionsOpen) FathomColors.White else FathomColors.FgSoft,
                            ),
                            modifier = Modifier
                                .size(18.dp)
                                .rotate(if (actionsOpen) 180f else 0f),
                        )
                    }
                } else {
                    if (onAdd != null) GlyphButton(R.drawable.ic_bookmark, "加入书签", onAdd)
                    if (onReload != null) GlyphButton(R.drawable.ic_refresh, "刷新", onReload)
                    // 平板没有下拉菜单，下载管理不能因此没有入口：与其他操作一起平铺
                    if (onDownloads != null) GlyphButton(R.drawable.ic_download, "下载", onDownloads)
                }
            }
            if (onNewTab != null) GlyphButton(R.drawable.ic_tab_new, "新建标签", onNewTab)
            if (onScan != null) GlyphButton(R.drawable.ic_scan, "扫一扫", onScan)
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
        // 地址栏下方不再挂提示块（2026-11-28 用户定）：一句话提示走屏幕下侧的
        // FathomNoticeHost，不占地址条的高度、也不推动页面。
    }
}

/**
 * 地址条右端箭头展开的按钮抽屉：照方寸聊天框的工具抽屉，一列各自独立的玻璃圆钮往下排，
 * 不把几颗按钮收进同一块玻璃面板。
 *
 * 画在页面层（不是独立窗口）：玻璃要采页面真实画面，塞进顶栏那一行又只能糊到行高那一小块。
 * 整列只做位移＋缩放，淡入淡出交给每颗钮自己的玻璃（FathomIconButtonSlot.fade）；
 * 给整列套 alpha 会成离屏图层，玻璃糊底丢圆角。
 */
@Composable
private fun BrowserActionOverlay(
    open: Boolean,
    actions: List<FathomPopupAction>,
    slices: List<ImageBitmap>,
    topInset: Dp,
    pageOrigin: Offset,
    pageWidthPx: Int,
    onDismiss: () -> Unit,
) {
    val enter by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = Motion.spatial,
        label = "browserActions",
    )
    // 收完就整列不参与布局与命中，收起时不会留一块透明区域吃掉点击
    if (enter <= 0f || actions.isEmpty()) return
    val density = LocalDensity.current
    val pageBackdrop = LocalFathomBackdrop.current
    val edgePx = with(density) { ActionButtonEdge.roundToPx() }
    val insetPx = with(density) { FathomSpace.md.roundToPx() }
    val topBarPx = with(density) { topInset.roundToPx() }
    // 右沿贴地址条右端（页面右边距内），与顶栏下边缘留一档缝：第一个按钮不贴着顶栏
    val left = (pageWidthPx - edgePx - insetPx).coerceAtLeast(insetPx)
    val top = (topBarPx + insetPx).coerceAtLeast(insetPx)
    Box(Modifier.fillMaxSize()) {
        // 垫层只接点击、不着色：点外面收起
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        Column(
            Modifier
                .align(Alignment.TopStart)
                .offset { IntOffset(left, top) }
                .graphicsLayer {
                    // 从箭头那一角往下长：起点贴回去 8dp，放大到位
                    translationY = -(1f - enter) * 8.dp.toPx()
                    val scale = 0.88f + 0.12f * enter
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(1f, 0f)
                },
            verticalArrangement = Arrangement.spacedBy(ActionButtonGap),
        ) {
            actions.forEachIndexed { index, action ->
                Box(Modifier.size(ActionButtonEdge), contentAlignment = Alignment.Center) {
                    // 按钮底下的网页快照：标成录区让上面的玻璃按钮糊它，玻璃才真是磨砂透底
                    val slice = slices.getOrNull(index)
                    if (slice != null) {
                        Image(
                            bitmap = slice,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .matchParentSize()
                                .clip(CircleShape)
                                .then(
                                    if (pageBackdrop != null) {
                                        Modifier.fathomBackdropSource(pageBackdrop)
                                    } else Modifier,
                                ),
                        )
                    }
                    FathomIconButtonSlot(
                        contentDescription = action.label,
                        onClick = {
                            onDismiss()
                            action.onClick()
                        },
                        edge = ActionButtonEdge,
                        tint = FathomColors.Accent,
                        fade = { enter },
                    ) { tint, _ ->
                        Image(
                            painter = painterResource(action.iconRes),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(tint),
                            modifier = Modifier.size(ActionButtonIcon),
                        )
                    }
                }
            }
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

/** 书签首页：每张书签是一块以图标为主的小卡，卡宽上限 60dp（手机约 6 列）。
 *  书签直接平铺（2026-12-15 用户定，不再折成一条栏）；历史 / 应用 / 下载都在侧栏下方常驻入口里。 */
@Composable
private fun BookmarkList(
    bookmarks: List<BrowserBookmark>,
    loading: Boolean,
    error: String?,
    icons: Map<String, Bitmap?>,
    onOpen: (String) -> Unit,
    onLongPress: (BrowserBookmark) -> Unit,
    topInset: Dp,
    backdrop: FathomBackdrop?,
    insetTop: Boolean = true,
) {
    val density = LocalDensity.current
    // 状态栏内不画内容：顶栏玻璃贴着窗口上沿，录区伸进状态栏会被窗口边界钳住，
    // 滚动时最上方跟着跳色；列表视口从状态栏下沿开始，钳边只采到恒定底色。
    val statusBarInset = with(density) {
        if (insetTop) WindowInsets.statusBars.getTop(density).toDp() else 0.dp
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 卡宽上限 60dp：favicon 原图只有 32~64px，卡再宽图标就被放大成糊的（2026-12-14 用户定）
        val gap = FathomSpace.groupGap.value
        val content = (maxWidth - FathomSpace.pageEdge * 2).value
        val cols = ceil((content + gap) / (60f + gap)).toInt().coerceIn(3, 12)
        val hint = when {
            loading -> null
            error != null -> "书签读取失败：$error"
            bookmarks.isEmpty() -> "还没有书签。在网页里点地址栏右边的箭头，再点「加入书签」，书签存在电脑上、多设备共用。"
            else -> null
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(cols),
            modifier = Modifier
                .fillMaxSize()
                .padding(top = statusBarInset)
                .then(if (backdrop != null) Modifier.fathomBackdropSource(backdrop) else Modifier),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                top = (topInset - statusBarInset).coerceAtLeast(0.dp) + FathomSpace.md,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxl,
            ),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.groupGap),
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.groupGap),
        ) {
            // 书签直接平铺：没有折叠标题行，进来就是那一屏图标
            // 书签没读到/不好读：提示占整行，不早退
            if (loading) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    LoadingHint("正在读取书签…", Modifier.padding(horizontal = FathomSpace.sm))
                }
            } else if (hint != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.MutedDim,
                        modifier = Modifier.padding(horizontal = FathomSpace.sm),
                    )
                }
            }
            items(bookmarks, key = { it.id.ifBlank { it.url } }) { bookmark ->
                BookmarkCell(
                    bookmark = bookmark,
                    icon = icons[siteRootOf(bookmark.url)],
                    onClick = { onOpen(bookmark.url) },
                    onLongClick = { onLongPress(bookmark) },
                )
            }
        }
    }
}


/** 书签页摆哪一屏：书签是默认，历史 / 应用 / 下载从侧栏下方常驻入口进（2026-12-14 用户定）。 */
private enum class HomePanel { Bookmarks, History, Apps, Downloads }

/** 历史屏：只留 48 小时，无痕不记；点一条回网页，长按进多选。 */
@Composable
private fun HistoryPanel(
    history: List<HistoryEntry>,
    marked: Set<String>,
    busy: Boolean,
    onOpen: (HistoryEntry) -> Unit,
    onMark: (HistoryEntry) -> Unit,
    onSelectAll: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        if (marked.isNotEmpty()) {
            DownloadSelectBar(
                count = marked.size,
                allSelected = marked.size == history.size,
                busy = busy,
                onSelectAll = onSelectAll,
                onDelete = onDelete,
                onCancel = onCancel,
                modifier = Modifier.padding(
                    horizontal = FathomSpace.pageEdge,
                    vertical = FathomSpace.xxs,
                ),
            )
        }
        FathomSubPageList(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                top = FathomSpace.xs,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxl,
            ),
        ) {
            if (history.isEmpty()) {
                item {
                    Text(
                        text = "还没有历史记录",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.MutedDim,
                        modifier = Modifier.padding(horizontal = FathomSpace.sm, vertical = FathomSpace.md),
                    )
                }
            } else {
                items(history, key = { "his-" + it.url }) { item ->
                    HistoryRow(
                        item = item,
                        selecting = marked.isNotEmpty(),
                        checked = item.url in marked,
                        onClick = { onOpen(item) },
                        onLongClick = { onMark(item) },
                    )
                }
            }
        }
    }
}

/** 应用屏：方寸的 H5 扩展清单；点整行打开（没下载就先下），右边的钮只管离线包，长按进多选。 */
@Composable
private fun AppsPanel(
    apps: List<H5App>,
    busy: Set<String>,
    deleting: Boolean,
    marked: Set<String>,
    downloaded: Set<String>,
    updatable: Set<String>,
    error: String?,
    onOpen: (H5App) -> Unit,
    onMark: (H5App) -> Unit,
    onDownload: (H5App) -> Unit,
    onRemove: (H5App) -> Unit,
    onSelectAll: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val selecting = marked.isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            DownloadSelectBar(
                count = marked.size,
                allSelected = marked.size == apps.size,
                busy = deleting,
                onSelectAll = onSelectAll,
                onDelete = onDelete,
                onCancel = onCancel,
                modifier = Modifier.padding(
                    horizontal = FathomSpace.pageEdge,
                    vertical = FathomSpace.xxs,
                ),
            )
        }
        FathomSubPageList(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                top = FathomSpace.xs,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxl,
            ),
        ) {
            if (apps.isEmpty()) {
                item {
                    Text(
                        text = error?.let { "应用清单没读到：$it" } ?: "应用清单是空的",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.MutedDim,
                        modifier = Modifier.padding(horizontal = FathomSpace.sm, vertical = FathomSpace.md),
                    )
                }
            } else {
                items(apps, key = { "app-" + it.plugin }) { app ->
                    AppRow(
                        app = app,
                        downloaded = app.plugin in downloaded,
                        updatable = app.plugin in updatable,
                        busy = app.plugin in busy,
                        selecting = selecting,
                        checked = app.plugin in marked,
                        onClick = { onOpen(app) },
                        onLongClick = { onMark(app) },
                        onDownload = { onDownload(app) },
                        onRemove = { onRemove(app) },
                    )
                }
            }
        }
    }
}

/** 下载屏：手机「下载」目录里的文件；正在下的排最上面，进度与通知栏同一份。 */
@Composable
private fun DownloadsPanel(
    downloads: List<PhoneDownload>,
    tasks: List<DownloadTask>,
    marked: Set<String>,
    taskMarked: Set<String>,
    busy: Boolean,
    onOpen: (PhoneDownload) -> Unit,
    onMark: (PhoneDownload) -> Unit,
    onToggleTask: (DownloadTask) -> Unit,
    onMarkTask: (DownloadTask) -> Unit,
    onSelectAll: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val selectedCount = marked.size + taskMarked.size
    val selecting = selectedCount > 0
    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            DownloadSelectBar(
                count = selectedCount,
                allSelected = marked.size == downloads.size && taskMarked.size == tasks.size,
                busy = busy,
                onSelectAll = onSelectAll,
                onDelete = onDelete,
                onCancel = onCancel,
                modifier = Modifier.padding(
                    horizontal = FathomSpace.pageEdge,
                    vertical = FathomSpace.xxs,
                ),
            )
        }
        FathomSubPageList(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                top = FathomSpace.xs,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxl,
            ),
        ) {
            if (downloads.isEmpty() && tasks.isEmpty()) {
                item {
                    Text(
                        text = "还没有下载文件",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.MutedDim,
                        modifier = Modifier.padding(horizontal = FathomSpace.sm, vertical = FathomSpace.md),
                    )
                }
            } else {
                items(tasks, key = { "dl-task-" + it.id }) { task ->
                    DownloadProgressRow(
                        item = task,
                        selecting = selecting,
                        checked = task.id in taskMarked,
                        onClick = { onToggleTask(task) },
                        onLongClick = { onMarkTask(task) },
                    )
                }
                items(downloads, key = { "dl-" + it.id }) { item ->
                    DownloadRow(
                        item = item,
                        selecting = selecting,
                        checked = item.id in marked,
                        onClick = { onOpen(item) },
                        onLongClick = { onMark(item) },
                    )
                }
            }
        }
    }
}

/**
 * 一条应用：点整行打开（没下载就先下），右边的钮只管这一份离线包——下载 / 更新 / 卸载；
 * 长按进多选，选择态里点整行切换勾选并收起右侧钮。
 *
 * 已下载时钮是「卸载」而不是「打开」：打开是点整行，钮只留给有副作用的那个动作（2026-11-18 用户定）。
 * 状态行说人话：未下载 / 已离线 / 可更新 + 体积（与方寸「扩展」同一口径）。
 */
@Composable
private fun AppRow(
    app: H5App,
    downloaded: Boolean,
    updatable: Boolean,
    busy: Boolean,
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    val view = LocalView.current
    val state = when {
        busy -> "下载中…"
        updatable -> "可更新"
        downloaded -> "已离线"
        else -> "未下载"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(if (checked) FathomColors.Track else FathomColors.Card)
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
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm + FathomSpace.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            CheckMark(checked)
            Spacer(Modifier.width(FathomSpace.md))
        }
        Box(
            Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(FathomRadius.row))
                .background(FathomColors.PanelDark),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = app.name.trim().take(1),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.FgSoft,
            )
        }
        Column(Modifier.weight(1f).padding(start = FathomSpace.md)) {
            Text(
                text = app.name,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (app.totalBytes > 0) "$state · ${H5Apps.fmtBytes(app.totalBytes)}" else state,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = FathomSpace.xxs),
            )
        }
        if (!selecting) {
            Spacer(Modifier.size(FathomSpace.sm))
            // 可更新时和方寸扩展页一样留两颗钮：更新 + 卸载；其余状态一颗
            if (updatable && downloaded && !busy) {
                FathomButton(
                    text = "更新",
                    onClick = onDownload,
                    tone = FathomButtonTone.Secondary,
                    size = FathomButtonSize.Small,
                    modifier = Modifier.padding(end = FathomSpace.sm),
                )
            }
            when {
                busy -> FathomButton(
                    text = "下载中",
                    onClick = {},
                    tone = FathomButtonTone.Ghost,
                    size = FathomButtonSize.Small,
                    enabled = false,
                )
                downloaded -> FathomButton(
                    text = "卸载",
                    onClick = onRemove,
                    tone = FathomButtonTone.Danger,
                    size = FathomButtonSize.Small,
                )
                else -> FathomButton(
                    text = "下载",
                    onClick = onDownload,
                    tone = FathomButtonTone.Primary,
                    size = FathomButtonSize.Small,
                )
            }
        }
    }
}

/** 应用删除确认：只删本机离线副本，不是把应用从服务端清单里删掉。 */
@Composable
private fun AppsDeleteDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    FathomDialog(
        onDismiss = onDismiss,
        title = if (count == 1) "删除这个应用的本机副本？" else "删除这 $count 个应用的本机副本？",
        message = "只删本机离线副本，需要时还能重新下载。",
        confirm = FathomDialogAction("删除", tone = FathomButtonTone.Danger, onClick = onConfirm),
        cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent, onClick = onDismiss),
    )
}

/** 一块书签小卡：站点图标铺满上半区，下面一行名字。长按编辑/删除。 */
@Composable
private fun BookmarkCell(
    bookmark: BrowserBookmark,
    icon: Bitmap?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val view = LocalView.current
    val name = bookmark.title.ifBlank { bookmark.host }
    FathomCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = name }
            .combinedClickable(
                onClick = {
                    Haptics.tap(view)
                    onClick()
                },
                onLongClick = {
                    Haptics.longPress(view)
                    onLongClick()
                },
            ),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BookmarkMark(icon = icon, title = name)
            Text(
                text = name,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.FgSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.sm),
            )
        }
    }
}

/**
 * 书签小卡的上半区：图标铺满整块，卡下方留给站名（2026-12-14 用户定）。
 * 抓到 favicon 就画图，抓不到（或这个站根本没给）就用标题第一个字顶上。
 */
@Composable
private fun BookmarkMark(icon: Bitmap?, title: String) {
    val image = remember(icon) { icon?.asImageBitmap() }
    Box(
        Modifier
            .fillMaxWidth()
            // 图标区与卡宽成固定比例：同一行的卡一样高，名字始终贴在同一水平线上
            .aspectRatio(1.15f)
            .background(FathomColors.PanelDark),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(FathomSpace.md),
            )
        } else {
            Text(
                text = title.trim().take(1).uppercase(),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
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
    val title = rememberTextFieldState(bookmark.title)
    FathomDialog(
        onDismiss = onDismiss,
        title = "编辑书签",
        leading = FathomDialogAction("删除", tone = FathomButtonTone.Danger, onClick = onDelete),
        confirm = FathomDialogAction("保存") {
            onSave(title.text.toString().trim().ifBlank { bookmark.host })
        },
        cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent, onClick = onDismiss),
    ) {
        FathomInput(
            state = title,
            placeholder = "书签名称",
            maxLines = 1,
            fade = false,
            glass = false,
            fill = FathomColors.PanelDark,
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


/** 输入框口径（2026-11-13 用户定）：像地址就直接跳，否则用设置里选的搜索引擎。
 *  2026-11-17 曾固定 Google；2026-11-23 改成可选项、默认必应（Google 国内直连不通）。 */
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
        else -> BrowserTheme.searchEngine.queryPrefix + URLEncoder.encode(s, "UTF-8")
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

/** 点中密码框时钩子敲的固定日志：App 认这一行才填，别的一律不管。 */
private const val FillHookLog = "__guard_fill__"

/**
 * 点密码框就报一声：只靠 onPageFinished 那一次，登录框后画的站点永远等不到。
 *
 * 只报"点了"，不回传任何口令——口令只从 App 写进页面，页面脚本拿不到。
 */
private fun browserFocusHookJs(): String =
    "(function(){try{if(window.__guardFillHook)return;window.__guardFillHook=true;" +
        "document.addEventListener('focusin',function(ev){" +
        "try{var e=ev.target;if(!e||e.tagName!=='INPUT'||e.type!=='password'||e.value)return;" +
        "console.log('$FillHookLog');}catch(e){}},true);}catch(e){}})()"

/** 普通标签的存档键：地址 + 网页图标，无痕标签永远不进来。 */
private const val KeyTabs = "normal_tabs"

/** 上次离开时停在哪个普通标签（存档里的序号，-1＝停在书签首页）：进 App 默认接回那一页。 */
private const val KeyActive = "normal_active_index"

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

/**
 * 让网页把 favicon 画成 64px 的 PNG 交回来：ICO 这类格式内核能解，BitmapFactory 解不了。
 * 画布不能再小：书签卡上的图标位比 64px 大，画布小就是放大发糊（2026-12-14 用户提）。
 */
private const val IconGrabJs =
    "(function(){" +
    "if(window.__fathomIcon!==undefined)return;" +
    "window.__fathomIcon='';" +
    "var S=64;" +
    "function finish(c){try{var d=c.getContext('2d').getImageData(0,0,S,S).data;var ok=false;" +
    "for(var i=3;i<d.length;i+=4){if(d[i]>8){ok=true;break}}" +
    "if(ok)window.__fathomIcon=c.toDataURL('image/png');}catch(e){}}" +
    "function paint(im){var w=im.naturalWidth||0,h=im.naturalHeight||0;if(!w||!h){w=256;h=256;}" +
    "var c=document.createElement('canvas');c.width=S;c.height=S;" +
    "var x=c.getContext('2d');var k=Math.min(S/w,S/h);" +
    "x.drawImage(im,(S-w*k)/2,(S-h*k)/2,w*k,h*k);finish(c);}" +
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
    // 书签卡上的图标位最大 54dp（3 倍屏 162px）；存 64px 是「不放大也不占地方」的折中，
    // 有的站点 favicon 是 192px 大图，原样存会把 prefs 撑胖（2026-12-14 起画布也是 64）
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
    private var savedActive: Int = -1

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
    var onTitle: (String) -> Unit = {}
    var onNotice: (String) -> Unit = {}
    var onLoginFound: (BrowserLogin) -> Unit = {}
    /** 标签列表（含当前是哪一个、会话是否在网页态）变了：抽屉与页头照它画。 */
    var onTabs: (List<TabInfo>, Int, Boolean) -> Unit = { _, _, _ -> }
    /** 最后一个标签被关掉：界面该回书签首页了。 */
    var onEmpty: () -> Unit = {}

    /** 访问了一个普通标签的页面：界面层据此写一条历史（无痕标签不会走到这里）。 */
    var onVisit: (String, String) -> Unit = { _, _ -> }

    /** 页面标题晚到：把历史里那条的标题补上。 */
    var onRetitle: (String, String) -> Unit = { _, _ -> }

    /** 网页表单 `<input type=file>` 要选文件：把 accept / 多选 / capture 交给界面层拉起选择器。 */
    var onFileChooser: (List<String>, Boolean, Boolean) -> Unit = { _, _, _ -> }
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    /** 系统选择器回来：把选中 URI 交回 WebView；取消回 null（空数组会让表单卡住）。 */
    fun acceptFiles(uris: List<Uri>) {
        val cb = fileCallback ?: return
        fileCallback = null
        cb.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    /** 应用页（`window.GuardNative`）要相机：由界面层先确认权限，再来 [bindCamera]。 */
    var onCameraRequest: (Boolean) -> Unit = {}

    // ---- 应用页的设备能力桥（只有守护的 /h5/ 页面挂得上，见 [applyBridge]）----

    /** 相机：一个会话共用一台 CameraX，绑给"当前这一页"。 */
    private var camera: H5CameraHost? = null
    private var cameraTab = -1
    private var cameraFront = false

    /**
     * 页面最近一次要的镜头（null＝没要或已经叫停）。
     *
     * 离开这一页时只是暂停出帧（[suspendCamera]），不当作页面不要了——
     * 标签页还活着，切回来要能接着看，否则页面上的画面就永远冻在那一帧。
     */
    private var cameraWanted: Boolean? = null

    private val h5Actions = H5Actions().apply {
        requestCamera = { front ->
            cameraWanted = front
            onCameraRequest(front)
        }
        stopCamera = { stopCamera() }
        close = { tabs.firstOrNull { it.id == activeId }?.let { closeTab(it.id) } }
    }
    private val bridge = H5Bridge(Handler(Looper.getMainLooper()), h5Actions)

    /** 当前标签的 WebView：界面与大多数操作都只认这一个。 */
    val web: WebView?
        get() = tabs.firstOrNull { it.id == activeId }?.web

    /** 已经发出、还没提交完成的这次导航地址：刷新要靠它，不能靠 WebView 的"上一份文档"。 */
    private var navigating: String? = null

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
     * 已经确定要跳了（`shouldOverrideUrlLoading` 拦到 http 跳转）：立刻亮加载条。
     *
     * 这一步比 `onPageStarted` 早：点下去到主框架真正发出请求之间还可能隔着几百毫秒，
     * 期间加载条不能灭。留一个兜底，万一这次跳转被中途掐掉，不会让加载条一直挂着。
     */
    private fun beginNavFeedback() {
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
    /** host → 整条口令：页面里点密码框时直接填，不用再查一次库。 */
    private val vaultPasswords = HashMap<String, JSONObject>()
    private var vaultPrefetching = false
    /** 已经因为"补 cookie"刷过一次的站：同一站只刷一次，不在用户面前反复重载。 */
    private val vaultCookieReloaded = HashSet<String>()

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
            // UA 跟着「手机/电脑模式」走（唯一口径在 BrowserTheme.userAgent）：
            // 手机档伪装成 Android Chrome，电脑档伪装成 Windows Chrome，网站才回桌面宽屏布局
            userAgentString = BrowserTheme.userAgent
        }
        w.setBackgroundColor(FathomColors.Bg.toArgb())
        // 登录链路（Google/验证码）要跨域读第三方 cookie：WebView 默认按 Chrome 的策略拦掉，
        // 不显式放开会在输完账号后停住。
        runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(w, true) }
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
        prefetchVault()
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
        // 没有当前页就不该凭空开一个标签：那会摆出一块 about:blank 的白 WebView。
        // 网页区只在真的 load() 之后才组合，这里只负责把已有的标签挂进来。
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
        /**
         * 这一页是不是守护的 H5 应用页：值是归属的 `scheme://host[:port]`，普通网页为 null。
         *
         * `shouldInterceptRequest` 跑在 WebView 的 IO 线程，所以用 @Volatile：
         * 主线程改、IO 线程读，不能只靠 happens-before 的偶然。
         */
        @Volatile
        var h5Base: String? = null
        /** 桥挂过没有：同一页反复 load 不重复 addJavascriptInterface。 */
        var bridgeOn: Boolean = false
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
        // 只有"这次就要显示"的标签才上屏；activeId 为空时不能替用户挑一个，
        // 否则新标签会先摆出一帧 about:blank 白页，再被 parkOnTab 收回去。
        val on = activate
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

    /**
     * 按目标站点校准这个标签的 UA（规则唯一口径在 [BrowserTheme.userAgentFor]）。
     * 只在真变了才写：每个页面都重设一遍会白触发一次网络栈重建。
     */
    private fun syncUserAgent(tab: Tab, url: String) {
        val ua = BrowserTheme.userAgentFor(url)
        runCatching {
            if (tab.web.settings.userAgentString != ua) tab.web.settings.userAgentString = ua
        }
    }

    /** 标签列表变了（新开/关闭/切页/标题变）：把快照交给 Compose，抽屉照着画。 */
    private fun publishTabs() {
        val list = tabs.asSequence()
            .filter { it.incognito == incognito }
            .map { t ->
                // 占位文档（about:blank 等）不算地址：抽屉里那行宁可空着，也不显示 about:blank
                val url = t.url.ifBlank { t.pending.orEmpty() }
                    .takeUnless { it.startsWith("about:") || it.startsWith("data:") }
                    .orEmpty()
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
        // 只在真的停在网页上时记当前页；人在书签首页（parked）记 -1，下次进来还是首页
        val visibleUrl = tabs.firstOrNull { it.id == activeId && !it.incognito && !parked }
            ?.let { it.url.ifBlank { it.pending.orEmpty() } }
            ?.takeIf { isHttp(it) }
            .orEmpty()
        val activeIndex = if (visibleUrl.isEmpty()) -1 else items.indexOfFirst { it.first == visibleUrl }
        val json = encodeArchive(items)
        if (json == savedArchive && activeIndex == savedActive) return
        savedArchive = json
        savedActive = activeIndex
        prefs.edit()
            .putString(KeyTabs, json)
            .putInt(KeyActive, activeIndex)
            .apply()
    }

    /** 关掉 App 前是不是停在某一页网页上：有才跳过书签首屏预热、直接接回上次那页。 */
    fun hasResumablePage(): Boolean {
        if (incognito) return false
        if (prefs.getInt(KeyActive, -1) < 0) return false
        return decodeArchive(prefs.getString(KeyTabs, null) ?: return false).isNotEmpty()
    }

    /**
     * 恢复上次的普通标签：只建标签、地址与图标，不预先载入（点开才发请求）。
     * 冷启动就落在无痕模式时不做——那一批标签属于普通会话，等切回去再恢复。
     *
     * [resume] 为真且上次离开时停在某个网页上：默认接回那一页并载入（用户 2026-12-23 定：
     * 进 App 默认用上次离开的页面，不要停在空白首页）。
     */
    fun restoreTabs(resume: Boolean = true) {
        if (incognito) return
        if (tabs.any { !it.incognito }) return
        val raw = prefs.getString(KeyTabs, null) ?: return
        val entries = decodeArchive(raw)
        if (entries.isEmpty()) return
        savedArchive = raw
        savedActive = prefs.getInt(KeyActive, -1)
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
        val restored = tabs.filter { !it.incognito }
        val resumeTab = if (resume && savedActive in restored.indices) restored[savedActive] else null
        if (resumeTab != null && !isBlankTab(resumeTab)) {
            parked = false
            setActive(resumeTab.id)
            return
        }
        // 上次停在书签首页（或这次不该接页）：不替用户挑"当前页"，下次点书签新开一个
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
        releaseCamera()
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
        suspendCamera()
        tabs.forEach { it.web.visibility = View.GONE }
        cancelNavFeedbackWatchdog()
        onLoading(false)
        onAddress("")
        onTitle("")
        publishTabs()
    }

    private fun setActive(id: Int) {
        activeId = id
        // 相机只服务看得见的那一页：切走先停帧，切回还要镜头的页就续绑
        if (cameraTab >= 0 && cameraTab != id) {
            suspendCamera()
        } else if (cameraTab == id && !parked) {
            cameraWanted?.let { front -> bindCamera(front) }
        }
        tabs.forEach { t ->
            t.web.visibility = if (t.id == id) View.VISIBLE else View.GONE
        }
        val tab = tabs.firstOrNull { it.id == id }
        // 收起在书签首页时只换"后台当前页"，别把地址栏/标题/加载条改成这一页的
        if (parked) {
            publishTabs()
            return
        }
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
            applyBridge(tab, h5OriginOf(url))
            runCatching { tab.web.settings.textZoom = appTextZoomFor(url) }
            tab.web.loadUrl(url)
        }
        publishTabs()
    }

    /** 关掉一个标签：销毁它的 WebView；关的是当前页就切到隔壁，全没了就回书签首页。 */
    fun closeTab(id: Int) {
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx < 0) return
        if (cameraTab == id) {
            stopCamera()
            cameraTab = -1
        }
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
                    syncUserAgent(tab, url)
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

            /**
             * 应用页优先吃本机离线包：路径 `/h5/...` 且属于这一页自己的来源，就直接回文件，
             * 没下的资源照常回源守护。只认 path 不看 host 会把局域网/隧道两个地址串在一起，
             * 所以先比来源，再比路径。
             */
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val base = tab.h5Base ?: return null
                val url = request?.url ?: return null
                if (originOf(url.toString()) != base) return null
                val path = url.path ?: return null
                if (!path.startsWith("/h5/")) return null
                val local = H5Apps.localFileFor(context, path.removePrefix("/h5/").trim('/'))
                    ?: return null
                return try {
                    WebResourceResponse(
                        H5Apps.mimeOf(path),
                        null,
                        200,
                        "OK",
                        mapOf("Cache-Control" to "no-cache"),
                        local.inputStream(),
                    )
                } catch (_: Exception) {
                    null
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (isActive(tab)) {
                    cancelNavFeedbackWatchdog()     // 已经在加载了，兜底不用管了
                    onLoading(true)
                }
                // about:blank 是预热/回首页的占位页，不许顶进地址栏与标签标题
                url?.takeIf { isHttp(it) }?.let { next ->
                    // 重定向（站点登录按钮 302 到 accounts.google.com 这类）不一定走
                    // shouldOverrideUrlLoading，主文档开始时再校准一次 UA
                    syncUserAgent(tab, next)
                    // 应用页跳去别的来源（点了外链、换端口）：桥当场摘掉，别让新页拿到相机
                    tab.h5Base?.let { base -> if (originOf(next) != base) applyBridge(tab, null) }
                    // 自研应用页（/h5/、/hetu/）按 100% 字号出；普通网页回到 84% 对齐 App 正文
                    runCatching { tab.web.settings.textZoom = appTextZoomFor(next) }
                    // 换站就换图标：上一页的图不能跟到新页。比的是"图属于哪一站"（iconSite），
                    // 不是 tab.url——load() 进来时 tab.url 已经是新地址了
                    if (siteRootOf(next) != tab.iconSite) clearTabIcon(tab)
                    tab.url = next
                    if (isActive(tab)) onAddress(next)
                    publishTabs()
                }
            }

            /**
             * 主文档一提交就记历史：书签、抽屉、地址栏、页内链接、重定向，只要真的打开了页面就落一条。
             *
             * 不靠 onPageFinished：有的页面一直转圈、或者中途被下一次跳转顶掉，finished 根本不回来，
             * 那样"点书签打开的页"就一条都记不上。标题这时多半还没到，先存网址，onReceivedTitle 再补。
             */
            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                val real = url?.takeIf { isHttp(it) } ?: return
                // 标题留空：此刻 tab.title 还是上一页的，存进去就是错的，等 onReceivedTitle 补
                if (!tab.incognito) onVisit(real, "")
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (isActive(tab)) {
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
                if (!tab.incognito) {
                    installSaveHook(view)
                    installFillHook(view)
                }
                ensureIcon(tab, view, real)
                // 无痕标签不进历史（2026-11-20 用户定）；普通标签在这里落一条，标题晚到再补
                if (!tab.incognito) onVisit(real, tab.title)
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

            /** 表单选文件：H5 应用（例如 3D 建模选多角度照片）靠这个才能打开系统选择器。 */
            override fun onShowFileChooser(
                view: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                if (callback == null) return false
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                val types = fileChooserParams?.acceptTypes?.toList().orEmpty()
                val multiple = fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                val capture = fileChooserParams?.isCaptureEnabled == true
                onFileChooser(types, multiple, capture)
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

            /** 注入的钩子在点中密码框时敲一行固定日志：这里接住就用缓存口令填一次。
             *  口令只走 App→页面（evaluateJavascript），不经过 console，页面脚本读不到。 */
            override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                if (msg.message() == FillHookLog) {
                    fillOnFocus(tab, browserHost(tab.url))
                    return true
                }
                return super.onConsoleMessage(msg)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                // 标题只做标签名与书签默认名，不往输入框里写内容。
                // about:blank / data: 这类占位文档没有真标题，WebView 会把 URL 当标题报上来，
                // 放进去抽屉里就会多出一行 "about:blank"——直接丢掉，让它退回域名或"空白页"。
                val clean = (title ?: "").takeIf {
                    it.isNotBlank() && !it.startsWith("http") &&
                        !it.startsWith("about:") && !it.startsWith("data:")
                } ?: return
                tab.title = clean
                if (isActive(tab)) onTitle(clean)
                publishTabs()
                // 标题比 onPageFinished 晚到：历史里那条补上标题，否则列表全是网址
                if (!tab.incognito) onRetitle(tab.url, clean)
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
        // 下载直接落这台手机的「下载」目录（MediaStore.Downloads，免存储权限）。
        // 交给下载前台服务跑：通知栏有进度条，切后台也不断；列表进度由 PhoneDownloads.tasks 同步。
        w.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                onNotice("这类链接（blob/data）存不了本地文件")
                return@setDownloadListener
            }
            if (mimeType?.startsWith("text/html") == true && contentDisposition == null) {
                return@setDownloadListener   // 网页自己打开的内容不当下载
            }
            // 站点登录态要把 cookie 一起带过去，否则多半下到一张登录页
            val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
            // 不在页面里报进度（2026-11-28 用户定）：进度条与结果只由通知栏那条常驻通知负责
            DownloadService.start(
                context = context,
                url = url,
                userAgent = userAgent,
                contentDisposition = contentDisposition,
                mimeType = mimeType,
                cookie = cookie,
            )
            // 下载链接常被 target=_blank 打开：新标签里只剩一张空白页/文件地址页。
            // 下载已经交给前台服务，这一页没内容可看，直接回收，回到开它的那一页（2026-12-15 用户定）。
            w.postDelayed({
                val here = w.url.orEmpty()
                val blank = here.isBlank() || here == "about:blank"
                if (here == url || (blank && tab.openerId >= 0)) closeTab(tab.id)
            }, 300L)
        }
    }

    /**
     * 切「手机/电脑模式」后把新 UA 落到所有已开的标签与预热的那一个 WebView 上，
     * 再重载当前页——不这么做，老标签还带着上一档的 UA，切了跟没切一样。
     */
    fun applyUserAgent() {
        tabs.forEach { t ->
            runCatching {
                t.web.settings.userAgentString = BrowserTheme.userAgentFor(t.navigating ?: t.url)
            }
        }
        spare?.let { runCatching { it.settings.userAgentString = BrowserTheme.userAgent } }
        reload()
    }

    /** 打开地址：落在当前标签；还没有标签就新开一个。 */
    fun load(url: String) {
        navTicket++
        parked = false
        val tab = tabs.firstOrNull { it.id == activeId } ?: openTab(context, activate = true)
        tab.pending = null
        tab.navigating = url
        tab.url = url
        // 只给守护自己的 /h5/ 页面挂能力桥；普通网页连桥的名字都不出现
        applyBridge(tab, h5OriginOf(url))
        runCatching { tab.web.settings.textZoom = appTextZoomFor(url) }
        syncUserAgent(tab, url)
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
            applyBridge(tab, h5OriginOf(url))
            runCatching { tab.web.settings.textZoom = appTextZoomFor(url) }
            syncUserAgent(tab, url)
            tab.web.loadUrl(url)
            onLoading(true)
            return
        }
        // 这次导航还没提交完时不能调 reload()：它重载的是"上一份已提交的文档"——
        // 预热留下的是 about:blank，搜索中途点刷新就会把新地址丢掉、退回空白页，
        // 看上去就是"刷新变成了停止"。重发目标地址才是真的刷新。
        val inflight = tab.navigating
        if (inflight != null) {
            syncUserAgent(tab, inflight)
            tab.web.loadUrl(inflight)
        } else tab.web.reload()
    }

    /** 当前页还有上一级吗：系统返回靠它决定是退网页还是收起网页。 */    fun canGoBack(): Boolean =
        tabs.firstOrNull { it.id == activeId }?.web?.canGoBack() == true

    /** 当前页还有下一级吗（后退之后能再前进）：手势往左划靠它判断。 */
    fun canGoForward(): Boolean =
        tabs.firstOrNull { it.id == activeId }?.web?.canGoForward() == true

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

    /** 网页内的下一级：前进一格历史（后退之后才有）。 */
    fun goForward() {
        val tab = tabs.firstOrNull { it.id == activeId } ?: return
        if (!tab.web.canGoForward()) return
        navTicket++
        tab.web.goForward()
    }

    /**
     * 收起网页回书签首页：标签一个都不关，WebView 留在内存里待命。
     *
     * 这是"回首页"的唯一口径——标签只有人点 X（或网页自己 window.close）才会关，
     * 关掉 App 时整批跟着进程一起没了，所以不需要、也不该有"退出时去删"的动作。
     */
    fun park() {
        parked = true
        suspendCamera()
        tabs.forEach { it.web.visibility = View.GONE }
        cancelNavFeedbackWatchdog()
        onLoading(false)
        publishTabs()
    }

    /** 退页：所有标签与备用 WebView 一起销毁（无痕标签没有任何落盘的东西，进程一走就干净）。 */
    fun close() {
        releaseCamera()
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

    // ---- 应用页：设备能力桥 + 原生相机 + 本机离线包 ----

    /**
     * 给页面挂/摘设备能力桥。
     *
     * 只在守护自己的 `/h5/` 页面上挂：@JavascriptInterface 等于把相机开给页面，
     * 普通网页一行桥都不许有；离开应用页马上摘掉，不靠"下次打开时反正会换"。
     */
    private fun applyBridge(tab: Tab, base: String?) {
        tab.h5Base = base
        if (base == null) {
            if (tab.bridgeOn) {
                runCatching { tab.web.removeJavascriptInterface(BRIDGE) }
                tab.bridgeOn = false
            }
            // 离开应用页就还回网页字号口径
            runCatching { tab.web.settings.textZoom = WEB_TEXT_ZOOM }
            if (cameraTab == tab.id) {
                stopCamera()
                cameraTab = -1
            }
            return
        }
        if (!tab.bridgeOn) {
            tab.web.addJavascriptInterface(bridge, BRIDGE)
            tab.bridgeOn = true
        }
        // 应用页本来就是 App 界面，字号按 100% 出（网页正文那 84% 是给真实网站对齐 App 正文的）
        runCatching { tab.web.settings.textZoom = 100 }
    }

    /** `scheme://host[:port]`；不是 http(s) 就 null（about:、intent:、file: 都不算来源）。 */
    private fun originOf(url: String): String? {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        if (u.scheme != "http" && u.scheme != "https") return null
        val host = u.host ?: return null
        return "${u.scheme}://$host" + if (u.port > 0) ":${u.port}" else ""
    }

    /** 守护的 `/h5/` 页面按来源认桥：同一个 scheme://host:port 才算，普通网页一律 null。 */
    private fun h5OriginOf(url: String): String? {
        val path = runCatching { java.net.URI(url).path }.getOrNull() ?: return null
        if (!path.startsWith("/h5/")) return null
        return originOf(url)
    }

    /** 自研应用页（守护 /h5/ 与网关挂载的河图 /hetu/）本来就是按 App 字号口径排的，不再套普通网页压缩。 */
    private fun isAppPage(url: String): Boolean {
        val path = runCatching { java.net.URI(url).path }.getOrNull() ?: return false
        return path.startsWith("/h5/") || path == "/hetu" || path.startsWith("/hetu/")
    }

    private fun appTextZoomFor(url: String): Int = if (isAppPage(url)) 100 else WEB_TEXT_ZOOM

    /** 绑相机：前后切换与换页都要重新绑（CameraX 不支持热切）。 */
    fun bindCamera(front: Boolean) {
        // 权限被撤掉/还没给：静默不动，界面层会另外提示（续绑时不该弹一堆错）
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val tab = tabs.firstOrNull { it.id == activeId } ?: return
        if (tab.h5Base == null) return
        val host = camera ?: H5CameraHost(
            context,
            { tabs.firstOrNull { it.id == cameraTab }?.web },
            { message -> onNotice(message) },
        ).also { camera = it }
        if (host.running && cameraTab == tab.id && cameraFront == front) return
        host.stop()
        cameraTab = tab.id
        cameraFront = front
        host.bind(front)
    }

    /** 页面自己叫停（或者关了）：连"要不要相机"一起清掉。 */
    fun stopCamera() {
        cameraWanted = null
        camera?.stop()
    }

    /** 只是这一页看不见了：停出帧，但记着它还想要相机，切回来续上。 */
    private fun suspendCamera() {
        camera?.stop()
    }

    /** 整个会话退场：连 CameraX 与其线程一起释放。 */
    private fun releaseCamera() {
        cameraTab = -1
        cameraWanted = null
        camera?.release()
        camera = null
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

    /**
     * 书签列表用：把磁盘缓存里这几个站的图一次性解出来，重启后第一帧就有图，不用等网络。
     *
     * 解码（base64 → Bitmap）是这里最重的一步，120 张串行在主线程跑会拖住首帧，
     * 统一挪到 IO 线程；写完再回主线程放进 [hostIcons]，不跨线程碰这张表。
     */
    suspend fun primeIcons(urls: Collection<String>): Map<String, Bitmap> {
        loadIconDisk()
        val picks = LinkedHashMap<String, String>()
        for (site in urls.mapNotNull { siteRootOf(it) }.distinct()) {
            if (hostIcons.containsKey(site)) continue      // 内存里已经有了
            if (site in iconDiskMisses) continue           // 上次就解不出来，别再试
            iconDisk[site]?.let { picks[site] = it }
        }
        if (picks.isEmpty()) return emptyMap()
        val decoded = withContext(Dispatchers.IO) {
            picks.mapNotNull { (site, b64) ->
                val bmp = runCatching { base64ToBitmap(b64) }.getOrNull() ?: return@mapNotNull null
                site to bmp
            }
        }
        decoded.forEach { (site, bmp) -> hostIcons[site] = bmp }
        return decoded.toMap()
    }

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

    /** host 字段支持多个域名（逗号/分号/空格/竖线分隔）：同站不同域名只存一条密码。 */
    private fun vaultHosts(raw: String): List<String> =
        raw.lowercase().split(',', ';', '|', ' ', '\n')
            .map { h -> h.trim().removePrefix("www.") }
            .filter { h -> h.isNotEmpty() }

    private fun vaultFindItem(host: String): JSONObject? {
        for (i in 0 until vaultItems.length()) {
            val it = vaultItems.optJSONObject(i) ?: continue
            if (vaultHosts(it.optString("host")).any { h -> host == h || host.endsWith(".$h") }) return it
        }
        return null
    }

    /**
     * 预取：cookie 条目在打开任何页面之前就写进 CookieManager。
     *
     * 写晚了只对下一次请求生效，而登录态恰恰只在第一个请求里有用——所以不能等 onPageFinished。
     */
    private fun prefetchVault() {
        if (vaultPrefetching || vaultFilledHosts.isNotEmpty()) return
        vaultPrefetching = true
        scope.launch {
            try {
                val token = vaultToken() ?: return@launch
                val list = GuardApi.json("/api/v1/vault/items").optJSONArray("items") ?: JSONArray()
                vaultItems = list
                for (i in 0 until list.length()) {
                    val meta = list.optJSONObject(i) ?: continue
                    // 只预取 cookie：口令等真要用（页面加载完、点密码框）时再取，明文不常驻内存
                    if (meta.optString("kind").lowercase() != "cookie") continue
                    val item = GuardApi.json(
                        "/api/v1/vault/item",
                        "POST",
                        JSONObject().put("id", meta.optString("id")).put("token", token).toString(),
                    ).optJSONObject("item") ?: continue
                    val secret = item.optString("secret").trim()
                    if (secret.isEmpty()) continue
                    for (h in vaultHosts(item.optString("host"))) injectVaultCookies(h, secret)
                }
            } catch (_: Exception) {
                // 局域网不在（密钥面只走局域网）：不预取，页面照常开
            } finally {
                vaultPrefetching = false
            }
        }
    }

    /** 点中密码框：缓存里有就直接填，没有（预热没赶上）现查一次。 */
    private fun fillOnFocus(tab: Tab, host: String?) {
        if (host == null || tab.incognito) return
        val cached = vaultPasswords[host]
        if (cached != null) {
            // cookie 条目填不了密码框，别为它再查一次库
            if (cached.optString("kind").lowercase() != "cookie") applyVaultItem(tab.web, cached, host)
            return
        }
        if (vaultInFlight) return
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
                if (item.optString("kind").lowercase() != "cookie") applyVaultItem(tab.web, item, host)
            } catch (_: Exception) {
                // 密钥库不可达：点了就点了，不打扰看网页
            } finally {
                vaultInFlight = false
            }
        }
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
            // 预热已经写过的站，这里写不进新东西；只有预热没赶上（局域网刚恢复）才真生效。
            // 那时页面已经载完，补一次刷新让登录态用上——同一站只补一次。
            if (injectVaultCookies(host, secret) && vaultCookieReloaded.add(host)) w.reload()
        } else {
            vaultPasswords[host] = item
            w.evaluateJavascript(browserFillJs(account, secret), null)
        }
    }

    /** cookie 条目：把登录态写进 CookieManager（很多站点只认会话，不认密码框）。 */
    private fun injectVaultCookies(host: String, cookie: String): Boolean {
        val cm = CookieManager.getInstance()
        var changed = false
        // 裸域与 www 各写一份：主机级 cookie 不会自己带上子域，用户从 www 进来也得是登录态
        for (base in listOf("https://$host/", "https://www.$host/")) {
            val existing = try {
                cm.getCookie(base).orEmpty()
            } catch (_: Exception) {
                ""
            }
            for (piece in cookie.split(';')) {
                val kv = piece.trim()
                val eq = kv.indexOf('=')
                if (eq <= 0 || kv.length > 4_000) continue
                if (existing.contains(kv)) continue
                cm.setCookie(base, "$kv; path=/; Secure; SameSite=Lax")
                changed = true
            }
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
                    if (vaultHosts(it.optString("host")).any { h -> h == login.host || login.host.endsWith(".$h") }) {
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

    /** 点密码框的回调钩子：登录框常是后画的，页面加载完才装得上。 */
    private fun installFillHook(w: WebView?) {
        w?.evaluateJavascript(browserFocusHookJs(), null)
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
        /** 注入给应用页面的桥名：与方寸同名，插件页 JS 一行都不用改。 */
        private const val BRIDGE = "GuardNative"

        /** 拦截到跳转后，真加载最多迟到这么久；再不来就说明这次跳转被掐了，撤掉加载条。 */
        private const val FEEDBACK_TIMEOUT_MS = 8_000L

        /**
         * 普通网页字号对齐 App 正文：CSS 正文按 16px 算，App 正文 [FathomText.body] 是 13.5sp，
         * 13.5/16 ≈ 84%。系统与 App 字号倍率走资源层 fontScale，网页与 App 同比例放大，这里只补差值。
         * 自研应用页（/h5/、/hetu/）按 100% 出，见 [appTextZoomFor]。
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
