package com.lbzz.servicemanager.ui.feature.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lbzz.guard.components.EmptyHint
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.MarkdownView
import com.lbzz.guard.components.MessageBubble
import com.lbzz.guard.components.ToolLine
import com.lbzz.guard.components.files.isHtmlFile
import com.lbzz.guard.components.springIn
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.components.ProcessPanelView
import com.lbzz.servicemanager.ui.data.body
import com.lbzz.servicemanager.ui.shell.LocalGuardNav
import com.lbzz.servicemanager.ui.shell.Route
import com.lbzz.servicemanager.ui.shell.inlinePaths
import com.lbzz.servicemanager.ui.shell.openHtmlFile
import com.lbzz.servicemanager.ui.shell.openLink
import com.lbzz.servicemanager.ui.shell.rememberLinkOpener
import kotlinx.coroutines.launch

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
            // 行内只留一行摘要，完整原文跟着走：点开这一行才看得全（面板不做第二份数据源）
            val full = line.text
            ProcessPanelView.Row(
                iconRes = if (line.role == "thought") R.drawable.ic_brain else toolIconRes(line.raw, line.title),
                name = if (line.role == "thought") "思考" else ChatDictionary.toolTitle(line.title),
                detail = full,
                running = running && line === lines.last(),
                full = full,
                key = line.key,
            )
        }
    }
    AndroidView(
        factory = { panel },
        modifier = modifier.fillMaxWidth(),
        update = { view ->
            view.onExpandedChange = { expanded -> if (expanded) onExpand() }
            view.onRowExpand = onExpand
            view.setRunning(running)
            view.setRows(rows, totalCount = lines.size)
        },
    )
}

