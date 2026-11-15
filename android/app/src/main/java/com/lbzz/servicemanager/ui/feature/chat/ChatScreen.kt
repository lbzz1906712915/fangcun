package com.lbzz.servicemanager.ui.feature.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.lbzz.guard.components.EmptyHint
import com.lbzz.guard.components.GuardColors
import com.lbzz.guard.components.GuardDuration
import com.lbzz.guard.components.GuardRadius
import com.lbzz.guard.components.GuardSpace
import com.lbzz.guard.components.MessageBubble
import com.lbzz.guard.components.Motion
import com.lbzz.guard.components.PillButton
import com.lbzz.guard.components.ScrollPause
import com.lbzz.guard.components.PillTone
import com.lbzz.guard.components.ToolLine
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.components.ChatEmptyState
import com.lbzz.guard.components.MarkdownView
import com.lbzz.servicemanager.ui.components.ProcessPanelView
import com.lbzz.guard.components.prewarmMarkdown
import com.lbzz.servicemanager.ui.data.ChatApi
import com.lbzz.servicemanager.ui.data.ChatEvent
import com.lbzz.servicemanager.ui.data.ChatQuestion
import com.lbzz.servicemanager.ui.data.ChatTool
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.body
import com.lbzz.servicemanager.ui.data.parseModels
import com.lbzz.servicemanager.ui.shell.LocalGuardNav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 聊天页（Compose 版），对照旧 buildChatPage 的布局与交互：
 * 顶部会话 chip 行（标题/进行中/等待/压缩水位）、模型入口、消息流、提问卡、附件条、输入行。
 *
 * 事件解析、轮次与工具动作名仍由守护侧归一；这里只维护当前会话的时间线，
 * 以及发送、停止、答题、删/分支/压缩、附件上传这几个用户动作。
 */
/**
 * 滚动让位闸（旧版实测定案：滚动中顺手换字本身就是负担）。
 *
 * 双击快滑之间 `isScrollInProgress` 会短暂为 false，只看它会漏检，
 * 所以再加一条"最近 250ms 有过滚动"。两条都过才允许落新正文。
 */
private class ScrollGate {
    @Volatile private var scrolling = false
    @Volatile private var lastScrollAt = 0L

    fun set(value: Boolean) {
        scrolling = value
        if (value) lastScrollAt = System.currentTimeMillis()
    }

    fun busy(): Boolean = scrolling || System.currentTimeMillis() - lastScrollAt < 250L
}

private class Line(
    val key: String,
    val role: String,          // user | assistant | thought | tool | error | abort | note
    text: String,
    val title: String = "",    // 工具行：动作名
) {
    var text by mutableStateOf(text)
    var state by mutableStateOf("done")   // 工具行：running | done | error
}

/** 等人工放行的权限框（permission.asked 是一次性事件，快照不带，只能靠事件流记）。 */
private class ChatPermission(
    val sessionId: String,
    val requestId: String,
)

private class ChatSession {
    var sessionId by mutableStateOf<String?>(null)
    var title by mutableStateOf("新会话")
    var busy by mutableStateOf(false)
    var inTurn by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var lastSeq by mutableLongStateOf(0L)
    var pending by mutableStateOf<List<ChatQuestion>>(emptyList())
    val permissions = mutableStateListOf<ChatPermission>()
    val lines = mutableStateListOf<Line>()

    /** key → 行索引：流式增量按 partId 找行，不能每来一个 delta 就扫全表。 */
    private val byKey = HashMap<String, Line>()

    /** 攒着的流式正文：delta 不逐条写状态，按帧合批落盘（见 ChatScreen 的合批协程）。 */
    private val streamBuf = LinkedHashMap<String, StringBuilder>()
    private val streamRole = HashMap<String, String>()

    /** 本轮是否已向用户显示过错误：收尾时不再补"（本轮没有回复）"，也不叠"已结束"。 */
    private var turnErrored by mutableStateOf(false)

    /** 本轮是否被打断：打断是终态，收尾时不再补"已结束"，避免两条标记并排。 */
    private var turnAborted by mutableStateOf(false)

    /** 历史行的 key 序号：翻页前插时不能和已有行重号。 */
    private var histSeq = 0L

    fun addHistoryLine(role: String, text: String) {
        lines.add(Line("hist:${histSeq++}", role, text))
    }

    fun nextHistKey(): Long = histSeq++

    private fun find(key: String): Line? = byKey[key]

    private fun track(line: Line) {
        lines.add(line)
        byKey[line.key] = line
    }

    private fun drop(line: Line) {
        lines.remove(line)
        byKey.remove(line.key)
    }

    /** 流式正文先入缓冲；同一个 part 的多条 delta 合成一次状态写入。 */
    fun bufferDelta(key: String, part: String, delta: String) {
        streamBuf.getOrPut(key) { StringBuilder() }.append(delta)
        val role = streamRole.getOrPut(key) { if (part == "reasoning") "thought" else "assistant" }
        // 占位行在这里就建：正文要等合批才落盘，行本身得按到达顺序先站好位，
        // 否则中间夹了工具行，正文会被补到列表末尾去。
        if (find(key) == null) track(Line(key, role, ""))
    }

    /** 把攒下的正文写进行里；返回这一批是否有内容变化。 */
    fun flushDeltas(): Boolean {
        if (streamBuf.isEmpty()) return false
        var wrote = false
        val it = streamBuf.entries.iterator()
        while (it.hasNext()) {
            val (key, sb) = it.next()
            if (sb.isEmpty()) {
                it.remove()
                streamRole.remove(key)
                continue
            }
            val text = sb.toString()
            sb.setLength(0)
            val line = find(key)
            if (line != null) line.text += text else track(Line(key, streamRole[key] ?: "assistant", text))
            wrote = true
        }
        return wrote
    }

    /** 换会话/断线重连时丢掉半截缓冲，别把上一段正文接到新列表上。 */
    fun dropStreamBuffers() {
        streamBuf.clear()
        streamRole.clear()
    }

    fun seedTool(tool: ChatTool) {
        val key = "tool:${tool.id}"
        val existing = find(key)
        if (existing != null) {
            existing.state = tool.state.ifBlank { "running" }
            if (tool.detail.isNotBlank()) existing.text = tool.detail
            return
        }
        track(
            Line(key = key, role = "tool", text = tool.detail, title = tool.name)
                .also { it.state = tool.state.ifBlank { "running" } },
        )
    }

    fun clear(newId: String?) {
        sessionId = newId
        title = if (newId == null) "新会话" else newId
        lines.clear()
        byKey.clear()
        dropStreamBuffers()
        pending = emptyList()
        permissions.clear()
        turnErrored = false
        turnAborted = false
        histSeq = 0
        busy = false
        inTurn = false
        loading = false
    }

    fun addError(text: String) {
        lines.add(Line("error:${System.nanoTime()}", "error", text))
    }

    /** 上一轮的「已结束/已打断」不能压在新发言下面继续杵着。 */
    fun dropTrailingEndNote() {
        while (true) {
            val last = lines.lastOrNull() ?: return
            val terminal = last.role == "note" || last.role == "abort"
            if (terminal && (last.text == "—— 已结束 ——" || last.text == "—— 已打断 ——")) {
                lines.remove(last)
            } else {
                return
            }
        }
    }

    /**
     * 用户按下停止（或电脑端传来打断）时先打标记：服务端的 idle 常常比 abort 回包先到，
     * 先落「已结束」再补「已打断」就会出现两条终态。标记打上后收尾只保留「已打断」。
     */
    fun markAborted() {
        turnAborted = true
        dropTrailingEndNote()
    }

