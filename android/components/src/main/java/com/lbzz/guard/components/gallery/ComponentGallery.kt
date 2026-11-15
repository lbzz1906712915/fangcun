package com.lbzz.guard.components.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.Composer
import com.lbzz.guard.components.AnimatedNumber
import com.lbzz.guard.components.DocArticle
import com.lbzz.guard.components.DocBlock
import com.lbzz.guard.components.DocKeyValue
import com.lbzz.guard.components.EmptyHint
import com.lbzz.guard.components.ExpandableCard
import com.lbzz.guard.components.GuardBar
import com.lbzz.guard.components.GuardCard
import com.lbzz.guard.components.GuardCatalog
import com.lbzz.guard.components.GuardColors
import com.lbzz.guard.components.GuardFonts
import com.lbzz.guard.components.GuardRow
import com.lbzz.guard.components.GuardNoticeBar
import com.lbzz.guard.components.GuardNoticeHost
import com.lbzz.guard.components.GuardSlider
import com.lbzz.guard.components.GuardSpace
import com.lbzz.guard.components.GuardSwitchRow
import com.lbzz.guard.components.GuardToggleSwitch
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.MessageBubble
import com.lbzz.guard.components.PillButton
import com.lbzz.guard.components.PillTone
import com.lbzz.guard.components.SectionLabel
import com.lbzz.guard.components.rememberGuardNotice
import com.lbzz.guard.components.ToolLine
import com.lbzz.guard.components.WorkingOrb

/**
 * 组件库画廊：改完组件先在这里看一眼，别直接上页面。
 *
 * 数据源是 [GuardCatalog]——登记表里有什么，这里就该有对应样品；
 * 清单区把登记项原样列出来（用途 / 参数 / 源文件路径），
 * 页面作者照着这里选，不再各自发挥。
 */
