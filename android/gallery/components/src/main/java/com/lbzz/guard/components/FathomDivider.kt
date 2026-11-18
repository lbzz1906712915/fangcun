package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 分隔线：卡内或列表项之间的 1dp 发丝线，颜色固定取 [FathomColors.Border]。
 *
 * 页面里不许再写 `Box(fillMaxWidth().height(1.dp).background(Border))`——首页那份 HomeDivider
 * 是照着旧设计手抄的，别处再抄一遍就会出 0.5dp / 1.5dp 的岔路（2026-11-18 盘点）。
 * 高度是 1dp 而不是 0.5dp：像素密度不统一时半像素会被取整成 0 或 1，线时有时无。
 */
@Composable
fun FathomDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(FathomColors.Border))
}

/**
 * 竖分隔线：一张卡内左右两栏之间的 1dp 发丝线，与 [FathomDivider] 同色同粗。
 *
 * 用在"一卡两区"的统计卡：左右各自可点，中间一条线分开。外层行要用
 * `Modifier.height(IntrinsicSize.Min)` 量出等高，这条线才会跟着撑满。
 */
@Composable
fun FathomVerticalDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxHeight().width(1.dp).background(FathomColors.Border))
}
