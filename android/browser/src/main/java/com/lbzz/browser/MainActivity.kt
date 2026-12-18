package com.lbzz.browser

import android.Manifest
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import com.lbzz.browser.data.GuardApi
import com.lbzz.guard.update.FathomUpdateGate
import com.lbzz.guard.update.UpdateCenter
import com.lbzz.browser.ui.BrowserScreen
import com.lbzz.browser.ui.BrowserTheme
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomTheme

/**
 * 浏览器 App 的唯一 Activity。
 *
 * 页面本体（地址栏、书签首页、WebView、登录态同步、下载交电脑、密钥填充）
 * 与方寸里的内置浏览页是同一份代码搬过来的，这里只负责三件事：
 * 起主题、把 Activity 收到的 http(s) 链接交给浏览页、把返回键交回系统。
 *
 * 从别的 App 点链接进来（本 App 设为默认浏览器时）不特殊处理返回：
 * 网页里返回先回书签首页；书签首页没有返回钮，系统返回直接退本 App。
 */
class MainActivity : ComponentActivity() {
    /** 这次要打开的外链；重复点链接改这个值，浏览页会直接载新地址，不重建。 */
    private var linkUrl by mutableStateOf<String?>(null)

    /** 桌面长按图标的「扫一扫」要开扫码页；浏览页认领后立刻清零。 */
    private var scanRequested by mutableStateOf(false)

    /** 通知栏「正在下载」点进来：直接落到 App 的「下载」子页面；浏览页认领后清零。 */
    private var downloadsRequested by mutableStateOf(false)

    /**
     * 字号在资源层生效：系统档位 × App 倍率写进 `Configuration.fontScale`，
     * Compose 的 sp 与 WebView 的默认字号一起换。改档要重建 Activity 才落地。
     */
    override fun attachBaseContext(newBase: Context) {
        BrowserTheme.init(newBase)
        val conf = Configuration(newBase.resources.configuration)
        conf.fontScale = BrowserTheme.scaled(conf.fontScale)
        // App 的深浅也要传给资源层：WebView 的 prefers-color-scheme 取自 uiMode，
        // 不覆盖这里的话，App 设成深色而系统还亮着，网页仍会按亮色渲染
        val night = Configuration.UI_MODE_NIGHT_MASK
        conf.uiMode = (conf.uiMode and night.inv()) or
            if (BrowserTheme.dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        super.attachBaseContext(newBase.createConfigurationContext(conf))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GuardApi.init(applicationContext)
        FathomFonts.init(applicationContext)
        // 主题要先落定再 setContent：外壳与原生 View（WebView 底色）都取这一刻的配色
        BrowserTheme.init(applicationContext)
        // 状态栏/导航栏图标跟着主题走：深色底用浅图标，浅色底用深图标
        val barStyle = if (BrowserTheme.dark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        window.setBackgroundDrawable(ColorDrawable(FathomColors.Bg.toArgb()))
        // 下载进度条要挂通知栏：Android 13+ 首次进来把通知权限问了，不给也不影响下载本身
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4301)
        }
        setContent {
            FathomTheme {
                FathomUpdateGate {
                    Box(Modifier.fillMaxSize().background(FathomColors.Bg)) {
                        BrowserScreen(
                            startUrl = linkUrl,
                            // 桌面图标长按「扫一扫」：进页面就把扫码页盖上来
                            startScan = scanRequested,
                            onStartScanHandled = { scanRequested = false },
                            startDownloads = downloadsRequested,
                            onStartDownloadsHandled = { downloadsRequested = false },
                            // 切主题会重建 Activity：重建后直接回设置页，别把人弹回书签首页
                            startInSettings = BrowserTheme.consumeReopenSettings(),
                        )
                    }
                }
            }
        }
        // 只有冷启动才认外链：旋转/换字号重建时系统会把同一个 Intent 再递一次，
        // 再打开一次会把用户从当前页拽走。
        handleIntent(intent, if (savedInstanceState == null) true else null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent, false)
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

    /**
     * @param freshEntry 这条 Intent 里的入口认不认：`null` = 不认（Activity 重建的重放）。
     *                   认得才处理，来源可以是外链（VIEW）或桌面快捷方式（SCAN）。
     */
    private fun handleIntent(intent: Intent?, freshEntry: Boolean?) {
        if (intent == null || freshEntry == null) return
        if (intent.action == ACTION_DOWNLOADS) {
            downloadsRequested = true
            return
        }
        if (intent.action == ACTION_SCAN) {
            scanRequested = true
            return
        }
        if (intent.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return
        linkUrl = uri.toString()
    }

    companion object {
        /** 桌面长按图标「扫一扫」的 action，与 res/xml/shortcuts.xml 里的一致。 */
        const val ACTION_SCAN = "com.lbzz.browser.action.SCAN"

        /** 下载中的通知点进来的入口：落在「下载」子页面。 */
        const val ACTION_DOWNLOADS = "com.lbzz.browser.action.DOWNLOADS"
    }
}
