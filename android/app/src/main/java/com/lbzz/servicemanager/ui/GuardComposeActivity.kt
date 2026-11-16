package com.lbzz.servicemanager.ui

import android.content.Context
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomTheme
import com.lbzz.guard.components.FathomThemeState
import com.lbzz.servicemanager.NetAnnouncer
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.shell.GuardApp
import com.lbzz.servicemanager.ui.shell.GuardLaunch
import com.lbzz.servicemanager.ui.shell.GuardSettings
import com.lbzz.servicemanager.update.UpdateCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * 全 App 唯一 Activity（Compose 外壳）。
 *
 * 站内数据走 [GuardApi] 同一套管理面地址与鉴权头，不另开接口。
 * 站外入口与旧 MainActivity 同口径：
 * - 「分享到 AI·传到电脑」：SEND / SEND_MULTIPLE 收到的文件先落缓存，再原样传给守护，
 *   守护存进电脑 ~/AI/.tmp/（多选逐个传，收齐才报结果）；
 * - OPEN_FILE 的 `path`：直接落到该文件的阅读页。
 *
 * 系统侧的后台动作也照旧保留：设备上线信号（[NetAnnouncer]）、每日缓存清扫、
 * 一次性清 WebView 历史缓存。
 */
class GuardComposeActivity : ComponentActivity() {
    /** 缓存清扫是纯磁盘活，别占协程默认调度器。 */
    private val io = Executors.newSingleThreadExecutor()

    /**
     * 字号在资源层生效（旧 App 的 FontScaleActivity 同一条路）：
     * 把系统字号档位乘上 App 倍率写进 Configuration.fontScale，
     * Compose 的 LocalDensity、原生 View 的 TextView、WebView 的默认字号一起换，
     * 不会出现"Compose 变大、聊天里的原生面板没变"的错位。
     */
    override fun attachBaseContext(newBase: Context) {
        GuardSettings.init(newBase)
        val conf = Configuration(newBase.resources.configuration)
        conf.fontScale = GuardSettings.scaled(conf.fontScale)
        super.attachBaseContext(newBase.createConfigurationContext(conf))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GuardApi.init(applicationContext)
        FathomFonts.init(applicationContext)
        NetAnnouncer.start(applicationContext)
        // 状态栏/导航栏图标颜色跟着主题走：深色底用浅色图标（SystemBarStyle.dark），
        // 浅色底用深色图标（SystemBarStyle.light）。enableEdgeToEdge() 的 auto 只跟系统
        // 深浅色，不认 App 里「浅色/深色」的固定档，所以必须显式指定；换主题要重建 Activity 才生效。
        val barStyle = if (FathomThemeState.dark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            )
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        // 窗口底色也随主题：Compose 首帧前的那一瞬、页面转场露出的底色都是它
        window.setBackgroundDrawable(ColorDrawable(FathomColors.Bg.toArgb()))
        setContent {
            FathomTheme {
                Box(Modifier.fillMaxSize().background(FathomColors.Bg)) {
                    GuardApp()
                }
            }
        }
        // 只有冷启动才认「从别处点链接进来」：旋转/主题重建时系统会把同一个 Intent
        // 再递一次，那时再跳一次浏览页会把用户从当前页面拽走。
        handleIntent(intent, if (savedInstanceState == null) true else null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent, false)
    }

    override fun onResume() {
        super.onResume()
        // 回前台＝正要操作设备的时刻，顺手发一次上线信号
        NetAnnouncer.onFront(applicationContext)
        // 下载完成时只有前台才能直接拉起安装器（Android 10 起禁止后台启动 Activity）
        UpdateCenter.foreground = true
        purgeWebViewCacheOnce()
        maybeCleanCache()
    }

