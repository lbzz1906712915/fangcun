package com.lbzz.guard.components.gallery

import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lbzz.guard.components.AnimatedHeightLayout
import com.lbzz.guard.components.AnimatedNumber
import com.lbzz.guard.components.Composer
import com.lbzz.guard.components.DocArticle
import com.lbzz.guard.components.DocBlock
import com.lbzz.guard.components.DocKeyValue
import com.lbzz.guard.components.EmptyHint
import com.lbzz.guard.components.ExpandableCard
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerFooterAlign
import com.lbzz.guard.components.FathomDrawerItem
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomNoticeBar
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomRow
import com.lbzz.guard.components.FathomSlider
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSwitchRow
import com.lbzz.guard.components.FathomToggleSwitch
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.MarkdownView
import com.lbzz.guard.components.MessageBubble
import com.lbzz.guard.components.R
import com.lbzz.guard.components.SectionLabel
import com.lbzz.guard.components.ToolLine
import com.lbzz.guard.components.WorkingOrb
import com.lbzz.guard.components.rememberFathomNotice

/**
 * 文档里嵌真组件用的样品表：md 里写一行 `@@组件名`，渲染器就从这里取对应样品摆进去。
 *
 * 只有登记在这里的组件能在文档里出 UI；key 一律等于登记表里的组件名，一个组件一份样品，
 * 样品只摆形态（各种 tone / 状态），不涉及业务数据。
 *
 * 公开给组件库 App 用：文档里的 `@@组件名` 与组件页的「展示」段读的是同一张表，
 * 样品只有一份，不会出现「文档里长这样、组件页里长那样」。
 */
val FathomSamples: Map<String, @Composable () -> Unit> = mapOf(
    "FathomButton" to { FathomButtonSample() },
    "FathomIconButton" to { FathomIconButtonSample() },
    "FathomCard" to { FathomCardSample() },
    "SectionLabel" to { SectionLabelSample() },
    "FathomRow" to { FathomRowSample() },
    "FathomSwitchRow" to { FathomSwitchRowSample() },
    "FathomToggleSwitch" to { FathomToggleSwitchSample() },
    "ExpandableCard" to { ExpandableCardSample() },
    "FathomBar" to { FathomBarSample() },
    "FathomSlider" to { FathomSliderSample() },
    "AnimatedHeightLayout" to { AnimatedHeightLayoutSample() },
    "WorkingOrb" to { WorkingOrbSample() },
    "MessageBubble" to { MessageBubbleSample() },
    "ToolLine" to { ToolLineSample() },
    "Composer" to { ComposerSample() },
    "EmptyHint" to { EmptyHintSample() },
    "LoadingHint" to { LoadingHintSample() },
    "LoadingBlock" to { LoadingBlockSample() },
    "FathomPullRefresh" to { FathomPullRefreshSample() },
    "FathomNoticeHost" to { NoticeSample() },
    "rememberFathomNotice" to { NoticeSample() },
    "FathomNoticeBar" to { FathomNoticeBarSample() },
    "MarkdownView" to { MarkdownViewSample() },
    "DocArticle" to { DocArticleSample() },
    "AnimatedNumber" to { AnimatedNumberSample() },
    "FathomDrawer" to { FathomDrawerSample() },
    "FathomDrawerItem" to { FathomDrawerItemSample() },
)

/** 按钮：三档尺寸 × 六种观感 × 三种形态（胶囊 / 圆角方 / 正圆）。 */
@Composable
private fun FathomButtonSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(text = "小", onClick = {}, size = FathomButtonSize.Small)
            FathomButton(text = "中", onClick = {}, size = FathomButtonSize.Medium)
            FathomButton(text = "大", onClick = {}, size = FathomButtonSize.Large)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(text = "主要", onClick = {}, tone = FathomButtonTone.Primary)
            FathomButton(text = "次要", onClick = {}, tone = FathomButtonTone.Secondary)
            FathomButton(text = "危险", onClick = {}, tone = FathomButtonTone.Danger)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(text = "幽灵", onClick = {}, tone = FathomButtonTone.Ghost)
            FathomButton(text = "描边", onClick = {}, tone = FathomButtonTone.Outline)
            FathomButton(text = "透明", onClick = {}, tone = FathomButtonTone.Transparent)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FathomButton(text = "胶囊", onClick = {})
            FathomButton(text = "方形", onClick = {}, shape = FathomButtonShape.Square)
            FathomIconButton(
                icon = painterResource(R.drawable.ic_list),
                contentDescription = "圆形",
                onClick = {},
                shape = FathomButtonShape.Circle,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FathomButton(text = "禁用", onClick = {}, enabled = false)
            FathomButton(text = "禁用描边", onClick = {}, tone = FathomButtonTone.Outline, enabled = false)
        }
    }
}

