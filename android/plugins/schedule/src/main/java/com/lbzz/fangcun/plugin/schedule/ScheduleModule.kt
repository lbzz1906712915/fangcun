package com.lbzz.fangcun.plugin.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomSubPageHint
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.guard.plugin.FangcunToolCard
import com.lbzz.guard.plugin.ModuleHost
import com.lbzz.guard.plugin.ToolCardSpec
import org.json.JSONObject

class ScheduleModule : FangcunModule, FangcunToolCard {
    @Composable
    override fun Content(host: ModuleHost, onBack: () -> Unit) {
        ScheduleScreen(host, onBack)
    }

    @Composable
    override fun ToolCard(host: ModuleHost): ToolCardSpec {
        val spec by produceState(
            initialValue = ToolCardSpec("任务", "定时任务", icon = "tools_schedule"),
            host,
        ) {
            value = try {
                val root = host.json("/api/v1/schedule/timeline")
                val steps = parseTimeline(root)
                val count = root.optInt("count", steps.size)
                ToolCardSpec(
                    title = "任务",
                    description = if (count > 0) "时间链路" else "暂无任务",
                    value = count.toString(),
                    unit = "项",
                    icon = "tools_schedule",
                )
            } catch (e: Exception) {
                ToolCardSpec("任务", "定时任务", icon = "tools_schedule")
            }
        }
        return spec
    }
}

/** 任务页只展示后端统一下发的统一时间链路卡，不再列单独排班任务。 */
@Composable
fun ScheduleScreen(
    host: ModuleHost,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var steps by remember { mutableStateOf<List<TimelineStep>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { parseTimeline(host.getJson("/api/v1/schedule/timeline")) }
            .onSuccess { steps = it; error = null }
            .onFailure { error = it.message ?: "读取失败" }
    }
    FathomSubPage(
        title = "任务",
        onBack = onBack,
        modifier = modifier,
    ) { topInset ->
        val list = steps
        if (list == null) {
            if (error == null) {
                LoadingBlock("正在读取时间链路…")
            } else {
                FathomSubPageHint("时间链路加载失败：$error")
            }
        } else {
            FathomSubPageList(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = FathomSpace.pageEdge,
                    end = FathomSpace.pageEdge,
                    top = topInset + FathomSpace.md,
                    bottom = FathomSpace.xxxl,
                ),
            ) {
                item(key = "backend-timeline") {
                    BackendTimelineCard(list)
                }
            }
        }
    }
}

private data class TimelineStep(val time: String, val what: String)

private fun parseTimeline(root: JSONObject): List<TimelineStep> {
    val arr = root.optJSONArray("steps") ?: return emptyList()
    val out = ArrayList<TimelineStep>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val time = o.optString("time").trim()
        val what = o.optString("what").trim()
        if (time.isNotEmpty() && what.isNotEmpty()) out.add(TimelineStep(time, what))
    }
    return out
}

@Composable
private fun BackendTimelineCard(steps: List<TimelineStep>) {
    FathomCard {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        ) {
            steps.forEachIndexed { index, step ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (index == 0) 0.dp else FathomSpace.sm),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        Modifier
                            .padding(top = 5.dp)
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(FathomColors.MutedDim),
                    )
                    Spacer(Modifier.width(FathomSpace.xs))
                    Column {
                        Text(
                            text = step.time,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = FathomColors.FgSoft,
                        )
                        Text(
                            text = step.what,
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.MutedDim,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
