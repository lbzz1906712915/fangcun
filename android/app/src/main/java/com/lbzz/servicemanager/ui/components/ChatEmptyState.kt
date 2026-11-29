package com.lbzz.servicemanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomSpace

/**
 * 聊天空态占位：新会话、或会话里还没有消息时占住消息区。
 *
 * 只留一枚大括号当剪影，配上中间的渐变点（下方标语 2026-11-29 用户要求去掉）。
 */
@Composable
fun ChatEmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.pageEdge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AppMark(
            modifier = Modifier.size(width = 120.dp, height = 101.dp),
        )
    }
}