    fun apply(event: ChatEvent) {
        if (event.seq > lastSeq) lastSeq = event.seq
        val mine = sessionId
        if (event.sessionId.isNotBlank() && mine != null && event.sessionId != mine) return
        if (mine == null) return
        when (event.type) {
            "status" -> when (event.status) {
                "busy", "retry" -> {
                    // 新一轮开跑：上一轮收尾留的「已结束/已打断」退场，错误标记按轮重置
                    if (!busy) {
                        turnErrored = false
                        turnAborted = false
                        dropTrailingEndNote()
                    }
                    busy = true
                    inTurn = true
                }
                "idle" -> finishTurn()
                "error" -> {
                    busy = false
                    turnErrored = true
                    if (ChatExtras.isAbortError(event.error)) {
                        // 被打断（含电脑端触发）：与「已结束」同款标记，红字；本地已落过就不叠
                        turnAborted = true
                        dropTrailingEndNote()
                        val shown = lines.lastOrNull()?.let {
                            it.role == "abort" || (it.role == "note" && it.text == "—— 已打断 ——")
                        } == true
                        if (!shown) {
                            lines.add(Line("abort:${System.nanoTime()}", "abort", "—— 已打断 ——"))
                        }
                    } else if (event.error.isNotBlank()) {
                        addError(ChatExtras.errorText(event.error))
                    }
                    finishTurn(errored = true)
                }
            }
            "tool" -> {
                inTurn = true
                val key = "tool:${event.toolId}"
                val existing = find(key)
                if (existing != null) {
                    existing.state = event.state.ifBlank { "running" }
                    if (event.detail.isNotBlank()) existing.text = event.detail
                } else {
                    track(
                        Line(
                            key = key,
                            role = "tool",
                            text = event.detail,
                            title = event.toolName,
                        ).also { it.state = event.state.ifBlank { "running" } },
                    )
                }
            }
            "message" -> {
                inTurn = true
                val key = "part:${event.partId}"
                if (event.state == "start") {
                    if (find(key) == null) {
                        track(
                            Line(key, if (event.part == "reasoning") "thought" else "assistant", ""),
                        )
                    }
                } else if (event.delta.isNotEmpty()) {
                    bufferDelta(key, event.part, event.delta)
                }
            }
            "question" -> {
                pending = when (event.state) {
                    "asked" -> pending.filterNot { it.requestId == event.requestId } + event.questions
                    else -> pending.filterNot { it.requestId == event.requestId }
                }
            }
            "permission" -> {
                if (event.state == "asked") {
                    if (permissions.none { it.requestId == event.requestId }) {
                        permissions.add(ChatPermission(event.sessionId, event.requestId))
                    }
                } else {
                    val had = permissions.any { it.requestId == event.requestId }
                    permissions.removeAll { it.requestId == event.requestId }
                    if (had) {
                        // 终态文案与旧版一致；具体放行方式契约没透出，只记结果
                        lines.add(Line("note:${System.nanoTime()}", "note", "权限确认已处理"))
                    }
                }
            }
        }
    }

    /**
     * 轮次收尾的唯一出口：剪掉空正文，没有回复就说一句，最后落一条「已结束」；
     * 出错/用户打断不叠「已结束」，错误行本身就是终态。
     */
    fun finishTurn(errored: Boolean = false) {
        if (!inTurn) {
            busy = false
            return
        }
        // 收尾前把缓冲落定，否则「有没有回复」会按半截正文判断
        flushDeltas()
        inTurn = false
        busy = false
        // 轮次终态：挂在半空的提问与权限框一起作废（旧版同一口径）
        pending = emptyList()
        permissions.clear()
        val bad = errored || turnErrored || turnAborted
        lines.forEach { if (it.role == "tool" && it.state == "running") it.state = "done" }
        lines.filter { it.role == "assistant" && it.text.isBlank() }.forEach { drop(it) }
        lines.lastOrNull { it.role == "assistant" }?.let { it.text = it.text.trim() }
        lines.filter { it.role == "assistant" && it.text.isBlank() }.forEach { drop(it) }
        val replied = lines.any { it.role == "assistant" && it.text.isNotBlank() }
        if (!replied && !bad) {
            lines.add(Line("note:${System.nanoTime()}", "note", "（本轮没有回复）"))
        }
        if (!bad) {
            lines.add(Line("note:${System.nanoTime()}", "note", "—— 已结束 ——"))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val nav = LocalGuardNav.current
    val scope = rememberCoroutineScope()
    val chat = remember { ChatSession() }
    val listState = rememberLazyListState()
    // 跟随=锁存开关：滑到真底就打开，用户把内容滑离底部就关。程序化落底期间不按位置改开关。
    var follow by remember { mutableStateOf(true) }
    val autoScrollDepth = remember { java.util.concurrent.atomic.AtomicInteger(0) }

    /**
     * 滚到真底（旧版 force 路径同口径）：大额滚动让列表自己钳到该帧滚动范围的真底，
     * 隔一帧再补一次，接住这期间又长出来的内容。
     * 不用 scrollToItem：一是 LazyColumn 的索引空间是 chatItems、拿 chat.lines 的序号会越界，
     * 二是末行比视口高时顶对齐只能跟到这一行的开头，永远差一截（旧版踩过的根因）。
     */
    suspend fun scrollToBottom() {
        autoScrollDepth.incrementAndGet()
        follow = true
        try {
            repeat(2) {
                runCatching { listState.scrollBy(1_000_000f) }
                withFrameNanos { }
            }
        } finally {
            autoScrollDepth.decrementAndGet()
        }
    }
    // 滚动让位：拖动/惯性中不落流式正文、点阵球与呼吸行停帧，帧预算整块给列表
    val scrollGate = remember { ScrollGate() }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            ScrollPause.chat(scrolling)
            scrollGate.set(scrolling)
        }
    }
    // 分组只在行增删（结构变化）时重算：读的是 role 与行数，不读正文，
    // 流式 delta 落盘不会带着整张列表重建。
    val chatItems by remember { derivedStateOf { groupChatItems(chat.lines) } }

    var input by remember { mutableStateOf("") }
    val drafts = remember { mutableStateMapOf<String, String>() }

    var sessions by remember { mutableStateOf<List<ChatSessionMeta>>(emptyList()) }
    var compactThreshold by remember { mutableStateOf(10) }
    var sessionsLoaded by remember { mutableStateOf(false) }
    var sessionsError by remember { mutableStateOf<String?>(null) }
    var histPages by remember { mutableStateOf(0) }
    var loadingOlder by remember { mutableStateOf(false) }
    var userSelected by remember { mutableStateOf(false) }
    var missingSid by remember { mutableStateOf<String?>(null) }
    var missingCount by remember { mutableStateOf(0) }
    var sessionGonePending by remember { mutableStateOf(false) }

