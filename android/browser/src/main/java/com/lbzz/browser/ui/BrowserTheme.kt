package com.lbzz.browser.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.guard.components.FathomFontScale
import com.lbzz.guard.components.FathomThemeState

/** 主题三档：跟随系统 / 固定浅色 / 固定深色。[key] 是落盘值，改名不影响已存偏好。 */
enum class ThemeMode(val key: String, val label: String) {
    Follow("follow", "跟随"),
    Light("light", "浅色"),
    Dark("dark", "深色"),
}

/**
 * 搜索引擎。地址栏输入的不是网址时用它拼查询。
 *
 * 2026-11-23 用户定：Google 在国内直连不通，默认改必应；可在设置里切。
 * 除 Google 外都在国内网络实测能直连出结果（必应/搜狗/360/头条/夸克），所以只有 Google 标注。
 */
enum class SearchEngine(
    val key: String,
    val label: String,
    val queryPrefix: String,
    val note: String? = null,
) {
    Bing("bing", "必应", "https://cn.bing.com/search?q="),
    Google("google", "Google", "https://www.google.com/search?q=", "国内网络连不上"),
    Sogou("sogou", "搜狗", "https://www.sogou.com/web?query="),
    So360("so360", "360", "https://www.so.com/s?q="),
    Toutiao("toutiao", "头条", "https://so.toutiao.com/search?keyword="),
    Quark("quark", "夸克", "https://quark.sm.cn/s?q="),
}

/**
 * 浏览器自己的用户设置：主题、字号、无痕模式、搜索引擎。
 *
 * 配色本身不是这里定义的：深浅两套调色板在组件库 [FathomThemeState] / FathomColors 里，
 * 与方寸同一套，这里只负责「选哪一档」并落盘。（2026-11-17 用户定）
 *
 * 主题要重建 Activity 才彻底落地：原生 View（WebView 底色）与状态栏图标取的是创建时的那一档。
 * 重建后由 [consumeReopenSettings] 把人送回设置页，不然每次切主题都被弹回首页。
 */
object BrowserTheme {
    private const val PREFS = "browser_settings"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_FONT_SCALE = "font_scale"
    private const val KEY_INCOGNITO = "incognito"
    private const val KEY_SEARCH = "search_engine"
    private const val KEY_DESKTOP = "desktop_mode"

    private var prefs: SharedPreferences? = null

    /** 系统当前深浅（跟随档用）；每次重建 Activity 都按新配置刷新。 */
    private var systemDark = true

    var themeMode by mutableStateOf(ThemeMode.Dark)
        private set

    /** App 字号倍率（1f = 标准），档位由组件库 [FathomFontScale] 统一提供。 */
    var fontScale by mutableFloatStateOf(1f)
        private set

    /**
     * 无痕模式：切到一整套只在内存里的标签，关掉开关就整批销毁，关掉 App 跟着进程一起没。
     * 不影响配色与字号，所以改它不用重建 Activity。
     */
    var incognito by mutableStateOf(false)
        private set

    /** 地址栏搜索用哪家；默认必应，Google 在国内需要梯子（2026-11-23 用户定）。 */
    var searchEngine by mutableStateOf(SearchEngine.Bing)
        private set

    /**
     * 电脑模式：开着就按桌面 Chromium 的 UA 去要页面，网站会回宽屏那一版（2026-12-01 用户定）。
     *
     * 与手机模式一样只改 UA，不动视口缩放：`useWideViewPort` 两档都是 true，
     * 桌面版页面按设备像素铺开、可以双指缩放，不会挤成一条。
     * 切换不需要重建 Activity，重新载入当前页即生效。
     */
    var desktopMode by mutableStateOf(false)
        private set

    /** 实际生效的深浅：跟随档看系统，其余按用户选择。 */
    val dark: Boolean
        get() = when (themeMode) {
            ThemeMode.Follow -> systemDark
            ThemeMode.Light -> false
            ThemeMode.Dark -> true
        }

    private var reopenSettings = false

