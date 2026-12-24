package com.lbzz.servicemanager.ui.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject

/**
 * 聊天域契约的端侧模型（守护侧实现见 guard/chat_contract.py）。
 *
 * 端上不再解析 opencode 的事件形状：守护已经把 `session.status` / `message.part.*`
 * 归类成 `status|tool|message|question|permission|session|fuse|resync`，轮次与工具的动作名也在
 * 那一侧算好。这里只做三件事——解析、在本地重建状态、把用户操作翻译成现有接口调用。
 */

data class ChatTool(
    val id: String,
    /** 展示名（守护已翻成中文动作名，如「读取文件」「检索记忆（guard_memory_search）」）。 */
    val name: String,
    /** 引擎原名（read / guard_memory_search / mcp__…），过程行图标按它分类。 */
    val raw: String = "",
    val detail: String,
    val state: String,   // running | done | error
)

/** 待答提问：一道题一条（同一 requestID 下多题按顺序各占一条，答案也按顺序回传）。 */
data class ChatQuestion(
    val requestId: String,
    /** 题目小标题（引擎的 header），可以空。 */
    val header: String,
    /** 问题正文；引擎只给了标题时退化成标题。 */
    val text: String,
    val options: List<String>,
    val multiple: Boolean,
    /** 提问属于哪个会话：快照里的 pending 是全部会话混在一起的，不按它过滤就会串会话。 */
    val sessionId: String = "",
)

data class ChatEvent(
    val type: String,
    val seq: Long,
    val sessionId: String,
    val turnId: String,
    val status: String,      // status 事件：busy|idle|retry|error
    val error: String,
    val reason: String,
    val toolId: String,
    val toolName: String,
    /** 引擎原名（read / bash / guard_memory_search），过程行图标按它分类。 */
    val raw: String,
    val detail: String,
    val partId: String,
    val part: String,        // message 事件：text|reasoning
    val delta: String,
    val requestId: String,
    val questions: List<ChatQuestion>,
    val state: String,       // tool: running|done|error；message: start|delta；question: asked|...
    val action: String,
)

fun parseChatEvent(root: JSONObject): ChatEvent? {
    val type = root.optString("type")
    if (type.isBlank()) return null
    val requestId = root.optString("requestId")
    return ChatEvent(
        type = type,
        seq = root.optLong("seq"),
        sessionId = root.optString("sessionId"),
        turnId = root.optString("turnId"),
        status = root.optString("status"),
        error = root.optString("error"),
        reason = root.optString("reason"),
        toolId = root.optString("toolId"),
        toolName = root.optString("name"),
        raw = root.optString("raw"),
        detail = root.optString("detail"),
        partId = root.optString("partId"),
        part = root.optString("part"),
        delta = root.optString("delta"),
        requestId = requestId,
        questions = parseQuestionPayload(requestId, root.optJSONArray("questions"),
            root.optString("sessionId")),
        state = root.optString("state"),
        action = root.optString("action"),
    )
}

/** 引擎提问的形状：每题 {question|text, header, multiple, options:[{label,description}|"..."]}。 */
private class Prompt(
    val text: String,
    val header: String,
    val options: List<String>,
    val multiple: Boolean,
)

private fun parsePrompts(arr: JSONArray?): List<Prompt> {
    if (arr == null) return emptyList()
    val out = ArrayList<Prompt>()
    for (i in 0 until arr.length()) {
        val q = arr.optJSONObject(i) ?: continue
        val text = q.optString("question").ifBlank { q.optString("text") }
        val header = q.optString("header")
        val options = ArrayList<String>()
        q.optJSONArray("options")?.let { opts ->
            for (j in 0 until opts.length()) {
                val item = opts.opt(j)
                when (item) {
                    is JSONObject -> {
                        val label = item.optString("label").ifBlank { item.optString("value") }
                        if (label.isNotBlank()) options.add(label)
                    }
                    is String -> if (item.isNotBlank()) options.add(item)
                }
            }
        }
        if (text.isBlank() && header.isBlank() && options.isEmpty()) continue
        out.add(Prompt(text, header, options, q.optBoolean("multiple")))
    }
    return out
}

/** 把"一个 requestID 下的多个小问"逐题展开：每题一条，选项不能跨题混在一起。 */
private fun parseQuestionPayload(requestId: String, arr: JSONArray?, sessionId: String = ""): List<ChatQuestion> {
    val prompts = parsePrompts(arr)
    if (requestId.isBlank() || prompts.isEmpty()) return emptyList()
    return prompts.map { p ->
        ChatQuestion(
            requestId = requestId,
            header = p.header.trim(),
            text = p.text.ifBlank { p.header }.ifBlank { "AI 在等你确认" }.trim(),
            options = p.options.distinct(),
            multiple = p.multiple,
            sessionId = sessionId,
        )
    }
}

/**
 * 历史/快照里的待答提问：{sessionID, requestID, questions[]}。
 *
 * 一次请求可能带好几题（引擎一个 AskUserQuestion 最多四题），必须逐题展开成多条——
 * 只取第一道会把后面的题吞掉，端上就成了"答完这题直接提交"（2026-11-22 修）。
 */
private fun parsePendingEntries(item: JSONObject): List<ChatQuestion> {
    val requestId = item.optString("requestID").ifBlank { item.optString("requestId") }
    val sid = item.optString("sessionID").ifBlank { item.optString("sessionId") }
    return parseQuestionPayload(requestId, item.optJSONArray("questions"), sid)
}

