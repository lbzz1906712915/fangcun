package com.lbzz.componentlibrary.neural

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import com.lbzz.componentlibrary.docs.DocsApi
import com.lbzz.componentlibrary.docs.DocsTheme
import com.lbzz.componentlibrary.docs.DocsUiState
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomSpace

/** 页面点节点要跳去的原生页：`target` 是资产图下发的稳定键，`ref` 是页内定位（记忆文件名、组件名、模块名），`plugin` 是 H5 插件名。 */
internal data class NeuralJump(
    val target: String,
    val ref: String,
    val plugin: String = "",
)

/**
 * 「神经网络」：资产全景的三维图，本体是守护托管的 H5 页面（`/h5/neural/index.html`）。
 *
 * 为什么不原生画（2026-11-27 用户定）：三维力导向图的库就一个 1.4MB 的 JS，浏览器 App
 * 里已经跑通了；这里只换一个容器装同一份页面，不重写一套渲染，取景/配色/降级只维护一份。
 *
 * 与浏览器 App 打开同一页的差别有两点：
 * 1. 多带 `chrome=app`：侧栏把手浮在页面左上角，页面顶栏得让开它；
 * 2. 点节点能真的跳到原生页——页面用自定义 scheme `aiasset://open?target=…&ref=…`
 *    发起一次导航，这里拦下来换成 [onOpen] 回调。页面本身不知道 App 怎么路由，
 *    App 也不用认页面上的中文文案，两边只认 `target` 这个键。
 *
 * 数据仍走设备白名单：页面自己带 `android_id` 参数与 `X-Android-ID` 头取
 * `/api/v1/asset-graph`，这里只把设备标识拼进地址，不代取数据。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun NeuralScreen(
    base: String,
    onOpen: (NeuralJump) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val theme = DocsUiState.theme
    val url = remember(base, theme, attempt) { neuralUrl(base, theme) }

    // 主题改了就重载一次：页面在加载时读 `theme` 决定配色，改 dataset 得把整张图的颜色重算，
    // 不如按新地址重进（局域网 1.4MB，一瞬）
    LaunchedEffect(url, web) {
        val view = web ?: return@LaunchedEffect
        failed = null
        view.loadUrl(url)
    }

    // 返回先关页面里那一层（详情面板），没开面板才退出本页：evaluateJavascript 回的是 JSON
    BackHandler {
        val view = web
        if (view == null) {
            onBack()
            return@BackHandler
        }
        view.evaluateJavascript("window.neuralBack ? window.neuralBack() : false") { result ->
            if (result != "true") onBack()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            web?.let {
                runCatching { it.loadUrl("about:blank") }
                runCatching { it.destroy() }
            }
            web = null
        }
    }

    Box(
        modifier
            .fillMaxSize()
            // 让位放在 WebView 外面：页面里的 safe-area 就按 0 算，不用去猜容器给没给内边距
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(FathomColors.Bg.toArgb())
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = false
                    // 缩放/拖动归图库自己的 orbit 控制器，不叠加 WebView 的双指缩放
                    settings.setSupportZoom(false)
                    settings.builtInZoomControls = false
                    isHorizontalScrollBarEnabled = false
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            failed = null
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val jump = neuralJump(request?.url) ?: return false
                            onOpen(jump)
                            return true
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            // 只认主文档：图库文件或接口失败由页面自己报错，不把整页判死
                            if (request?.isForMainFrame != true) return
                            failed = error?.description?.toString()?.ifBlank { null } ?: "连不上守护"
                        }
                    }
                    web = this
                }
            },
        )

        val problem = failed
        if (problem != null) {
            // 守护不可达时 WebView 只剩空白：给如实文案与重试，不让人对着白屏等
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(FathomSpace.pageEdge),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.lg, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "资产图打不开",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = FathomColors.White,
                )
                Text(
                    text = "$problem\n确认守护在线，或在设置里核对接口地址。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.Muted,
                    textAlign = TextAlign.Center,
                )
                FathomButton(
                    text = "重试",
                    onClick = {
                        failed = null
                        attempt++
                    },
                    tone = FathomButtonTone.Outline,
                    size = FathomButtonSize.Small,
                )
            }
        }
    }
}

/**
 * 页面发起的跳转：只认 `aiasset://open`，其余（http 外链之类）原样留给 WebView。
 * 页面不知道 App 的路由，只把守护给的 target/ref 传回来。
 */
private fun neuralJump(url: Uri?): NeuralJump? {
    if (url == null || url.scheme != "aiasset" || url.host != "open") return null
    val target = url.getQueryParameter("target")?.trim().orEmpty()
    if (target.isEmpty()) return null
    return NeuralJump(
        target = target,
        ref = url.getQueryParameter("ref")?.trim().orEmpty(),
        plugin = url.getQueryParameter("plugin")?.trim().orEmpty(),
    )
}

/** 页面地址：与浏览器 App 同一份插件，多带 `chrome=app`（顶栏让开侧栏把手）。 */
private fun neuralUrl(base: String, theme: DocsTheme): String {
    val tone = when (theme) {
        DocsTheme.Light -> "&theme=light"
        DocsTheme.Dark -> "&theme=dark"
        // 「跟随」不能写死：交给页面读系统 prefers-color-scheme
        DocsTheme.Follow -> ""
    }
    return base.trimEnd('/') + "/h5/neural/index.html?android_id=" +
        DocsApi.deviceId + tone + "&chrome=app"
}
