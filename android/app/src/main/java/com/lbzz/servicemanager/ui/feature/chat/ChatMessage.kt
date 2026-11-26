package com.lbzz.servicemanager.ui.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lbzz.guard.components.EmptyHint
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.MarkdownView
import com.lbzz.guard.components.MessageBubble
import com.lbzz.guard.components.ToolLine
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.components.ProcessPanelView
import com.lbzz.servicemanager.ui.data.body
import com.lbzz.servicemanager.ui.shell.LocalGuardNav
import com.lbzz.servicemanager.ui.shell.Route
import com.lbzz.servicemanager.ui.shell.rememberLinkOpener

/**
 * 消息流渲染：一条时间线怎么画（气泡、工作过程面板、终态标记、已发附件 chip）。
 *
 * 2026-11-26 审计从 ChatScreen.kt 拆出。
 */
// ---- 消息 ----

/**
 * 消息流的一条渲染项：普通一行，或一段「工作过程」（连续的工具/思考行折成一块面板）。
 *
 * 旧版聊天页里过程是抽屉（头部「已使用 N 个工具」，展开逐条列），不是散在一地的工具行；
 * 这里按同样的口径把连续的 thought/tool 行收成一段，交给 [ProcessPanel] 渲染。
 */
internal sealed class ChatItem {
    class One(val line: Line) : ChatItem()
    class Proc(val key: String, val lines: List<Line>) : ChatItem()
}

internal fun groupChatItems(lines: List<Line>): List<ChatItem> {
    val out = ArrayList<ChatItem>(lines.size)
    var run: MutableList<Line>? = null
    for (line in lines) {
        if (line.role == "thought" || line.role == "tool") {
            if (run == null) run = ArrayList()
            run.add(line)
        } else {
            run?.let { out.add(ChatItem.Proc(it.first().key, it)) }
            run = null
            out.add(ChatItem.One(line))
        }
    }
    run?.let { out.add(ChatItem.Proc(it.first().key, it)) }
    return out
}

/** 过程行的小图标：按引擎原名（raw）分类，原名缺失时按中文动作名兜底；未知回退扳手。 */
internal fun toolIconRes(raw: String, title: String): Int {
    val n = raw.lowercase()
    fun hit(vararg k: String) = k.any { n.contains(it) }
    fun zh(vararg k: String) = k.any { title.contains(it) }
    return when {
        hit("bash", "shell", "execute", "terminal", "cmd", "powershell") ||
            zh("执行命令", "终端") -> R.drawable.ic_terminal
        hit("memory") || zh("记忆") -> R.drawable.ic_memory
        hit("market", "stock", "quote") || zh("行情") -> R.drawable.ic_tools_stock
        hit("bili", "video") || zh("视频") -> R.drawable.ic_play
        hit("build", "install", "apk") || zh("装机", "构建") -> R.drawable.ic_tool_package
        hit("android", "adb", "device", "busy", "reconnect") || zh("设备", "手机") -> R.drawable.ic_phone
        hit("git") || zh("资产仓库", "同步资产") -> R.drawable.ic_git_branch
        hit("secret", "key") || zh("密钥") -> R.drawable.ic_tool_key
        hit("schedule", "cron") || zh("定时") -> R.drawable.ic_tools_schedule
        hit("archive", "ledger") || zh("归档", "台账") -> R.drawable.ic_archive
        hit("skill") || zh("技能") -> R.drawable.ic_tool_skill
        hit("session") || zh("会话") -> R.drawable.ic_chat
        hit("doc") || zh("文档") -> R.drawable.ic_tools_docs
        hit("component") || zh("组件") -> R.drawable.ic_tools_folder
        hit("practice", "exam") || zh("练习", "题库", "真题") -> R.drawable.ic_tools_chess
        hit("tts", "voice", "audio", "speech") || zh("语音", "朗读") -> R.drawable.ic_tools_voice
        hit("catalog") || zh("能力清单") -> R.drawable.ic_layout_grid
        hit("todo") || zh("任务清单") -> R.drawable.ic_check_square
        hit("subagent", "task", "agent") || zh("子任务") -> R.drawable.ic_tool_agent
        hit("websearch") || zh("网页搜索", "联网") -> R.drawable.ic_globe
        hit("webfetch", "fetch", "http") || zh("抓取", "网页") -> R.drawable.ic_tool_link
        hit("search", "grep", "query") || zh("搜索", "检索") -> R.drawable.ic_search
        hit("help", "guide") || zh("自述", "帮助") -> R.drawable.ic_tools_finger
        hit("find", "glob", "list", "dir", "tree") || n == "ls" || zh("查找", "目录", "列文件") -> R.drawable.ic_file_dir
        hit("write", "create") || zh("写入", "新建") -> R.drawable.ic_tool_write
        hit("edit", "patch", "replace") || zh("修改", "编辑") -> R.drawable.ic_pencil
        hit("read") || zh("读取") -> R.drawable.ic_tool_read
        hit("codemode") || zh("调用守护工具") -> R.drawable.ic_cpu
        else -> R.drawable.ic_wrench
    }
}

