package com.lbzz.componentlibrary.docs

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import com.lbzz.guard.components.FathomFontScale
import com.lbzz.guard.components.FathomFonts

/**
 * 端上外观偏好：主题三档 + 字体大小四档 + 字体族四选一，存 `dev_docs` 偏好里。
 *
 * 主题只决定深/浅两套配色的取哪一套（跟随＝跟系统），字号是一个整体缩放倍数，
 * 由根页面把 `LocalDensity.fontScale` 乘上去，全 App 的 sp 一起变。
 */
enum class DocsTheme(val key: String, val label: String) {
    Follow("follow", "跟随"),
    Light("light", "浅色"),
    Dark("dark", "深色");

    companion object {
        fun of(key: String?): DocsTheme = entries.firstOrNull { it.key == key } ?: Follow
    }
}

/**
 * 字体四档：小 / 标准 / 大 / 特大。倍率与标签都取自组件库的 [FathomFontScale]，
 * 与方寸设置页、浏览器设置页共用同一份刻度，不在 App 里各写一套百分比。
 */
enum class DocsFont(val key: String, val label: String, val scale: Float) {
    Small("small", FathomFontScale.steps[0].label, FathomFontScale.steps[0].scale),
    Normal("normal", FathomFontScale.steps[1].label, FathomFontScale.steps[1].scale),
    Large("large", FathomFontScale.steps[2].label, FathomFontScale.steps[2].scale),
    XLarge("xlarge", FathomFontScale.steps[3].label, FathomFontScale.steps[3].scale);

    companion object {
        fun of(key: String?): DocsFont = entries.firstOrNull { it.key == key } ?: Normal
    }
}

/**
 * 字体族四选一：界面字族整 App 一起换，字号与字重不变。
 *
 * Inter 是 OpenCode 桌面端同款（我们从它的安装包里取的原始 ttf）；系统字体跟手机一致；
 * 衬线走系统 serif；等宽用内置的 IBM Plex Mono——路径与代码最清楚，但正文偏宽。
 */
enum class DocsFamily(val key: String, val label: String, val note: String) {
    Inter("inter", "Inter", "OpenCode 桌面端同款，英文与数字最精神"),
    System("system", "系统字体", "跟手机系统一致，中文最自然"),
    Serif("serif", "衬线", "中文接近宋体，长文有书卷气"),
    Mono("mono", "等宽", "IBM Plex Mono，路径与代码最清楚，正文偏宽");

    val family: FontFamily
        get() = when (this) {
            Inter -> FathomFonts.Sans
            System -> FontFamily.Default
            Serif -> FontFamily.Serif
            Mono -> FathomFonts.Mono
        }

    companion object {
        fun of(key: String?): DocsFamily = entries.firstOrNull { it.key == key } ?: Inter
    }
}

/** 当前外观（Compose 侧读它会订阅重组）；改完当场落盘，下次启动照旧。 */
object DocsUiState {
    private const val KEY_THEME = "ui_theme"
    private const val KEY_FONT = "ui_font"
    private const val KEY_FAMILY = "ui_family"

    var theme by mutableStateOf(DocsTheme.Follow)
        private set
    var font by mutableStateOf(DocsFont.Normal)
        private set
    var family by mutableStateOf(DocsFamily.Inter)
        private set

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(DocsApi.PREFS, Context.MODE_PRIVATE)
        theme = DocsTheme.of(prefs.getString(KEY_THEME, null))
        font = DocsFont.of(prefs.getString(KEY_FONT, null))
        family = DocsFamily.of(prefs.getString(KEY_FAMILY, null))
    }

    fun setTheme(context: Context, value: DocsTheme) {
        theme = value
        context.getSharedPreferences(DocsApi.PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_THEME, value.key).apply()
    }

    fun setFont(context: Context, value: DocsFont) {
        font = value
        context.getSharedPreferences(DocsApi.PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_FONT, value.key).apply()
    }

    fun setFamily(context: Context, value: DocsFamily) {
        family = value
        context.getSharedPreferences(DocsApi.PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_FAMILY, value.key).apply()
    }
}
