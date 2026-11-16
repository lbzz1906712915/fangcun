package com.lbzz.servicemanager.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.servicemanager.R

/**
 * App 图标主体：外层大括号 + 中间两点一光标，分两层画，尺寸由调用方给定（比例 508:428）。
 *
 * [blurRadius] 大于 0 时只把大括号这层做模糊，中间的渐变点始终保持清晰本色；
 * 浅色主题下白括号会糊进米色底，只改大括号的颜色，不动渐变。
 */
@Composable
fun AppMark(
    modifier: Modifier = Modifier,
    blurRadius: Dp = 0.dp,
) {
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    Box(modifier) {
        val bracketBase = Modifier.fillMaxSize()
        Image(
            painter = painterResource(R.drawable.ic_empty_brackets),
            contentDescription = null,
            modifier = if (blurRadius > 0.dp) {
                bracketBase.blur(radius = blurRadius, edgeTreatment = BlurredEdgeTreatment.Unbounded)
            } else {
                bracketBase
            },
            colorFilter = if (light) ColorFilter.tint(FathomColors.White) else null,
        )
        Image(
            painter = painterResource(R.drawable.ic_empty_inner),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
