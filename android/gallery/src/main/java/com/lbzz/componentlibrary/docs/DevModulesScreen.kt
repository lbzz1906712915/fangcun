package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.componentlibrary.DocEntry
import com.lbzz.componentlibrary.GROUP_DEV
import com.lbzz.componentlibrary.ocr.DocScanScreen
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.fathomOverflowFade

/**
 * 「开发功能」：开发相关的东西都收进这一页，再分两层子目录。
 *
 * 一层是固定的三个工具入口（组件库 / 功能模块 / 字体），一层是服务端给的文档
 * （`assets/Document/` 根目录与子目录，子目录名就是分组）。首页与侧边栏不再逐份列文档，
 * 侧边栏只留模块（2026-11-24 用户定）。
 */
@Composable
internal fun DevelopScreen(
    docs: List<DocEntry>,
    loaded: Boolean,
    onMenu: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenApi: () -> Unit,
    onOpenFont: () -> Unit,
    onOpenDoc: (DocEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    DocsPageColumn(modifier.fillMaxSize()) {
        DevTopBar(title = "开发功能", onMenu = onMenu)
        Spacer(Modifier.height(DocsLayout.headerToBody))
        if (!loaded) {
            LoadingBlock("正在读取开发内容…")
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fathomOverflowFade(listState),
                state = listState,
                contentPadding = PaddingValues(bottom = FathomSpace.huge),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.xs),
            ) {
                item(key = "g:tools") { GroupLabel("工具") }
                item(key = "o:library") {
                    ModuleRow("组件库", "设计系统与共享组件的真样品、参数与用法", onOpenLibrary)
                }
                item(key = "o:api") {
                    ModuleRow("功能模块", "各功能模块的接口文档", onOpenApi)
                }
                item(key = "o:font") {
                    ModuleRow("字体", "内置字体与字号预览", onOpenFont)
                }
                // 开发文档按子目录分组：根目录的归「通用」，开发子目录直接用目录名
                val groups = docs.groupBy { it.group.ifBlank { GROUP_DEV } }
                groups.forEach { (group, list) ->
                    item(key = "g:$group") { GroupLabel(group.takeIf { it != GROUP_DEV } ?: "通用") }
                    items(list, key = { "d:${it.id}" }) { entry ->
                        ModuleRow(entry.title, entry.metaLine(), onClick = { onOpenDoc(entry) })
                    }
                }
            }
        }
    }
}

/**
 * 「OCR」入口：整条扫描流程在 `ocr/DocScanScreen.kt`（拍照 → 框角 → 增强 → 识别 → 存 PDF）。
 *
 * 这里只留一个转接，侧边栏的路由（`DevSection.Ocr`）不用跟着搬。
 */
@Composable
internal fun OcrScreen(onMenu: () -> Unit, modifier: Modifier = Modifier) {
    DocScanScreen(onMenu = onMenu, modifier = modifier)
}

/** 文档条目次行：子目录分区 + 更新时间，没有就不占位。 */
private fun DocEntry.metaLine(): String = listOf(
    group.takeIf { it.isNotBlank() && it != GROUP_DEV }?.let { "目录 $it" },
    updated.takeIf { it.isNotBlank() }?.let { "更新 $it" },
).filterNotNull().joinToString(" · ")

/** 分组表头：与记忆页同一档字号，不抢条目标题。 */
@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = FathomColors.FgSoft,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = FathomSpace.sm, bottom = FathomSpace.xxs),
    )
}

/** 一条入口：标题 + 一句说明，整行可点（触觉由 [FathomCard] 发）。 */
@Composable
private fun ModuleRow(title: String, subtitle: String, onClick: () -> Unit) {
    FathomCard(onClick = onClick) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = FathomSpace.xxs),
                    )
                }
            }
            Text(
                text = "›",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.Muted,
            )
        }
    }
}
