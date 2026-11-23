package com.lbzz.servicemanager.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import com.lbzz.guard.components.FathomColors
import com.lbzz.servicemanager.R

/**
 * App 图标主体：外层大括号 + 中间两点一光标，分两层画，尺寸由调用方给定（比例 508:428）。
 *
 * 浅色主题下白括号会糊进米色底，只改大括号的颜色，不动渐变。
 */
@Composable
fun AppMark(
    modifier: Modifier = Modifier,
) {
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    Box(modifier) {
        Image(
            painter = painterResource(R.drawable.ic_empty_brackets),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            colorFilter = if (light) ColorFilter.tint(FathomColors.White) else null,
        )
        Image(
            painter = painterResource(R.drawable.ic_empty_inner),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