    var running by remember { mutableStateOf<Set<String>>(emptySet()) }
    var waiting by remember { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var compacting by remember { mutableStateOf<Set<String>>(emptySet()) }
    var forking by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleting by remember { mutableStateOf<Set<String>>(emptySet()) }

    var notice by remember { mutableStateOf<String?>(null) }
    var reconnecting by remember { mutableStateOf(false) }
    // 首屏加载：快照 + 会话清单 + 最近一页正文取齐之前不画消息区。
    // 这样打开时不会先空一帧、再随着回包逐块跳出来，只留顶栏一行「加载中…」。
    var booting by remember { mutableStateOf(true) }
    var attachMenu by remember { mutableStateOf(false) }
    val lastEventAt = remember { mutableLongStateOf(System.currentTimeMillis()) }

    var modelCatalog by remember { mutableStateOf<com.lbzz.servicemanager.ui.data.ModelCatalog?>(null) }

    val bufferedEvents = remember { mutableListOf<ChatEvent>() }

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2600)
            notice = null
        }
    }

    fun saveDraft() {
        drafts[chat.sessionId ?: ""] = input
    }

    fun restoreDraft() {
        input = drafts[chat.sessionId ?: ""].orEmpty()
    }

    fun resetToNew() {
        saveDraft()
        chat.clear(null)
        histPages = 0
        loadingOlder = false
        input = drafts[""].orEmpty()
    }

    // 删除会话后要让清单重拉：openSession 定义在前，用 holder 前向接住（局部函数不能前向引用）
    var refreshSessions: (Boolean) -> Unit = {}

    fun openSession(meta: ChatSessionMeta, byUser: Boolean = true) {
        if (byUser) userSelected = true
        if (chat.sessionId == meta.id && chat.lines.isNotEmpty()) return
        saveDraft()
        chat.clear(meta.id)
        chat.title = meta.title
        chat.loading = true
        restoreDraft()
        scope.launch {
            val result = runCatching {
                // 只看最近三轮（旧版口径），更早的走顶部「加载更早」按页往前翻
                ChatExtras.historyPage(meta.id, 0, keepRunning = running.contains(meta.id))
            }
            result.onSuccess { page ->
                if (chat.sessionId != meta.id) return@onSuccess
                chat.lines.clear()
                histPages = 1
                if (page.older > 0) {
                    chat.lines.add(
                        Line(
                            "loadmore:${System.nanoTime()}",
                            "loadmore",
                            "加载更早（还有 ${page.older} 条）",
                        ),
                    )
                }
                page.lines.forEach { line -> chat.addHistoryLine(line.role, line.text) }
                chat.pending = page.pending
                if (page.title.isNotBlank()) chat.title = page.title
                chat.busy = running.contains(meta.id)
                chat.inTurn = chat.busy
                waiting = if (page.pending.isEmpty()) {
                    waiting - meta.id
                } else {
                    waiting + (meta.id to page.pending.map { it.requestId }.toSet())
                }
                // 打开会话直接落到底（旧版 force 口径）：前一个会话滚到哪不带过来
                scrollToBottom()
            }.onFailure { error ->
                if (chat.sessionId != meta.id) return@onFailure
                val message = error.message ?: "读取失败"
                if (message.contains("会话不存在")) {
                    resetToNew()
                    notice = "该会话已被删除，已切到新对话"
                    refreshSessions(false)
                } else {
                    chat.addError("会话记录读取失败：$message")
                }
            }
            if (chat.sessionId == meta.id) chat.loading = false
        }
    }

    /** 往前翻一页更早的轮次：整块前插，顶部「加载更早」按剩余条数重建。 */
    fun loadOlder() {
        val sid = chat.sessionId ?: return
        if (loadingOlder || histPages == 0) return
        loadingOlder = true
        val next = histPages
        scope.launch {
            runCatching { ChatExtras.historyPage(sid, next) }
                .onSuccess { page ->
                    if (chat.sessionId != sid) return@onSuccess
                    // 更早的轮次都已经收尾，翻页切片末尾的「已结束」不该插进对话中间
                    val sliced = page.lines.dropLastWhile {
                        it.role == "note" && it.text == "—— 已结束 ——"
                    }
                    chat.lines.removeAll { it.role == "loadmore" }
                    val head = ArrayList<Line>()
                    if (page.hasMore && page.older > 0) {
                        head.add(
                            Line(
                                "loadmore:${System.nanoTime()}",
                                "loadmore",
                                "加载更早（还有 ${page.older} 条）",
                            ),
                        )
                    }
                    sliced.forEach { head.add(Line("hist:${chat.nextHistKey()}", it.role, it.text)) }
                    if (head.isNotEmpty()) chat.lines.addAll(0, head)
                    histPages = next + 1
                }
                .onFailure { error ->
                    notice = "更早记录加载失败：${error.message ?: "守护没回应"}"
                }
            loadingOlder = false
        }
    }

    /**
     * resync 后静默回填：守护快照不含正文（契约是纯增量），
     * 断线期间丢掉的文本只能按已装页数重拉历史。内容没变就不动列表，避免白闪；
     * 轮次在跑时不动（与旧版一致，正文继续由事件流补）。
     */
    suspend fun refreshHistoryQuiet() {
        val sid = chat.sessionId ?: return
        if (chat.busy || chat.loading) return
        // 先把攒着的正文落定，否则「内容变没变」会拿半截文本去比，白白重拉一次
        chat.flushDeltas()
        val pages = histPages.coerceAtLeast(1)
        val fetched = ArrayList<ChatHistoryPage>()
        for (page in pages - 1 downTo 0) {
            val one = runCatching { ChatExtras.historyPage(sid, page) }.getOrNull() ?: return
            fetched.add(one)
        }
        if (chat.sessionId != sid || chat.busy) return
        val merged = ArrayList<Line>()
        if (fetched.first().older > 0) {
            merged.add(
                Line(
                    "loadmore:${System.nanoTime()}",
                    "loadmore",
                    "加载更早（还有 ${fetched.first().older} 条）",
                ),
            )
        }
        fetched.forEachIndexed { index, page ->
            // 更早的页都以「已结束」收尾，只有最新一页该保留这条终态标记
            val rows = if (index < fetched.lastIndex) {
                page.lines.dropLastWhile { it.role == "note" && it.text == "—— 已结束 ——" }
            } else {
                page.lines
            }
            rows.forEach { merged.add(Line("hist:${chat.nextHistKey()}", it.role, it.text)) }
        }
        val signature: (List<Line>) -> String = { list ->
            list.joinToString("\u0001") { "${it.role}\u0002${it.text}" }
        }
        if (signature(chat.lines) == signature(merged)) return
        // 整段换成守护原文：缓冲里指向旧行的半截文字一并丢掉
        chat.dropStreamBuffers()
        chat.lines.clear()
        chat.lines.addAll(merged)
        fetched.lastOrNull()?.let { last ->
            chat.pending = last.pending
            if (last.title.isNotBlank()) chat.title = last.title
        }
    }

    suspend fun loadSessions(openDefault: Boolean = false) {
        runCatching { ChatExtras.sessions() }
            .onSuccess { data ->
                sessions = data.list
                compactThreshold = data.compactThreshold
                sessionsError = null
                sessionsLoaded = true
                val current = chat.sessionId
                if (current != null && data.list.none { it.id == current }) {
                    if (missingSid != current) {
                        missingSid = current
                        missingCount = 0
                    }
                    missingCount++
                    // 连续两次清单里都找不到才认定外部删除（定时提炼会删自己那条），误判一次会白丢上下文
                    if (missingCount >= 2) {
                        if (chat.busy) {
                            sessionGonePending = true
                        } else {
                            resetToNew()
                            missingSid = null
                            missingCount = 0
                        }
                    }
                } else {
                    missingSid = null
                    missingCount = 0
                }
                if (openDefault && chat.sessionId == null && !userSelected) {
                    data.list.firstOrNull()?.let { openSession(it, byUser = false) }
                }
            }
            .onFailure { error ->
                // 刷新失败：已有清单就保留（数据是真的，只是可能过时）；从没读到才如实报错
                if (sessions.isEmpty()) sessionsError = error.message ?: "未连接守护"
                sessionsLoaded = true
            }
    }

    refreshSessions = { openDefault -> scope.launch { loadSessions(openDefault) } }

    suspend fun rebuild() {
        runCatching { ChatApi.snapshot() }.onSuccess { snap ->
            if (snap.seq > chat.lastSeq) chat.lastSeq = snap.seq
            chat.pending = snap.pending
            running = snap.sessions.filter { it.status == "busy" }.map { it.sessionId }.toSet()
            val mine = chat.sessionId ?: return@onSuccess
            if (chat.pending.isNotEmpty()) {
                waiting = waiting + (mine to chat.pending.map { it.requestId }.toSet())
            }
            snap.sessions.firstOrNull { it.sessionId == mine }?.let { live ->
                // 快照是权威，但"不忙"只能补漏错过的终态：发送后 20 秒内引擎可能尚未登记忙碌，
                // 这段窗口以本地运行态为准（2026-11-07 反证）
                val quiet = System.currentTimeMillis() - lastEventAt.longValue > 20_000
                if (chat.busy && live.status != "busy" && quiet) {
                    chat.finishTurn()
                } else {
                    chat.busy = live.status == "busy"
                    chat.inTurn = chat.busy
                }
                live.tools.forEach { chat.seedTool(it) }
            }
        }
    }

    fun handleEvent(event: ChatEvent) {
        val sid = event.sessionId
        if (event.type == "status" && sid.isNotBlank()) {
            if (event.status == "busy" || event.status == "retry") {
                running = running + sid
            } else {
                running = running - sid
                waiting = waiting - sid
            }
        }
        if (event.type == "question" && sid.isNotBlank()) {
            val current = waiting[sid].orEmpty()
            val next = if (event.state == "asked") current + event.requestId else current - event.requestId
            waiting = waiting + (sid to next)
        }
        // 权限框同样算「等用户」：别的会话也标黄点，当前会话才弹卡
        if (event.type == "permission" && sid.isNotBlank()) {
            val current = waiting[sid].orEmpty()
            val next = if (event.state == "asked") current + event.requestId else current - event.requestId
            waiting = waiting + (sid to next)
        }
        if (event.type == "session" && event.action == "deleted" && sid == chat.sessionId) {
            resetToNew()
            notice = "该会话已被删除，已切到新对话"
            scope.launch { loadSessions() }
            return
        }
        // 新会话发出后、prompt 回包还没拿到 id 的那几拍事件先压着，拿到 id 再按序补放
        if (chat.sessionId == null && chat.busy) {
            bufferedEvents.add(event)
            return
        }
        chat.apply(event)
        if (event.type == "status" && event.status == "idle" && sid == chat.sessionId) {
            if (sessionGonePending) {
                sessionGonePending = false
                resetToNew()
                missingSid = null
                missingCount = 0
            }
            scope.launch { loadSessions() }
        }
    }

    fun send() {
        if (chat.busy) return
        if (ChatAttachments.busyUploading) {
            notice = "附件还在上传，稍候"
            return
        }
        val text = input.trim()
        val ready = ChatAttachments.readyItems
        if (text.isEmpty() && ready.isEmpty()) return
        chat.dropTrailingEndNote()
        val tags = ready.joinToString("\n") { ChatExtras.attachTag(it.name) }
        val bubble = when {
            ready.isEmpty() -> text
            text.isEmpty() -> tags
            else -> "$text\n$tags"
        }
        chat.lines.add(Line("user:${System.nanoTime()}", "user", bubble))
        // 发出去就落底：用户刚发的这条必须看得见，哪怕此前停在历史里
        scope.launch { scrollToBottom() }
        chat.busy = true
        chat.inTurn = true
        lastEventAt.longValue = System.currentTimeMillis()
        input = ""
        drafts.remove(chat.sessionId ?: "")
        val sid = chat.sessionId
        val wasNew = sid == null
        val selected = modelCatalog?.let { catalog ->
            val saved = ChatExtras.readModel(context)
            catalog.effectiveSelection(saved?.first, saved?.second)
        } ?: ChatExtras.readModel(context)
        scope.launch {
            runCatching {
                ChatExtras.prompt(text, sid, ready, selected?.first, selected?.second)
            }.onSuccess { newId ->
                if (ready.isNotEmpty()) ChatAttachments.removeAll(ready)
                if (wasNew && newId.isNotBlank()) {
                    chat.sessionId = newId
                    if (chat.title == "新会话") {
                        chat.title = bubble.lineSequence().firstOrNull()?.trim()?.take(24)
                            ?.ifBlank { null } ?: "新会话"
                    }
                    running = running + newId
                    val replay = bufferedEvents.filter {
                        it.sessionId.isBlank() || it.sessionId == newId
                    }
                    bufferedEvents.clear()
                    replay.forEach { chat.apply(it) }
                }
                scope.launch { loadSessions() }
            }.onFailure { error ->
                bufferedEvents.clear()
                chat.busy = false
                chat.inTurn = false
                chat.addError(error.message ?: "连接失败，请稍后再试")
                scope.launch { loadSessions() }
            }
        }
    }

    fun abortTurn() {
        val sid = chat.sessionId
        if (sid.isNullOrBlank()) {
            notice = "这一轮还没拿到会话 id，稍后再按停止"
            return
        }
        scope.launch {
            // 先打打断标记：服务端 idle 常比 abort 回包先到，先落「已结束」就会两条并排
            chat.markAborted()
            runCatching { ChatApi.abort(sid) }
                .onSuccess {
                    running = running - sid
                    waiting = waiting - sid
                    // 事件流的「已打断」常比 abort 回包先到，落过就不叠第二条
                    chat.dropTrailingEndNote()
                    val shown = chat.lines.lastOrNull()?.let {
                        it.role == "abort" || (it.role == "note" && it.text == "—— 已打断 ——")
                    } == true
                    if (!shown) {
                        chat.lines.add(Line("abort:${System.nanoTime()}", "abort", "—— 已打断 ——"))
                    }
                    chat.finishTurn(errored = true)
                    scope.launch { loadSessions() }
                }
                .onFailure { error ->
                    notice = "打断失败：${error.message ?: "守护没回应"}"
                }
        }
    }

    fun deleteSession(meta: ChatSessionMeta) {
        if (meta.id in deleting) return
        deleting = deleting + meta.id
        scope.launch {
            runCatching { ChatExtras.deleteSession(meta.id) }
                .onSuccess {
                    sessions = sessions.filterNot { it.id == meta.id }
                    if (chat.sessionId == meta.id) resetToNew()
                    scope.launch { loadSessions() }
                }
                .onFailure { error -> notice = "删除失败：${error.message ?: "守护没回应"}" }
            deleting = deleting - meta.id
        }
    }

    fun forkSession(meta: ChatSessionMeta) {
        if (meta.id in forking) return
        forking = forking + meta.id
        scope.launch {
            runCatching { ChatExtras.forkSession(meta.id) }
                .onSuccess { newId ->
                    if (newId.isBlank()) {
                        notice = "创建分支失败：没拿到新会话"
                        scope.launch { loadSessions() }
                    } else {
                        notice = "已创建分支会话，上下文一致"
                        scope.launch { loadSessions() }
                        openSession(ChatSessionMeta(newId, "分支会话", "", 0, null, false))
                    }
                }
                .onFailure { error -> notice = "创建分支失败：${error.message ?: "守护没回应"}" }
            forking = forking - meta.id
        }
    }

    fun compactSession(meta: ChatSessionMeta) {
        if (meta.id in compacting) return
        compacting = compacting + meta.id
        scope.launch {
            runCatching { ChatExtras.compactSession(meta.id) }
                .onSuccess { ok ->
                    notice = if (ok) "已请求压缩，完成后消息流里会提示" else "压缩请求失败"
                }
                .onFailure { error -> notice = "压缩请求失败：${error.message ?: "守护没回应"}" }
            compacting = compacting - meta.id
            scope.launch { loadSessions() }
        }
    }

    /** 选完附件：先挂一条"上传中"占位，备好本机缓存再流式上传；失败把原因留在 chip 上。 */
    fun enqueueAttachment(uri: Uri, image: Boolean) {
        if (ChatAttachments.items.size >= ChatAttachments.MAX) {
            notice = "最多 ${ChatAttachments.MAX} 个附件"
            return
        }
        val item = ChatAttachment(
            name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "附件",
            image = image,
        )
        item.uploading = true
        ChatAttachments.items.add(item)
        scope.launch {
            val prepared = runCatching { ChatExtras.prepare(context, uri, image) }
            val file = prepared.getOrNull()
            if (file == null) {
                ChatAttachments.remove(item)
                notice = "附件读不出来：${prepared.exceptionOrNull()?.message ?: "?"}"
                return@launch
            }
            if (ChatExtras.tooLarge(file.file)) {
                file.file.delete()
                ChatAttachments.remove(item)
                notice = "文件超过 128 MB 上传上限"
                return@launch
            }
            item.name = file.displayName
            item.image = file.looksImage
            runCatching { GuardApi.upload(ChatExtras.uploadName(file.displayName), file.file) }
                .onSuccess { path ->
                    item.macPath = path
                    item.err = null
                }
                .onFailure { error -> item.err = error.message ?: "上传失败" }
            item.uploading = false
            file.file.delete()
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(ChatAttachments.MAX),
    ) { uris -> uris.forEach { enqueueAttachment(it, image = true) } }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris -> uris.forEach { enqueueAttachment(it, image = false) } }

    // 进页先取快照，再拉会话清单（默认打开最近一段），最后挂常驻事件流
    LaunchedEffect(Unit) {
        // 两趟取数串起来等完再撤「加载中…」：中途失败也让页面露面，错误由各自的空态/重连文案说
        runCatching { rebuild() }
        runCatching { loadSessions(openDefault = true) }
        // 历史正文的 Markdown 解析挪到后台预热：首帧只做文字排版，
        // 否则"加载中"一撤掉，那一帧要同时解析整页历史。
        val warm = chat.lines.filter { it.role == "assistant" }.map { it.text }
        withContext(Dispatchers.Default) { warm.forEach { prewarmMarkdown(it) } }
        booting = false
        val host = this
        while (true) {
            var failed = false
            runCatching {
                ChatApi.events(
                    chat.lastSeq.takeIf { it > 0 },
                    // 连接建立只代表 SSE 握手成功，不算恢复：真等到守护回一份快照
                    // （闲置会话不会有新事件）或首条事件，才撤掉「正在重连」。
                    onConnected = {
                        if (reconnecting) {
                            host.launch {
                                runCatching { ChatApi.snapshot() }.onSuccess {
                                    reconnecting = false
                                }
                            }
                        }
                    },
                ).collect { event ->
                    reconnecting = false
                    lastEventAt.longValue = System.currentTimeMillis()
                    if (event.type == "resync") {
                        rebuild()
                        refreshHistoryQuiet()
                    } else {
                        handleEvent(event)
                    }
                }
            }.onFailure { failed = true }
            if (failed) reconnecting = true
            // 断线后抓紧重连：守护侧心跳 15 秒一跳，失败一轮就立刻再来，别让「正在重连」白等
            delay(700)
        }
    }

    // 流式正文按 90ms 合批落盘：token 级写状态会让整页每帧重组，是滚动发涩的主因
    LaunchedEffect(Unit) {
        while (true) {
            delay(90)
            // 滚动让位（旧版同口径实测定案）：拖动或惯性中落正文，等于在滚动的帧上再塞一次
            // 重排，越滑越涩。让开整段滚动，抬手 250ms 后合并刷一次，一个字都不丢。
            if (scrollGate.busy()) continue
            chat.flushDeltas()
        }
    }

    // 会话清单读取失败时自己重试（旧版文案就是"自动重试中"，不能只是说说）
    LaunchedEffect(Unit) {
        while (true) {
            delay(8000)
            if (sessionsError != null) loadSessions()
        }
    }

    // 模型库：发送时按本地选择算出实际生效的 provider/model（模型入口已从聊天页移除，
    // 选择在「模型」页做，这里只读）
    LaunchedEffect(nav.stack.size) {
        // 模型库是启动期最大的一包 JSON：解析放 IO，别在首屏那几帧上抢时间
        runCatching { withContext(Dispatchers.IO) { parseModels(GuardApi.json("/api/v1/models").body()) } }
            .onSuccess { catalog -> modelCatalog = catalog }
    }

    // 静默不等于卡住（长工具、长思考本来就没有增量）。隔 5 秒看一次，超 90 秒没有事件
    // 就去要守护的权威快照，按会话真忙闲收尾；拉不到快照就继续等，重连会补 resync。
    LaunchedEffect(chat.busy) {
        var absentChecks = 0
        while (chat.busy) {
            delay(5000)
            if (!chat.busy) break
            if (System.currentTimeMillis() - lastEventAt.longValue <= 90_000) {
                absentChecks = 0
                continue
            }
            val snap = runCatching { ChatApi.snapshot() }.getOrNull() ?: continue
            val live = snap.sessions.firstOrNull { it.sessionId == chat.sessionId }
            if (live != null) {
                lastEventAt.longValue = System.currentTimeMillis()
                absentChecks = 0
                if (live.status != "busy") {
                    chat.finishTurn()
                    refreshHistoryQuiet()
                    scope.launch { loadSessions() }
                    break
                }
                continue
            }
            // 快照里认不到这个会话：桥重启后状态归零是常见现场。连续两次都认不到才收尾，
            // 免得新会话第一条事件还没到就被误判成已结束。
            if (++absentChecks >= 2) {
                chat.finishTurn()
                refreshHistoryQuiet()
                scope.launch { loadSessions() }
                break
            }
        }
    }

    // 跟随开关的位置口径：滚动中滑离底部就关，滑回底部就开（程序化落底不算，见 scrollToBottom）
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (scrolling, canForward) ->
                if (!scrolling || autoScrollDepth.get() > 0) return@collect
                follow = !canForward
            }
    }

    // 自动跟随底部：开关打开时，内容一变化就落到真底；用户把列表滑上去后不再拽。
    // 落底统一走 scrollToBottom 的大额自钳，不按行号顶对齐——长回复顶对齐只跟到开头。
    LaunchedEffect(Unit) {
        snapshotFlow { chat.lines.size to (chat.lines.lastOrNull()?.text?.length ?: 0) }
            .collect {
                if (chat.lines.isEmpty() || !follow) return@collect
                scrollToBottom()
            }
    }

    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding(),
    ) {
        // ---- 会话 chip 行（2026-11-14 用户定：加号固定在右端，与旧版新建会话钮同位置；
        //      chip 从左滑过左边缘时渐隐，不硬切） ----
        val chipState = rememberLazyListState()
        // 滚动位置只在真的跨过状态时通知一次；直接读会让整页跟着手指每帧重组
        val chipScrolled by remember {
            derivedStateOf {
                chipState.firstVisibleItemIndex > 0 || chipState.firstVisibleItemScrollOffset > 0
            }
        }
        val chipCanForward by remember { derivedStateOf { chipState.canScrollForward } }
        // 渐隐遮罩用静态 Brush：每次重组重建渐变等于每帧造着色器
        val fadeLeft = remember {
            Brush.horizontalGradient(0f to GuardColors.Bg, 1f to Color.Transparent)
        }
        val fadeRight = remember {
            Brush.horizontalGradient(0f to Color.Transparent, 1f to GuardColors.Bg)
        }
        val fadeTop = remember {
            Brush.verticalGradient(0f to GuardColors.Bg, 1f to Color.Transparent)
        }
        val fadeBottom = remember {
            Brush.verticalGradient(0f to Color.Transparent, 1f to GuardColors.Bg)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = GuardSpace.sm, bottom = GuardSpace.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(GuardSpace.pageEdge))
            Box(Modifier.weight(1f)) {
            LazyRow(
                state = chipState,
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(GuardSpace.sm),
                contentPadding = PaddingValues(end = GuardSpace.sm),
            ) {
                val error = sessionsError
                if (sessionsLoaded && error != null && sessions.isEmpty()) {
                    item {
                        StaticChip("会话读取失败：$error，自动重试中", GuardColors.Red)
                    }
                } else if (sessionsLoaded && sessions.isEmpty()) {
                    item { StaticChip("暂无会话", GuardColors.MutedDim) }
                }
                items(sessions, key = { it.id }) { meta ->
                    SessionChip(
                        meta = meta,
                        active = meta.id == chat.sessionId,
                        running = meta.id in running,
                        waiting = waiting[meta.id]?.isNotEmpty() == true,
                        compacting = meta.id in compacting,
                        compactPct = meta.contextPct?.takeIf {
                            it >= compactThreshold && meta.id !in compacting
                        },
                        onOpen = { openSession(meta) },
                        onCompact = { compactSession(meta) },
                        onFork = { forkSession(meta) },
                        onDelete = { deleteSession(meta) },
                    )
                }
            }
                // 左边缘渐隐：chip 滑到左边先淡出再消失，
                // 没滚动时不上遮罩，免得第一枚 chip 的发丝边被吃掉
                if (chipScrolled) {
                    Box(Modifier.matchParentSize()) {
                        Box(
                            Modifier
                                .align(Alignment.CenterStart)
                                .width(GuardSpace.xxxl)
                                .fillMaxHeight()
                                .background(fadeLeft),
                        )
                    }
                }
                // 右边缘渐隐：chart 还能往后滑时，靠近「新建会话」那端淡出，不硬切到按钮
                if (chipCanForward) {
                    Box(Modifier.matchParentSize()) {
                        Box(
                            Modifier
                                .align(Alignment.CenterEnd)
                                .width(GuardSpace.xxxl)
                                .fillMaxHeight()
                                .background(fadeRight),
                        )
                    }
                }
            }
            Spacer(Modifier.width(GuardSpace.md))
            NewChatChip(
                active = chat.sessionId == null,
                onClick = {
                    userSelected = true
                    resetToNew()
                },
            )
            Spacer(Modifier.width(GuardSpace.pageEdge))
        }

        // 顶栏状态行：只在「加载中 / 正在重连」时占位，回到常态就把这一行的高度收掉。
        // 2026-11-15 用户报「重连成功后占位没撤，上方留一条空白」——常驻留白不合格。
        // 收起走弹簧而不是硬消失：列表已经在底部时视口从上方长出来、正在看的消息不动，
        // 只有短会话/空态会跟着上移一点，弹簧收比硬跳干净。
        val statusText = when {
            booting -> "加载中…"
            reconnecting -> "连接断开，正在重连…"
            else -> null
        }
        // 退出动画期间 statusText 已经是 null，留住最后一次非空的那句，别在淡出时闪成空行。
        val lastStatus = remember { mutableStateOf("") }
        SideEffect { if (statusText != null) lastStatus.value = statusText }
        AnimatedVisibility(
            visible = statusText != null,
            enter = expandVertically(animationSpec = Motion.spatialSizeStrict) +
                fadeIn(animationSpec = Motion.fade),
            exit = shrinkVertically(animationSpec = Motion.spatialSizeStrict) +
                fadeOut(animationSpec = Motion.fade),
        ) {
            Text(
                text = lastStatus.value,
                style = MaterialTheme.typography.bodySmall,
                color = if (booting) GuardColors.MutedDim else GuardColors.Amber,
                maxLines = 1,
                modifier = Modifier.padding(
                    horizontal = GuardSpace.pageEdge,
                    vertical = GuardSpace.xxs,
                ),
            )
        }

        // ---- 消息区 ----
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    horizontal = GuardSpace.pageEdge,
                    vertical = GuardSpace.md,
                ),
                verticalArrangement = Arrangement.spacedBy(GuardSpace.md),
            ) {
                items(chatItems, key = {
                    when (it) {
                        is ChatItem.One -> it.line.key
                        is ChatItem.Proc -> it.key
                    }
                }, contentType = { item ->
                    // 同类型的项共享组合槽位，滚动时直接复用已有节点，不重建视图树
                    when (item) {
                        is ChatItem.One -> item.line.role
                        is ChatItem.Proc -> "proc"
                    }
                }) { item ->
                    when (item) {
                        is ChatItem.One -> if (item.line.role == "loadmore") {
                            LoadMoreRow(item.line.text) { loadOlder() }
                        } else {
                            ChatLine(item.line)
                        }
                        is ChatItem.Proc -> {
                            // 展开动画 260ms，高度是逐帧长的：把「底边进可视区」分几次跟着做，
                            // 只滚最小距离，不打断用户已经滚到的位置
                            val requester = remember(item.key) { BringIntoViewRequester() }
                            ProcessPanel(
                                lines = item.lines,
                                running = chat.busy && item === chatItems.lastOrNull(),
                                modifier = Modifier.bringIntoViewRequester(requester),
                                onExpand = {
                                    scope.launch {
                                        repeat(6) { index ->
                                            delay(60L * (index + 1))
                                            runCatching { requester.bringIntoView() }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            // 空态不进 LazyColumn：撑满视口的占位会被内容内边距顶成"可滚动"，
            // 收起/展开输入法时视口逐帧变化，canScrollForward 跟着抖、「↓」按钮闪成一片。
            if (chat.lines.isEmpty() && !booting) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ChatEmptyState()
                }
            }
            // 上下边缘渐隐：内容贴着 chip 行 / 输入区时先淡出，不让文字硬切在边界上。
            // 只在还能往那个方向滑时出现，滚到头就撤掉遮罩。
            val chatCanBack by remember { derivedStateOf { listState.canScrollBackward } }
            val chatCanForward by remember { derivedStateOf { listState.canScrollForward } }
            val chatHasContent = chat.lines.isNotEmpty()
            if (chatHasContent && chatCanBack) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(GuardSpace.xxxl)
                        .background(fadeTop),
                )
            }
            if (chatHasContent && chatCanForward) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(GuardSpace.xxxl)
                        .background(fadeBottom),
                )
            }
            if (chatHasContent && chatCanForward) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(GuardSpace.lg)
                        .size(GuardSpace.huge)
                        .clip(CircleShape)
                        .background(GuardColors.Panel)
                        .clickable {
                            scope.launch { scrollToBottom() }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "↓",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GuardColors.Accent,
                    )
                }
            }
        }

        chat.pending.forEach { question ->
            QuestionCard(
                question = question,
                onAnswer = { answers ->
                    scope.launch {
                        runCatching { ChatApi.replyQuestion(question.requestId, listOf(answers)) }
                            .onFailure { chat.addError("回答失败：${it.message ?: "守护没回应"}") }
                    }
                },
                onReject = {
                    scope.launch {
                        runCatching { ChatApi.rejectQuestion(question.requestId) }
                            .onFailure { chat.addError("跳过失败：${it.message ?: "守护没回应"}") }
                    }
                },
            )
        }

        chat.permissions.forEach { permission ->
            PermissionCard(permission = permission, onError = { message -> notice = message })
        }

        notice?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = GuardColors.Accent,
                modifier = Modifier.padding(horizontal = GuardSpace.pageEdge, vertical = GuardSpace.xxs),
            )
        }

        // ---- 待发附件条 ----
        if (ChatAttachments.items.isNotEmpty()) {
            LazyRow(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = GuardSpace.pageEdge),
                horizontalArrangement = Arrangement.spacedBy(GuardSpace.sm),
            ) {
                items(ChatAttachments.items, key = { it.id }) { item ->
                    AttachmentChip(item = item, onRemove = { ChatAttachments.remove(item) })
                }
            }
        }

        // ---- 输入行：加号（图片/文件）+ 胶囊输入 + 发送/停止 ----
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = GuardSpace.pageEdge, vertical = GuardSpace.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                // 展开菜单时只把图标转 45° 变成叉，圆钮本体不动（2026-11-14 用户定）
                val plusAngle by animateFloatAsState(
                    targetValue = if (attachMenu) 45f else 0f,
                    animationSpec = Motion.spatialFast,
                    label = "attachPlus",
                )
                Box(
                    Modifier
                        .size(GuardSpace.huge)
                        .clip(CircleShape)
                        .background(GuardColors.Panel)
                        .clickable { attachMenu = !attachMenu },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_plus),
                        contentDescription = if (attachMenu) "收起附件菜单" else "添加附件",
                        tint = GuardColors.Accent,
                        modifier = Modifier
                            .size(GuardSpace.xl)
                            .rotate(plusAngle),
                    )
                }
                DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                "图片",
                                style = MaterialTheme.typography.bodyMedium,
                                color = GuardColors.White,
                            )
                        },
                        onClick = {
                            attachMenu = false
                            imagePicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                "文件",
                                style = MaterialTheme.typography.bodyMedium,
                                color = GuardColors.White,
                            )
                        },
                        onClick = {
                            attachMenu = false
                            filePicker.launch("*/*")
                        },
                    )
                }
            }
            Spacer(Modifier.width(GuardSpace.md))
            Box(
                Modifier
                    .weight(1f)
                    .background(GuardColors.Card, RoundedCornerShape(GuardRadius.pill))
                    .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.lg),
            ) {
                if (input.isEmpty()) {
                    Text(
                        "发消息…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GuardColors.MutedDim,
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = GuardColors.White),
                    cursorBrush = SolidColor(GuardColors.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(GuardSpace.md))
            ChatSendButton(busy = chat.busy, onSend = { send() }, onStop = { abortTurn() })
        }
    }
}