    override fun onPause() {
        UpdateCenter.foreground = false
        super.onPause()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    /**
     * 站外入口分派。
     *
     * @param linkEntry 这条 Intent 里的 http/https 链接怎么进浏览页：`null` = 不认这份链接
     *   （Activity 重建时系统会把同一个 Intent 再递一次）；`true` = 从别的 App 点链接进来的
     *   冷启动，返回直接退回原 App；`false` = 方寸已在前台又收到链接，返回退回方寸自己的界面。
     */
    private fun handleIntent(intent: Intent?, linkEntry: Boolean?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                // 系统默认浏览器口径：别的 App 点链接直接进内置浏览页，不再弹「用什么打开」。
                // 非 http(s)（file/content/自定义 scheme）不抢，交给原有入口处理。
                val uri = intent.data
                val scheme = uri?.scheme?.lowercase()
                if (uri != null && (scheme == "http" || scheme == "https")) {
                    if (linkEntry != null) {
                        GuardLaunch.openLink(uri.toString(), external = linkEntry)
                    }
                    return
                }
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                handleShare(intent)
                return
            }
        }
        val path = intent.getStringExtra("path")?.trim().orEmpty()
        if (path.isNotEmpty()) {
            GuardLaunch.open("reader:$path", path.substringAfterLast('/'))
        }
    }

    /** 分享进来的文件逐个传到电脑；纯文本分享不接（旧口径：只收文件，如实说明）。 */
    private fun handleShare(intent: Intent) {
        val uris: List<Uri> = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
        } else {
            listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        }
        if (uris.isEmpty()) {
            toast("该分享没有携带文件，AI 只接收文件分享")
            return
        }
        toast(
            if (uris.size == 1) "收到分享，正在把文件传到电脑…"
            else "收到 ${uris.size} 个文件，正在逐个传到电脑…",
        )
        val fallbackExt = intent.type?.substringAfterLast('/', "bin") ?: "bin"
        lifecycleScope.launch {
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
                    ok.add(GuardApi.upload(name, tmp))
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
        }
    }

    private fun queryDisplayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    } catch (_: Exception) {
        null
    }

    /**
     * 一次性清掉 WebView 的历史 HTTP 缓存：扩展改为"未下载不给用"后容器已 LOAD_NO_CACHE，
     * 这里把改造前攒下的旧副本清干净，每次安装只跑一遍。
     */
    private fun purgeWebViewCacheOnce() {
        val prefs = getSharedPreferences("cache-cleaner", MODE_PRIVATE)
        if (prefs.getBoolean("webview-cache-purged-v1", false)) return
        prefs.edit().putBoolean("webview-cache-purged-v1", true).apply()
        io.execute {
            runCatching {
                val dir = File(cacheDir, "WebView")
                dir.deleteRecursively()
            }
        }
    }

    /**
     * 每日一次的缓存清扫（本机幂等标记，不依赖守护排班）。
     *
     * 清一次性的预览副本（分享接收 `share-in-*`、图片 `reader-img-*`、PDF `preview-*.pdf`）
     * 与 `cacheDir/share/` 下的分享导出副本；APK 只删 7 天前的旧包。
     * 最近 30 分钟改过的一律跳过——正在预览/正在上传的副本还被人拿着。
     */
    private fun maybeCleanCache() {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val prefs = getSharedPreferences("cache-cleaner", MODE_PRIVATE)
        if (prefs.getString("lastCleanDay", "") == today) return
        val freshCutoff = System.currentTimeMillis() - 30 * 60 * 1000L
        val apkCutoff = System.currentTimeMillis() - 7L * 24 * 3600 * 1000L
        io.execute {
            var files = 0
            var bytes = 0L
            val dirs = ArrayList<File>()
            dirs.add(cacheDir)
            File(cacheDir, "share").let { if (it.isDirectory) dirs.add(it) }
            for (dir in dirs) {
                val list = dir.listFiles() ?: continue
                for (f in list) {
                    if (!f.isFile) continue
                    val n = f.name
                    val once = n.startsWith("share-in-") || n.startsWith("reader-img-") ||
                        (n.startsWith("preview-") && n.endsWith(".pdf"))
                    val shareCopy = f.parentFile != cacheDir
                    val oldApk = n.endsWith(".apk") && f.lastModified() < apkCutoff
                    if (!(once || shareCopy || oldApk)) continue
                    if (f.lastModified() > freshCutoff) continue
                    val size = f.length()
                    if (f.delete()) {
                        files++
                        bytes += size
                    }
                }
            }
            prefs.edit().putString("lastCleanDay", today).apply()
            if (files > 0) android.util.Log.i("cache-clean", "清理 $files 个文件，释放 ${fmtBytes(bytes)}")
        }
    }

    private fun fmtBytes(b: Long): String = when {
        b >= 1024 * 1024 -> "%.1fMB".format(b / 1024.0 / 1024.0)
        b >= 1024 -> "%.0fKB".format(b / 1024.0)
        else -> "${b}B"
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
