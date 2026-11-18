package com.lbzz.guard.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 容器高度过渡（唯一口径）：内容换块导致容器变高变矮时，让高度弹簧过去，不许硬跳。
 *
 * 典型场景：加载态 → 真值（「正在读取余额…」换成三行指标）、骨架 → 内容、某一块显隐、
 * 行里换一组子视图。只要"原来的高度不是现在的高度"，就挂这一层。
 *
 * 为什么不用默认的 `animateContentSize()`：默认与 [Motion.spatialSize] 都是 0.86 阻尼，
 * 高度会先冲过头再回弹，底部内容在回弹那几帧被裁掉；这里取 [Motion.spatialSizeStrict]
 * 的临界阻尼，只走一次、不回弹，和 View 层 [AnimatedHeightLayout] 的观感同一档。
 *
 * 使用要点：
 * - 只包"会变高"的那一层：父容器和子块不要同时包，否则两层弹簧叠加，看起来先慢后快；
 * - 内容还没上屏（首帧）时不做动画，直接给最终高度，不会开场弹一下；
 * - 连续在变的量（倒计时、进度条填充、逐字流式文本）不要包，那本来就在动；
 * - 挂载点自带裁切最稳（[FathomCard] 有圆角裁切，长出来的部分被卡片边缘裁住）；
 *  裸容器自己加 `clipToBounds()`，否则动画期间多出来的内容会压到下面一截。
 */
fun Modifier.fathomResize(): Modifier =
    animateContentSize(animationSpec = Motion.spatialSizeStrict)

/**
 * [fathomResize] 的容器版本：已经有一整块内容要换时用它，省得再写一层 Box。
 *
 * 载荷与修饰符版完全一致；[modifier] 放在最外层，尺寸变化按它量。
 */
@Composable
fun FathomResize(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.fathomResize(), content = content)
}
