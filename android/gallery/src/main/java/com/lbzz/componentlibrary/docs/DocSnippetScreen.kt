package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.DocArticle
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomSpace

/** 正文最大阅读宽度：和平板上的文档页同一个口径。 */
private val SnippetTextMax = 880.dp

/**
 * 搜索命中的那一段：只有来源、标题、段标题和命中段正文，不取整份文件。
 *
 * 六源共用这一页（组件命中例外，走组件页看真样品）。正文按 Markdown 渲染，
 * 干这行是因为记忆/技能/工具清单本来就没有「整篇文档」可摊，一段就是全部。
 */
internal class DocSnippetState {
    var label by mutableStateOf("")
    var title by mutableStateOf("")
    var subtitle by mutableStateOf("")
    var body by mutableStateOf("")

    fun load(hit: DocHit) {
        label = hit.label
        title = hit.main
        subtitle = if (hit.main == hit.title) hit.subtitle else hit.title
        body = hit.body
    }

    companion object {
        /** 只存四段文本；转屏、进程重建都能原样回来。 */
        fun saver(): Saver<DocSnippetState, Any> = listSaver(
            save = { listOf(it.label, it.title, it.subtitle, it.body) },
            restore = {
                DocSnippetState().apply {
                    label = it[0]
                    title = it[1]
                    subtitle = it[2]
                    body = it[3]
                }
            },
        )
    }
}

@Composable
internal fun DocSnippetScreen(
    state: DocSnippetState,
    base: String,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        DevTopBar(title = state.label.ifBlank { "命中" }, onMenu = onMenu)

        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = SnippetTextMax)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = FathomSpace.pageEdge,
                        top = FathomSpace.xs,
                        end = FathomSpace.pageEdge,
                        bottom = FathomSpace.huge,
                    ),
            ) {
                Text(
                    text = state.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = FathomColors.White,
                )
                if (state.subtitle.isNotBlank()) {
                    Spacer(Modifier.height(FathomSpace.xxs))
                    Text(
                        text = state.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                    )
                }
                Spacer(Modifier.height(FathomSpace.md))
                DocArticle(markdown = withBase(state.body, base))
            }
        }
    }
}
