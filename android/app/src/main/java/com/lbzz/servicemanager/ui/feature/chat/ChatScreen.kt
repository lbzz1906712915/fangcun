package com.lbzz.servicemanager.ui.feature.chat

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.lbzz.guard.components.EmptyHint
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomDrawerHandleWidth
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomOverflowFade
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.fathomResize
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.MessageBubble
import com.lbzz.guard.components.Motion
import com.lbzz.guard.components.FathomBackToBottom
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.ScrollPause
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.rememberFathomBackdrop
import com.lbzz.guard.components.fathomBackdropSource
import com.lbzz.guard.components.FathomNoticeHost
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
import com.lbzz.servicemanager.ui.feature.quota.ChatModelSelection
import com.lbzz.servicemanager.ui.feature.quota.TopQuota
import com.lbzz.servicemanager.ui.feature.quota.pushSelection
import com.lbzz.servicemanager.ui.feature.quota.readVariant
import com.lbzz.servicemanager.ui.feature.quota.writeSelection
import com.lbzz.servicemanager.ui.shell.AgentMode
import com.lbzz.servicemanager.ui.shell.ChatAgenda
import com.lbzz.servicemanager.ui.shell.GuardSettings
import com.lbzz.servicemanager.ui.shell.LocalGuardNav
import com.lbzz.servicemanager.ui.shell.LinkDownload
import com.lbzz.servicemanager.ui.shell.Route
import com.lbzz.servicemanager.ui.shell.rememberLinkOpener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 聊天页（Compose 版），对照旧 buildChatPage 的布局与交互：
 * 顶栏（抽屉 + 模型选择器 + b.ai 余额 + 新建）、消息流、提问卡、附件条、输入行。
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
/** 消息流底边渐隐的触发余量：只剩这点（内容内边距级别）不算溢出，别挂遮罩。 */
private val CHAT_FADE_SLACK = 12.dp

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
    val title: String = "",    // 工具行：中文动作名
    val raw: String = "",      // 工具行：引擎原名（read / bash / guard_*），图标按它分类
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

    /** 本轮出现过执行熔断：正文已落「熔断续跑」，引擎随后若补 aborted 终错就不再叠「已打断」。 */
    private var turnFused by mutableStateOf(false)

    /** 历史行的 key 序号：翻页前插时不能和已有行重号。 */
    private var histSeq = 0L

    /**
     * 本轮里已经画过的同一段助手正文。
     *
     * 列表里正文只有一行才是对的；可它有三条来路——历史回填、翻页前插、流式续写——
     * key 又分 `hist:n` 与 `part:<partId>` 两套，彼此认不出来，于是同一段正文能站两次。
     * 按内容认人最稳，但只在「本轮」范围里认（上一次用户发言之后），
     * 免得把上一轮一句「好的」和新说的一句「好的」也并掉。
     */
    private fun duplicateAssistantLine(text: String): Line? {
        val body = text.trim()
        if (body.isEmpty()) return null
        var turnStart = 0
        lines.forEachIndexed { index, line -> if (line.role == "user") turnStart = index + 1 }
        for (index in lines.indices.reversed()) {
            if (index < turnStart) break
            val line = lines[index]
            if (line.role == "assistant" && line.text.trim() == body) return line
        }
        return null
    }

    fun addHistoryLine(role: String, text: String) {
        // 回放把一轮里的工具调用合并成一条文本（每行「⚙ 动作：目标 · 完成」），
        // 原样当一行渲染会全用同一个兜底图标，这里拆回逐条工具行各配自己的图标。
        if (role == "tool" && text.contains('⚙')) {
            for (block in text.split('\n')) {
                val row = block.trim()
                if (row.isEmpty()) continue
                if (!row.startsWith("⚙")) {
                    lines.add(Line("hist:${histSeq++}", role, row))
                    continue
                }
                val body = row.removePrefix("⚙").trim()
                    .removeSuffix(" · 完成").removeSuffix(" · 出错").trim()
                val cut = body.indexOf('：')
                val title = if (cut >= 0) body.substring(0, cut).trim() else body
                val detail = if (cut >= 0) body.substring(cut + 1).trim() else ""
                lines.add(Line("hist:${histSeq++}", role, detail, title = title))
            }
            return
        }
        // 同一段正文本轮已经站着（流式刚写完／上一页刚回填过），别再落第二行
        if (role == "assistant" && duplicateAssistantLine(text) != null) return
        lines.add(Line("hist:${histSeq++}", role, text))
    }

    fun nextHistKey(): Long = histSeq++

    /** 一轮里同一段助手正文只留一份：回填与翻页切片都可能把同一条带两遍。 */
    fun dropDuplicateAssistantRows(rows: List<Line>): List<Line> {
        val skip = HashSet<Int>()
        val seen = HashSet<String>()
        // 倒着扫：同一段留靠后那份，靠前那份才是重复插进来的
        for (index in rows.indices.reversed()) {
            val row = rows[index]
            when (row.role) {
                "user", "note", "abort", "fuse" -> seen.clear()
                "assistant" -> {
                    val body = row.text.trim()
                    if (body.isNotEmpty() && !seen.add(body)) skip.add(index)
                }
            }
        }
        if (skip.isEmpty()) return rows
        return rows.filterIndexed { index, _ -> index !in skip }
    }

    private fun find(key: String): Line? = byKey[key]

    private fun track(line: Line) {
        // 正文占位/落盘同理：本轮已有同文行就把 key 指过去，后续增量接着写那一行，
        // 不能再起一行（否则就是截图里正文上下各一份、中间夹着工具面板）。
        if (line.role == "assistant") {
            val same = duplicateAssistantLine(line.text)
            if (same != null) {
                byKey[line.key] = same
                return
            }
        }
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
            // 正文落地这一帧就顺手收重：历史回填与流式续写都写过同一段时，
            // 靠前那份删掉、key 改指靠后那份，后续增量才不会写进没人画的孤儿行。
            find(key)?.let { unifyAssistantBody(key, it) }
            wrote = true
        }
        return wrote
    }

    /**
     * 同一段助手正文只留一份，留靠后的、也就是按事件顺序站好的那份。
     *
     * 靠前那份往往是历史回填早了一步：正文后来又从流里整段写了一遍，
     * 于是列表成了「正文 · 工具面板 · 同一段正文」（2026-11-20 用户截图）。
     */
    private fun unifyAssistantBody(key: String?, line: Line) {
        val body = line.text.trim()
        if (body.isEmpty()) return
        val turnStart = lines.indexOfLast { it.role == "user" } + 1
        val same = lines.filterIndexed { index, row ->
            if (index < turnStart || row.role != "assistant") return@filterIndexed false
            if (row === line) return@filterIndexed true
            // 长度先过一遍：正文动辄上千字，不必每帧对整段做 trim
            val near = row.text.length - line.text.length
            near in -4..4 && row.text.trim() == body
        }
        if (same.size < 2) return
        val keep = same.last()
        same.dropLast(1).forEach { drop(it) }
        if (key != null) byKey[key] = keep
    }

    /** 换会话/断线重连时丢掉半截缓冲，别把上一段正文接到新列表上。 */
    fun dropStreamBuffers() {
        streamBuf.clear()
        streamRole.clear()
    }

    /**
     * 整表换成守护原文（resync 静默回填走这里）。
     *
     * 只清列表不够：`byKey` 还指着已经不在列表里的旧行，之后同 partID 的增量会写进
     * 一个没人画的孤儿行——正文既看不见又不会停，下一条来路还能再立一行，重复就是这么攒出来的。
     */
    fun replaceHistory(newLines: List<Line>) {
        resetLines()
        newLines.forEach { line ->
            lines.add(line)
            byKey[line.key] = line
        }
    }

    /** 清空列表连同 key 索引与半截缓冲：三者必须一起清，否则增量会写到没人画的旧行上。 */
    fun resetLines() {
        lines.clear()
        byKey.clear()
        dropStreamBuffers()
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
            Line(key = key, role = "tool", text = tool.detail, title = tool.name, raw = tool.raw)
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
        turnFused = false
        histSeq = 0
        busy = false
        inTurn = false
        loading = false
    }

    fun addError(text: String) {
        lines.add(Line("error:${System.nanoTime()}", "error", text))
    }

    /** 上一轮的「已结束/已打断/熔断续跑」不能压在新发言下面继续杵着。 */
    fun dropTrailingEndNote() {
        while (true) {
            val last = lines.lastOrNull() ?: return
            val terminal = last.role == "note" || last.role == "abort" || last.role == "fuse"
            val mark = last.role == "fuse" ||
                last.text == "—— 已结束 ——" || last.text == "—— 已打断 ——"
            if (terminal && mark) {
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
                        turnFused = false
                        dropTrailingEndNote()
                    }
                    busy = true
                    inTurn = true
                }
                "idle" -> finishTurn()
                "error" -> {
                    busy = false
                    turnErrored = true
                    if (ChatExtras.isFuseError(event.error)) {
                        // 执行熔断刹的车：与「已打断」同款终态，但要让人看出是自动刹的
                        turnAborted = true
                        turnFused = true
                        dropTrailingEndNote()
                        val shown = lines.lastOrNull()?.role == "fuse"
                        if (!shown) {
                            lines.add(
                                Line(
                                    "fuse:${System.nanoTime()}",
                                    "fuse",
                                    ChatExtras.fuseReason(event.error),
                                ),
                            )
                        }
                    } else if (ChatExtras.isAbortError(event.error) && !turnFused) {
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
            "fuse" -> {
                // 执行熔断只拦了这一次工具调用，模型拿到原因后同一轮接着干：
                // 正文里插一行「熔断续跑」+ 原因，busy/inTurn 一律不动，不能当终态收尾。
                inTurn = true
                turnFused = true
                lines.add(Line("fuse:${System.nanoTime()}", "fuse", event.reason))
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
                            raw = event.raw,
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
        // 收尾兜底：本轮同一段正文只留一份。历史上它是上下各画一遍、中间夹着工具面板的来源之一。
        val turnStart = lines.indexOfLast { it.role == "user" } + 1
        val keptText = HashSet<String>()
        val repeated = ArrayList<Line>()
        for (index in lines.lastIndex downTo turnStart) {
            val line = lines[index]
            if (line.role != "assistant") continue
            val body = line.text.trim()
            if (body.isEmpty()) continue
            if (!keptText.add(body)) repeated.add(line)
        }
        repeated.forEach { drop(it) }
        val replied = lines.any { it.role == "assistant" && it.text.isNotBlank() }
        if (!replied && !bad) {
            lines.add(Line("note:${System.nanoTime()}", "note", "（本轮没有回复）"))
        }
        if (!bad) {
            lines.add(Line("note:${System.nanoTime()}", "note", "—— 已结束 ——"))
        }
    }
}

/**
 * 聊天页。
 *
 * [showDrawerButton] 是页面顶栏自己的抽屉按钮（老做法，默认还留着）；
 * 方寸改成侧栏外沿的把手后传 false。手机上把手浮在页面最左侧，[handleInset] 为 true 时
 * 顶栏给它让出宽度，标题正好落在把手右边（2026-11-17 用户定）。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    modifier: Modifier = Modifier,
    onOpenDrawer: () -> Unit = {},
    showDrawerButton: Boolean = true,
    handleInset: Boolean = false,
) {
    val context = LocalContext.current
    val nav = LocalGuardNav.current
    val scope = rememberCoroutineScope()
    val chat = remember { ChatSession() }
    val listState = rememberLazyListState()
    // 玻璃采样源：消息区录一次，「回到最新」那枚玻璃取正下方的一段来透出（见 FathomGlass）
    val glassBackdrop = rememberFathomBackdrop()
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

    val input = rememberTextFieldState("")
    val drafts = remember { mutableStateMapOf<String, String>() }

    var sessions by remember { mutableStateOf<List<ChatSessionMeta>>(emptyList()) }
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
    // 事件流的重建键：值一变，LaunchedEffect(streamGen) 整条重连（回前台补数时用）
    var streamGen by remember { mutableStateOf(0) }
    // 回前台补数正在跑：避免 resume 连发两次拉两份历史
    var resuming by remember { mutableStateOf(false) }
    // 输入框左侧工具区展开态：拍照/图片/文件三个圆钮从加号上方长出（2026-11-18 用户定）
    var toolsOpen by remember { mutableStateOf(false) }
    // 顶栏模型浮层（2026-11-25 用户定）：点顶栏模型名就地弹面板，不进「模型」页；
    // 面板要贴在模型名正下方，所以把那一格的根坐标量下来，按页面级 Box 的坐标系摆。
    var modelPickerOpen by remember { mutableStateOf(false) }
    var pickerLeftPx by remember { mutableIntStateOf(0) }
    var pickerBottomPx by remember { mutableIntStateOf(0) }
    // 顶栏「思考」档位浮层：同一套坐标口径，贴着档位那颗字的下沿弹
    var effortPickerOpen by remember { mutableStateOf(false) }
    var effortLeftPx by remember { mutableIntStateOf(0) }
    var effortBottomPx by remember { mutableIntStateOf(0) }
    var pageLeftPx by remember { mutableIntStateOf(0) }
    var pageTopPx by remember { mutableIntStateOf(0) }
    var pageWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val lastEventAt = remember { mutableLongStateOf(System.currentTimeMillis()) }

    var modelCatalog by remember { mutableStateOf<com.lbzz.servicemanager.ui.data.ModelCatalog?>(null) }
    // 落盘的模型选择：顶栏标签与模型浮层都拿它兜底（进程内真源优先）
    val diskModel = remember { ChatExtras.readModel(context) }
    val diskVariant = remember { readVariant(context) }

    val bufferedEvents = remember { mutableListOf<ChatEvent>() }

    fun saveDraft() {
        drafts[chat.sessionId ?: ""] = input.text.toString()
    }

    fun restoreDraft() {
        input.setTextAndPlaceCursorAtEnd(drafts[chat.sessionId ?: ""].orEmpty())
    }

    fun resetToNew() {
        saveDraft()
        chat.clear(null)
        histPages = 0
        loadingOlder = false
        input.setTextAndPlaceCursorAtEnd(drafts[""].orEmpty())
    }

    /** 顶栏右上角「新对话」：与抽屉里点新建同一条路，先存草稿再清当前会话。 */
    fun newChat() {
        userSelected = true
        resetToNew()
    }

    // 删除会话后要让清单重拉：openSession 定义在前，用 holder 前向接住（局部函数不能前向引用）
    var refreshSessions: (Boolean) -> Unit = {}

    fun openSession(meta: ChatSessionMeta, byUser: Boolean = true) {
        if (byUser) userSelected = true
        if (chat.sessionId == meta.id && chat.lines.isNotEmpty()) return
        saveDraft()
        chat.clear(meta.id)
        chat.title = meta.title
        // 模式按钮跟着会话走：每个会话的 agent 是它自己的（守护 sessions 回包带 agent）
        GuardSettings.syncAgentMode(meta.id, meta.agent)
        chat.loading = true
        restoreDraft()
        scope.launch {
            val result = runCatching {
                // 整段全取（2026-11-20 用户定：不再限制三轮，全部展示）
                ChatExtras.historyPage(meta.id, 0, keepRunning = running.contains(meta.id))
            }
            result.onSuccess { page ->
                if (chat.sessionId != meta.id) return@onSuccess
                chat.resetLines()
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
                    // 页边界可能与已装内容重叠（守护按轮切片，边界那一轮两边都带）：
                    // 尾部这几行已经在列表里就不再前插，否则整段历史会第二次出现在对话里。
                    var cut = sliced.size
                    while (cut > 0) {
                        val row = sliced[cut - 1]
                        val loaded = chat.lines.any {
                            it.role == row.role && it.text.trim() == row.text.trim()
                        }
                        if (!loaded) break
                        cut--
                    }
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
                    sliced.take(cut).forEach { head.add(Line("hist:${chat.nextHistKey()}", it.role, it.text)) }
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
        // 整段换成守护原文：key 索引与半截缓冲一并丢掉，别让增量写到已不在列表里的旧行上
        chat.replaceHistory(chat.dropDuplicateAssistantRows(merged))
        fetched.lastOrNull()?.let { last ->
            chat.pending = last.pending
            if (last.title.isNotBlank()) chat.title = last.title
        }
    }

    suspend fun loadSessions(openDefault: Boolean = false) {
        runCatching { ChatExtras.sessions() }
            .onSuccess { data ->
                sessions = data.list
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
            // 序号以守护当前进程为准：守护重启后从 1 重新起数，端上留着上一进程的大序号，
            // 续传条件（seq > since）就永远不成立——连接握手成功、心跳照跳，却一条业务事件
            // 都不来（2026-11-18 用户报"会话完成后呼吸灯还在闪、暂停不切发送"的成因之一）。
            chat.lastSeq = snap.seq
            running = snap.sessions.filter { it.status == "busy" }.map { it.sessionId }.toSet()
            val mine = chat.sessionId ?: return@onSuccess
            // 快照的 pending 是**所有会话**混在一起的一张表：不按会话过滤就会把别的会话
            // 正在等答的题画到当前会话里（2026-11-22 用户报"题跑到另一个会话里去了"）。
            chat.pending = snap.pending.filter { it.sessionId == mine }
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
            // 标题由 serve 的标题代理在首轮结束后才写（实测 2–6 秒），紧跟着的这一次
            // 清单里还是「首句兜底」。隔几秒再拉一次，抽屉里的名字才会换成生成的短标题
            //（扛不住就等下一次 idle / 回前台刷新，不会丢）。
            scope.launch {
                delay(6000)
                loadSessions()
            }
        }
    }

    fun send() {
        if (chat.busy) return
        if (ChatAttachments.busyUploading) {
            notice = "附件还在上传，稍候"
            return
        }
        val text = input.text.trim().toString()
        val ready = ChatAttachments.readyItems
        if (text.isEmpty() && ready.isEmpty()) return
        chat.dropTrailingEndNote()
        val tags = ready.joinToString("\n") {
            ChatExtras.attachTag(it.name, image = it.image, path = it.macPath)
        }
        val bubble = when {
            ready.isEmpty() -> text
            text.isEmpty() -> tags
            else -> "$text\n$tags"
        }
        chat.lines.add(Line("user:${System.nanoTime()}", "user", bubble))
        // 发出去就把工具区收起：展开态是给「选附件／切模式」用的，不是常驻状态
        toolsOpen = false
        // 发出去就落底：用户刚发的这条必须看得见，哪怕此前停在历史里
        scope.launch { scrollToBottom() }
        chat.busy = true
        chat.inTurn = true
        lastEventAt.longValue = System.currentTimeMillis()
        input.clearText()
        drafts.remove(chat.sessionId ?: "")
        val sid = chat.sessionId
        val wasNew = sid == null
        val selected = modelCatalog?.let { catalog ->
            val saved = ChatExtras.readModel(context)
            catalog.effectiveSelection(saved?.first, saved?.second)
        } ?: ChatExtras.readModel(context)
        // 思考强度只在当前模型支持这个档位时才带，避免把 A 的档位塞给 B
        val selectedVariant = selected?.let { (provider, model) ->
            readVariant(context)?.takeIf {
                it in modelCatalog?.variantsOf(provider, model).orEmpty()
            }
        }
        scope.launch {
            runCatching {
                ChatExtras.prompt(
                    text = text,
                    sessionId = sid,
                    files = ready,
                    provider = selected?.first,
                    model = selected?.second,
                    agent = GuardSettings.agentMode.key,
                    variant = selectedVariant,
                )
            }.onSuccess { newId ->
                if (ready.isNotEmpty()) ChatAttachments.removeAll(ready)
                if (wasNew && newId.isNotBlank()) {
                    chat.sessionId = newId
                    // 新会话落到的 agent 记进本机草稿：清单还没刷新时切走再回来，按钮也按这档显示
                    GuardSettings.updateAgentMode(GuardSettings.agentMode, sessionId = newId)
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

    /**
     * 兜底收尾：事件流没把终态送到时（守护重启后序号错位、连接静默但心跳还在），
     * 用权威快照把本会话的忙闲和抽屉呼吸灯一起收干净，再静默补一次正文与清单。
     * 只清本会话——别的会话的呼吸灯由事件流或下一跳快照各自校正。
     */
    fun settleStaleTurn() {
        chat.sessionId?.let { done ->
            running = running - done
            waiting = waiting - done
        }
        chat.finishTurn()
        scope.launch {
            refreshHistoryQuiet()
            loadSessions()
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
                        // 分支沿用源会话的模式，别在切过去时把按钮刷回默认
                        openSession(ChatSessionMeta(newId, "分支会话", meta.agent, "", 0, null, false))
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

    /** 选完附件：先挂一条"上传中"占位，备好本机缓存再流式上传；失败把原因留在 chip 上。
     *
     * [cleanup] 是拍照这类"自己造出来的临时源文件"：内容已经被 [ChatExtras.prepare] 复制成
     * 上传用的缓存件，这一份就没用了，备料一结束就删（无论成败）。
     */
    fun enqueueAttachment(uri: Uri, image: Boolean, cleanup: File? = null) {
        if (ChatAttachments.items.size >= ChatAttachments.MAX) {
            notice = "最多 ${ChatAttachments.MAX} 个附件"
            cleanup?.delete()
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
            cleanup?.delete()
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

    // ---- 拍照：系统相机拍到缓存，再照选图那条链挂进附件条 ----
    // 源文件归我们自己管（FileProvider 授权给相机 App 写），备料复制完立刻删，不留第二份。
    var cameraOutput by remember { mutableStateOf<File?>(null) }
    val cameraCapture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok ->
        val file = cameraOutput
        cameraOutput = null
        if (!ok || file == null || !file.isFile || file.length() == 0L) {
            file?.delete()
            return@rememberLauncherForActivityResult
        }
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            file.delete()
            notice = "照片存不进来：FileProvider 没配好"
            return@rememberLauncherForActivityResult
        }
        enqueueAttachment(uri, image = true, cleanup = file)
    }

    fun takePhoto() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmssSSS", Locale.US).format(Date())
        val file = File(dir, "IMG-$stamp.jpg")
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            notice = "照片存不进来：FileProvider 没配好"
            return
        }
        cameraOutput = file
        runCatching { cameraCapture.launch(uri) }.onFailure {
            cameraOutput = null
            file.delete()
            notice = "打不开相机：${it.message ?: "没有可用的相机 App"}"
        }
    }

    // 声明了 CAMERA 权限的 App 调系统相机拍照，必须先拿到这一项授权，否则相机直接拒绝
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) takePhoto() else notice = "没给相机权限，没法拍照"
    }

    // 进页先取快照，再拉会话清单（默认打开最近一段），最后挂常驻事件流。
    // 键是 streamGen：回前台补数时改一次，这条流连同重连循环一起重建；
    // 首屏那趟取数只在 booting 还立着时跑一次，重建流不重跑。
    LaunchedEffect(streamGen) {
        if (booting) {
            // 两趟取数串起来等完再撤「加载中…」：中途失败也让页面露面，错误由各自的空态/重连文案说
            runCatching { rebuild() }
            runCatching { loadSessions(openDefault = true) }
            // 历史正文的 Markdown 解析挪到后台预热：首帧只做文字排版，
            // 否则"加载中"一撤掉，那一帧要同时解析整页历史。
            val warm = chat.lines.filter { it.role == "assistant" }.map { it.text }
            withContext(Dispatchers.Default) { warm.forEach { prewarmMarkdown(it) } }
            booting = false
        }
        val host = this
        while (true) {
            try {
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
                    // 心跳也是真数据：守护每 15 秒发一条 `: ping`，闲置会话可能几小时没有业务
                    // 事件，只认事件就会把「正在重连」挂到天荒地老（2026-11-16 用户报"一直在
                    // 重连，其实没断"）。撤条后补一次快照扳回断线期间错过的终态；快照失败也不
                    // 再挂死，等下一跳心跳重试。
                    onAlive = {
                        if (reconnecting) {
                            reconnecting = false
                            lastEventAt.longValue = System.currentTimeMillis()
                            host.launch { runCatching { rebuild() } }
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
            } catch (cancel: CancellationException) {
                // 回前台重建流、离开页面都会取消这条流：那不是断线，别把重连条挂上去。
                throw cancel
            } catch (error: Exception) {
                // 留一行给 logcat：断线原因（读超时/HTTP 码/对端关闭）只有端上知道，
                // 下次再报"一直重连"时不用靠猜（排查：adb logcat -s ChatSSE）。
                android.util.Log.i("ChatSSE", "事件流断开，准备重连：$error")
                reconnecting = true
            }
            // 断线后抓紧重连：守护侧心跳 15 秒一跳，失败一轮就立刻再来，别让「正在重连」白等
            delay(700)
        }
    }

    // 回前台补数（旧 View 版 onResume 的 chat 分支，Compose 版漏了）：后台冻结期间事件流与
    // 合批一起停摆，轮次常在后台就跑完了，本地却还停在「运行中」，最后一段正文一条事件都没送到。
    // 口径不变——收尾只认引擎终止事件，快照的「不忙」只用来补漏：先问守护真忙闲，
    // 不在跑才收尾并按已装页数重拉正文；快照拿不到就不动忙闲，交给事件流与看门狗。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (booting || resuming) return@LifecycleEventEffect
        resuming = true
        scope.launch {
            try {
                chat.flushDeltas()
                val snap = runCatching { ChatApi.snapshot() }.getOrNull()
                if (snap != null) {
                    val live = snap.sessions.firstOrNull { it.sessionId == chat.sessionId }
                    if (live == null || live.status != "busy") {
                        if (chat.busy) chat.finishTurn()
                        refreshHistoryQuiet()
                        loadSessions()
                    }
                }
                // 后台那条 SSE 早被系统掐断且没收到终止事件：真忙的会话没收尾，靠重建流续上。
            } finally {
                // 续传从 lastSeq 起；超出守护环形缓冲会先回一条 resync，正文由回填兜底
                streamGen++
                resuming = false
            }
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

    // 模型库：发送时按本地选择算出实际生效的 provider/model，顶栏模型选择器也读它取显示名
    LaunchedEffect(nav.stack.size) {
        // 模型库是启动期最大的一包 JSON：解析放 IO，别在首屏那几帧上抢时间
        runCatching { withContext(Dispatchers.IO) { parseModels(GuardApi.json("/api/v1/models").body()) } }
            .onSuccess { catalog -> modelCatalog = catalog }
    }

    // 顶栏额度：进聊天页取一次，从余额页退回来再取一次（额度是即时量，不轮询）
    LaunchedEffect(nav.stack.isEmpty()) {
        if (nav.stack.isEmpty()) TopQuota.load()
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
                    settleStaleTurn()
                    break
                }
                continue
            }
            // 快照里认不到这个会话：桥重启后状态归零是常见现场。连续两次都认不到才收尾，
            // 免得新会话第一条事件还没到就被误判成已结束。
            if (++absentChecks >= 2) {
                settleStaleTurn()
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

    // 键盘抬起时视口高度是逐帧变的：列表还停在原偏移上，末尾会被顶到输入区下面。
    // 所以盯视口高度，停稳后落一次底（跟随中才落），接住键盘动画的最终高度。
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.viewportSize.height }
            .distinctUntilChanged()
            .collectLatest {
                if (chat.lines.isEmpty() || !follow) return@collectLatest
                delay(60)
                scrollToBottom()
            }
    }

    // 侧栏开合会改列表宽度：文字重新换行，每一行的高度都变了，旧的像素偏移放进新高度里就对不上，
    // 表现就是收起／展开时整段聊天往上跳一截。这里同时管两件事：
    // 1) 宽度动画期间文字逐帧重排，硬跳很难看——让列表在这段时间轻微淡下去，停稳再亮回来，
    //    重排就藏在这次过渡里（2026-11-18 用户要「给个动画过渡」）；
    // 2) 宽度停稳后按当前模式重排位置：跟随中就重新落底，翻着历史就把贴顶那一项放回视口顶。
    // 动画期间宽度逐帧变，所以等它停稳再动，不按中间宽度反复重排。
    var reflowing by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        var lastWidth = 0
        snapshotFlow { listState.layoutInfo.viewportSize.width }
            .distinctUntilChanged()
            .collectLatest { width ->
                val resized = lastWidth != 0 && width != lastWidth
                lastWidth = width
                if (!resized) return@collectLatest
                reflowing = true
                delay(80)
                reflowing = false
                if (chat.lines.isEmpty()) return@collectLatest
                if (follow) scrollToBottom() else listState.scrollToItem(listState.firstVisibleItemIndex, 0)
            }
    }
    val reflowAlpha by animateFloatAsState(
        targetValue = if (reflowing) 0.55f else 1f,
        animationSpec = tween(if (reflowing) 120 else 200),
        label = "chatReflow",
    )

    // 抽屉读会话清单：聊天页每帧同步一份，菜单动作再回到这里执行
    SideEffect {
        ChatAgenda.sessions = sessions
        ChatAgenda.currentId = chat.sessionId
        ChatAgenda.running = running
        ChatAgenda.waiting = waiting
        ChatAgenda.compacting = compacting
        ChatAgenda.error = sessionsError
        ChatAgenda.compact = ::compactSession
        ChatAgenda.fork = ::forkSession
        ChatAgenda.remove = ::deleteSession
    }

    // 抽屉点条目："" 是新建会话，其余按 id 打开
    LaunchedEffect(ChatAgenda.openRequest) {
        val request = ChatAgenda.openRequest ?: return@LaunchedEffect
        ChatAgenda.openRequest = null
        if (request.isEmpty()) {
            newChat()
            return@LaunchedEffect
        }
        val meta = sessions.firstOrNull { it.id == request }
        openSession(meta ?: ChatSessionMeta(request, request, "", "", 0, null, false))
    }

    // 自动压缩：只有当前会话到线才压，每个会话过线只触发一次，掉回线下重新计
    val autoPct = GuardSettings.autoCompact
    var autoCompacted by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(sessions, autoPct) {
        val next = autoCompacted.toMutableSet()
        sessions.forEach { meta ->
            val pct = meta.contextPct
            if (pct == null || pct < autoPct) {
                next.remove(meta.id)
                return@forEach
            }
            if (meta.id != chat.sessionId) return@forEach
            if (meta.id in running || meta.id in compacting || meta.id in deleting) return@forEach
            if (!next.add(meta.id)) return@forEach
            compactSession(meta)
        }
        if (next != autoCompacted) autoCompacted = next
    }

    // 工具区浮层的位置口径（2026-11-19 用户定）：浮层钉在加号上方，输入框长高只动框自己，
    // 圆钮停在原地。外层套一个页面级的 Box 当坐标系：量加号顶边与页面底边，浮层按这两点摆，
    // 不再跟着被输入框挤小的消息区底边走。
    var plusTopPx by remember { mutableIntStateOf(0) }
    var pageBottomPx by remember { mutableIntStateOf(0) }
    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                pageBottomPx = (coords.positionInRoot().y + coords.size.height).toInt()
                // 模型浮层也吃这一套坐标：页面左上角与整页宽度都从这里量
                pageLeftPx = coords.positionInRoot().x.toInt()
                pageTopPx = coords.positionInRoot().y.toInt()
                pageWidthPx = coords.size.width
            },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            // ---- 顶栏：左边抽屉入口（手机才给，平板会话栏常驻），中间模型选择器，右端 b.ai 余额 + 思考构建切换 ----
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = FathomSpace.md,
                        top = FathomSpace.sm,
                        end = FathomSpace.pageEdge,
                        bottom = FathomSpace.md,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showDrawerButton) {
                    DrawerButton(onClick = onOpenDrawer)
                    Spacer(Modifier.width(FathomSpace.sm))
                } else if (handleInset) {
                    // 侧栏把手浮在这一带上，标题从把手右边开始，不压在把手上
                    Spacer(Modifier.width(FathomDrawerHandleWidth + FathomSpace.sm))
                }
                // 会话标题换成模型选择器（2026-11-25 用户定）：点开不再跳「模型」页，
                // 就地在这行正下方弹悬浮面板挑（2026-11-25 用户定），挑完写 chat_model 偏好
                // 并推守护，下一发聊天即生效。顶栏只摆模型名，分组名在面板里看。
                val savedModel = ChatModelSelection.current ?: diskModel
                val modelLabel = savedModel?.let { (provider, model) ->
                    modelCatalog?.modelName(provider, model) ?: model
                } ?: "选择模型"
                // 当前模型支持的思考强度档位（OpenCode variant）；空=这枚模型不支持选，
                // 顶栏不摆「思考」那颗（不拿不存在的档位骗人）。
                val variantOptions = savedModel
                    ?.let { (provider, model) -> modelCatalog?.variantsOf(provider, model) }
                    .orEmpty()
                val savedVariant =
                    if (ChatModelSelection.current != null) ChatModelSelection.variant
                    else diskVariant
                val shownVariant = savedVariant?.takeIf { it in variantOptions }
                Row(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(FathomRadius.row))
                        .clickable {
                            modelPickerOpen = true
                            effortPickerOpen = false
                            // 打开时顺手刷新一次各家用量（有缓存密钥，不回包也不挡面板）
                            scope.launch { TopQuota.load() }
                        }
                        // 只报位置：面板贴着这一格的下沿弹出
                        .onGloballyPositioned { coords ->
                            pickerLeftPx = coords.positionInRoot().x.toInt()
                            pickerBottomPx =
                                (coords.positionInRoot().y + coords.size.height).toInt()
                        }
                        .padding(vertical = FathomSpace.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = modelLabel,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FathomColors.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(FathomSpace.xxs))
                    Image(
                        painter = painterResource(R.drawable.ic_arrow_down),
                        contentDescription = "选择模型",
                        modifier = Modifier.size(12.dp),
                        colorFilter = ColorFilter.tint(FathomColors.MutedDim),
                    )
                }
                // 「思考」档位：模型支持才摆，紧挨模型名右侧（2026-11-25 用户定）。
                // 只显示当前档位一个字（默认/低/中/高），不写「思考」二字（同日用户定：
                // 更紧凑）。点它弹一列档位，与模型浮层同样的交互。
                if (variantOptions.isNotEmpty()) {
                    Spacer(Modifier.width(FathomSpace.xxs))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(FathomRadius.row))
                            .clickable {
                                effortPickerOpen = true
                                modelPickerOpen = false
                            }
                            .onGloballyPositioned { coords ->
                                effortLeftPx = coords.positionInRoot().x.toInt()
                                effortBottomPx =
                                    (coords.positionInRoot().y + coords.size.height).toInt()
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = thinkingLabel(shownVariant),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FathomFonts.Mono,
                            ),
                            color = if (shownVariant != null) FathomColors.Accent
                            else FathomColors.MutedDim,
                            maxLines = 1,
                        )
                    }
                }
                // 额度不再摆在选择器右侧（2026-11-25 用户定）：各家用量挪进模型浮层的
                // 分组行右端，点那枚数字才进余额页看三家明细。
                Spacer(Modifier.width(FathomSpace.xs))
                // 「思考构建」切换（执行／规划）：原在输入框左侧工具区，2026-11-25 用户定挪到
                // 原「新建会话」的位置（顶栏最右）；新建会话改到侧栏独占一整排。
                AgentModeButton(sessionId = chat.sessionId)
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
                    color = if (booting) FathomColors.MutedDim else FathomColors.Amber,
                    maxLines = 1,
                    modifier = Modifier.padding(
                        horizontal = FathomSpace.pageEdge,
                        vertical = FathomSpace.xxs,
                    ),
                )
            }

            // ---- 消息区 ----
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // 上下边缘渐隐走组件库同一套：内容贴着顶栏 / 输入区时先淡出，不让文字硬切在边界上。
                // 判据不用 canScrollForward：它把内容内边距、键盘动画留下的几像素也算成"还有"，
                // 内容明明都露着底边却一直挂一道糊影。改成量首/末一项真的越出视口多少。
                val fadeSlackPx = with(LocalDensity.current) { CHAT_FADE_SLACK.toPx() }
                val chatHasContent = chat.lines.isNotEmpty()
                val chatHiddenAbove by remember(fadeSlackPx) {
                    derivedStateOf {
                        val info = listState.layoutInfo
                        val first = info.visibleItemsInfo.firstOrNull() ?: return@derivedStateOf false
                        first.offset < info.viewportStartOffset - fadeSlackPx
                    }
                }
                val chatHiddenBelow by remember(fadeSlackPx) {
                    derivedStateOf {
                        val info = listState.layoutInfo
                        val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
                        last.offset + last.size > info.viewportEndOffset + fadeSlackPx
                    }
                }
                FathomOverflowFade(
                    moreAbove = chatHasContent && chatHiddenAbove,
                    moreBelow = chatHasContent && chatHiddenBelow,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyColumn(
                        state = listState,
                        // 宽度变化期间轻微淡出：文字重排的那几帧藏在这层过渡里，不硬跳
                        // 录区挂在列表本体上（不含上下边缘渐隐）：玻璃取到的就是真实亮度，
                        // 渐隐是黑底上的一层遮罩，录进去会把玻璃压成一片黑
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = reflowAlpha }
                            .fathomBackdropSource(glassBackdrop),
                        contentPadding = PaddingValues(
                            horizontal = FathomSpace.pageEdge,
                            vertical = FathomSpace.md,
                        ),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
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
                }
                // 空态不进 LazyColumn：撑满视口的占位会被内容内边距顶成"可滚动"，
                // 收起/展开输入法时视口逐帧变化，canScrollForward 跟着抖、「↓」按钮闪成一片。
                if (chat.lines.isEmpty() && !booting) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ChatEmptyState()
                    }
                }
                if (chatHasContent && chatHiddenBelow) {
                    FathomBackToBottom(
                        state = listState,
                        onClick = { scope.launch { scrollToBottom() } },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(FathomSpace.lg),
                        backdrop = glassBackdrop,
                    )
                }
                // 工具区浮层画在页面级（见函数收尾）：消息区只管消息与提示
                // 提示浮在消息区底部居中：不占行、不顶消息，也不压输入框
                FathomNoticeHost(
                    text = notice,
                    onDismiss = { notice = null },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }

            // 一次请求可能带好几题：按请求分组，卡里一题一题过，答完整组按题序一起交回。
            // 只认当前会话的题：快照里混着别的会话的待答项，串过来就会答错窗口。
            val questionGroup = chat.pending
                .filter { it.sessionId.isBlank() || it.sessionId == chat.sessionId }
                .groupBy { it.requestId }.entries.firstOrNull()
            if (questionGroup != null) {
                QuestionCard(
                    requestId = questionGroup.key,
                    questions = questionGroup.value,
                    onSubmit = { answers ->
                        val requestId = questionGroup.key
                        scope.launch {
                            runCatching { ChatApi.replyQuestion(requestId, answers) }
                                .onFailure { chat.addError("回答失败：${it.message ?: "守护没回应"}") }
                        }
                    },
                    onReject = {
                        val requestId = questionGroup.key
                        scope.launch {
                            runCatching { ChatApi.rejectQuestion(requestId) }
                                .onFailure { chat.addError("跳过失败：${it.message ?: "守护没回应"}") }
                        }
                    },
                )
            }

            chat.permissions.forEach { permission ->
                PermissionCard(permission = permission, onError = { message -> notice = message })
            }

            // ---- 别的 App 点链接选方寸进来：底部给一条「下载到电脑」 ----
            LinkDownloadBar(onNotice = { notice = it })

            // ---- 待发附件条 ----
            if (ChatAttachments.items.isNotEmpty()) {
                LazyRow(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = FathomSpace.pageEdge),
                    horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
                ) {
                    items(ChatAttachments.items, key = { it.id }) { item ->
                        AttachmentChip(item = item, onRemove = { ChatAttachments.remove(item) })
                    }
                }
            }

            // ---- 输入行：加号（工具区开关）+ 胶囊输入 + 发送/停止 ----
            // 底对齐：输入框长到两行时只有框自己变高，左右两个圆钮停在原处，不跟着往上飘（2026-11-18 用户定）
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.md),
                verticalAlignment = Alignment.Bottom,
            ) {
                // 加号是工具区的开关；展开的按钮浮在它上方（页面级浮层），不进布局流
                val plusAngle by animateFloatAsState(
                    targetValue = if (toolsOpen) 45f else 0f,
                    animationSpec = Motion.spatialFast,
                    label = "attachPlus",
                )
                FathomIconButtonSlot(
                    contentDescription = if (toolsOpen) "收起工具" else "展开工具",
                    onClick = { toolsOpen = !toolsOpen },
                    // 底对齐时加号贴着输入框下沿，视觉上偏低；抬一点点，圆钮与输入行看着齐（2026-11-18 用户定）
                    modifier = Modifier
                        .offset(y = -FathomSpace.sm)
                        // 只报位置，不参与浮层布局：输入框长高时加号不动，浮层也就不动
                        .onGloballyPositioned { coords -> plusTopPx = coords.positionInRoot().y.toInt() },
                    edge = FathomSpace.huge,
                    tint = FathomColors.Accent,
                    // 加号也用玻璃：压在正文上时要有一块磨砂面才看得出是颗钮（2026-11-22 用户定）
                ) { tint, _ ->
                    Icon(
                        painter = painterResource(R.drawable.ic_plus),
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier
                            .size(FathomSpace.xl)
                            .rotate(plusAngle),
                    )
                }
                Spacer(Modifier.width(FathomSpace.md))
                // 胶囊输入框走组件库（FathomInput）：限行、框内滚动、上下渐隐都由组件负责
                FathomInput(
                    state = input,
                    placeholder = "发消息…",
                    // 输入框不做玻璃：小面积上玻璃只剩发白的雾，看着像框自己发亮
                    glass = false,
                    onImeSend = { send() },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(FathomSpace.md))
                ChatSendButton(busy = chat.busy, onSend = { send() }, onStop = { abortTurn() })
            }
        }

        // 工具区展开时，页面其它地方先接一次点击：点哪儿都把这列圆钮收起来（2026-11-24 用户定）。
        // 只收点击、不着色；排在浮层前面，浮层自己的按钮不受影响。
        // 点加号时这一层先吃掉那次点击、直接收起——结果与再点一次加号相同。
        if (toolsOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { toolsOpen = false },
                    ),
            )
        }

        // 输入框左侧工具区的浮层：底边钉在加号上方，输入框此刻多高都不改变它的位置
        ComposerToolTray(
            open = toolsOpen,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset {
                    // 加号上沿再抬一档，与单行输入时的间距保持一致
                    val gapPx = (FathomSpace.md + FathomSpace.sm).roundToPx()
                    val lift = pageBottomPx - plusTopPx + gapPx
                    IntOffset(0, if (plusTopPx == 0) 0 else -lift)
                },
            onCamera = {
                toolsOpen = false
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                if (granted) takePhoto() else cameraPermission.launch(Manifest.permission.CAMERA)
            },
            onImage = {
                toolsOpen = false
                imagePicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            onFile = {
                toolsOpen = false
                filePicker.launch("*/*")
            },
        )

        // 模型选择浮层（2026-11-25 用户定）：贴在顶栏模型名正下方，分组只占一行字、
        // 用量压在同一行右端靠右，模型全部平铺不折叠；点面板外任一位置收起。
        if (modelPickerOpen) {
            val gapPx = with(density) { FathomSpace.sm.toPx() }.toInt()
            val edgePx = with(density) { FathomSpace.md.toPx() }.toInt()
            val left = (pickerLeftPx - pageLeftPx).coerceAtLeast(edgePx)
            val top = pickerBottomPx - pageTopPx + gapPx
            val widthPx = (pageWidthPx - left - edgePx).coerceAtLeast(0)
            val curSel = ChatModelSelection.current ?: diskModel
            val curVariant = (if (ChatModelSelection.current != null) ChatModelSelection.variant
            else diskVariant)?.takeIf { v ->
                curSel != null && v in modelCatalog?.variantsOf(curSel.first, curSel.second).orEmpty()
            }
            ModelPickerOverlay(
                offset = IntOffset(left, top),
                width = with(density) { widthPx.toDp() },
                catalog = modelCatalog,
                selected = curSel,
                onPick = { group, model ->
                    // 同一个思考档位在新模型上也支持就留着，否则回到默认档
                    val keep = curVariant?.takeIf { it in model.variants }
                    writeSelection(context, group.id, model.id, keep)
                    scope.launch { pushSelection(group.id, model.id, keep) }
                    modelPickerOpen = false
                },
                // 余额页入口：点分组行右端的用量数字（顶栏不再挂这枚数字）
                onOpenBalance = {
                    modelPickerOpen = false
                    nav.push(Route("balance", "余额"))
                },
                onDismiss = { modelPickerOpen = false },
            )
        }

        // 思考强度浮层（2026-11-25 用户定）：贴着顶栏「思考·档位」那颗字正下方，
        // 只摆当前模型支持的档位 + 默认；点外面任一位置收起。
        if (effortPickerOpen) {
            val sel = ChatModelSelection.current ?: diskModel
            val options = sel?.let { (provider, model) ->
                modelCatalog?.variantsOf(provider, model)
            }.orEmpty()
            val current = (if (ChatModelSelection.current != null) ChatModelSelection.variant
            else diskVariant)?.takeIf { it in options }
            if (sel != null && options.isNotEmpty()) {
                val gapPx = with(density) { FathomSpace.sm.toPx() }.toInt()
                val edgePx = with(density) { FathomSpace.md.toPx() }.toInt()
                val left = (effortLeftPx - pageLeftPx).coerceAtLeast(edgePx)
                val top = effortBottomPx - pageTopPx + gapPx
                val widthPx = (pageWidthPx - left - edgePx).coerceAtLeast(0)
                ThinkingPickerOverlay(
                    offset = IntOffset(left, top),
                    // 档位名最长两个字：面板只按内容宽（2026-11-25 用户定：更紧凑）
                    width = with(density) { widthPx.toDp().coerceAtMost(88.dp) },
                    options = options,
                    selected = current,
                    onPick = { variant ->
                        writeSelection(context, sel.first, sel.second, variant)
                        scope.launch { pushSelection(sel.first, sel.second, variant) }
                        effortPickerOpen = false
                    },
                    onDismiss = { effortPickerOpen = false },
                )
            }
        }
    }
}