/** 会话快照：守护侧此刻的真状态（打开页面/重连先取一次，再用事件流增量维护）。 */
data class ChatSessionSnapshot(
    val sessionId: String,
    val turnId: String,
    val status: String,
    val tools: List<ChatTool>,
    val compacting: Boolean = false,
)

data class ChatSnapshot(
    val seq: Long,
    val sessions: List<ChatSessionSnapshot>,
    val pending: List<ChatQuestion>,
)

fun parseChatSnapshot(data: JSONObject): ChatSnapshot {
    val sessions = ArrayList<ChatSessionSnapshot>()
    data.optJSONArray("sessions")?.let { arr ->
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val tools = ArrayList<ChatTool>()
            s.optJSONArray("tools")?.let { ts ->
                for (j in 0 until ts.length()) {
                    val t = ts.optJSONObject(j) ?: continue
                    tools.add(
                        ChatTool(
                            id = t.optString("toolId"),
                            name = t.optString("name"),
                            raw = t.optString("raw"),
                            detail = t.optString("detail"),
                            state = t.optString("state"),
                        ),
                    )
                }
            }
            sessions.add(
                ChatSessionSnapshot(
                    sessionId = s.optString("sessionId"),
                    turnId = s.optString("turnId"),
                    status = s.optString("status"),
                    tools = tools,
                    compacting = s.optBoolean("compacting"),
                ),
            )
        }
    }
    val pending = ArrayList<ChatQuestion>()
    data.optJSONArray("pending")?.let { arr ->
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            pending.addAll(parsePendingEntries(p))
        }
    }
    return ChatSnapshot(data.optLong("seq"), sessions, pending)
}

/** 历史行：role 只有 user/assistant/thought/tool/error/note 这几种（守护侧已归一）。 */
data class ChatHistoryLine(
    val role: String,
    val text: String,
    /** 引擎消息 id（撤回按它定位）；老记录/守护没带时为空。 */
    val id: String = "",
)

data class ChatHistory(
    val lines: List<ChatHistoryLine>,
    val total: Int,
    val pending: List<ChatQuestion>,
    val title: String,
    /** 会话自己的模型（引擎口径 provider/model/variant），null=守护老版本没回。 */
    val model: Pair<String, String>? = null,
    val variant: String? = null,
)

fun parseHistory(data: JSONObject): ChatHistory {
    val lines = ArrayList<ChatHistoryLine>()
    data.optJSONArray("messages")?.let { arr ->
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val text = m.optString("text")
            if (text.isBlank()) continue
            lines.add(ChatHistoryLine(m.optString("role"), text, m.optString("id")))
        }
    }
    val pending = ArrayList<ChatQuestion>()
    data.optJSONArray("pendingQuestions")?.let { arr ->
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            pending.addAll(parsePendingEntries(p))
        }
    }
    val title = data.optJSONObject("session")?.optString("name").orEmpty()
    val session = data.optJSONObject("session")
    val model = session?.optJSONObject("model")?.let { mo ->
        val p = mo.optString("provider")
        val m = mo.optString("model")
        if (p.isNotBlank() && m.isNotBlank()) p to m else null
    }
    return ChatHistory(
        lines = lines,
        total = data.optInt("totalMessages"),
        pending = pending,
        title = title,
        model = model,
        variant = session?.optJSONObject("model")?.optString("variant")?.takeIf { it.isNotBlank() },
    )
}

/** 聊天域接口的薄封装：所有路径都走管理面，鉴权头由 [GuardApi] 统一加。 */
object ChatApi {
    /** 事件流：`since` 给了就从守护的环形缓冲续传，太旧会先收到一条 resync。 */
    fun events(since: Long?, onConnected: () -> Unit = {}, onAlive: () -> Unit = {}): Flow<ChatEvent> = flow {
        val query = if (since != null && since > 0) "?since=$since" else ""
        GuardApi.sseLines("/api/v1/chat/events$query", onOpen = onConnected, onAlive = onAlive)
            .collect { line ->
            val event = runCatching { parseChatEvent(JSONObject(line)) }.getOrNull()
            if (event != null) emit(event)
        }
    }.flowOn(Dispatchers.IO)

    suspend fun snapshot(): ChatSnapshot = withContext(Dispatchers.IO) {
        parseChatSnapshot(GuardApi.json("/api/v1/chat/snapshot").body())
    }

    suspend fun abort(sessionId: String) {
        GuardApi.json("/api/v1/bridge/abort", "POST", JSONObject().put("sessionId", sessionId).toString())
    }

    suspend fun replyQuestion(requestId: String, answers: List<List<String>>) {
        val arr = JSONArray()
        answers.forEach { perQuestion ->
            val inner = JSONArray()
            perQuestion.forEach { inner.put(it) }
            arr.put(inner)
        }
        GuardApi.json(
            "/api/v1/bridge/question/reply", "POST",
            JSONObject().put("requestID", requestId).put("answers", arr).toString(),
        )
    }

    suspend fun rejectQuestion(requestId: String) {
        GuardApi.json(
            "/api/v1/bridge/question/reject", "POST",
            JSONObject().put("requestID", requestId).toString(),
        )
    }
}

/** 信封拆包：管理面统一回 Envelope，data 才是业务体；老接口原样回时退回自身。 */
fun JSONObject.body(): JSONObject = optJSONObject("data") ?: this