/** 发送/停止圆钮：照「暂停」那类播放钮的主题——安静圆底 + 一个着色图标，没有实底填充。
 *
 * 2026-11-14 用户二次点名：强调色实底那块亮片太扎眼，也不够简单。现在只剩一圆一图标，
 * 底色跟左侧附件钮同一档（Panel），颜色只落在图标上；忙碌时底色换成红色微底、图标换成实心方块。
 * 直径 44dp 与阅读器/朗读页的播放暂停钮同档，正好和胶囊输入框齐高。 */
@Composable
private fun ChatSendButton(busy: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (busy) GuardColors.RedSoft else GuardColors.Panel)
            .clickable(role = Role.Button) { if (busy) onStop() else onSend() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(
                if (busy) R.drawable.ic_stop_plain else R.drawable.ic_send_arrow,
            ),
            contentDescription = if (busy) "停止" else "发送",
            tint = if (busy) GuardColors.Red else GuardColors.Accent,
            modifier = Modifier.size(if (busy) GuardSpace.xl else GuardSpace.xxl),
        )
    }
}

// ---- 会话 chip ----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionChip(
    meta: ChatSessionMeta,
    active: Boolean,
    running: Boolean,
    waiting: Boolean,
    compacting: Boolean,
    compactPct: Int?,
    onOpen: () -> Unit,
    onCompact: () -> Unit,
    onFork: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val raw = meta.title.ifBlank { meta.id }
    val short = if (raw.length > 8) raw.take(8) + "…" else raw
    val tagged = (if (meta.sub) "SUB·" else "") + short
    val label = if (compacting) "压缩中…$tagged" else tagged
    // 选中只靠字体变色，其余永远灰色（2026-11-14 用户定）；运行中/等待中靠前面的点区分
    val chipColor = if (active) GuardColors.Accent else GuardColors.Muted

    Box {
        Row(
            Modifier
                .sessionChipBackground(meta.contextPct)
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (waiting || running) {
                ChipDot(
                    color = if (waiting) GuardColors.Amber else GuardColors.Accent,
                    breathing = running && !waiting,
                )
                Spacer(Modifier.width(GuardSpace.sm))
            }
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = chipColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (compactPct != null) {
                DropdownMenuItem(
                    text = { MenuText("压缩($compactPct%)") },
                    onClick = {
                        menu = false
                        onCompact()
                    },
                )
            }
            DropdownMenuItem(
                text = { MenuText("创建分支") },
                onClick = {
                    menu = false
                    onFork()
                },
            )
            DropdownMenuItem(
                text = { MenuText("删除") },
                onClick = {
                    menu = false
                    onDelete()
                },
            )
        }
    }
}