/** 图标按钮：三档尺寸 + 常态 / 展开态 / 禁用。 */
@Composable
private fun FathomIconButtonSample() {
    Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        FathomIconButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = "小",
            onClick = {},
            size = FathomButtonSize.Small,
        )
        FathomIconButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = "中",
            onClick = {},
        )
        FathomIconButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = "大",
            onClick = {},
            size = FathomButtonSize.Large,
        )
        FathomIconButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = "展开态",
            onClick = {},
            active = true,
        )
        FathomIconButton(
            icon = painterResource(R.drawable.ic_list),
            contentDescription = "禁用",
            onClick = {},
            enabled = false,
        )
    }
}

/** 卡片：纯展示与可点两种，内边距由内容自己补。 */
@Composable
private fun FathomCardSample() {
    FathomCard {
        Column(
            Modifier.fillMaxWidth().padding(FathomSpace.lg),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.xs),
        ) {
            Text("卡片标题", style = MaterialTheme.typography.titleMedium, color = FathomColors.White)
            Text(
                "18dp 圆角，无描边；内容自己补内边距",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        }
    }
}

/** 分组小标题：贴在卡片上方，一行灰字。 */
@Composable
private fun SectionLabelSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
        SectionLabel("最近使用")
        FathomCard {
            FathomRow(title = "文件传输", subtitle = "刚刚", status = "进行中")
        }
    }
}

/** 列表行：带说明、带状态、纯展示。 */
@Composable
private fun FathomRowSample() {
    FathomCard {
        Column(Modifier.padding(FathomSpace.xs)) {
            FathomRow(
                title = "文件传输",
                subtitle = "192.168.1.8 · 刚刚",
                status = "已连接",
                statusColor = FathomColors.Green,
                onClick = {},
            )
            FathomRow(
                title = "系统更新",
                subtitle = "三天前体检",
                status = "正常",
                statusColor = FathomColors.Green,
            )
            FathomRow(title = "日志", subtitle = "只读，不可点")
        }
    }
}

/** 开关行：整行点按切态，一个开一个关。 */
@Composable
private fun FathomSwitchRowSample() {
    var dark by remember { mutableStateOf(true) }
    var autoStart by remember { mutableStateOf(false) }
    FathomCard {
        Column(Modifier.padding(FathomSpace.xs)) {
            FathomSwitchRow(
                title = "深色主题",
                checked = dark,
                onCheckedChange = { dark = it },
                subtitle = "切换后页面重建",
            )
            FathomSwitchRow(
                title = "开机自启",
                checked = autoStart,
                onCheckedChange = { autoStart = it },
            )
        }
    }
}

/** 开关本体：开 / 关 / 禁用三种。 */
@Composable
private fun FathomToggleSwitchSample() {
    var on by remember { mutableStateOf(true) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.xl),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FathomToggleSwitch(checked = on, onCheckedChange = { on = it })
        FathomToggleSwitch(checked = !on, onCheckedChange = { on = !it })
        FathomToggleSwitch(checked = true, onCheckedChange = null, enabled = false)
    }
}

/** 可展开卡片：默认收起，点标头展开。 */
@Composable
private fun ExpandableCardSample() {
    var open by remember { mutableStateOf(false) }
    ExpandableCard(
        title = "更多设置",
        expanded = open,
        onToggle = { open = !open },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            Text("展开区内容", style = MaterialTheme.typography.bodyMedium, color = FathomColors.FgSoft)
            Text(
                "高度走同一组弹簧，收起时不占位",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        }
    }
}

