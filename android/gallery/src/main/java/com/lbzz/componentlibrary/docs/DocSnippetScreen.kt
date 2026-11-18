package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.DocArticle
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomSpace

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
    DocsPageColumn(modifier.fillMaxSize()) {
        DevTopBar(title = state.label.ifBlank { "命中" }, onMenu = onMenu)

        val scroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .fathomOverflowFade(scroll)
                .verticalScroll(scroll)
                .padding(top = DocsLayout.headerToBody, bottom = FathomSpace.huge),
        ) {
            // 命中段的主标题：这是正文里的第一层标题（与页头那个来源名不是一回事）
            Text(
                text = state.title,
                style = MaterialTheme.typography.titleLarge,
                color = FathomColors.White,
            )
            if (state.subtitle.isNotBlank()) {
                DocsSubtitle(state.subtitle)
            }
            Spacer(Modifier.height(DocsLayout.headerToBody))
            DocArticle(markdown = withBase(state.body, base))
        }
    }
}