@Composable
private fun MenuText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = GuardColors.White,
    )
}

@Composable
private fun NewChatChip(active: Boolean, onClick: () -> Unit) {
    // 旧版新建会话钮是一枚圆形加号、钉在右端（2026-11-14 用户点名：不要放左侧）
    Box(
        Modifier
            .size(GuardSpace.huge)
            .clip(CircleShape)
            .background(if (active) GuardColors.AccentSoft else GuardColors.Panel)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_plus),
            contentDescription = "新对话",
            tint = if (active) GuardColors.Accent else GuardColors.Muted,
            modifier = Modifier.size(GuardSpace.xl),
        )
    }
}

@Composable
private fun StaticChip(text: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(GuardRadius.pill))
            .background(GuardColors.Panel)
            .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.sm),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** chip 当水位罐：水位按 55% 压缩点拉满；选中只换字色，不描边、不换底（2026-11-14 用户定）。 */
private fun Modifier.sessionChipBackground(pct: Int?): Modifier {
    val shape = RoundedCornerShape(GuardRadius.pill)
    val gauge = pct?.let { gaugeColor(it) }
    return clip(shape)
        .background(GuardColors.Panel)
        .drawBehind {
            if (pct != null && gauge != null) {
                val level = (pct.coerceIn(0, 55) / 55f).coerceIn(0f, 1f)
                val waterHeight = size.height * level
                drawRect(
                    color = gauge.copy(alpha = 0.20f),
                    topLeft = Offset(0f, size.height - waterHeight),
                    size = Size(size.width, waterHeight),
                )
            }
        }
}

