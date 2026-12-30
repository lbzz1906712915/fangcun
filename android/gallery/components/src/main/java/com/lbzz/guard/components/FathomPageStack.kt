package com.lbzz.guard.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay

private data class PageStackLayer<T>(
    val key: Long,
    val page: T,
    val id: String,
    val depth: Int,
    val active: Boolean,
    val entered: Boolean,
)

/**
 * 多级子页面栈：pages 从底到顶排列，每一级各占一层 FathomPageLayer 叠着，互不串层。
 * 只有最顶一层接管预测性返回——按住返回时缩的是当前层，露出的是上一级子页面（不是主页）；
 * 松手调用 [onBack] 退回上一级，退场动画播完才把该层移出组合。
 *
 * @param pages 从底到顶的页面清单，最后一个是最顶层；元素自带页面标识与内容
 * @param pageId 取页面稳定标识（用于判断同一级是否还是同一页）
 * @param onBack 返回一级：宿主把自己的栈 pop 一层即可
 * @param modifier 外部布局
 * @param backEnabled 是否接管预测性返回；上面还压着底部抽屉等其它层时传 false
 * @param background 页面垫底；整页玻璃传 null
 * @param pageContent 按页面对象画内容
 */
@Composable
fun <T> FathomPageStack(
    pages: List<T>,
    pageId: (T) -> String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backEnabled: Boolean = true,
    background: Color? = FathomColors.Bg,
    pageContent: @Composable (T) -> Unit,
) {
    var layers by remember { mutableStateOf<List<PageStackLayer<T>>>(emptyList()) }
    val layerSeq = remember { longArrayOf(0L) }

    LaunchedEffect(pages) {
        val wanted = pages
        val next = layers.map { layer ->
            val still = layer.depth < wanted.size && pageId(wanted[layer.depth]) == layer.id
            if (layer.active && !still) layer.copy(active = false) else layer
        }.toMutableList()
        for (i in wanted.indices) {
            val page = wanted[i]
            val id = pageId(page)
            if (next.none { it.depth == i && it.active && it.id == id }) {
                next += PageStackLayer(layerSeq[0]++, page, id, i, active = true, entered = false)
            }
        }
        val sorted = next.sortedWith(compareBy({ it.depth }, { it.key }))
        if (sorted != layers) layers = sorted
        val pending = layers.filter { it.active && !it.entered }
        if (pending.isNotEmpty()) {
            // 新层先以隐藏态进组合，下一帧再显示，走页面层的进场动画
            withFrameNanos { }
            val keys = pending.map { it.key }.toSet()
            layers = layers.map { if (it.key in keys && it.active) it.copy(entered = true) else it }
        }
    }

    LaunchedEffect(layers) {
        if (layers.none { !it.active }) return@LaunchedEffect
        delay((Motion.PAGE_EXIT_MS + 80).toLong())
        layers = layers.filter { it.active }
    }

    Box(modifier.fillMaxSize()) {
        layers.forEach { layer ->
            key(layer.key) {
                FathomPageLayer(
                    visible = layer.active && layer.entered,
                    predictiveBack = if (
                        backEnabled && layer.active && layer.entered && layer.depth == pages.lastIndex
                    ) {
                        onBack
                    } else {
                        null
                    },
                    background = background,
                ) {
                    pageContent(layer.page)
                }
            }
        }
    }
}