@Composable
fun ComponentGallery(modifier: Modifier = Modifier) {
    var switchOn by remember { mutableStateOf(true) }
    var expanded by remember { mutableStateOf(false) }
    var composerText by remember { mutableStateOf("") }
    var demoNumber by remember { mutableStateOf(1280) }
    var demoScale by remember { mutableStateOf(1f) }
    val notice = rememberGuardNotice()

    Column(
        modifier
            .fillMaxSize()
            .background(GuardColors.Bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = GuardSpace.pageEdge, vertical = GuardSpace.md),
        verticalArrangement = Arrangement.spacedBy(GuardSpace.lg),
    ) {
        Text("组件库", style = MaterialTheme.typography.titleLarge, color = GuardColors.White)
        Text(
            "${GuardCatalog.entries.size} 个已登记组件 · 新组件先登记再上页面",
            style = MaterialTheme.typography.bodySmall,
            color = GuardColors.Muted,
        )

        SectionLabel("色板")
        GuardCard {
            Row(Modifier.fillMaxWidth().padding(GuardSpace.lg), horizontalArrangement = Arrangement.spacedBy(GuardSpace.lg)) {
                swatch("强调", GuardColors.Accent)
                swatch("通过", GuardColors.Green)
                swatch("注意", GuardColors.Amber)
                swatch("异常", GuardColors.Red)
                swatch("辅助", GuardColors.Purple)
            }
        }

        SectionLabel("基础组件")
        GuardCard {
            Column(Modifier.padding(GuardSpace.lg), verticalArrangement = Arrangement.spacedBy(GuardSpace.md)) {
                Text("卡片 / 行 / 状态", style = MaterialTheme.typography.titleSmall, color = GuardColors.White)
                GuardRow("opencode serve:4096", subtitle = "本机 · 运行中", status = "正常", statusColor = GuardColors.Green)
                GuardRow("practice:8890", subtitle = "局域网 · 运行中", status = "待自愈", statusColor = GuardColors.Amber)
            }
        }

        GuardCard {
            Column(Modifier.padding(GuardSpace.lg), verticalArrangement = Arrangement.spacedBy(GuardSpace.md)) {
                Text("按钮", style = MaterialTheme.typography.titleSmall, color = GuardColors.White)
                Row(horizontalArrangement = Arrangement.spacedBy(GuardSpace.md)) {
                    PillButton("主操作", onClick = {})
                    PillButton("次操作", onClick = {}, tone = PillTone.Secondary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(GuardSpace.md)) {
                    PillButton("危险", onClick = {}, tone = PillTone.Danger)
                    PillButton("幽灵", onClick = {}, tone = PillTone.Ghost)
                }
            }
        }

        GuardCard {
            Column(Modifier.padding(horizontal = GuardSpace.sm)) {
                GuardSwitchRow(
                    title = "开关行",
                    subtitle = "整行点按切态，带触觉",
                    checked = switchOn,
                    onCheckedChange = { switchOn = it },
                )
                GuardRow("进度条", subtitle = "固定 6dp 高", status = "42%", statusColor = GuardColors.Accent)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = GuardSpace.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "紧凑开关（随字号缩放）",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GuardColors.FgSoft,
                        modifier = Modifier.weight(1f),
                    )
                    GuardToggleSwitch(checked = switchOn, onCheckedChange = { switchOn = it })
                }
                Box(Modifier.padding(horizontal = GuardSpace.lg, vertical = GuardSpace.md)) {
                    GuardBar(progress = 0.42f)
                }
                Column(Modifier.padding(horizontal = GuardSpace.lg, vertical = GuardSpace.sm)) {
                    Text(
                        "滑条（字号这类连续值）",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GuardColors.FgSoft,
                    )
                    GuardSlider(
                        value = demoScale,
                        onValueChange = { demoScale = it },
                        valueRange = 0.9f..1.3f,
                    )
                }
            }
        }

        ExpandableCard(
            title = "可展开卡片",
            expanded = expanded,
            onToggle = { expanded = !expanded },
        ) {
            Text(
                "展开区高度走同一组弹簧，内容不重排外部布局。",
                style = MaterialTheme.typography.bodyMedium,
                color = GuardColors.FgSoft,
            )
        }

        GuardCard {
            Row(
                Modifier.fillMaxWidth().padding(GuardSpace.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WorkingOrb(Modifier.size(GuardSpace.huge), running = true)
                Spacer(Modifier.width(GuardSpace.lg))
                Column {
                    Text("点阵球", style = MaterialTheme.typography.titleSmall, color = GuardColors.White)
                    Text("只给进行中的过程用", style = MaterialTheme.typography.bodySmall, color = GuardColors.Muted)
                }
            }
        }

        SectionLabel("聊天组件")
        GuardCard {
            Column(Modifier.padding(GuardSpace.lg), verticalArrangement = Arrangement.spacedBy(GuardSpace.md)) {
                MessageBubble("帮我把守护的聊天页换成新界面", mine = true)
                MessageBubble(
                    "已经把引擎事件在守护侧归好类，端上只维护时间线；这段是 AI 正文，平铺不加气泡。",
                    mine = false,
                )
                ToolLine(title = "读文件", detail = "chat_contract.py", state = "running")
                ToolLine(title = "执行命令", detail = "pytest tests -q", state = "done")
                ToolLine(title = "构建", detail = "gradle assembleDebug", state = "error")
                EmptyHint("—— 已打断 ——")
                Composer(
                    text = composerText,
                    onText = { composerText = it },
                    busy = false,
                    onSend = { composerText = "" },
                    onStop = {},
                )
            }
        }

        SectionLabel("加载组件")
        GuardCard {
            Column(Modifier.padding(GuardSpace.lg), verticalArrangement = Arrangement.spacedBy(GuardSpace.lg)) {
                Text("行内加载", style = MaterialTheme.typography.titleSmall, color = GuardColors.White)
                LoadingHint("正在读取余额…")
                Box(Modifier.fillMaxWidth().height(140.dp)) {
                    LoadingBlock("正在读取目录…")
                }
            }
        }

        SectionLabel("文档组件")
        GuardCard {
            Column(Modifier.padding(GuardSpace.lg)) {
                DocArticle(
                    markdown = """
                        ### 调用地址

                        `GET http://127.0.0.1:8888/api/v1/api-docs`

                        ### 入参格式

                        | 字段 | 类型 | 说明 |
                        | --- | --- | --- |
                        | `limit` | integer | 取前几条，1-10 |

                        ### 出参格式

                        统一信封，业务数据在 `data` 里。
                    """.trimIndent(),
                    header = {
                        Text(
                            "GET /api/v1/api-docs",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = GuardFonts.Mono),
                            color = GuardColors.White,
                        )
                    },
                    blocks = listOf(
                        DocBlock.Keys(
                            "调用情况",
                            listOf(
                                DocKeyValue("累计调用", "128 次"),
                                DocKeyValue("近 7 天", "9 次"),
                                DocKeyValue("最近调用记录", "查看", onClick = {}),
                            ),
                        ),
                    ),
                )
                Spacer(Modifier.height(GuardSpace.sm))
                Text(
                    "文档正文一律静态 md（改内容不重装 App）；调用量这类会变的数据走 blocks，不进文件。",
                    style = MaterialTheme.typography.labelSmall,
                    color = GuardColors.MutedDim,
                )
            }
        }

        SectionLabel("提示组件")
        GuardCard {
            Column(Modifier.padding(GuardSpace.lg), verticalArrangement = Arrangement.spacedBy(GuardSpace.lg)) {
                Text("底部提示条", style = MaterialTheme.typography.titleSmall, color = GuardColors.White)
                GuardNoticeBar("已是最新版本 1.1.0")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "页面用 rememberGuardNotice() + GuardNoticeHost 摆到 BottomCenter，2.6 秒自己退场。",
                        style = MaterialTheme.typography.labelSmall,
                        color = GuardColors.MutedDim,
                        modifier = Modifier.weight(1f),
                    )
                    PillButton("弹一条", onClick = { notice.show("已是最新版本 1.1.0") }, tone = PillTone.Ghost)
                }
                GuardNoticeHost(state = notice, modifier = Modifier.align(Alignment.End))
            }
        }

        SectionLabel("动效组件")
        GuardCard {
            Column(Modifier.padding(GuardSpace.lg), verticalArrangement = Arrangement.spacedBy(GuardSpace.lg)) {
                Text("数字过渡", style = MaterialTheme.typography.titleSmall, color = GuardColors.White)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AnimatedNumber(
                        value = demoNumber.toString(),
                        prefix = "余额 ¥",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    PillButton("换一个数", onClick = { demoNumber += 137 }, tone = PillTone.Ghost)
                }
                Text(
                    "下拉刷新：页面壳（GuardSubPage）的 refreshing / onRefresh 参数已收口，指示器从页面最上方滑出。",
                    style = MaterialTheme.typography.labelSmall,
                    color = GuardColors.MutedDim,
                )
            }
        }

        SectionLabel("登记表")
        GuardCatalog.entries.forEach { entry ->
            GuardCard {
                Column(Modifier.fillMaxWidth().padding(GuardSpace.lg)) {
                    Text(entry.name, style = MaterialTheme.typography.titleSmall, color = GuardColors.White, fontFamily = GuardFonts.Mono)
                    Spacer(Modifier.height(GuardSpace.xs))
                    Text(entry.purpose, style = MaterialTheme.typography.bodySmall, color = GuardColors.FgSoft)
                    Spacer(Modifier.height(GuardSpace.xs))
                    Text(entry.params, style = MaterialTheme.typography.bodySmall, color = GuardColors.Muted)
                    Spacer(Modifier.height(GuardSpace.xs))
                    Text(entry.source, style = MaterialTheme.typography.labelSmall, color = GuardColors.MutedDim, fontFamily = GuardFonts.Mono)
                }
            }
        }

        Spacer(Modifier.height(GuardSpace.xxxl))
    }
}

@Composable
private fun swatch(label: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(GuardSpace.huge)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.height(GuardSpace.xs))
        Text(label, style = MaterialTheme.typography.labelSmall, color = GuardColors.Muted)
    }
}