private fun gaugeColor(pct: Int): Color = when {
    pct < 35 -> GuardColors.Accent
    pct < 55 -> GuardColors.Amber
    else -> GuardColors.Red
}

/**
 * 会话前面的状态点：等待中（排队）常亮琥珀，运行中做呼吸。
 *
 * 呼吸只动这一个点，不牵动 chip 本体：缩放 0.72→1 配合透明度 0.45→1，
 * 一个来回 [GuardDuration.breath]，与过程窗口那行呼吸同一档节奏。
 */
@Composable
private fun ChipDot(color: Color, breathing: Boolean) {
    if (!breathing) {
        Box(Modifier.size(GuardSpace.sm).background(color, CircleShape))
        return
    }
    // 只留 State，不在组合期读值：pulse 每帧都变，读了就是每帧重组这个点
    val pulse = rememberInfiniteTransition(label = "chipDot").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(GuardDuration.breath, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "chipDotPulse",
    )
    Box(
        Modifier
            .size(GuardSpace.sm)
            .graphicsLayer {
                val p = pulse.value
                val scale = 0.72f + 0.28f * p
                scaleX = scale
                scaleY = scale
                alpha = 0.45f + 0.55f * p
            }
            .background(color, CircleShape),
    )
}

// ---- 消息 ----