/**
 * 「下载到电脑」条：别的 App 点链接、在「打开方式」里选了「方寸·下载到电脑」时挂在输入区上方。
 *
 * 方寸不渲染网页，也不当浏览器：链接进来只是一件待办——点一下让守护去抓，
 * 落电脑 ~/AI/.tmp/，回执与「浏览器」App 里点下载完全同一套（同一接口、同一句提示）。
 * 抓完自动收条；失败只把原因留在页面上，条不动，方便再点一次。
 */
@Composable
private fun LinkDownloadBar(onNotice: (String) -> Unit) {
    val url = LinkDownload.pending ?: return
    var busy by remember(url) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val host = remember(url) { Uri.parse(url).host.orEmpty().ifBlank { url } }

    fun grab() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                // 守护侧限公网 80/443、128MB/60s，同步等结果，读超时放到 75 秒
                GuardApi.json(
                    "/api/v1/browser/download",
                    "POST",
                    JSONObject().put("url", url).toString(),
                    readTimeoutMs = 75_000,
                )
            }.onSuccess { r ->
                val name = r.optString("name").ifBlank { "文件" }
                val days = r.optInt("expiresDays", 0)
                onNotice("已存到电脑 .tmp/$name" + if (days > 0) "（$days 天后自动清理）" else "")
                LinkDownload.dismiss()
            }.onFailure { e ->
                onNotice("下载失败：${e.message ?: "网络错误"}")
            }
            busy = false
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.xxs)
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.Panel.copy(alpha = 0.95f))
            .clickable(enabled = !busy) { grab() }
            .padding(start = FathomSpace.lg, end = FathomSpace.xs, top = FathomSpace.sm, bottom = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_download),
            contentDescription = null,
            tint = FathomColors.Accent,
            modifier = Modifier.size(FathomSpace.xl),
        )
        Spacer(Modifier.width(FathomSpace.md))
        Column(Modifier.weight(1f)) {
            Text(
                if (busy) "正在交给电脑下载…" else "下载到电脑",
                style = MaterialTheme.typography.labelLarge,
                color = FathomColors.White,
            )
            Text(
                host,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FathomIconButtonSlot(
            contentDescription = "不下载了",
            onClick = { LinkDownload.dismiss() },
            edge = FathomSpace.huge,
            background = Color.Transparent,
            tint = FathomColors.Muted,
        ) { tint, _ ->
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(FathomSpace.xl),
            )
        }
    }
}

