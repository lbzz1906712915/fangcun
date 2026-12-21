package com.lbzz.componentlibrary

import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import com.lbzz.componentlibrary.docs.DocsApi
import com.lbzz.componentlibrary.docs.DocsTheme
import com.lbzz.componentlibrary.docs.DocsUiState
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomTheme
import com.lbzz.guard.components.FathomThemeState
import com.lbzz.guard.update.FathomUpdateGate
import com.lbzz.guard.update.UpdateCenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * AI资产 App 的唯一入口。
 *
 * 侧边栏只列模块：仪表盘 / 中枢 / 文件 / 组件库 / 记忆。
 * 规范类内容放在技能里，不进 App。
 * 数据都由守护只读提供，组件本体在 `:components` 模块，主 App 引同一份。
 *
 * 外观偏好（主题/字号）在这里统一落生效：主题决定 [FathomThemeState] 的深浅，
 * 字号乘到 `LocalDensity.fontScale` 上，全 App 的 sp 一起缩放。
 */
class MainActivity : ComponentActivity() {
    /** 站外进来要传文件、抓链接，都是磁盘/网络活，不占主线程，也不随界面重组取消。 */
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 管理面接口要带 X-Device-ID，按设备白名单校验
        DocsApi.init(this)
        DocsUiState.load(this)
        // 状态栏/导航栏与 App 连成一体（2026-11-22 用户定）：内容画到系统栏底下，
        // 侧边栏展开也通到状态栏里，顶上不再是一条割裂的底色带。
        // 图标深浅跟 App 的深浅档走——enableEdgeToEdge 的 auto 只认系统深浅，不认 App 内的固定档。
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val startDark = when (DocsUiState.theme) {
            DocsTheme.Follow -> systemDark
            DocsTheme.Light -> false
            DocsTheme.Dark -> true
        }
        val barStyle = if (startDark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            )
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        // 首帧前、页面转场露出的底色
        window.setBackgroundDrawable(ColorDrawable(FathomColors.Bg.toArgb()))
        setContent {
            val systemDark = isSystemInDarkTheme()
            val dark = when (DocsUiState.theme) {
                DocsTheme.Follow -> systemDark
                DocsTheme.Light -> false
                DocsTheme.Dark -> true
            }
            SideEffect {
                FathomThemeState.applyDark(dark)
                // 系统栏透明：底色交给页面自己画，侧栏、页面层都通到屏幕边
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
                @Suppress("DEPRECATION")
                run {
                    window.statusBarColor = android.graphics.Color.TRANSPARENT
                    window.navigationBarColor = android.graphics.Color.TRANSPARENT
                }
            }

            val density = LocalDensity.current
            val fontScale = density.fontScale * DocsUiState.font.scale
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale),
            ) {
                FathomTheme {
                    FathomUpdateGate {
                        Surface(Modifier.fillMaxSize(), color = FathomColors.Bg) {
                            // 外壳不再整棵让开系统栏：让位下放到页面正文（DocsPageColumn），
                            // 侧栏与页面层才能通到状态栏/手势条底下（2026-11-22 用户定）
                            DevDocsApp(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        // 冷启动才认外链：Activity 重建（转屏/换字号）系统会重放同一个 Intent，
        // 再挂一条「下载到电脑」会把用户刚关掉的提示又拉回来。
        handleIntent(intent, linkEntry = savedInstanceState == null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 外面再分享一次：singleton 顶掉旧 Intent，界面不重建
        setIntent(intent)
        handleIntent(intent, linkEntry = true)
    }

    /** 更新下载完成时判断能不能直接拉起安装器：只有前台才允许。 */
    override fun onStart() {
        super.onStart()
        UpdateCenter.foreground = true
    }

    override fun onStop() {
        super.onStop()
        UpdateCenter.foreground = false
    }

    override fun onDestroy() {
        io.cancel()
        super.onDestroy()
    }

    /**
     * 站外入口分派（照方寸 [GuardComposeActivity] 同一套口径）。
     *
     * - `SEND` / `SEND_MULTIPLE`：别的 App「分享到 AI资产·传到电脑」，文件先落缓存再原样传给守护，
     *   守护存进电脑 `~/Project/.tmp/`；纯文本分享不接，如实说明；
     * - `VIEW http(s)`：别的 App 点链接在「打开方式」里选到 AI资产，只登记一条待办，
     *   由界面问用户是否下载到电脑（AI资产不是浏览器，不自己渲染网页）；
     * - `VIEW content://|file://`：别的 App 点手机上的文件选到 AI资产，先传到电脑再进阅读页；
     * - `com.lbzz.componentlibrary.action.OPEN_FILE` 带 `path`：登记后由外壳切到文件页进阅读器。
     */
    private fun handleIntent(intent: Intent?, linkEntry: Boolean) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                handleShare(intent)
                return
            }
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                val scheme = uri?.scheme?.lowercase()
                if (linkEntry && (scheme == "http" || scheme == "https")) {
                    AppIntents.offerLink(uri.toString())
                } else if (linkEntry && uri != null && (scheme == "content" || scheme == "file")) {
                    // 别的 App「打开方式」选了 AI资产：手机上的文件先传到电脑，再进阅读页
                    // （AI资产不存手机本地文件，一切以电脑 ~/Project/.tmp/ 那份为准；
                    //   linkEntry=false 是 Activity 重建重放的 Intent，不能重复上传）
                    handleOpenDocument(uri)
                }
                return
            }
        }
        val path = intent.getStringExtra("path")?.trim().orEmpty()
        if (path.isNotEmpty()) AppIntents.openFile(path)
    }

    /**
     * 分享进来的文件逐个传到电脑；纯文本分享不接（与方寸同口径：只收文件，如实说明）。
     *
     * 单文件失败不打断后面的：收齐再报「已传 N/M」，第一条错误原因带上。
     */
    private fun handleShare(intent: Intent) {
        val uris: List<Uri> = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
        } else {
            listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        }
        if (uris.isEmpty()) {
            toast("该分享没有携带文件，控制台只接收文件分享")
            return
        }
        toast(
            if (uris.size == 1) "收到分享，正在把文件传到电脑…"
            else "收到 ${uris.size} 个文件，正在逐个传到电脑…",
        )
        val fallbackExt = intent.type?.substringAfterLast('/', "bin")?.takeIf { it.isNotBlank() } ?: "bin"
        io.launch {
            val ok = ArrayList<String>()
            var firstError: String? = null
            for (uri in uris) {
                val name = queryDisplayName(uri) ?: "share-${System.currentTimeMillis()}.$fallbackExt"
                val tmp = File.createTempFile("share-in-", "-$name", cacheDir)
                try {
                    withContext(Dispatchers.IO) {
                        contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(tmp).use { output -> input.copyTo(output, 8192) }
                        } ?: throw IllegalStateException("没有可读的文件内容")
                    }
                    ok.add(DocsApi.upload(name, tmp))
                } catch (e: Exception) {
                    if (firstError == null) firstError = e.message ?: "未知错误"
                } finally {
                    runCatching { tmp.delete() }
                }
            }
            toast(
                when {
                    uris.size == 1 && ok.size == 1 -> "已传到电脑：${ok[0]}"
                    firstError == null -> "已传到电脑 ${uris.size} 个文件"
                    ok.isNotEmpty() -> "已传 ${ok.size}/${uris.size} 个文件，失败：$firstError"
                    else -> "传输失败：$firstError"
                },
            )
            if (ok.isNotEmpty()) AppIntents.noteUpload()
        }
    }

    /**
     * 「打开方式」选到 AI资产的文件：手机上的 content:// 或 file:// 先落到缓存，
     * 再原样传到电脑 `~/Project/.tmp/`，然后登记一条待打开路径，让外壳切到文件页进阅读页。
     *
     * 不直接在本机预览——AI资产只认电脑上那份（与文件页其它一切同一口径），
     * 传完手机上那份缓存副本立刻删掉。
     */
    private fun handleOpenDocument(uri: Uri) {
        val fallback = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        val name = queryDisplayName(uri) ?: fallback ?: "open-${System.currentTimeMillis()}"
        toast("正在把「$name」传到电脑…")
        io.launch {
            val tmp = File.createTempFile("open-in-", "-$name", cacheDir)
            try {
                if (uri.scheme == "file") {
                    val src = uri.path?.let { File(it) } ?: throw IllegalStateException("读不到这个文件")
                    withContext(Dispatchers.IO) { src.inputStream().use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o, 8192) } } }
                } else {
                    withContext(Dispatchers.IO) {
                        contentResolver.openInputStream(uri)?.use { i ->
                            FileOutputStream(tmp).use { o -> i.copyTo(o, 8192) }
                        } ?: throw IllegalStateException("没有可读的文件内容")
                    }
                }
                val remote = DocsApi.upload(name, tmp)
                AppIntents.noteUpload()
                AppIntents.openFile(remote)
                toast("已传到电脑，正在打开")
            } catch (e: Exception) {
                toast("打不开「$name」：${e.message ?: "未知错误"}")
            } finally {
                runCatching { tmp.delete() }
            }
        }
    }

    /** 系统文件器/相册给的显示名；拿不到由调用方兜底一个。 */
    private fun queryDisplayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    } catch (_: Exception) {
        null
    }

    private fun toast(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    }
}
