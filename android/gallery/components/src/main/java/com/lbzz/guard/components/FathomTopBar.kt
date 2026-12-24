package com.lbzz.guard.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 顶栏内容区标准高度（不含状态栏）：以方寸聊天页顶栏为准（6dp + 38dp 控件 + 8dp）。
 * 所有 App 的顶栏统一占这一档，空顶栏也留出同样高度。
 */
val FathomTopBarHeight = 52.dp

/**
 * 顶栏标准模板：通栏玻璃贴着状态栏浮在内容之上，内容区高度统一为 [FathomTopBarHeight]，
 * 并把真实高度回传给调用方。
 *
 * 页面把滚动内容铺满整屏并挂 [Modifier.fathomBackdropSource]，再按 [onHeightChanged]
 * 的高度给内容留上内边距，正文就会从玻璃底下滚过去被糊住。无模糊能力的设备退回 [fallback] 实底。
 *
 * 底部录区不要画进状态栏高度：先按状态栏高度给内容层留上内边距再挂
 * [Modifier.fathomBackdropSource]，状态栏那一带只留纯底色。玻璃贴着窗口上沿，
 * 模糊采样在窗口外会被钳住，内容一旦滚进状态栏高度，最上方就会跟着内容跳色。
 *
 * @param backdrop 页面录区，不传取 [LocalFathomBackdrop]。
 * @param onHeightChanged 顶栏实测高度（含状态栏），尺寸变化时回调。
 * @param fallback 不能真模糊时铺的实底色，传页面原本的底色。
 * @param statusBarInset 是否自己让开状态栏；嵌在已经让过状态栏的外壳里时传 false。
 */
@Composable
fun FathomTopBar(
    modifier: Modifier = Modifier,
    backdrop: FathomBackdrop? = LocalFathomBackdrop.current,
    onHeightChanged: (Dp) -> Unit = {},
    fallback: Color = FathomColors.Bg,
    statusBarInset: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val report = rememberUpdatedState(onHeightChanged)
    var lastHeight by remember { mutableStateOf<Dp?>(null) }
    Column(
        modifier
            .fillMaxWidth()
            .onSizeChanged { size ->
                val height = with(density) { size.height.toDp() }
                if (lastHeight != height) {
                    lastHeight = height
                    report.value(height)
                }
            },
    ) {
        FathomGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            backdrop = backdrop,
            shape = RectangleShape,
            mistAlpha = FathomGlass.chromeMistAlpha(),
            rim = FathomRim.None,
            fallback = fallback,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(if (statusBarInset) Modifier.statusBarsPadding() else Modifier)
                    .heightIn(min = FathomTopBarHeight),
                verticalArrangement = Arrangement.Center,
                content = content,
            )
        }
    }
}