/**
 * 输入框左侧的展开工具区：拍照、图片、文件三枚圆钮，浮在输入框上方。
 *
 * 画在页面级的 Box 里、不进 Column 的布局流——展开／收起只动这几枚按钮，
 * 消息区、输入行的高度都不跟着变（2026-11-18 用户定）。
 * 位置钉在加号上沿（见调用处的 offset）：输入框长高只动框自己，这列圆钮原地不动
 * （2026-11-19 用户定）。底边钉住往上长，收起时缩回加号那一侧。
 * 模式切换 2026-11-25 已挪到顶栏最右（原「新建会话」的位置）。
 *
 * 单独拆成函数还带着一个目的：这里不能再落到 Column 的 ColumnScope 重载上，
 * 否则浮层会被当成 Column 的一项，位置和命中区都会跟着列走。
 */
@Composable
private fun ComposerToolTray(
    open: Boolean,
    modifier: Modifier = Modifier,
    onCamera: () -> Unit,
    onImage: () -> Unit,
    onFile: () -> Unit,
) {
    AnimatedVisibility(
        visible = open,
        modifier = modifier,
        enter = expandVertically(
            expandFrom = Alignment.Bottom,
            animationSpec = Motion.spatialSizeStrict,
        ) + fadeIn(animationSpec = Motion.fade),
        exit = shrinkVertically(
            shrinkTowards = Alignment.Bottom,
            animationSpec = Motion.spatialSizeStrict,
        ) + fadeOut(animationSpec = Motion.fade),
    ) {
        Column(
            Modifier.padding(start = FathomSpace.pageEdge),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            // 拍照在最上面（2026-11-18 用户定）：随手拍一张就是最常用的那一档
            ComposerToolButton(icon = R.drawable.ic_camera, label = "拍照", onClick = onCamera)
            ComposerToolButton(icon = R.drawable.ic_file_image, label = "图片", onClick = onImage)
            ComposerToolButton(icon = R.drawable.ic_file_doc, label = "文件", onClick = onFile)
        }
    }
}