/**
 * 「工作过程」面板：View 层 [ProcessPanelView] 已经照旧版的抽屉做完（计数头 + 展开逐条 + 呼吸），
 * 这里只负责把当前这段行喂进去，不再造第二份实现。
 *
 * 只渲染最后 5 条（面板内部有高度上限、不滚动），头部仍报总条数。
 * 展开时通过 [onExpand] 通知外层把面板底边拉进可视区（面板自己不知道列表滚到哪了）。
 */
@Composable
internal fun ProcessPanel(
    lines: List<Line>,
    running: Boolean,
    modifier: Modifier = Modifier,
    onExpand: () -> Unit = {},
) {
    val context = LocalContext.current
    val panel = remember { ProcessPanelView(context) }
    // 行模型只跟 lines/running 有关：每帧重组都重新 new 一遍 Row 再交给视图比较，
    // 等于白算；这里钉死，视图侧 hash 比较才能真正短路。
    val rows = remember(lines, running) {
        lines.takeLast(5).map { line ->
            ProcessPanelView.Row(
                iconRes = if (line.role == "thought") R.drawable.ic_brain else toolIconRes(line.raw, line.title),
                name = if (line.role == "thought") "思考" else ChatDictionary.toolTitle(line.title),
                detail = line.text,
                running = running && line === lines.last(),
            )
        }
    }
    AndroidView(
        factory = { panel },
        modifier = modifier.fillMaxWidth(),
        update = { view ->
            view.onExpandedChange = { expanded -> if (expanded) onExpand() }
            view.setRunning(running)
            view.setRows(rows, totalCount = lines.size)
        },
    )
}

@Composable
internal fun ChatLine(line: Line) {
    // 正文里的文件链接要能点开：落点规则见 rememberLinkOpener（文件进阅读页、站外进浏览器）
    val openLink = rememberLinkOpener()
    when (line.role) {
        "user" -> UserBubble(line.text)
        "assistant" -> MarkdownView(line.text, onLink = openLink)
        "tool" -> if (line.title.isBlank()) {
            // 历史里的工具行已由守护拼好（⚙ 动作：目标 · 完成/出错），直接照原文显示
            Text(
                line.text,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        } else {
            ToolLine(
                title = ChatDictionary.toolTitle(line.title),
                detail = line.text,
                state = line.state,
            )
        }
        "thought" -> Text(
            line.text,
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.MutedDim,
        )
        "error" -> Text(
            line.text,
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Red,
        )
        "abort" -> AbortMark()
        "fuse" -> FuseMark(line.text)
        "note" -> if (line.text == "—— 已打断 ——") AbortMark() else EmptyHint(line.text)
        else -> EmptyHint(line.text)
    }
}

/** 终态标记行：红字居中，与「已结束」同款形态（旧版 note 渲染的例外）。 */
@Composable
internal fun AbortMark() {
    Text(
        "—— 已打断 ——",
        style = MaterialTheme.typography.bodySmall,
        color = FathomColors.Red,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 熔断提示：黄字居中，下面补一句原因（老记录/没带原因时只留标记）。 */
@Composable
internal fun FuseMark(reason: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "—— 熔断续跑 ——",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Amber,
            textAlign = TextAlign.Center,
        )
        if (reason.isNotBlank()) {
            Text(
                reason,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.MutedDim,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 顶部「加载更早」：点一下往守护翻一页更早的轮次。 */
@Composable
internal fun LoadMoreRow(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .clickable(onClick = onClick)
            .padding(vertical = FathomSpace.md),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Accent,
        )
    }
}

@Composable
internal fun UserBubble(text: String) {
    val nav = LocalGuardNav.current
    val (body, marks) = remember(text) { ChatExtras.splitAttachTags(text) }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(FathomSpace.xs),
    ) {
        if (body.isNotBlank()) MessageBubble(body, mine = true)
        marks.forEach { mark ->
            SentAttachmentChip(
                name = mark.name,
                image = mark.image,
                onClick = mark.path?.let { path ->
                    { nav.push(Route("reader:$path", mark.name.ifBlank { path.substringAfterLast('/') })) }
                },
            )
        }
    }
}

/**
 * 已发出去的附件：只展示，不带叉（发出去的不可摘）。
 *
 * 图片用「图」标并可点开阅读页预览（2026-11-18 用户定）；没有电脑侧路径的老记录只显示名字。
 */
@Composable
internal fun SentAttachmentChip(name: String, image: Boolean, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.Card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (image) "图" else "文",
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.Accent,
        )
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            name,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 168.dp),
        )
    }
}
// ---- 附件 ----

@Composable
internal fun AttachmentChip(item: ChatAttachment, onRemove: () -> Unit) {
    val failed = item.err != null
    val label = when {
        item.uploading -> "${item.name} · 上传中…"
        failed -> "${item.name} · ${item.err}"
        else -> item.name
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.Card)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (item.image) "图" else "文",
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.Accent,
        )
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (failed) FathomColors.Red else FathomColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 168.dp),
        )
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            "×",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.MutedDim,
            modifier = Modifier
                .clickable(onClick = onRemove)
                .padding(FathomSpace.xxs),
        )
    }
}
