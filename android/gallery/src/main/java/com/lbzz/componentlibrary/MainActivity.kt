package com.lbzz.componentlibrary

import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import com.lbzz.componentlibrary.docs.DocsApi
import com.lbzz.componentlibrary.docs.DocsTheme
import com.lbzz.componentlibrary.docs.DocsUiState
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomTheme
import com.lbzz.guard.components.FathomThemeState
import com.lbzz.guard.components.LocalFathomFontFamily

/**
 * AI资产 App 的唯一入口。
 *
 * 侧边栏只列模块：搜索 / 开发功能 / OCR / 记忆（2026-11-24 用户定）。
 * 开发功能里再分工具（组件库、功能模块、字体）与文档子目录；文档统一放在这里，不单设模块。
 * 数据都由守护只读提供，组件本体在 `:components` 模块，主 App 引同一份。
 *
 * 外观偏好（主题/字号）在这里统一落生效：主题决定 [FathomThemeState] 的深浅，
 * 字号乘到 `LocalDensity.fontScale` 上，全 App 的 sp 一起缩放。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 文档接口要带 X-Android-ID，管理面按设备白名单校验
        DocsApi.init(this)
        DocsUiState.load(this)
        // 状态栏/导航栏与 App 连成一体（2026-11-22 用户定）：内容画到系统栏底下，
        // 侧边栏展开也通到状态栏里，顶上不再是一条割裂的底色带。
        // 图标深浅跟 App 的深浅档走——enableEdgeToEdge 的 auto 只认系统深浅，不认 App 内的固定档。
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val startDark = when (DocsUiState.theme) {
            DocsTheme.Follow -> systemDark
            DocsTheme.Light -> false
            DocsTheme.Dark -> true
        }
        val barStyle = if (startDark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            )
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        // 首帧前、页面转场露出的底色
        window.setBackgroundDrawable(ColorDrawable(FathomColors.Bg.toArgb()))
        setContent {
            val systemDark = isSystemInDarkTheme()
            val dark = when (DocsUiState.theme) {
                DocsTheme.Follow -> systemDark
                DocsTheme.Light -> false
                DocsTheme.Dark -> true
            }
            SideEffect {
                FathomThemeState.applyDark(dark)
                // 系统栏透明：底色交给页面自己画，侧栏、页面层都通到屏幕边
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
                @Suppress("DEPRECATION")
                run {
                    window.statusBarColor = android.graphics.Color.TRANSPARENT
                    window.navigationBarColor = android.graphics.Color.TRANSPARENT
                }
            }

            val density = LocalDensity.current
            val fontScale = density.fontScale * DocsUiState.font.scale
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale),
                LocalFathomFontFamily provides DocsUiState.family.family,
            ) {
                FathomTheme {
                    Surface(Modifier.fillMaxSize(), color = FathomColors.Bg) {
                        // 外壳不再整棵让开系统栏：让位下放到页面正文（DocsPageColumn），
                        // 侧栏与页面层才能通到状态栏/手势条底下（2026-11-22 用户定）
                        DevDocsApp(Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}