/** 细进度条：三档占比。 */
@Composable
private fun FathomBarSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        listOf(0.18f to "内存 18%", 0.62f to "磁盘 62%", 0.94f to "电量 94%").forEach { (value, label) ->
            Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
                FathomBar(progress = value)
            }
        }
    }
}

/** 连续滑条：拖动只改显示，松手才提交。 */
@Composable
private fun FathomSliderSample() {
    var scale by remember { mutableFloatStateOf(1f) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xs)) {
        Text(
            "字号 ${(scale * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Muted,
        )
        FathomSlider(
            value = scale,
            onValueChange = { scale = it },
            valueRange = 0.85f..1.3f,
            onValueChangeFinished = {},
        )
    }
}

/** View 层高度弹簧：点按钮折叠 / 展开那块内容。 */
@Composable
private fun AnimatedHeightLayoutSample() {
    var expanded by remember { mutableStateOf(true) }
    val holder = remember { mutableStateOf<AnimatedHeightLayout?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        FathomButton(
            text = if (expanded) "收起" else "展开",
            tone = FathomButtonTone.Ghost,
            onClick = {
                val next = !expanded
                expanded = next
                holder.value?.animateFold(next)
            },
        )
        AndroidView(
            factory = { ctx ->
                AnimatedHeightLayout(ctx).apply {
                    addView(
                        TextView(ctx).apply {
                            text = "换块时高度从旧值弹簧过渡到新值，父容器跟着重排。"
                            setTextColor(FathomColors.FgSoft.toArgb())
                        },
                    )
                    holder.value = this
                }
            },
        )
    }
}

/** 进行中的点阵球：只在跑的过程中摆。 */
@Composable
private fun WorkingOrbSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WorkingOrb(Modifier.size(18.dp), running = true)
            Text("正在读取服务状态", style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WorkingOrb(Modifier.size(18.dp), running = false)
            Text("停住的样子", style = MaterialTheme.typography.bodySmall, color = FathomColors.MutedDim)
        }
    }
}

/** 对话内容：用户气泡靠右，AI 正文平铺。 */
@Composable
private fun MessageBubbleSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        MessageBubble(text = "帮我看下这台机器", mine = true)
        MessageBubble(text = "正在读取内存占用，稍等。", mine = false)
    }
}

/** 工具过程：进行中 / 完成 / 出错三态。 */
@Composable
private fun ToolLineSample() {
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        ToolLine(title = "读取文件", detail = "build.gradle", state = "running")
        ToolLine(title = "搜索代码", detail = "PillButton", state = "done")
        ToolLine(title = "执行命令", detail = "权限不足", state = "error")
    }
}

/** 输入栏：胶囊输入 + 主按钮，忙碌时同一位置变「打断」。 */
@Composable
private fun ComposerSample() {
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Composer(
        text = text,
        onText = { text = it },
        busy = busy,
        onSend = { text = "" },
        onStop = { busy = false },
        modifier = Modifier.padding(horizontal = FathomSpace.xs),
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        modifier = Modifier.padding(top = FathomSpace.sm),
    ) {
        FathomButton(
            text = if (busy) "回到空闲" else "切到忙碌",
            tone = FathomButtonTone.Ghost,
            size = FathomButtonSize.Small,
            onClick = { busy = !busy },
        )
    }
}

/** 空态提示：一句灰字居中。 */
@Composable
private fun EmptyHintSample() {
    EmptyHint("还没有对话")
}

