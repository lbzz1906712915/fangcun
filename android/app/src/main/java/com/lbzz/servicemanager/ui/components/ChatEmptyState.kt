package com.lbzz.servicemanager.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomSpace

/** 空态开场的虚焦半径：只在冷启动第一回从虚到清，之后一直清晰。 */
private const val MARK_BLUR_DP = 26f

/** 进程内只揭示一次：切会话、转动效重组、重进聊天页都不重放。 */
private var markRevealed = false

/**
 * 聊天空态占位：新会话、或会话里还没有消息时占住消息区。
 *
 * 一枚大括号当剪影，中间的渐变点保持清晰本色；冷启动时大括号从虚焦收回清晰，
 * 下方一句「方寸之窗，万象所藏」（2026-11-14 用户定）。
 */
@Composable
fun ChatEmptyState(modifier: Modifier = Modifier) {
    // 模糊只作用在 120×101dp 的小图层上，且只跑一次 900ms；不是持续模糊
    val blur = remember { Animatable(if (markRevealed) 0f else MARK_BLUR_DP) }
    LaunchedEffect(Unit) {
        if (markRevealed) return@LaunchedEffect
        markRevealed = true
        blur.animateTo(0f, tween(durationMillis = 900, easing = FastOutSlowInEasing))
    }
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.pageEdge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AppMark(
            modifier = Modifier.size(width = 120.dp, height = 101.dp),
            blurRadius = blur.value.dp,
        )
        Spacer(Modifier.height(FathomSpace.xl))
        Text(
            text = "「方寸之窗，万象所藏」",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Muted,
        )
    }
}
