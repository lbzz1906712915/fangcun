package com.lbzz.scan

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomTheme
import com.lbzz.guard.update.FathomUpdateGate
import com.lbzz.scan.data.GuardApi
import com.lbzz.scan.ui.ScanScreen
import com.lbzz.scan.ui.ScanTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GuardApi.init(applicationContext)
        FathomFonts.init(applicationContext)
        ScanTheme.init(applicationContext)
        val bar = if (ScanTheme.dark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = bar, navigationBarStyle = bar)
        window.setBackgroundDrawable(ColorDrawable(FathomColors.Bg.toArgb()))
        setContent {
            FathomTheme {
                FathomUpdateGate {
                    Box(Modifier.fillMaxSize().background(FathomColors.Bg)) {
                        ScanScreen()
                    }
                }
            }
        }
    }
}
