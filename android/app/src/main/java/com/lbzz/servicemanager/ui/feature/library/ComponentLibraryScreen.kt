package com.lbzz.servicemanager.ui.feature.library

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.lbzz.guard.components.GuardColors
import com.lbzz.guard.components.GuardSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.PillButton
import com.lbzz.guard.components.PillTone
import com.lbzz.guard.components.gallery.ComponentGallery
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.guard.components.MarkdownView
import com.lbzz.servicemanager.ui.data.GuardApi

/**
 * 组件库二级页：入口在「文档 → 组件库」板块里。
 *
 * 两个子页——
 * - 文档：拿 `/api/v1/documents/{id}` 的 markdown，用 [MarkdownView] 渲染（用法索引，不是样品）；
 * - UI：直接铺组件画廊（真实样品 + 登记表），[ComponentGallery] 是那份画廊本体。
 *
 * 独立成页时（[onBack] 非空）自己画页头；嵌在「文档」页里当板块时只画两页切换。
 */
@Composable
fun ComponentLibraryScreen(
    docId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    GuardSubPage(
        title = "组件库",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
    ) {
        ComponentLibraryBody(docId)
    }
}

/** 组件库内容本体：「文档 / UI」两页 + 底下整块内容，不带页头。 */
@Composable
fun ComponentLibraryBody(docId: String, modifier: Modifier = Modifier) {
    var tab by remember { mutableStateOf(LibTab.Doc) }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = GuardSpace.pageEdge, top = GuardSpace.xxs, end = GuardSpace.pageEdge, bottom = GuardSpace.md),
            horizontalArrangement = Arrangement.spacedBy(GuardSpace.sm),
        ) {
            PillButton(
                text = "文档",
                onClick = { tab = LibTab.Doc },
                tone = if (tab == LibTab.Doc) PillTone.Secondary else PillTone.Ghost,
            )
            PillButton(
                text = "UI",
                onClick = { tab = LibTab.Ui },
                tone = if (tab == LibTab.Ui) PillTone.Secondary else PillTone.Ghost,
            )
        }
        Box(Modifier.fillMaxSize()) {
            when (tab) {
                LibTab.Doc -> LibraryDoc(docId)
                LibTab.Ui -> ComponentGallery(Modifier.fillMaxSize())
            }
        }
    }
}

private enum class LibTab { Doc, Ui }

@Composable
private fun LibraryDoc(docId: String) {
    var markdown by remember(docId) { mutableStateOf<String?>(null) }
    var error by remember(docId) { mutableStateOf<String?>(null) }

    LaunchedEffect(docId) {
        runCatching { GuardApi.json("/api/v1/documents/${Uri.encode(docId)}").optString("markdown") }
            .onSuccess { md -> if (md.isBlank()) error = "这个板块还没有内容" else markdown = md }
            .onFailure { error = it.message ?: "读取失败" }
    }

    val md = markdown
    when {
        md != null -> Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = GuardSpace.pageEdge, top = GuardSpace.xs, end = GuardSpace.pageEdge, bottom = GuardSpace.xxl),
        ) {
            MarkdownView(md)
        }

        error != null -> Box(Modifier.fillMaxSize().padding(GuardSpace.pageEdge)) {
            Text(
                text = error.orEmpty(),
                color = GuardColors.Red,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Start,
            )
        }

        else -> Box(Modifier.fillMaxSize().padding(GuardSpace.pageEdge)) {
            LoadingBlock("正在读取文档…")
        }
    }
}