/**
 * 消息流的一条渲染项：普通一行，或一段「工作过程」（连续的工具/思考行折成一块面板）。
 *
 * 旧版聊天页里过程是抽屉（头部「已使用 N 个工具」，展开逐条列），不是散在一地的工具行；
 * 这里按同样的口径把连续的 thought/tool 行收成一段，交给 [ProcessPanel] 渲染。
 */
private sealed class ChatItem {
    class One(val line: Line) : ChatItem()
    class Proc(val key: String, val lines: List<Line>) : ChatItem()
}

private fun groupChatItems(lines: List<Line>): List<ChatItem> {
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

/** 工具行的小图标：命令类给终端，文件类给代码，其余给闪电（旧版过程抽屉同一套分法）。 */
private fun toolIconRes(name: String): Int {
    val n = name.lowercase()
    return when {
        n.contains("bash") || n.contains("shell") || n.contains("execute") ||
            n.contains("terminal") || n.contains("cmd") -> R.drawable.ic_terminal
        n.contains("read") || n.contains("write") || n.contains("edit") || n.contains("grep") ||
            n.contains("find") || n.contains("glob") || n.contains("ls") -> R.drawable.ic_file_code
        else -> R.drawable.ic_bolt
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
private fun ProcessPanel(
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
                iconRes = toolIconRes(line.title),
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
private fun ChatLine(line: Line) {
    when (line.role) {
        "user" -> UserBubble(line.text)
        "assistant" -> MarkdownView(line.text)
        "tool" -> if (line.title.isBlank()) {
            // 历史里的工具行已由守护拼好（⚙ 动作：目标 · 完成/出错），直接照原文显示
            Text(
                line.text,
                style = MaterialTheme.typography.bodySmall,
                color = GuardColors.Muted,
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
            color = GuardColors.MutedDim,
        )
        "error" -> Text(
            line.text,
            style = MaterialTheme.typography.bodySmall,
            color = GuardColors.Red,
        )
        "abort" -> AbortMark()
        "note" -> if (line.text == "—— 已打断 ——") AbortMark() else EmptyHint(line.text)
        else -> EmptyHint(line.text)
    }
}

/** 终态标记行：红字居中，与「已结束」同款形态（旧版 note 渲染的例外）。 */
@Composable
private fun AbortMark() {
    Text(
        "—— 已打断 ——",
        style = MaterialTheme.typography.bodySmall,
        color = GuardColors.Red,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 顶部「加载更早」：点一下往守护翻一页更早的轮次。 */
@Composable
private fun LoadMoreRow(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(GuardRadius.row))
            .clickable(onClick = onClick)
            .padding(vertical = GuardSpace.md),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = GuardColors.Accent,
        )
    }
}

@Composable
private fun UserBubble(text: String) {
    val (body, names) = remember(text) { ChatExtras.splitAttachTags(text) }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(GuardSpace.xs),
    ) {
        if (body.isNotBlank()) MessageBubble(body, mine = true)
        names.forEach { name -> SentAttachmentChip(name) }
    }
}

/** 已发出去的附件：只展示，不带叉（发出去的不可摘）。 */
@Composable
private fun SentAttachmentChip(name: String) {
    Row(
        Modifier
            .clip(RoundedCornerShape(GuardRadius.row))
            .background(GuardColors.Card)
            .padding(horizontal = GuardSpace.md, vertical = GuardSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "文",
            style = MaterialTheme.typography.labelSmall,
            color = GuardColors.Accent,
        )
        Spacer(Modifier.width(GuardSpace.sm))
        Text(
            name,
            style = MaterialTheme.typography.labelSmall,
            color = GuardColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 168.dp),
        )
    }
}

// ---- 附件 ----

@Composable
private fun AttachmentChip(item: ChatAttachment, onRemove: () -> Unit) {
    val failed = item.err != null
    val label = when {
        item.uploading -> "${item.name} · 上传中…"
        failed -> "${item.name} · ${item.err}"
        else -> item.name
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(GuardRadius.row))
            .background(GuardColors.Card)
            .padding(horizontal = GuardSpace.md, vertical = GuardSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (item.image) "图" else "文",
            style = MaterialTheme.typography.labelSmall,
            color = GuardColors.Accent,
        )
        Spacer(Modifier.width(GuardSpace.sm))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (failed) GuardColors.Red else GuardColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 168.dp),
        )
        Spacer(Modifier.width(GuardSpace.sm))
        Text(
            "×",
            style = MaterialTheme.typography.bodySmall,
            color = GuardColors.MutedDim,
            modifier = Modifier
                .clickable(onClick = onRemove)
                .padding(GuardSpace.xxs),
        )
    }
}

