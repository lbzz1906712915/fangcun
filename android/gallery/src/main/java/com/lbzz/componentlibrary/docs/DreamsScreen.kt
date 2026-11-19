package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.componentlibrary.R
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.LoadingBlock
import org.json.JSONArray
import org.json.JSONObject

/**
 * 「梦境」板块：每晚巩固班次写给用户看的那一页（`/api/v1/dreams`）。
 *
 * 是「记忆」的二级页：记忆是可检索的事实，梦境是「这一班做了什么」的叙述与指标，
 * 所以列表只有日期、一句话摘要与当天几个数，点进去才是整篇（复用 [MdDocScreen] 的渲染与目录）。
 *
 * 时间线要连续：没有活干的日子也有一条「今夜无晋升」，不是空列表。
 */
internal data class DreamEntry(
    val date: String,
    val summary: String,
    val sessions: Int,
    val promoted: Int,
    val merged: Int,
    val archived: Int,
    val disputed: Int,
    val health: Int,
) {
    /** 列表次行：当天真正做过的动作；全是 0 就写「无晋升」，不摆一串零。 */
    val metrics: String
        get() {
            val parts = ArrayList<String>(5)
            if (sessions > 0) parts.add("处理 $sessions 条会话")
            if (promoted > 0) parts.add("晋升 $promoted")
            if (merged > 0) parts.add("合并 $merged")
            if (archived > 0) parts.add("归档 $archived")
            if (disputed > 0) parts.add("待裁决 $disputed")
            if (parts.isEmpty()) parts.add("今夜无晋升")
            if (health > 0) parts.add("健康 $health")
            return parts.joinToString(" · ")
        }
}

/**
 * 梦境列表：按日期倒序，点一条进整篇。
 *
 * 页头右上角是回「记忆」：梦境挂在记忆下面，不是并列的第五个板块。
 */
@Composable
internal fun DreamsScreen(
    base: String,
    onMenu: () -> Unit,
    onOpen: (DreamEntry) -> Unit,
    modifier: Modifier = Modifier,
    onBackToMemory: () -> Unit,
) {
    var items by remember { mutableStateOf<List<DreamEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf(0) }
    val listState = rememberLazyListState()

    LaunchedEffect(base, token) {
        runCatching { parseDreams(DocsApi.dreamsIndex()) }
            .onSuccess {
                items = it
                error = null
            }
            .onFailure { if (items == null) error = it.message ?: "读取失败" }
        refreshing = false
    }

    FathomPullRefresh(
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            token++
        },
        modifier = modifier.fillMaxSize(),
    ) {
        DocsPageColumn(Modifier.fillMaxSize()) {
            DevTopBar(
                title = "梦境",
                onMenu = onMenu,
                actions = {
                    FathomIconButton(
                        icon = painterResource(R.drawable.ic_back),
                        contentDescription = "回到记忆",
                        onClick = onBackToMemory,
                        size = FathomButtonSize.Small,
                        shape = FathomButtonShape.Square,
                    )
                },
            )

            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    error != null && items == null -> Text(
                        text = "梦境读取失败：$error",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Red,
                        modifier = Modifier.padding(top = DocsLayout.headerToBody),
                    )

                    items == null -> LoadingBlock("正在读取梦境…")

                    items.orEmpty().isEmpty() -> Text(
                        text = "还没有梦境报告：第一份会在夜间班次跑完后出现",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Muted,
                        modifier = Modifier.padding(top = DocsLayout.headerToBody),
                    )

                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .fathomOverflowFade(listState)
                            .padding(top = DocsLayout.headerToBody),
                        contentPadding = PaddingValues(bottom = FathomSpace.huge),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.xs),
                    ) {
                        items(items.orEmpty(), key = { it.date }) { entry ->
                            DreamRow(entry) { onOpen(entry) }
                        }
                    }
                }
            }
        }
    }
}

/** 一条梦境：日期 + 一句话摘要 + 当天指标。整行可点。 */
@Composable
private fun DreamRow(entry: DreamEntry, onClick: () -> Unit) {
    FathomCard(onClick = onClick) {
        Column(Modifier.fillMaxWidth().padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md)) {
            Text(
                text = entry.date,
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.summary.isNotBlank()) {
                Text(
                    text = entry.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = FathomSpace.xxs),
                )
            }
            Text(
                text = entry.metrics,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = FathomSpace.xxs),
            )
        }
    }
}

/** 服务端清单 → 条目；指标缺省按 0，不在这里补口径。 */
private fun parseDreams(root: JSONObject): List<DreamEntry> {
    val arr: JSONArray = root.optJSONArray("items") ?: JSONArray()
    val out = ArrayList<DreamEntry>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val date = item.optString("date").trim()
        if (date.isEmpty()) continue
        val metrics = item.optJSONObject("metrics") ?: JSONObject()
        out.add(
            DreamEntry(
                date = date,
                summary = item.optString("summary").trim(),
                sessions = metrics.optInt("sessions"),
                promoted = metrics.optInt("promoted"),
                merged = metrics.optInt("merged"),
                archived = metrics.optInt("archived"),
                disputed = metrics.optInt("disputed"),
                health = metrics.optInt("health"),
            ),
        )
    }
    return out
}
