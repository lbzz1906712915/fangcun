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
import com.lbzz.componentlibrary.docs.DocsTheme
import com.lbzz.componentlibrary.docs.DocsUiState
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomTheme
import com.lbzz.guard.components.FathomThemeState
import com.lbzz.guard.components.FathomUpdateGate
import com.lbzz.guard.update.GuardChannel

/**
 * 组件库 App（原控制台）的唯一入口。
 *
 * 文档、文件、服务、Mac、中枢等管理功能已迁到方寸；这里只展示组件库登记表与样品，
 * 后续网页设计规范也从这里进。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GuardChannel.bootstrap(applicationContext)
        DocsUiState.load(this)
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
        window.setBackgroundDrawable(ColorDrawable(FathomColors.Bg.toArgb()))
        setContent {
            val systemDarkNow = isSystemInDarkTheme()
            val dark = when (DocsUiState.theme) {
                DocsTheme.Follow -> systemDarkNow
                DocsTheme.Light -> false
                DocsTheme.Dark -> true
            }
            SideEffect {
                FathomThemeState.applyDark(dark)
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
            ) {
                FathomTheme {
                    FathomUpdateGate {
                        Surface(Modifier.fillMaxSize(), color = FathomColors.Bg) {
                            ComponentLibraryApp(modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
}
