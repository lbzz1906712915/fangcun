package com.lbzz.servicemanager.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import com.lbzz.servicemanager.ui.data.TaskNotifyService
import com.lbzz.servicemanager.ui.feature.chat.ChatAttachments
import com.lbzz.servicemanager.ui.shell.GuardApp
import com.lbzz.servicemanager.ui.shell.GuardLaunch
import com.lbzz.servicemanager.ui.shell.GuardSettings
import com.lbzz.servicemanager.ui.shell.PairingState
import com.lbzz.servicemanager.ui.shell.LinkDownload
import com.lbzz.servicemanager.ui.shell.ShareQuote
import com.lbzz.guard.components.FathomUpdateGate
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors

/**
 * 全 App 唯一 Activity（Compose 外壳）。
 *
 * 站内数据走 [GuardApi] 同一套管理面地址与鉴权头，不另开接口。
 * 站外入口与旧 MainActivity 同口径：
 * - 「分享到方寸·引用到聊天」：SEND / SEND_MULTIPLE 收到的文件挂进聊天页的待发送附件条
 *   （与聊天页加号同一条上传链，多选逐个排队），发不发由用户写话时决定；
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
        ensureNotifyPermission()
        TaskNotifyService.start(applicationContext)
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
                    // 启动始终查更新：强制更新无视自动更新开关整屏拦住，非强制更新按设置决定是否展示。
                    FathomUpdateGate(autoUpdate = GuardSettings.autoUpdate) { GuardApp() }
                }
            }
        }
        // 冷启动才认外链：Activity 重建（旋转/换字号）系统会重放同一个 Intent，
        // 再挂一次「下载到电脑」会把用户刚关掉的条又拉回来。
        handleIntent(intent, linkEntry = savedInstanceState == null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent, linkEntry = true)
    }

    override fun onResume() {
        super.onResume()
        // 回前台＝正要操作设备的时刻，顺手发一次上线信号；通知服务也立刻补拉一次错过的任务提醒
        NetAnnouncer.onFront(applicationContext)
        TaskNotifyService.start(applicationContext, sync = true)
        purgeWebViewCacheOnce()
        maybeCleanCache()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    /** Android 13+ 首次装好要一次通知权限：任务完成提醒没有权限会被系统静默丢掉。 */
    private fun ensureNotifyPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("task-notify-permission", MODE_PRIVATE)
        if (prefs.getBoolean("asked", false)) return
        prefs.edit().putBoolean("asked", true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7820)
    }

    /**
     * 站外入口分派。
     *
     * 浏览页 2026-11-17 已搬到独立的「浏览器」App，方寸不再当浏览器：普通链接照旧交给
     * 系统默认浏览器；方寸只接「别的 App 点链接 → 打开方式里选方寸」这一路，
     * 进来后在聊天页底部给一条「下载到电脑」，把文件抓到电脑 ~/Project/.tmp/。
     *
     * @param linkEntry 这条链接认不认：`false` = Activity 重建时系统重放的 Intent，不重复挂条。
     */
    private fun handleIntent(intent: Intent?, linkEntry: Boolean) {
        if (intent == null) return
        if (linkEntry) {
            val data = intent.data
            if (intent.action == Intent.ACTION_VIEW && data?.scheme?.lowercase() == "fangcun" &&
                data.host?.lowercase() == "pair"
            ) {
                val code = data.getQueryParameter("code").orEmpty()
                val base = data.getQueryParameter("base").orEmpty()
                val name = data.getQueryParameter("name").orEmpty()
                if (code.isNotBlank()) {
                    PairingState.offer(base, code, name)
                    return
                }
            }
            val openSession = intent.getStringExtra("openSession")?.trim().orEmpty()
            if (openSession.isNotEmpty()) {
                intent.removeExtra("openSession")
                GuardLaunch.openChat(openSession)
                return
            }
        }
        when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                // linkEntry=false 是 Activity 重建（转屏/换字号）时系统重放的同一个 Intent：
                // 附件是进程内单例，重放会把同一批文件再引用一遍，得挡掉。
                if (linkEntry) handleShare(intent)
                return
            }
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                val scheme = uri?.scheme?.lowercase()
                if (linkEntry && (scheme == "http" || scheme == "https")) LinkDownload.offer(uri.toString())
                return
            }
        }
        val path = intent.getStringExtra("path")?.trim().orEmpty()
        if (path.isNotEmpty()) {
            GuardLaunch.open("reader:$path", path.substringAfterLast('/'))
        }
    }

    /**
     * 其他 App 分享文件进来 = 引用进聊天：文件挂到聊天页的待发送附件条，等用户写完话一起发。
     *
     * 2026-11-26 用户定：方寸不再做「分享→传到电脑」，那件事归 AI资产 App；
     * 方寸的分享面板入口叫「引用到聊天」，收下的文件走 [ChatAttachments.enqueue] 上传，
     * 与聊天页加号完全同一套流程（多选逐个排队，最多 8 个）。
     * 纯文本分享不接，如实说明——附件条只挂文件。
     */
    private fun handleShare(intent: Intent) {
        val uris: List<Uri> = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
        } else {
            listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        }
        if (uris.isEmpty()) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            val url = Regex("""https?://\S+""").find(text)?.value
            if (url != null) {
                ShareQuote.offer()
                val name = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
                val err = ChatAttachments.addUrl(url, name)
                if (err != null) toast(err)
            } else {
                toast("该分享没有携带文件或链接，方寸只接收文件或链接引用")
            }
            return
        }
        // 分享是从别的 App 进来的：界面可能停在阅读页/设置页，先退回聊天页才看得见附件条
        ShareQuote.offer()
        val context = applicationContext
        val resolver = contentResolver
        lifecycleScope.launch {
            var failed = 0
            var firstError: String? = null
            for (uri in uris) {
                val image = runCatching { resolver.getType(uri)?.startsWith("image/") == true }
                    .getOrDefault(false)
                val err = runCatching { ChatAttachments.enqueue(context, uri, image) }
                    .getOrElse { it.message ?: "读不出来" }
                if (err != null) {
                    failed++
                    if (firstError == null) firstError = err
                }
            }
            if (failed > 0) {
                toast(
                    if (failed == uris.size) "引用失败：$firstError"
                    else "有 $failed/${uris.size} 个没引用上：$firstError",
                )
            }
        }
    }

    /**
     * 一次性清掉 WebView 的历史 HTTP 缓存：改造前攒下的旧副本在这里清干净，每次安装只跑一遍。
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
