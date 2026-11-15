package com.lbzz.servicemanager.ui.shell

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.guard.components.GuardThemeState

/**
 * 全 App 用户设置（字体倍率 + 深色模式）。
 *
 * 关键口径（2026-11-14 第二次修）：字号必须在 **Activity 的资源层**生效，
 * 也就是 [GuardComposeActivity.attachBaseContext] 里改写 `Configuration.fontScale`，
 * 不能用 Compose 的 `LocalDensity` 只盖一层——聊天页的「工作过程」是原生 View
 * （[com.lbzz.servicemanager.ui.components.ProcessPanelView]）、阅读页还有 WebView，
 * 它们读的是窗口 Context 的 scaledDensity，只盖 Compose 会造成"Compose 字变大、
 * 原生块不变"的错位。资源层改完，Compose 的 LocalDensity 也跟着一起变，天然一致。
 *
 * 最终倍率 = 系统字号档位 × App 倍率：系统调大，App 自动跟随；App 再在它之上微调。
 * 改倍率要重建 Activity（资源级配置不能热替换），调用方负责 `recreate()`。
 */
object GuardSettings {
    private const val PREFS = "guard_settings"
    private const val KEY_FONT_SCALE = "font_scale"
    private const val KEY_DARK = "dark_theme"

    /** 可选档位下限/上限：再小看不清，再大会把卡片挤烂。 */
    const val MIN_FONT_SCALE = 0.9f
    const val MAX_FONT_SCALE = 1.3f

    private var prefs: SharedPreferences? = null

    /** App 倍率（1f = 完全跟随系统字号）。 */
    var fontScale by mutableFloatStateOf(1f)
        private set

    /** 是否深色模式（默认深色，与改造前一致）。切换要重建 Activity。 */
    var dark by mutableStateOf(true)
        private set

    /** 重建后是否要自动回到设置页（由设置页在 recreate 前登记）。 */
    private var reopenSettings = false

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fontScale = (prefs?.getFloat(KEY_FONT_SCALE, 1f) ?: 1f)
            .coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
        dark = prefs?.getBoolean(KEY_DARK, true) ?: true
        // 外壳与原生 View 都靠 GuardThemeState 取色，必须在 setContent 之前同步好
        GuardThemeState.applyDark(dark)
    }

    fun updateDark(value: Boolean) {
        if (value == dark) return
        dark = value
        GuardThemeState.applyDark(value)
        prefs?.edit()?.putBoolean(KEY_DARK, value)?.apply()
    }

    /** Activity 资源层用：系统档位 × App 倍率，钳在 WebView/原生控件都能承受的区间。 */
    fun scaled(systemFontScale: Float): Float =
        (systemFontScale * fontScale).coerceIn(0.5f, 2.6f)

    fun updateFontScale(value: Float) {
        val next = value.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
        if (next == fontScale) return
        fontScale = next
        prefs?.edit()?.putFloat(KEY_FONT_SCALE, next)?.apply()
    }

    fun requestReopenSettings() {
        reopenSettings = true
    }

    /** 只读一次：外壳起来时据此把 pager 放回工具页并压上设置页。 */
    fun consumeReopenSettings(): Boolean {
        val value = reopenSettings
        reopenSettings = false
        return value
    }
}
