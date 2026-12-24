package com.lbzz.scan.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.guard.components.FathomThemeState

enum class ScanThemeMode(val key: String, val label: String) {
    Follow("follow", "跟随系统"),
    Light("light", "浅色"),
    Dark("dark", "深色"),
}

object ScanTheme {
    private const val PREFS = "scan_settings"
    private const val KEY_THEME = "theme_mode"

    var mode by mutableStateOf(ScanThemeMode.Dark)
        private set

    private var systemDark = true

    val dark: Boolean
        get() = when (mode) {
            ScanThemeMode.Follow -> systemDark
            ScanThemeMode.Light -> false
            ScanThemeMode.Dark -> true
        }

    fun init(context: Context) {
        systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val saved = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_THEME, null)
        mode = ScanThemeMode.entries.firstOrNull { it.key == saved } ?: ScanThemeMode.Dark
        FathomThemeState.applyDark(dark)
    }

    fun setMode(context: Context, next: ScanThemeMode) {
        mode = next
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, next.key)
            .apply()
        FathomThemeState.applyDark(dark)
    }
}
