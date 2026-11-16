package com.lbzz.browser

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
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
import com.lbzz.browser.data.GuardApi
import com.lbzz.browser.ui.BrowserScreen
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomTheme
import com.lbzz.guard.components.FathomThemeState

/**
 * 浏览器 App 的唯一 Activity。
 *
 * 页面本体（地址栏、书签首页、WebView、登录态同步、下载交电脑、密钥填充）
 * 与方寸里的内置浏览页是同一份代码搬过来的，这里只负责三件事：
 * 起主题、把 Activity 收到的 http(s) 链接交给浏览页、把返回键交回系统。
 *
 * 从别的 App 点链接进来（本 App 设为默认浏览器时）不特殊处理返回：
 * 网页里返回先回书签首页，书签首页再返回才退本 App——独立浏览器该有的手感。
 */
class MainActivity : ComponentActivity() {
    /** 这次要打开的外链；重复点链接改这个值，浏览页会直接载新地址，不重建。 */
    private var linkUrl by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GuardApi.init(applicationContext)
        FathomFonts.init(applicationContext)
        FathomThemeState.applyDark(true)
        // 状态栏/导航栏图标固定用浅色（暗色底），与设置里「深色」一致
        val barStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        window.setBackgroundDrawable(ColorDrawable(FathomColors.Bg.toArgb()))
        setContent {
            FathomTheme {
                Box(Modifier.fillMaxSize().background(FathomColors.Bg)) {
                    BrowserScreen(
                        onBack = { finish() },
                        startUrl = linkUrl,
                    )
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

    /**
     * @param linkEntry 这条 Intent 里的 http/https 链接认不认：`null` = 不认（Activity 重建的重放）。
     */
    private fun handleIntent(intent: Intent?, linkEntry: Boolean?) {
        if (intent == null || linkEntry == null) return
        if (intent.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return
        linkUrl = uri.toString()
    }
}
