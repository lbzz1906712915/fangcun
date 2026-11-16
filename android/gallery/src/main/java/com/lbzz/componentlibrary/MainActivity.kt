package com.lbzz.componentlibrary

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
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
 * 开发文档 App 的唯一入口。
 *
 * 两块内容：开发文档（接口文档 + `Document` 目录下的 md，数据由守护只读提供）与组件库
 * （搜索 → 真样品，组件本体在 `:components` 模块，主 App 引同一份）。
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
        setContent {
            val systemDark = isSystemInDarkTheme()
            val dark = when (DocsUiState.theme) {
                DocsTheme.Follow -> systemDark
                DocsTheme.Light -> false
                DocsTheme.Dark -> true
            }
            SideEffect {
                FathomThemeState.applyDark(dark)
                // 系统栏跟着主题走：浅色主题下用深色图标，否则白字压在米灰底上看不见
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
                @Suppress("DEPRECATION")
                run {
                    window.statusBarColor = FathomColors.Bg.toArgb()
                    window.navigationBarColor = FathomColors.Bg.toArgb()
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
                        DevDocsApp(
                            Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.statusBars)
                                .windowInsetsPadding(WindowInsets.navigationBars),
                        )
                    }
                }
            }
        }
    }
}
