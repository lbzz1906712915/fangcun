package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 文档类页面的侧边导航栏：导航占一栏固定宽度，与正文之间一条 1dp 分隔线。
 *
 * [side] 默认 [FathomDrawerSide.Start]（导航在左）；传 [FathomDrawerSide.End] 整栏搬到
 * 正文右边，导航内容与正文都不用改，分隔线跟着走到两者之间。
 * 手机上的浮层导航不要用它，那是 [FathomDrawer] 的右侧抽屉档。
 */
@Composable
fun FathomSideNav(
    nav: @Composable () -> Unit,
    content: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    side: FathomDrawerSide = FathomDrawerSide.Start,
    width: Dp = 220.dp,
) {
    Row(modifier.fillMaxSize()) {
        if (side == FathomDrawerSide.Start) {
            Box(Modifier.width(width).fillMaxHeight()) { nav() }
            Box(Modifier.width(1.dp).fillMaxHeight().background(FathomColors.Border))
        }
        Box(Modifier.weight(1f).fillMaxHeight()) { content() }
        if (side == FathomDrawerSide.End) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(FathomColors.Border))
            Box(Modifier.width(width).fillMaxHeight()) { nav() }
        }
    }
}
