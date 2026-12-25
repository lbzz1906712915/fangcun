package com.lbzz.servicemanager.ui.feature.chat

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.lbzz.servicemanager.ui.data.ChatEvent
import com.lbzz.servicemanager.ui.data.ChatQuestion
import com.lbzz.servicemanager.ui.data.ChatTool
import com.lbzz.servicemanager.ui.data.body
import kotlinx.coroutines.channels.Channel

/**
 * 聊天时间线：行模型、会话状态与 SSE 事件归并。
 *
 * 2026-11-26 审计从 ChatScreen.kt 拆出：这一层只认「事件 → 行」的记账，
 * 不碰布局，可以单独读、单独改。
 */
/**
 * 滚动让位闸（旧版实测定案：滚动中顺手换字本身就是负担）。
 *
 * 双击快滑之间 `isScrollInProgress` 会短暂为 false，只看它会漏检，
 * 所以再加一条"最近 250ms 有过滚动"。两条都过才允许落新正文。
 */
/** 消息流底边渐隐的触发余量：只剩这点（内容内边距级别）不算溢出，别挂遮罩。 */
internal val CHAT_FADE_SLACK = 12.dp

/** 换会话多久没装完才铺开整屏点阵：几十毫秒就出来的（缓存命中之类）不闪这一下。 */
internal const val ORB_DELAY_MS = 50L

internal class ScrollGate {
    @Volatile private var scrolling = false
    @Volatile private var lastScrollAt = 0L

    fun set(value: Boolean) {
        scrolling = value
        if (value) lastScrollAt = System.currentTimeMillis()
    }

    fun busy(): Boolean = scrolling || System.currentTimeMillis() - lastScrollAt < 250L
}

internal class Line(
    val key: String,
    val role: String,          // user | assistant | thought | tool | error | abort | note
    text: String,
    val title: String = "",    // 工具行：中文动作名
    val raw: String = "",      // 工具行：引擎原名（read / bash / guard_*），图标按它分类
    /** 引擎消息 id：撤回按它定位；实时流刚发出的行在受理回包里回填，历史回填行直接带。 */
    msgId: String = "",
) {
    var text by mutableStateOf(text)
    var msgId by mutableStateOf(msgId)
    var state by mutableStateOf("done")   // 工具行：running | done | error
}

/** 等人工放行的权限框（permission.asked 是一次性事件，快照不带，只能靠事件流记）。 */
internal class ChatPermission(
    val sessionId: String,
    val requestId: String,
)

internal class ChatSession {
    var sessionId by mutableStateOf<String?>(null)
    var title by mutableStateOf("新会话")
    var busy by mutableStateOf(false)
    var inTurn by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var lastSeq by mutableLongStateOf(0L)
    var pending by mutableStateOf<List<ChatQuestion>>(emptyList())
    val permissions = mutableStateListOf<ChatPermission>()
    val lines = mutableStateListOf<Line>()

    /**
     * 现场长出来的行 key：只有这些进场带弹簧，历史回填、翻页前插、整表替换都不算。
     *
     * 不进状态：行加进 [lines] 时本来就会重组，读它不需要额外触发一次。
     */
    val freshKeys = mutableSetOf<String>()

    /** 现场落一行（事件流或本机操作），同时记进 [freshKeys]。 */
    fun addLive(line: Line) {
        lines.add(line)
        freshKeys += line.key
    }

    /** key → 行索引：流式增量按 partId 找行，不能每来一个 delta 就扫全表。 */
    private val byKey = HashMap<String, Line>()

    /** 攒着的流式正文：delta 不逐条写状态，按帧合批落盘（见 ChatScreen 的合批协程）。 */
    private val streamBuf = LinkedHashMap<String, StringBuilder>()
    private val streamRole = HashMap<String, String>()

    /**
     * 缓冲里还有没落盘的正文：合批协程不轮询，由这里发一次信号叫醒。
     *
     * 用「合并信道」而不是状态位：合批协程正在刷的时候又来一条 delta，
     * 只留一个待处理信号，不会丢；状态位在并发下要靠推理才敢说没漏。
     */
    val deltaSignal = Channel<Unit>(Channel.CONFLATED)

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

    fun addHistoryLine(role: String, text: String, id: String = "") {
        // 回放把一轮里的工具调用合并成一条文本（每行「⚙ 动作：目标 · 完成」），
        // 原样当一行渲染会全用同一个兜底图标，这里拆回逐条工具行各配自己的图标。
        if (role == "tool" && text.contains('⚙')) {
            for (block in text.split('\n')) {
                val row = block.trim()
                if (row.isEmpty()) continue
                if (!row.startsWith("⚙")) {
                    lines.add(Line("hist:${histSeq++}", role, row, msgId = id))
                    continue
                }
                val body = row.removePrefix("⚙").trim()
                    .removeSuffix(" · 完成").removeSuffix(" · 出错").trim()
                val cut = body.indexOf('：')
                val title = if (cut >= 0) body.substring(0, cut).trim() else body
                val detail = if (cut >= 0) body.substring(cut + 1).trim() else ""
                lines.add(Line("hist:${histSeq++}", role, detail, title = title, msgId = id))
            }
            return
        }
        // 同一段正文本轮已经站着（流式刚写完／上一页刚回填过），别再落第二行
        if (role == "assistant" && duplicateAssistantLine(text) != null) return
        lines.add(Line("hist:${histSeq++}", role, text, msgId = id))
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
        freshKeys += line.key
    }

    private fun drop(line: Line) {
        lines.remove(line)
        byKey.remove(line.key)
    }

    /** 流式正文先入缓冲；同一个 part 的多条 delta 合成一次状态写入。 */
    fun bufferDelta(key: String, part: String, delta: String) {
        streamBuf.getOrPut(key) { StringBuilder() }.append(delta)
        deltaSignal.trySend(Unit)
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
        freshKeys.clear()
        dropStreamBuffers()
    }

    /**
     * 从 [key] 那一行起（含）整段截掉，连 key 索引一起清。
     *
     * 撤回成功后本地先截断，不等回填：守护原文稍后到，期间列表里不能还挂着已撤回的问答。
     */
    fun truncateFrom(key: String) {
        val at = lines.indexOfFirst { it.key == key }
        if (at < 0) return
        while (lines.size > at) {
            val gone = lines.removeAt(lines.size - 1)
            byKey.remove(gone.key)
        }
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
        freshKeys.clear()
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
        addLive(Line("error:${System.nanoTime()}", "error", text))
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
                            addLive(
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
                            addLive(Line("abort:${System.nanoTime()}", "abort", "—— 已打断 ——"))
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
                addLive(Line("fuse:${System.nanoTime()}", "fuse", event.reason))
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
                        addLive(Line("note:${System.nanoTime()}", "note", "权限确认已处理"))
                    }
                }
            }
        }
    }

    /**
     * 轮次收尾的唯一出口：剪掉空正文，没有回复就说一句。
     *
     * 正常收尾不再落「—— 已结束 ——」（2026-12-06 用户定）：这条标记没有信息量；
     * 要拿这段回答就长按正文自由选字复制（2026-12-25 用户定，连正文底下那枚「复制」也撤了）。
     * 旧记录里残留的标记仍由 [dropTrailingEndNote] 收拾。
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
            addLive(Line("note:${System.nanoTime()}", "note", "（本轮没有回复）"))
        }
    }
}
