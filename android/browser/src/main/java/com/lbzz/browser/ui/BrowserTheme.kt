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
 * 浏览器自己的用户设置：主题、字号、无痕模式。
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