// ---- 权限确认卡 ----
// 守护契约的 permission 事件只带 requestId/state，不带被放行的动作详情；
// 卡片只用能确认的事实，不编造要执行的命令。终态由 permission.replied 撤卡。
@Composable
private fun PermissionCard(permission: ChatPermission, onError: (String) -> Unit) {
    var submitting by remember(permission.requestId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit(response: String) {
        if (submitting) return
        submitting = true
        scope.launch {
            runCatching {
                ChatExtras.permissionReply(permission.sessionId, permission.requestId, response)
            }.onFailure { error ->
                // 应答失败把卡片放回来重试，终态仍以事件流为准
                onError("提交失败：${error.message ?: "守护没回应"}")
                submitting = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = GuardSpace.pageEdge, vertical = GuardSpace.xs)
            .background(GuardColors.Card, RoundedCornerShape(GuardRadius.card))
            .padding(GuardSpace.lg),
        verticalArrangement = Arrangement.spacedBy(GuardSpace.sm),
    ) {
        Text(
            "需要你的确认",
            style = MaterialTheme.typography.bodyMedium,
            color = GuardColors.White,
        )
        Text(
            "引擎在等人工放行，允许后继续执行",
            style = MaterialTheme.typography.bodySmall,
            color = GuardColors.Muted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(GuardSpace.sm)) {
            PillButton(
                "允许一次",
                tone = PillTone.Secondary,
                enabled = !submitting,
                onClick = { submit("once") },
            )
            PillButton(
                "总是允许",
                tone = PillTone.Ghost,
                enabled = !submitting,
                onClick = { submit("always") },
            )
            PillButton(
                "拒绝",
                tone = PillTone.Danger,
                enabled = !submitting,
                onClick = { submit("reject") },
            )
        }
    }
}

// ---- 提问卡 ----

@Composable
private fun QuestionCard(
    question: ChatQuestion,
    onAnswer: (List<String>) -> Unit,
    onReject: () -> Unit,
) {
    var selected by remember(question.requestId) { mutableStateOf<Set<String>>(emptySet()) }
    var custom by remember(question.requestId) { mutableStateOf("") }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = GuardSpace.pageEdge, vertical = GuardSpace.xs)
            .background(GuardColors.Card, RoundedCornerShape(GuardRadius.card))
            .padding(GuardSpace.lg),
        verticalArrangement = Arrangement.spacedBy(GuardSpace.sm),
    ) {
        Text(
            question.text,
            style = MaterialTheme.typography.bodyMedium,
            color = GuardColors.White,
        )
        question.options.forEach { option ->
            val checked = option in selected
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(GuardRadius.row))
                    .background(if (checked) GuardColors.AccentSoft else GuardColors.Panel)
                    .clickable {
                        selected = when {
                            question.multiple && checked -> selected - option
                            question.multiple -> selected + option
                            else -> setOf(option)
                        }
                    }
                    .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.md),
            ) {
                Text(
                    option,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (checked) GuardColors.Accent else GuardColors.FgSoft,
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .background(GuardColors.PanelDark, RoundedCornerShape(GuardRadius.row))
                .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.md),
        ) {
            if (custom.isEmpty()) {
                Text(
                    "自定义回答…",
                    style = MaterialTheme.typography.bodySmall,
                    color = GuardColors.MutedDim,
                )
            }
            BasicTextField(
                value = custom,
                onValueChange = { custom = it },
                textStyle = MaterialTheme.typography.bodySmall.copy(color = GuardColors.White),
                cursorBrush = SolidColor(GuardColors.Accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(GuardSpace.sm)) {
            PillButton(
                "回答",
                tone = PillTone.Secondary,
                enabled = custom.isNotBlank() || selected.isNotEmpty(),
                onClick = {
                    val answers = if (custom.isNotBlank()) listOf(custom.trim()) else selected.toList()
                    onAnswer(answers)
                },
            )
            PillButton("跳过", tone = PillTone.Ghost, onClick = onReject)
        }
    }
}
