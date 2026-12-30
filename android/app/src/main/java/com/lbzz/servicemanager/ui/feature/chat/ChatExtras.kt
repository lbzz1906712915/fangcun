package com.lbzz.servicemanager.ui.feature.chat

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.ui.data.ChatHistoryLine
import com.lbzz.servicemanager.ui.data.ChatQuestion
import com.lbzz.servicemanager.ui.data.parseHistory
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.body
import com.lbzz.servicemanager.ui.shell.DeviceDock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 聊天页在「聊天域契约」之外还需要的几件事。
 *
 * ChatContract 只覆盖事件流/快照/历史/提问；旧聊天页用到的会话清单元数据、
 * 附件上传、分支/压缩/删除和模型偏好读，都放在这里，不改公共契约。
 */

/** 会话清单里的一条：契约之外还要水位（contextPct）与子会话标记。 */
data class ChatSessionMeta(
    val id: String,
    val title: String,
    /** 会话自己的 agent（build/plan）：切会话时按它刷模式按钮，空串＝守护没给。 */
    val agent: String,
    val updatedAt: String,
    val messageCount: Int,
    /** 上下文用量百分比；守护没登记模型窗口时没有这个字段。 */
    val contextPct: Int?,
    val sub: Boolean,
    /** 用户锁住的会话：深夜记忆提炼后原文保留，侧栏行首显示锁标。 */
    val locked: Boolean = false,
    /** 用户手动归档的会话：左滑归档后收进侧栏「归档」列表。 */
    val archived: Boolean = false,
    /**
     * 会话自己的模型（引擎口径：provider 是 cmd/opencode-go 这类桥侧 id，不是分组 id）。
     * 2026-12-02 用户定：每个会话各用各的模型，切会话按它回填顶栏；null=守护老版本没回。
     */
    val model: Pair<String, String>? = null,
    val variant: String? = null,
    /** 会话归属哪台方寸后端；空串表示旧缓存没记来源。 */
    val deviceId: String = "",
    /** 子机标签（当前设备名）；主机留空不展示标签。 */
    val deviceTag: String = "",
    /** 主机归档栏里的子机转存记录：原会话所在的子机 id，空串表示普通会话。 */
    val sourceDeviceId: String = "",
)

data class ChatSessions(
    val list: List<ChatSessionMeta>,
)

/** 一次历史回包：默认 all=1 整段全取；旧口径按 rounds=N&roundPage=k 切片时 older 是切片前还剩的条数。 */
data class ChatHistoryPage(
    val lines: List<ChatHistoryLine>,
    val total: Int,
    val pending: List<ChatQuestion>,
    val title: String,
    /** 这一页之前还剩多少条（>0 才能「加载更早」）。 */
    val older: Int,
    val hasMore: Boolean,
    /** 会话自己的模型（引擎口径 provider/model），null=守护老版本没回。 */
    val model: Pair<String, String>? = null,
    val variant: String? = null,
)

/** 本机已备好、等待上传的附件（上传成功后 macPath 才是电脑侧路径）。 */
data class PreparedAttachment(
    val file: File,
    val displayName: String,
    val looksImage: Boolean,
)

/** 一条消息受理回来的定位：会话 id + 这条用户消息在引擎里的 id（撤回按它定位）。 */
data class PromptReceipt(
    val sessionId: String,
    val messageId: String = "",
)

/** 收件箱里一条排队消息：任务在跑时发的后续消息，轮次跑完才投递。 */
data class QueuedMessage(
    val id: String,
    val text: String,
    /** 附件（名字 + 电脑侧绝对路径）：投递后正文里也要按同一格式带出来。 */
    val files: List<Pair<String, String>>,
)

object ChatExtras {
    private const val MAX_UPLOAD_BYTES = 128L * 1024 * 1024

    private const val SESSIONS_PREFS = "chat_sessions"
    private const val SESSIONS_FETCH_TIMEOUT_MS = 2500L

