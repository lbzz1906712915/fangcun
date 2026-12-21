package com.lbzz.componentlibrary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.docs.DocsLayout
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomBackdrop
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomCatalog
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomComponentEntry
import com.lbzz.guard.components.FathomGroup
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.SectionLabel
import com.lbzz.guard.components.fathomBackdropSource

/**
 * 组件库清单：按 [FathomGroup] 分组，组内顺序与 [FathomCatalog.entries] 一致，不另排。
 *
 * 清单里不放搜索框：找组件就顺着这份清单翻，App 不再提供全局搜索（2026-11-26 用户定）。
 */
@Composable
fun ComponentListScreen(
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = 0.dp,
    backdrop: FathomBackdrop? = null,
) {
    val listState = rememberLazyListState()
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .then(if (backdrop != null) Modifier.fathomBackdropSource(backdrop) else Modifier)
            .fathomOverflowFade(listState),
        state = listState,
        contentPadding = PaddingValues(
            top = topInset + DocsLayout.headerToBody,
            bottom = FathomSpace.huge,
        ),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
    ) {
        FathomGroup.values().forEach { group ->
            val members = FathomCatalog.entries.filter { it.group == group }
            if (members.isEmpty()) return@forEach
            item(key = "group-${group.name}") {
                SectionLabel(text = group.zh, modifier = Modifier.padding(top = FathomSpace.md))
            }
            items(members, key = { it.name }) { entry ->
                CandidateRow(entry = entry, onClick = { onPick(entry.name) })
            }
        }
    }
}

/** 一条候选：中文组件名 + 英文名 + 一句用途。整行可点，触觉由 [FathomCard] 发。 */
@Composable
private fun CandidateRow(entry: FathomComponentEntry, onClick: () -> Unit) {
    FathomCard(onClick = onClick) {
        Column(Modifier.fillMaxWidth().padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    // 中文组件名当主标题，代码里的英文名降为次要标题（没填中文就只显示英文）
                    text = entry.zh.ifEmpty { entry.name },
                    style = MaterialTheme.typography.titleSmall,
                    color = FathomColors.White,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "›",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.Muted,
                )
            }
            if (entry.zh.isNotEmpty()) {
                Spacer(Modifier.height(FathomSpace.xxs))
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(FathomSpace.xxs))
            Text(
                text = entry.purpose,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