@Composable
internal fun ChatLine(
    line: Line,
    live: Boolean = false,
    /** 这一条是现场长出来的（刚发的气泡、现场落下的 AI 内容）：弹进来，而不是硬邦邦摆在那儿。 */
    enter: Boolean = false,
    /** 长按用户气泡：报出它自己的位置，玻璃操作面板由页面统一摆（撤回 / 引用）。 */
    onLongPress: ((BubbleAnchor) -> Unit)? = null,
) {
    // 正文里的文件链接要能点开：落点规则见 rememberLinkOpener（文件进阅读页、站外进浏览器）。
    // 回答常把同目录下的一串产物按裸文件名列出，识别到的只是名字——落点按同段正文里的路径补全。
    val names = remember(line.text) { inlinePaths(line.text) }
    val openLink = rememberLinkOpener(names)
    // 用户气泡自己带弹簧（原点右下，像从发送键弹出来）；AI 这边的行在这里统一套一层，
    // 原点左下：内容是从助手那一侧长出来的。历史回填的行走 [enter] = false，照旧直接摆。
    if (line.role == "user") {
        UserBubble(line.text, enter = enter, onLongPress = onLongPress)
        return
    }
    Box(
        Modifier.springIn(enabled = enter, key = line.key, origin = TransformOrigin(0f, 1f)),
    ) {
        when (line.role) {
            "assistant" -> {
                val (body, images) = remember(line.text) { ChatImages.split(line.text) }
                Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
                    if (body.isNotBlank()) StreamingBody(body, live = live, onLink = openLink)
                    images.forEach { ref ->
                        ChatInlineImage(
                            path = ref.path,
                            alt = ref.alt,
                            onOpen = { openLink(ref.path) },
                        )
                    }
                }
            }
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
}

/**
 * 助手正文：正在流式的那一条「逐字长出来」，其余（历史、已完成的回答）整段直接显示。
 *
 * 问题出在数据节奏上：增量按 90ms 合批落盘，每次都是整段字符串替换，
 * 屏幕上是每 90ms 砸一块上去，不是逐字。这里把「已收到」和「已画出」拆成两个量——
 * 收到的照旧按批跳，画出的按 60 字/秒往目标追，落后就加速，于是中间没有块状空档。
 *
 * 只截断字符串，不碰 MarkdownView：同一段正文前缀在它内部命中解析缓存，
 * 多出来的代价只是一次前缀比较。[live] 为 false 时不建任何动画，直接给全文。
 */
@Composable
private fun StreamingBody(text: String, live: Boolean, onLink: (String) -> Unit) {
    // 只有「第一次见到它时就在流」的正文才走逐字；历史消息、已完成的回答整段直接给。
    // 用 remember 记首次值：本轮结束时 live 变 false，但这里仍是 true，
    // 于是收尾那几个字会继续追平，而不是一下跳到全文。
    val animate = remember { live }
    if (!animate) {
        MarkdownView(text, onLink = onLink)
        return
    }
    // 已画到第几个字。用普通 remember：滚出屏幕被回收时状态丢掉是好事——
    // 回来重进这一条时 [animate] 仍是 true，但首帧就有一大段，走下面的续传分支只补尾巴。
    var shown by remember { mutableFloatStateOf(0f) }
    val goal = text.length

    LaunchedEffect(goal) {
        // 首帧就已经有一大段：这条不是从头长起来的（重连回填/续传），
        // 只补最后几十个字，别把整段重播一遍。
        if (shown == 0f && goal > STREAM_RESUME_CHARS) shown = (goal - STREAM_RESUME_TAIL).toFloat()
        // 追平就退出，不常驻空转；下一条增量改了 goal 会重新进这里
        var last = withFrameNanos { it }
        while (shown < goal) {
            withFrameNanos { now ->
                // 真实帧间隔：120Hz 屏不会跑成两倍速；掉帧时封顶 50ms，避免一帧跳一大截
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                val behind = goal - shown
                // 落后越多追得越快，封顶 400 字/秒；正常节奏下就是 60 字/秒匀速
                val cps = (STREAM_BASE_CPS * (1f + behind / 40f)).coerceAtMost(STREAM_MAX_CPS)
                shown = (shown + cps * dt).coerceAtMost(goal.toFloat())
            }
        }
    }
    // 取整后截断：不显示半个字（半个字宽度为 0，白触发一次重排）
    MarkdownView(text.take(shown.toInt().coerceIn(0, goal)), onLink = onLink)
}

/** 逐字显现的基础速度（字/秒）：60 是"跟手"档，仍看得出是逐字（2026-11-28 用户定）。 */
private const val STREAM_BASE_CPS = 60f

/** 追赶速度上限（字/秒）：模型猛吐时别让屏幕永远落后。 */
private const val STREAM_MAX_CPS = 400f

/** 首次进场就超过这么多字，判为"不是从头长起来的"（续传/重连回填），不做整段重播。 */
private const val STREAM_RESUME_CHARS = 120

/** 判为续传时，从末尾往回只补这么多个字。 */
private const val STREAM_RESUME_TAIL = 40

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

/**
 * 每一轮正文底下那枚「复制」挂在哪一项：返回「本轮收尾那一项的 key → 该轮所有正文行」。
 *
 * 每轮都挂（2026-12-06 用户定：往上翻历史时也想把任意一轮拿走），只在轮次正常收尾时给；
 * 打断、出错、熔断的那一轮没有可复制的完整回答。
 *
 * 锚点取「本轮最后一个渲染项」而不是最后一段正文：一轮常常是「正文 → 工具面板 → 正文」，
 * 图标要贴在本轮最末，不能插在正文和过程面板中间。
 *
 * 一轮里可能有好几段正文，按出现顺序拼起来才是整段回答（[joinAnswer]）。
 *
 * 最后一轮还在跑（[live]）时不给：正文还在长，复制到的是半截。
 *
 * 只认角色、不读正文（note 那两行例外）：流式增量每 90ms 一次，正文一读进来，
 * 本函数就会跟着整段历史重算；拼正文留到绘图那一行自己做。
 */
internal fun copyableTurns(items: List<ChatItem>, live: Boolean): Map<String, List<Line>> {
    val out = HashMap<String, List<Line>>()
    val parts = ArrayList<Line>()
    var broken = false
    var anchor: String? = null
    fun flush(skip: Boolean) {
        val key = anchor
        if (!skip && !broken && key != null && parts.isNotEmpty()) out[key] = parts.toList()
        parts.clear()
        anchor = null
        broken = false
    }
    for (item in items) {
        val line = (item as? ChatItem.One)?.line
        if (line != null && line.role == "user") {
            flush(skip = false)
            continue
        }
        // 「加载更早」是列表头的动作行，不属于任何一轮，别让它当锚点
        if (line != null && line.role == "loadmore") continue
        if (line != null) {
            when (line.role) {
                "abort", "fuse", "error" -> broken = true
                "note" -> if (line.text.contains("已打断") || line.text.contains("熔断")) broken = true
                "assistant" -> parts.add(line)
            }
        }
        anchor = when (item) {
            is ChatItem.One -> item.line.key
            is ChatItem.Proc -> item.key
        }
    }
    flush(skip = live)
    return out
}

/** 把一轮里的几段正文拼成整段回答（段落之间空一行，和正文原样一致）。 */
internal fun joinAnswer(parts: List<Line>): String =
    parts.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")

/**
 * 正文下面的「复制」：靠左摆一枚小图标，点一下把这一轮的整段回答写进剪贴板。
 *
 * 取代原来的「—— 已结束 ——」标记行（2026-12-06 用户定）：终态本身没什么可看的，
 * 有用的动作是「把这段话拿走」。形态是一枚裸图标（无底板、无边框）：
 * 它不是主要动作，摆成按钮会抢正文的注意力。
 */
@Composable
internal fun CopyAnswerRow(text: String, onCopied: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = FathomSpace.xxs),
        contentAlignment = Alignment.CenterStart,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_copy),
            contentDescription = "复制这段回答",
            tint = FathomColors.MutedDim,
            modifier = Modifier
                .size(FathomSpace.xl)
                .clip(RoundedCornerShape(FathomRadius.row))
                .clickable {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    if (cm != null && text.isNotBlank()) {
                        cm.setPrimaryClip(ClipData.newPlainText("回答", text))
                        Haptics.softTap(view)
                        onCopied()
                    }
                }
                .padding(FathomSpace.xxs),
        )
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UserBubble(
    text: String,
    /** 刚发出来的这一条：从右下角（发送键那一侧）弹进来。 */
    enter: Boolean = false,
    /** 长按气泡：报出自己在根坐标系里的矩形，由页面层把玻璃操作面板摆到它上方。 */
    onLongPress: ((BubbleAnchor) -> Unit)? = null,
) {
    val nav = LocalGuardNav.current
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val (body, marks) = remember(text) { ChatExtras.splitAttachTags(text) }
    var bounds by remember { mutableStateOf(BubbleAnchor(0, 0, 0, 0)) }
    Column(
        Modifier
            .fillMaxWidth()
            .springIn(enabled = enter, key = text, origin = TransformOrigin(1f, 1f)),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(FathomSpace.xs),
    ) {
        if (body.isNotBlank()) {
            if (onLongPress != null) {
                // 长按只点亮气泡本体：热区包在气泡外面，指示不铺涟漪（长条涟漪像整行被选中）。
                // 长按的触觉由组件自己发，这里关掉 combinedClickable 那次，否则会连震两下。
                Box(
                    Modifier
                        .onGloballyPositioned { coords ->
                            val at = coords.positionInRoot()
                            bounds = BubbleAnchor(
                                left = at.x.toInt(),
                                top = at.y.toInt(),
                                right = (at.x + coords.size.width).toInt(),
                                bottom = (at.y + coords.size.height).toInt(),
                            )
                        }
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            hapticFeedbackEnabled = false,
                            onClick = {},
                            onLongClick = {
                                // 玻璃按钮弹出来那一下震一次（浮层展开的触觉归触发处，与 FathomMenu 同一口径）
                                Haptics.tap(view)
                                onLongPress(bounds)
                            },
                        ),
                ) {
                    MessageBubble(body, mine = true)
                }
            } else {
                MessageBubble(body, mine = true)
            }
        }
        marks.forEach { mark ->
            val path = mark.path
            if (mark.image && path != null) {
                ChatInlineImage(
                    path = path,
                    alt = mark.name,
                    onOpen = {
                        nav.push(Route("reader:$path", mark.name.ifBlank { path.substringAfterLast('/') }))
                    },
                )
            } else {
                SentAttachmentChip(
                    name = mark.name,
                    image = mark.image,
                    model = mark.isModel,
                    onClick = path?.let { file ->
                        when {
                            isHtmlFile(file) -> { { scope.launch { openHtmlFile(context, file) } } }
                            mark.isModel -> { { scope.launch { openLink(context, nav, file) } } }
                            else -> {
                                {
                                    nav.push(
                                        Route("reader:$file", mark.name.ifBlank { file.substringAfterLast('/') }),
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

/**
 * 已发出去的附件：只展示，不带叉（发出去的不可摘）。
 *
 * 图片用「图」标并可点开阅读页预览（2026-11-18 用户定）；没有电脑侧路径的老记录只显示名字。
 */
@Composable
internal fun SentAttachmentChip(name: String, image: Boolean, model: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.Card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            when {
                model -> "链"
                image -> "图"
                else -> "文"
            },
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
// ---- 排队待发（任务在跑时发出的后续消息） ----

/**
 * 一条还没投递的排队消息：挂在输入框上方，点 × 撤销。
 * 与附件条同一套尺寸口径，但左边那颗字是「排」，一眼分得清是排队不是附件。
 */
@Composable
internal fun QueuedChip(item: QueuedMessage, onCancel: () -> Unit) {
    val preview = item.text.lineSequence().firstOrNull()?.trim().orEmpty().ifBlank {
        if (item.files.isNotEmpty()) "附件 ×${item.files.size}" else "（空消息）"
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.Card)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "排",
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.Accent,
        )
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            preview,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.Muted,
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
                .clickable(onClick = onCancel)
                .padding(FathomSpace.xxs),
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
            when {
                item.refUrl != null -> "链"
                item.image -> "图"
                else -> "文"
            },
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