    /**
     * 上次拿到的会话清单，按设备各存一份；列表侧把各设备缓存合并展示。
     *
     * 隧道首包要几百毫秒，切设备或冷启动时空着列表会让人以为会话丢了；
     * 先摆缓存再后台刷新，会话本身的正文仍以守护为准。
     */
    suspend fun cachedSessions(context: Context): ChatSessions? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(SESSIONS_PREFS, Context.MODE_PRIVATE)
        val out = ArrayList<ChatSessionMeta>()
        var hit = false
        for (device in GuardChannel.devices(app)) {
            val raw = prefs.getString(sessionsKey(device.id), null) ?: continue
            val parsed = runCatching {
                parseSessions(JSONObject(raw), device.id, deviceTag(app, device))
            }.getOrNull() ?: continue
            hit = true
            out.addAll(parsed.list)
        }
        if (hit) ChatSessions(dedupeSessions(out)) else null
    }

    private fun sessionsKey(deviceId: String) = "device:$deviceId"

    private fun deviceTag(context: Context, device: GuardChannel.Device): String =
        if (device.platform == "darwin") "" else GuardChannel.displayName(context, device)

    private fun sortSessions(list: List<ChatSessionMeta>): List<ChatSessionMeta> =
        list.sortedWith(
            compareByDescending<ChatSessionMeta> { it.updatedAt }
                .thenByDescending { it.messageCount },
        )

    /** 子机原会话和主机转存副本共用同一个 id：优先留主机副本，归档栏里只出一行并带子机标签。 */
    private fun dedupeSessions(list: List<ChatSessionMeta>): List<ChatSessionMeta> {
        val byId = LinkedHashMap<String, ChatSessionMeta>()
        for (meta in list) {
            val prev = byId[meta.id]
            if (prev == null || (prev.sourceDeviceId.isBlank() && meta.sourceDeviceId.isNotBlank())) {
                byId[meta.id] = meta
            }
        }
        return sortSessions(byId.values.toList())
    }

    /** 汇总所有设备的会话：各设备并发读自己的清单，失败的设备保留上次缓存。 */
    suspend fun sessions(context: Context, limit: Int = 50): ChatSessions = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(SESSIONS_PREFS, Context.MODE_PRIVATE)
        val devices = GuardChannel.devices(app)
        val fetched = coroutineScope {
            devices.map { device ->
                async {
                    val key = sessionsKey(device.id)
                    val tag = deviceTag(app, device)
                    val cached = {
                        prefs.getString(key, null)?.let { raw ->
                            runCatching {
                                parseSessions(JSONObject(raw), device.id, tag)
                            }.getOrNull()
                        }
                    }
                    if (!DeviceDock.isOnline(app, device)) {
                        return@async cached() to (null as Throwable?)
                    }
                    try {
                        val data = fetchSessionsJson(app, device, limit)
                        prefs.edit().putString(key, data.toString()).apply()
                        parseSessions(data, device.id, tag) to (null as Throwable?)
                    } catch (t: Throwable) {
                        cached() to t
                    }
                }
            }.awaitAll()
        }
        if (fetched.all { it.first == null } && fetched.isNotEmpty()) {
            throw fetched.firstNotNullOfOrNull { it.second } ?: IllegalStateException("未连接守护")
        }
        val lists = fetched.mapIndexedNotNull { idx, pair ->
            pair.first?.let { devices.getOrNull(idx) to it }
        }
        val combined = lists.flatMap { it.second.list }.toMutableList()
        val hostDevice = devices.firstOrNull { it.platform == "darwin" }
        if (hostDevice != null) {
            val hostIds = lists.firstOrNull { it.first?.id == hostDevice.id }
                ?.second?.list?.map { it.id }?.toSet().orEmpty()
            val missing = lists
                .filter { it.first?.platform?.let { p -> p != "darwin" } == true }
                .flatMap { it.second.list.filter { m -> m.archived } }
                .filter { it.id !in hostIds }
                .distinctBy { it.id }
            for (meta in missing.take(20)) {
                val sub = devices.firstOrNull { it.id == meta.deviceId } ?: continue
                runCatching {
                    transferSubToHost(app, meta, sub, hostDevice)
                }.onSuccess {
                    combined.add(
                        meta.copy(
                            deviceTag = GuardChannel.displayName(app, sub).ifBlank { sub.name },
                            deviceId = hostDevice.id,
                            sourceDeviceId = sub.id,
                            archived = true,
                        ),
                    )
                }
            }
        }
        ChatSessions(dedupeSessions(combined))
    }

    /**
     * 点名读某台设备的会话清单：复用 [GuardApi.jsonForDevice] 的地址表、鉴权与网络错误换址，
     * 只保留自己的短超时（会话清单要快，失败退回该设备缓存）。
     */
    private suspend fun fetchSessionsJson(
        context: Context,
        device: GuardChannel.Device,
        limit: Int,
    ): JSONObject = withTimeoutOrNull(SESSIONS_FETCH_TIMEOUT_MS) {
        GuardApi.jsonForDevice(
            context = context,
            device = device,
            path = "/api/v1/bridge/sessions?limit=$limit",
            readTimeoutMs = 2000,
        )
    } ?: throw IllegalStateException("读取超时")

    private fun parseSessions(
        data: JSONObject,
        deviceId: String = "",
        deviceTag: String = "",
    ): ChatSessions {
        val out = ArrayList<ChatSessionMeta>()
        data.optJSONArray("sessions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val id = s.optString("id")
                if (id.isBlank()) continue
                out.add(
                    ChatSessionMeta(
                        id = id,
                        title = s.optString("name").ifBlank { id },
                        agent = s.optString("agent"),
                        updatedAt = s.optString("updatedAt"),
                        messageCount = s.optInt("messageCount"),
                        contextPct = if (s.has("contextPct")) s.optInt("contextPct") else null,
                        sub = s.optBoolean("sub"),
                        locked = s.optBoolean("locked"),
                        archived = s.optBoolean("archived"),
                        model = s.optJSONObject("model")?.let { mo ->
                            val p = mo.optString("provider")
                            val m = mo.optString("model")
                            if (p.isNotBlank() && m.isNotBlank()) p to m else null
                        },
                        variant = s.optJSONObject("model")?.optString("variant")
                            ?.takeIf { it.isNotBlank() },
                        deviceId = deviceId,
                        deviceTag = s.optString("deviceTag").ifBlank { deviceTag },
                        sourceDeviceId = s.optString("sourceDeviceId"),
                    ),
                )
            }
        }
        return ChatSessions(out)
    }

    /**
     * 会话历史：默认整段全取（`all=1`，2026-11-20 用户定「APP 不再限制三轮，全部展示」）。
     *
     * [all]=false 才退回旧口径「最近 [rounds] 轮 + page 往前翻页」，`older` 是切片前还剩的条数；
     * 全取时守护回 olderMessages=0，顶部「加载更早（还有 N 条）」自然不出现。
     */
    suspend fun historyPage(
        sessionId: String,
        page: Int = 0,
        rounds: Int = 3,
        keepRunning: Boolean = false,
        all: Boolean = true,
    ): ChatHistoryPage = withContext(Dispatchers.IO) {
        val id = java.net.URLEncoder.encode(sessionId, "UTF-8")
        val keep = if (keepRunning) "&keepRunning=1" else ""
        val url = if (all) {
            "/api/v1/bridge/session?id=$id&all=1$keep"
        } else {
            "/api/v1/bridge/session?id=$id&rounds=$rounds&roundPage=$page$keep"
        }
        val data = GuardApi.json(url, readTimeoutMs = 12000).body()
        val base = parseHistory(data)
        ChatHistoryPage(
            lines = base.lines,
            total = base.total,
            pending = base.pending,
            title = base.title,
            older = data.optInt("olderMessages"),
            hasMore = data.optBoolean("hasMore"),
            model = base.model,
            variant = base.variant,
        )
    }

    /**
     * 发消息：附件挂 `files[{uri,name}]`，模型按本地选择带上（守护翻成 Bridge 侧 provider）。
     *
     * [agent] 是 OpenCode 内置的 build/plan 两档（端上叫执行/规划）：守护在受理本轮之前
     * 先切好会话级 agent，所以每条消息都带，跟当前选择一致即可。
     */
    suspend fun prompt(
        text: String,
        sessionId: String?,
        files: List<ChatAttachment>,
        provider: String?,
        model: String?,
        agent: String? = null,
        variant: String? = null,
        delivery: String? = null,
    ): PromptReceipt {
        val refLines = files.mapNotNull { item ->
            val url = item.refUrl?.trim().orEmpty()
            if (url.isEmpty()) null else "[模型 ${item.name}]($url)"
        }
        val promptText = if (refLines.isEmpty()) text else {
            (listOf(text.trim()) + refLines).filter { it.isNotBlank() }.joinToString("\n")
        }
        val body = JSONObject().put("text", promptText)
        // 投递时机：省略=steer（本轮中途插入），"queue"=排到本轮之后（任务在跑时再发一条）
        if (!delivery.isNullOrBlank()) body.put("delivery", delivery)
        if (!sessionId.isNullOrBlank()) body.put("sessionId", sessionId)
        if (files.isNotEmpty()) {
            val arr = JSONArray()
            files.forEach { item ->
                val path = item.macPath ?: return@forEach
                arr.put(JSONObject().put("uri", "file://$path").put("name", item.name))
            }
            if (arr.length() > 0) body.put("files", arr)
        }
        if (!provider.isNullOrBlank() && !model.isNullOrBlank()) {
            body.put("provider", provider)
            body.put("model", model)
            // 思考强度档位（OpenCode model variant）：空串=默认档（显式带上，
            // 不让守护把「没带」当成沿用上一次；模型不支持档位时也走默认）
            body.put("variant", variant?.takeIf { it.isNotBlank() }.orEmpty())
        }
        if (!agent.isNullOrBlank()) body.put("agent", agent)
        val data = GuardApi.json("/api/v1/bridge/prompt", "POST", body.toString(), 15000).body()
        return PromptReceipt(
            sessionId = data.optString("sessionId"),
            messageId = data.optString("messageId"),
        )
    }

    /**
     * 排队收件箱：任务在跑时又发的一条消息（`delivery=queue`）停在这里，轮次跑完才投递。
     * 只在「有轮次在跑」时非空——投出去即从箱里消失，端上要容得下它突然变空。
     */
    suspend fun inbox(sessionId: String): List<QueuedMessage> = withContext(Dispatchers.IO) {
        val id = java.net.URLEncoder.encode(sessionId, "UTF-8")
        val data = GuardApi.json("/api/v1/bridge/inbox?id=$id", readTimeoutMs = 8000).body()
        val arr = data.optJSONArray("items") ?: return@withContext emptyList()
        val out = ArrayList<QueuedMessage>()
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            // serve 的 inbox 不只有排队的用户消息：本轮 steer 的内联插话与
            // synthetic（shell 结果回灌这类）也停在这张表里，跟着列出来会变成
            // 一条写着 "<shell id=…" 的「待发」气泡。只认 delivery=queue 的用户消息。
            if (row.optString("type") != "user") continue
            if (row.optString("delivery") != "queue") continue
            val payload = row.optJSONObject("payload") ?: continue
            val text = payload.optString("text")
            val files = ArrayList<Pair<String, String>>()
            payload.optJSONArray("files")?.let { arr2 ->
                for (j in 0 until arr2.length()) {
                    val f = arr2.optJSONObject(j) ?: continue
                    val uri = f.optString("uri")
                    val path = f.optString("path")
                        .ifBlank { uri.removePrefix("file://") }
                    val name = f.optString("name").ifBlank { path.substringAfterLast('/') }
                    if (path.isNotBlank()) files.add(name to path)
                }
            }
            if (text.isBlank() && files.isEmpty()) continue
            out.add(QueuedMessage(id = row.optString("id"), text = text, files = files))
        }
        out
    }

    /** 撤销一条还没投递的排队消息：只动收件箱，已经在跑的撤不回来。 */
    suspend fun cancelQueued(sessionId: String, itemId: String) {
        GuardApi.json(
            "/api/v1/bridge/inbox/remove", "POST",
            JSONObject().put("sessionId", sessionId).put("id", itemId).toString(), 12000,
        )
    }

    /**
     * 撤回一条消息及其之后的整段对话：引擎侧一起从上下文里清掉，不只是本地不显示。
     *
     * 会话还在跑时守护回 409（这一轮正在用这段上下文），错误原样上抛，端上提示等收尾。
     */
    suspend fun revert(sessionId: String, messageId: String) {
        GuardApi.json(
            "/api/v1/bridge/revert", "POST",
            JSONObject().put("sessionId", sessionId).put("messageId", messageId).toString(), 20000,
        )
    }

    /**
     * 把一条历史消息当附件引用进下一轮：走附件条，与图片/文件同一条路。
     *
     * 不新造协议：正文写成本地 .txt 传上去拿到电脑侧路径，挂进待发附件条，
     * 用户下一条消息带着它发出，模型看到的就是 `[附件 引用-…]` 里的那段原文。
     */
    suspend fun quoteMessage(context: Context, text: String): String? =
        ChatAttachments.enqueueText(context, text)
    /** 点名敲某台设备；不传或就是当前设备时沿用全局连接，其余走该设备自己的地址表。 */
    private suspend fun postAction(
        context: Context,
        deviceId: String?,
        path: String,
        body: JSONObject,
        readTimeoutMs: Int,
    ): JSONObject {
        val app = context.applicationContext
        val active = GuardChannel.activeDevice(app)
        if (deviceId.isNullOrBlank() || deviceId == active.id) {
            return GuardApi.json(path, "POST", body.toString(), readTimeoutMs)
        }
        val device = GuardChannel.devices(app).firstOrNull { it.id == deviceId }
            ?: throw IllegalStateException("设备已不存在")
        if (!DeviceDock.isOnline(app, device)) throw IllegalStateException("设备离线")
        return GuardApi.jsonForDevice(app, device, path, "POST", body.toString(), readTimeoutMs)
    }

    suspend fun deleteSession(context: Context, deviceId: String, id: String) {
        postAction(
            context, deviceId, "/api/v1/bridge/session/delete",
            JSONObject().put("id", id), 15000,
        )
    }

    /**
     * 锁定/解锁会话：锁住的会话深夜记忆提炼后原文保留。
     *
     * 回包里的 locked 是这颗会话的最终锁态，端上只按它更新这一条，
     * 不拿整表回写，免得并发请求乱序返回时把别的锁标盖掉。
     */
    suspend fun lockSession(context: Context, deviceId: String, id: String, locked: Boolean): Boolean {
        val data = postAction(
            context, deviceId, "/api/v1/bridge/session/lock",
            JSONObject().put("id", id).put("locked", locked), 15000,
        ).body()
        return data.optBoolean("locked", locked)
    }

    /**
     * 归档/取消归档会话：子机在线时由 APP 归档动作把摘要送到主机待精炼列表，
     * 成功后真删除子机原会话；取消归档只删主机副本。
     */
    suspend fun archiveSession(context: Context, meta: ChatSessionMeta, archived: Boolean = true) {
        val app = context.applicationContext
        val devices = GuardChannel.devices(app)
        val host = devices.firstOrNull { it.platform == "darwin" }
        val target = devices.firstOrNull { it.id == meta.deviceId }
        if (archived) {
            if (target != null && target.platform != "darwin") {
                if (host == null) throw IllegalStateException("找不到主机，无法归档")
                transferSubToHost(app, meta, target, host)
            } else {
                postAction(
                    app, meta.deviceId, "/api/v1/bridge/session/archive",
                    JSONObject().put("id", meta.id).put("archived", true), 15000,
                )
            }
            return
        }
        if (meta.sourceDeviceId.isNotBlank()) {
            if (host != null) removeHostImport(app, host, meta.id)
            return
        }
        postAction(
            app, meta.deviceId, "/api/v1/bridge/session/archive",
            JSONObject().put("id", meta.id).put("archived", false), 15000,
        )
    }

    private suspend fun fetchSubDigest(
        context: Context,
        target: GuardChannel.Device,
        encodedId: String,
    ): JSONObject {
        val raw = try {
            GuardApi.jsonForDevice(
                context, target,
                "/api/v1/bridge/session/digest?id=$encodedId&maxMessages=500&maxChars=80000",
                "GET", null, 15000,
            )
        } catch (e: Exception) {
            throw IllegalStateException("子机摘要接口不可用，请先更新子机：${e.message ?: "连接失败"}")
        }
        val digest = raw.optJSONObject("data") ?: raw
        if (!digest.has("messages")) throw IllegalStateException("子机没有返回会话摘要")
        // 只有模型/模式切换、没有正文的空会话也允许归档：照常存一条空记录并删掉子机原会话。
        return digest
    }

    private suspend fun transferSubToHost(
        context: Context,
        meta: ChatSessionMeta,
        target: GuardChannel.Device,
        host: GuardChannel.Device,
    ) {
        val id = java.net.URLEncoder.encode(meta.id, "UTF-8")
        val digest = fetchSubDigest(context, target, id)
        val messages = digest.optJSONArray("messages") ?: JSONArray()
        val body = JSONObject()
            .put("sessionId", meta.id)
            .put("sourceDeviceId", target.id)
            .put("sourceDeviceName", GuardChannel.displayName(context, target).ifBlank { target.name })
            .put("title", meta.title)
            .put("agent", meta.agent)
            .put("updatedAt", meta.updatedAt)
            .put("messageCount", meta.messageCount)
            .put(
                "digest",
                JSONObject()
                    .put("messages", messages)
                    .put("totalChars", digest.optInt("totalChars"))
                    .put("totalMessages", digest.optInt("totalMessages")),
            )
        GuardApi.jsonForDevice(
            context, host, "/v1/archive/import", "POST", body.toString(), 15000,
        )
        try {
            GuardApi.jsonForDevice(
                context, target, "/api/v1/bridge/session/delete", "POST",
                JSONObject().put("id", meta.id).toString(), 15000,
            )
        } catch (e: Exception) {
            runCatching { removeHostImport(context, host, meta.id) }
            throw e
        }
    }

    private suspend fun removeHostImport(context: Context, host: GuardChannel.Device, id: String) {
        GuardApi.jsonForDevice(
            context, host, "/v1/archive/import/remove", "POST",
            JSONObject().put("sessionId", id).toString(), 15000,
        )
    }

    /** 分支：serve 原生分身，回新会话 id。 */
    suspend fun forkSession(context: Context, deviceId: String, id: String): String {
        val data = postAction(
            context, deviceId, "/api/v1/bridge/session/fork",
            JSONObject().put("id", id), 20000,
        ).body()
        return data.optString("sessionID")
    }

    /** 主动压缩：回包只代表受理，完成与否以会话事件为准。 */
    suspend fun compactSession(context: Context, deviceId: String, id: String): Boolean {
        val data = postAction(
            context, deviceId, "/api/v1/bridge/compact",
            JSONObject().put("id", id), 20000,
        ).body()
        return data.optBoolean("ok", true)
    }

    /** 应答权限框：once=允许一次 / always=总是允许 / reject=拒绝；终态以事件流为准。 */
    suspend fun permissionReply(sessionId: String, permissionId: String, response: String) {
        GuardApi.json(
            "/api/v1/bridge/permission/reply", "POST",
            JSONObject()
                .put("sessionId", sessionId)
                .put("permissionID", permissionId)
                .put("response", response)
                .toString(),
            15000,
        )
    }

    /** 内容选择器回的 Uri 先落本机缓存；引擎不收的图（HEIC/AVIF）重编码成 JPEG 92。 */
    suspend fun prepare(context: Context, uri: Uri, wantImage: Boolean): PreparedAttachment =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val type = resolver.getType(uri)
            val display = displayName(resolver, uri)
                ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "附件"
            val supportedImage = type in setOf("image/jpeg", "image/png", "image/gif", "image/webp")
            val looksImage = wantImage || type?.startsWith("image/") == true
            val stamp = SimpleDateFormat("HHmmssSSS", Locale.US).format(Date())
            val safeName = display.replace('/', '_').replace('\\', '_')
            val out = if (looksImage && !supportedImage) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    throw IllegalStateException("这张图解码不了")
                }
                var sample = 1
                while (bounds.outWidth / sample > 2000 || bounds.outHeight / sample > 2000) sample *= 2
                val bitmap = resolver.openInputStream(uri)?.use { input ->
                    BitmapFactory.decodeStream(
                        input, null, BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                } ?: throw IllegalStateException("这张图解码不了")
                File(context.cacheDir, "attach-$stamp.jpg").also { file ->
                    file.outputStream().use { output ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, output)
                    }
                    bitmap.recycle()
                }
            } else {
                File(context.cacheDir, "attach-$stamp-$safeName").also { file ->
                    resolver.openInputStream(uri)?.use { input ->
                        file.outputStream().use { output -> input.copyTo(output, 8192) }
                    } ?: throw IllegalStateException("读不到这个文件")
                }
            }
            PreparedAttachment(out, display, looksImage)
        }

    fun tooLarge(file: File): Boolean = file.length() > MAX_UPLOAD_BYTES

    /** 上传名加毫秒戳：同一秒分享同名文件时守护侧不会互相覆盖。 */
    fun uploadName(display: String): String {
        val stem = display.substringBeforeLast('.')
        val dot = display.substringAfterLast('.', "")
            .takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        val stamp = SimpleDateFormat("HHmmssSSS", Locale.US).format(Date())
        return "$stem-$stamp$dot"
    }

    /** 历史气泡与发送气泡同款附件标记：一行一个 `[图片 名字](绝对路径)` / `[附件 名字]` / `[模型 名字](地址)`。 */
    fun attachTag(name: String, image: Boolean = false, path: String? = null, url: String? = null): String =
        when {
            !url.isNullOrBlank() -> "[模型 $name]($url)"
            path.isNullOrBlank() -> "[附件 $name]"
            else -> "[${if (image) "图片" else "附件"} $name]($path)"
        }

    /** 气泡里的一条附件：图片/附件带电脑侧路径，模型引用带地址。 */
    data class AttachMark(val name: String, val image: Boolean, val path: String?, val isModel: Boolean = false)

    /** 把附件标记行从正文里拆出来（旧版 splitAttTags 的同一口径，2026-11-18 补图片与路径）。 */
    fun splitAttachTags(text: String): Pair<String, List<AttachMark>> {
        if ("[附件 " !in text && "[图片 " !in text && "[模型 " !in text) return text to emptyList()
        val body = StringBuilder()
        val marks = ArrayList<AttachMark>()
        for (line in text.split("\n")) {
            val mark = parseAttachLine(line)
            if (mark != null) marks.add(mark) else body.append(line).append('\n')
        }
        return body.toString().trimEnd('\n') to marks
    }

    /**
     * 单行附件标记：`[附件 名字]`（老记录只有名字）或 `[附件|图片 名字](绝对路径)` 或 `[模型 名字](地址)`。
     *
     * 路径按最后一个 `](` 切：Mac 文件名里带括号也不至于把名字和路径搅在一起。
     */
    private fun parseAttachLine(line: String): AttachMark? {
        val t = line.trim()
        val model = t.startsWith("[模型 ")
        val image = t.startsWith("[图片 ")
        if (!model && !image && !t.startsWith("[附件 ")) return null
        val tag = when {
            model -> "[模型 "
            image -> "[图片 "
            else -> "[附件 "
        }
        val rest = t.removePrefix(tag)
        val cut = rest.lastIndexOf("](")
        if (cut > 0 && rest.endsWith(")")) {
            val name = rest.substring(0, cut)
            val path = rest.substring(cut + 2, rest.length - 1)
            if (name.isNotBlank() && path.isNotBlank()) return AttachMark(name, image, path, model)
            return null
        }
        if (!rest.endsWith("]")) return null
        val name = rest.dropLast(1)
        return if (name.isBlank()) null else AttachMark(name, image, null, model)
    }

    /**
     * 引擎报错 → 端上大白话（旧聊天页同一口径）。
     *
     * 实时流的 status=error 带的是原始报文（守护只在历史里做友好化），
     * 这里兜住两类最常见的：供应商网关转发失败、地区被拒；其余折成"本轮异常中断：…"，
     * 报文里的 JSON 只取 message，不把整串英文甩给用户。
     */
    fun errorText(raw: String): String {
        val text = extractMessage(raw).trim()
        if (text.isBlank()) return "本轮异常中断"
        val upstream = raw.contains("Upstream", true) || text.contains("Upstream", true)
        if (upstream && text.contains("unsupported_country_region_territory", true)) {
            return "模型服务商的中转出口被对方按地区拒收了（重试多半没用），换一个模型更实际"
        }
        if (upstream) return "模型服务商那边临时出错了，稍后再试一次；反复出现就换个模型"
        return if (text.length > 220) "本轮异常中断：${text.take(220)}…" else "本轮异常中断：$text"
    }

    /** 被打断的终错（引擎会给 aborted / Step interrupted）：不甩原文，落「已打断」标记。 */
    fun isAbortError(raw: String): Boolean {
        val s = raw.lowercase(Locale.US)
        return "aborted" in s || "step interrupted" in s || "messageaborted" in s
    }

    /**
     * 熔断终态：桥把「本轮被 loop-fuse 主动打断」翻成带 `[执行熔断]` 的终止错误，
     * 与用户自己按的停止区分开，端上落「—— 熔断续跑 ——」。
     */
    fun isFuseError(raw: String): Boolean =
        raw.contains("执行熔断") || raw.contains("LoopFuse", true)

    /** 熔断原因：`[执行熔断]` 之后那句（如「本轮 shell 已调用 81 次」）。 */
    fun fuseReason(raw: String): String {
        val text = extractMessage(raw).substringAfter("执行熔断", "").trim()
        return text.removePrefix("]").trim().removePrefix("：").trim().take(120)
    }

    private fun extractMessage(raw: String): String {
        val brace = raw.indexOf('{')
        if (brace >= 0) {
            val json = runCatching { JSONObject(raw.substring(brace)) }.getOrNull()
            if (json != null) {
                val fromData = json.optJSONObject("data")?.optString("message").orEmpty()
                val direct = json.optString("message")
                val text = fromData.ifBlank { direct }
                if (text.isNotBlank()) return text
            }
        }
        return raw
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                cursor.getString(0)?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        }
    }.getOrNull()
}
