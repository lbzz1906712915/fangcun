package com.lbzz.guard.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/**
 * 加载态组件（全 App 唯一口径）。
 *
 * 分工只有两种，页面不许再自己拼转圈 + 灰字：
 * - [LoadingHint]：行内。提示跟着被加载的那一行/那一段走，不抢整块版面；
 * - [LoadingBlock]：整块。内容区还没有东西可显示时占住版面，居中。
 *
 * 两者都只描述"正在读"，不负责超时与失败文案——超时要把状态如实改成错误，
 * 不能一直挂着转圈（约定见 guard-app-interaction-contract「动态词典与诚实状态」）。
 */

/** 行内加载：小转圈 + 一行灰字，贴在摘要、卡片副行、开关位置。 */
@Composable
fun LoadingHint(text: String = "正在读取…", modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(
            modifier = Modifier.size(FathomSpace.lg),
            color = FathomColors.MutedDim,
            strokeWidth = FathomSpace.xxs,
        )
        Spacer(Modifier.width(FathomSpace.md))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.MutedDim,
        )
    }
}

/** 整块加载：内容区居中一转圈加一行说明，拿到数据后整块换成真内容。 */
@Composable
fun LoadingBlock(text: String = "正在读取…", modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = FathomSpace.lg, vertical = FathomSpace.xxl),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(FathomSpace.xxxl),
                color = FathomColors.Accent,
                strokeWidth = FathomSpace.xxs,
            )
            Spacer(Modifier.height(FathomSpace.md))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        }
    }
}