/** 行内加载：跟在一行后面。 */
@Composable
private fun LoadingHintSample() {
    FathomCard {
        Row(
            Modifier.fillMaxWidth().padding(FathomSpace.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("磁盘占用", style = MaterialTheme.typography.bodyMedium, color = FathomColors.White)
            Box(Modifier.weight(1f))
            LoadingHint()
        }
    }
}

/** 整块加载：内容区整块占位。 */
@Composable
private fun LoadingBlockSample() {
    Box(Modifier.fillMaxWidth().height(140.dp)) {
        LoadingBlock("正在读取服务状态…")
    }
}

/** 下拉刷新：包住整页，指示器从最上方滑出。 */
@Composable
private fun FathomPullRefreshSample() {
    FathomPullRefresh(
        refreshing = false,
        onRefresh = {},
        modifier = Modifier.fillMaxWidth().height(120.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
            Text("下拉试试", style = MaterialTheme.typography.bodySmall, color = FathomColors.MutedDim)
        }
    }
}

/** 提示条：点按钮弹一句，2.6 秒自己退场。 */
@Composable
private fun NoticeSample() {
    val notice = rememberFathomNotice()
    Box(Modifier.fillMaxWidth().height(140.dp)) {
        FathomButton(
            text = "弹一句提示",
            onClick = { notice.show("设置已保存") },
            modifier = Modifier.align(Alignment.TopStart),
        )
        FathomNoticeHost(notice, Modifier.align(Alignment.BottomCenter))
    }
}

/** 只读提示条：常驻，不自己消失。 */
@Composable
private fun FathomNoticeBarSample() {
    FathomNoticeBar("定位已开启")
}

/** Markdown 正文：标题、列表、行内代码与色块。 */
@Composable
private fun MarkdownViewSample() {
    MarkdownView(
        markdown = """
            ## 段落标题

            正文里可以嵌**粗体**、`行内代码` 和色块 @c(#C0392B)。

            - 列表第一项
            - 列表第二项
        """.trimIndent(),
    )
}

/** 文档容器：静态正文 + 标题行插槽 + 文末键值块。 */
@Composable
private fun DocArticleSample() {
    DocArticle(
        markdown = "## 接口说明\n\n静态正文写在这里，接口地址与入参都不变。",
        blocks = listOf(
            DocBlock.Keys(
                "调用情况",
                listOf(
                    DocKeyValue("今日调用", "12 次"),
                    DocKeyValue("最近一次", "2 分钟前"),
                ),
            ),
        ),
    )
}

/** 侧边栏：在样例框里直接打开，最下方整条脚栏（含内边距）都是同一个点击区。 */
@Composable
private fun FathomDrawerSample() {
    var open by remember { mutableStateOf(true) }
    var action by remember { mutableStateOf("点最下方整条区域试试") }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(320.dp)
                .clip(RoundedCornerShape(FathomRadius.card))
                .background(FathomColors.Bg),
        ) {
            Text(
                "遮罩部分点一下关闭",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
                modifier = Modifier.align(Alignment.Center),
            )
            FathomDrawer(
                visible = open,
                onDismiss = { open = false },
                side = FathomDrawerSide.Start,
                width = FathomDrawerWidth.of(LocalConfiguration.current.screenWidthDp.dp),
                footerAlign = FathomDrawerFooterAlign.Center,
                onFooterClick = {
                    action = "点了整条脚栏（含内边距）"
                    open = false
                },
                content = {
                    Column(
                        Modifier.fillMaxSize().padding(FathomSpace.sm),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
                    ) {
                        FathomDrawerItem("搜索", selected = false, onClick = {})
                        FathomDrawerItem("组件库", selected = true, onClick = {})
                        FathomDrawerItem("接口", selected = false, onClick = {})
                    }
                },
                footer = {
                    // 点击区在整条脚栏上（onFooterClick），这里只摆图标
                    Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = "设置",
                            tint = FathomColors.FgSoft,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FathomButton(
                text = "打开侧边栏",
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Ghost,
                onClick = { open = true },
            )
            Text(action, style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
        }
    }
}

/** 抽屉行：选中态自带强调底色，长标题自动省略。 */
@Composable
private fun FathomDrawerItemSample() {
    FathomCard {
        Column(
            Modifier.padding(FathomSpace.sm),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
        ) {
            FathomDrawerItem("组件库", selected = true, onClick = {})
            FathomDrawerItem("接口", selected = false, onClick = {})
            FathomDrawerItem("很长很长的一条菜单标题，超出会自动省略", selected = false, onClick = {})
        }
    }
}

/** 数字过渡：只滚数字，前后缀原地不动。 */
@Composable
private fun AnimatedNumberSample() {
    var used by remember { mutableIntStateOf(128) }
    Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.md)) {
        AnimatedNumber(
            value = used.toString(),
            prefix = "已使用 ",
            suffix = " MB",
            style = MaterialTheme.typography.titleMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(
                text = "变大",
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Ghost,
                onClick = { used += 64 },
            )
            FathomButton(
                text = "变小",
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Ghost,
                onClick = { used -= 64 },
            )
        }
    }
}
