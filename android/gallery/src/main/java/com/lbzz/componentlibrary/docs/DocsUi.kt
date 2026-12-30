package com.lbzz.componentlibrary.docs

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.guard.components.FathomFontScale

/**
 * 端上外观偏好：主题三档 + 字体大小四档，存 `dev_docs` 偏好里。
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

/** 当前外观（Compose 侧读它会订阅重组）；改完当场落盘，下次启动照旧。 */
object DocsUiState {
    private const val KEY_THEME = "ui_theme"
    private const val KEY_FONT = "ui_font"

    var theme by mutableStateOf(DocsTheme.Follow)
        private set
    var font by mutableStateOf(DocsFont.Normal)
        private set

    private const val PREFS = "dev_docs"

    private fun prefString(context: Context, key: String): String? =
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null)
        }.getOrNull()

    fun load(context: Context) {
        theme = DocsTheme.of(prefString(context, KEY_THEME))
        font = DocsFont.of(prefString(context, KEY_FONT))
    }

    fun setTheme(context: Context, value: DocsTheme) {
        theme = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_THEME, value.key).apply()
    }

    fun setFont(context: Context, value: DocsFont) {
        font = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_FONT, value.key).apply()
    }
}