    /** 必须在 setContent 之前调：外壳与原生 View 都靠 FathomThemeState 取色。 */
    fun init(context: Context) {
        systemDark = (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (prefs == null) {
            val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = store
            themeMode = store.getString(KEY_THEME, null)
                ?.let { key -> ThemeMode.entries.firstOrNull { it.key == key } }
                ?: ThemeMode.Dark
            fontScale = store.getFloat(KEY_FONT_SCALE, 1f)
                .coerceIn(FathomFontScale.min, FathomFontScale.max)
            incognito = store.getBoolean(KEY_INCOGNITO, false)
            searchEngine = store.getString(KEY_SEARCH, null)
                ?.let { key -> SearchEngine.entries.firstOrNull { it.key == key } }
                ?: SearchEngine.Bing
            desktopMode = store.getBoolean(KEY_DESKTOP, false)
        }
        if (!engineResolved) {
            engineResolved = true
            engineVersion = runCatching {
                android.webkit.WebSettings.getDefaultUserAgent(context)
                    .substringAfter("Chrome/", "").substringBefore(' ').takeIf { it.isNotBlank() }
            }.getOrNull() ?: engineVersion
        }
        FathomThemeState.applyDark(dark)
    }

    /** Activity 资源层用：系统档位 × App 倍率，钳在 WebView 也能承受的区间。 */
    fun scaled(systemFontScale: Float): Float = (systemFontScale * fontScale).coerceIn(0.5f, 2.6f)

    fun updateFontScale(value: Float) {
        val next = value.coerceIn(FathomFontScale.min, FathomFontScale.max)
        if (next == fontScale) return
        fontScale = next
        prefs?.edit()?.putFloat(KEY_FONT_SCALE, next)?.apply()
    }

    fun updateThemeMode(value: ThemeMode) {
        if (value == themeMode) return
        themeMode = value
        FathomThemeState.applyDark(dark)
        prefs?.edit()?.putString(KEY_THEME, value.key)?.apply()
    }

    /** 无痕模式开关：只落盘，不重建 Activity（它不参与配色与字号）。 */
    fun updateIncognito(value: Boolean) {
        if (value == incognito) return
        incognito = value
        prefs?.edit()?.putBoolean(KEY_INCOGNITO, value)?.apply()
    }

    /** 换搜索引擎：只落盘，下一次地址栏搜索就生效，不用重建 Activity。 */
    fun updateSearchEngine(value: SearchEngine) {
        if (value == searchEngine) return
        searchEngine = value
        prefs?.edit()?.putString(KEY_SEARCH, value.key)?.apply()
    }

    /** 切手机/电脑模式：只落盘，调用方接着重载当前页就生效。 */
    fun updateDesktopMode(value: Boolean) {
        if (value == desktopMode) return
        desktopMode = value
        prefs?.edit()?.putBoolean(KEY_DESKTOP, value)?.apply()
    }

    /**
     * 内核自身的 Chrome 版本号（取自 WebView 默认 UA）。
     *
     * 不能写死：UA 报的版本跟 client hints 里的内核版本对不上，网站（尤其 Google）
     * 就能判定这是伪装过的内嵌浏览器，登录会被拒。
     */
    private var engineVersion = "131.0.0.0"
    private var engineResolved = false

    /** 与内核同版本、平台一致的移动 UA：去掉默认 UA 的 "; wv" 与 "Version/4.0" 两个内嵌标记。 */
    private val mobileUserAgent: String
        get() = "Mozilla/5.0 (Linux; Android " + android.os.Build.VERSION.RELEASE +
            "; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$engineVersion Mobile Safari/537.36"

    /**
     * WebView 的 User-Agent（唯一口径，跟着 [desktopMode] 走）。
     *
     * 手机档伪装成 Android Chrome；电脑档换成 Windows 版 Chrome，网站才回桌面宽屏布局
     * （Chrome 官方移动端"桌面版网站"同一条做法）。两档都用内核真版本，见 [engineVersion]。
     */
    val userAgent: String
        get() = if (desktopMode) {
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/$engineVersion Safari/537.36"
        } else {
            mobileUserAgent
        }

    /**
     * 按目标站点校准 UA：Google 账号页一律回移动 UA。
     *
     * 电脑模式的 UA 说 Windows，而 WebView 的 client hints 永远报 Android，
     * 平台对不上，Google 会在输完密码后按"环境不一致"拒绝登录；账号页用移动 UA 平台才一致。
     * 登录完跳回业务站点，又按 [desktopMode] 恢复桌面 UA。
     */
    fun userAgentFor(url: String?): String {
        val host = runCatching { java.net.URI(url.orEmpty()).host?.lowercase() }.getOrNull()
        return if (host == "accounts.google.com" || host == "accounts.youtube.com") {
            mobileUserAgent
        } else {
            userAgent
        }
    }

    fun requestReopenSettings() {
        reopenSettings = true
    }

    /** 只读一次：重建后的 Activity 据此直接落在设置页。 */
    fun consumeReopenSettings(): Boolean {
        val value = reopenSettings
        reopenSettings = false
        return value
    }
}