/**
 * 输入框左侧工具区里的一个圆钮：与加号同尺寸（32dp）、图标 18dp。
 *
 * 只承接「图片／文件」这类一次性动作，点完就把工具区收起；模式切换有自己的状态，不走这里。
 */
@Composable
private fun ComposerToolButton(icon: Int, label: String, onClick: () -> Unit) {
    FathomIconButtonSlot(
        contentDescription = label,
        onClick = onClick,
        edge = FathomSpace.huge,
        tint = FathomColors.Accent,
        // 浮在正文上的一列小圆钮：跟抽屉里一样走玻璃（2026-11-22 用户定）
    ) { tint, _ ->
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * 思考构建切换（执行／规划）：2026-11-25 用户定从输入框左侧工具区挪到顶栏最右，
 * 占的正是原「新建会话」那颗钮的位置（新建会话改到侧栏独占一整排）。
 * 单击即在两种模式间切——不收起任何东西，好让人看着图标变完。
 *
 * 图标从当前形态缩着淡出、从偏移角度拧回正位，看着像同一个图标在变形。
 */
@Composable
private fun AgentModeButton(sessionId: String?) {
    val planning = GuardSettings.agentMode == AgentMode.Plan
    FathomIconButtonSlot(
        contentDescription =
            if (planning) "规划模式，切换到执行模式" else "执行模式，切换到规划模式",
        // 先记在本会话的草稿里，发送时随 agent 带给守护落到会话上
        onClick = {
            GuardSettings.updateAgentMode(
                if (planning) AgentMode.Build else AgentMode.Plan,
                sessionId = sessionId,
            )
        },
        edge = 38.dp,
        shape = FathomButtonShape.Pill,
        // 顶栏这颗不铺玻璃：整屏没有可采的画面，玻璃只剩一层白雾（2026-11-22 用户定）
        glass = false,
    ) { tint, _ ->
        AnimatedContent(
            targetState = planning,
            transitionSpec = {
                // 旧图标缩着淡出，新图标从偏移角度拧回正位：看着像同一个图标在变形
                (
                    scaleIn(initialScale = 0.45f, animationSpec = Motion.spatial) +
                        fadeIn(animationSpec = Motion.fade)
                    ).togetherWith(
                    scaleOut(targetScale = 0.45f, animationSpec = Motion.spatialFast) +
                        fadeOut(animationSpec = Motion.fade),
                )
            },
            label = "agentMode",
        ) { plan ->
            val spin = remember(plan) { Animatable(if (plan) -90f else 90f) }
            LaunchedEffect(spin) { spin.animateTo(0f, Motion.spatial) }
            Icon(
                painter = painterResource(
                    if (plan) R.drawable.ic_mode_plan else R.drawable.ic_wrench,
                ),
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = spin.value },
            )
        }
    }
}

/** 发送/停止圆钮：照「暂停」那类播放钮的主题——安静圆底 + 一个着色图标，没有实底填充。
 *
 * 2026-11-14 用户二次点名：强调色实底那块亮片太扎眼，也不够简单。现在只剩一圆一图标，
 * 底色跟左侧附件钮同一档（Panel），颜色只落在图标上；忙碌时底色换成红色微底、图标换成实心方块。
 * 直径 44dp 与阅读器/朗读页的播放暂停钮同档，正好和胶囊输入框齐高。
 *
 * 2026-11-23 用户定：停止会打断整轮回复，按住 500ms（系统长按阈值）才生效，
 * 手指擦过输入行不再误停；发送是主操作，仍然单击即发。 */
@Composable
private fun ChatSendButton(busy: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    FathomIconButtonSlot(
        contentDescription = if (busy) "按住停止" else "发送",
        // busy 时单击不做事，只有长按才停；空闲时保持单击发送。
        onClick = { if (!busy) onSend() },
        onLongClick = if (busy) ({ onStop() }) else null,
        edge = 44.dp,
        background = if (busy) FathomColors.RedSoft else FathomColors.Panel,
        tint = if (busy) FathomColors.Red else FathomColors.Accent,
    ) { tint, _ ->
        Icon(
            painter = painterResource(
                if (busy) R.drawable.ic_stop_plain else R.drawable.ic_send_arrow,
            ),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(if (busy) FathomSpace.xl else FathomSpace.xxl),
        )
    }
}

// ---- 顶栏 ----

/** 抽屉开关（只在手机档出现）：全部会话都在抽屉里。 */
@Composable
private fun DrawerButton(onClick: () -> Unit) {
    FathomIconButton(
        icon = painterResource(R.drawable.ic_menu),
        contentDescription = "会话",
        onClick = onClick,
        size = FathomButtonSize.Medium,
        shape = FathomButtonShape.Pill,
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

/** 过程行的小图标：按引擎原名（raw）分类，原名缺失时按中文动作名兜底；未知回退扳手。 */
private fun toolIconRes(raw: String, title: String): Int {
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
private fun ChatLine(line: Line) {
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
private fun AbortMark() {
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
private fun FuseMark(reason: String) {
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
private fun LoadMoreRow(text: String, onClick: () -> Unit) {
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
private fun UserBubble(text: String) {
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
private fun SentAttachmentChip(name: String, image: Boolean, onClick: (() -> Unit)? = null) {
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
private fun AttachmentChip(item: ChatAttachment, onRemove: () -> Unit) {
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
            .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.xs)
            .background(FathomColors.Card, RoundedCornerShape(FathomRadius.card))
            .padding(FathomSpace.lg),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
    ) {
        Text(
            "需要你的确认",
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
        )
        Text(
            "引擎在等人工放行，允许后继续执行",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Muted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(
                "允许一次",
                tone = FathomButtonTone.Secondary,
                enabled = !submitting,
                onClick = { submit("once") },
            )
            FathomButton(
                "总是允许",
                tone = FathomButtonTone.Ghost,
                enabled = !submitting,
                onClick = { submit("always") },
            )
            FathomButton(
                "拒绝",
                tone = FathomButtonTone.Danger,
                enabled = !submitting,
                onClick = { submit("reject") },
            )
        }
    }
}

// ---- 提问卡 ----

/**
 * 提问卡：守护一次可能带好几题（引擎的 AskUserQuestion 一个请求最多四题）。
 *
 * 一题一屏按顺序过：点选项就算答完、立刻进下一题；多选要再点「确定」。
 * 自定义回答只有输入内容后才出现「回答」按钮（2026-11-16 用户定）。
 * 「跳过」只跳这一题，整组全空才改走拒绝，跟旧版「跳过」语义一致。
 *
 * 旧版每张卡各自提交、只带自己那一题的答案，守护按题序取，后面的题就成了空答案，
 * 看起来像"点了第一题就跳过后面的"——这是真 bug，现在攒齐全组再交，题序不会错位。
 */
@Composable
private fun QuestionCard(
    requestId: String,
    questions: List<ChatQuestion>,
    onSubmit: (List<List<String>>) -> Unit,
    onReject: () -> Unit,
) {
    var index by remember(requestId) { mutableStateOf(0) }
    var answers by remember(requestId) {
        mutableStateOf(List(questions.size) { emptyList<String>() })
    }
    var submitted by remember(requestId) { mutableStateOf(false) }
    var selected by remember(requestId, index) { mutableStateOf<Set<String>>(emptySet()) }
    var custom by remember(requestId, index) { mutableStateOf("") }
    val question = questions.getOrNull(index)

    /** 交掉当前这题：写进对应位置，清空本题的临时输入，再进下一题；最后一题答完整组提交。 */
    fun commit(answer: List<String>) {
        val next = answers.toMutableList()
        while (next.size < questions.size) next.add(emptyList())
        next[index] = answer
        answers = next
        selected = emptySet()
        custom = ""
        if (index + 1 < questions.size) {
            index += 1
        } else {
            submitted = true
            if (next.all { it.isEmpty() }) onReject() else onSubmit(next)
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.xs)
            .background(FathomColors.Card, RoundedCornerShape(FathomRadius.card))
            .padding(FathomSpace.lg),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
    ) {
        if (submitted) {
            Text(
                "已作答，等回复…",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
            return@Column
        }
        if (question == null) return@Column
        if (questions.size > 1) {
            Text(
                "第 ${index + 1} / ${questions.size} 题",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
        }
        // 引擎的 header（小标题）和正文分两行显示：只留标题会让人不知道在答什么
        if (question.header.isNotBlank() && question.header != question.text) {
            Text(
                question.header,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Muted,
            )
        }
        Text(
            question.text,
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
        )
        question.options.forEach { option ->
            val checked = option in selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(if (checked) FathomColors.AccentSoft else FathomColors.Panel)
                    .clickable {
                        if (question.multiple) {
                            selected = if (checked) selected - option else selected + option
                        } else {
                            // 单选：点了就算答完，直接进下一题
                            selected = setOf(option)
                            commit(listOf(option))
                        }
                    }
                    .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            ) {
                // 多选给个方框勾：只有底色变化看不出"能勾好几项"
                if (question.multiple) {
                    Box(
                        Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (checked) FathomColors.Accent else FathomColors.PanelDark),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (checked) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                tint = FathomColors.White,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
                Text(
                    option,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (checked) FathomColors.Accent else FathomColors.FgSoft,
                )
            }
        }
        if (question.multiple) {
            Text(
                if (selected.isEmpty()) "可多选，选好后点「确定」"
                else "已选 ${selected.size} 项，点「确定」提交",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .background(FathomColors.PanelDark, RoundedCornerShape(FathomRadius.row))
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        ) {
            if (custom.isEmpty()) {
                Text(
                    "自定义回答…",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.MutedDim,
                )
            }
            BasicTextField(
                value = custom,
                onValueChange = { custom = it },
                textStyle = MaterialTheme.typography.bodySmall.copy(color = FathomColors.White),
                cursorBrush = SolidColor(FathomColors.Accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            // 多选：勾选项与自定义补充一起交（自定义只是追加一条，不顶掉已选项）
            if (question.multiple && (selected.isNotEmpty() || custom.isNotBlank())) {
                FathomButton(
                    "确定",
                    tone = FathomButtonTone.Secondary,
                    onClick = {
                        // 按选项原顺序交，不按点击先后：引擎按题序取值
                        val picked = question.options.filter { it in selected }
                        val extra = custom.trim()
                        commit(if (extra.isEmpty()) picked else picked + extra)
                    },
                )
            }
            // 单选：回答钮只在写了自定义回答时出现；点选项本身就走，不用再按
            if (!question.multiple && custom.isNotBlank()) {
                FathomButton(
                    "回答",
                    tone = FathomButtonTone.Secondary,
                    onClick = { commit(listOf(custom.trim())) },
                )
            }
            FathomButton("跳过", tone = FathomButtonTone.Ghost, onClick = { commit(emptyList()) })
        }
    }
}

