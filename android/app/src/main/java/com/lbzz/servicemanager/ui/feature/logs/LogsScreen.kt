package com.lbzz.servicemanager.ui.feature.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomText
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.SubPageHint
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 服务日志页（原 page_logs + MainActivity.showLogs）。
 *
 * 行为照旧：
 * - 进页先拉最近 20 行（`/api/v1/logs?port=&limit=20`，翻更早带 `&before=`），
 *   再挂 SSE 实时流（`/api/v1/logs/stream?port=&tail=0`）；历史与流有短暂重叠，
 *   按守护端行号去重，老日志没有行号时按原文去重；
 * - 原本贴底才随新行自动滚到底，用户往上翻就不抢滚动；滑到顶部自动续拉更早一页；
 * - 下拉刷新重置分页指针、重拉最新一页；
 * - 接口行带 detail 的可点开详情，首次展开才按行号向守护查完整输入/输出；
 * - 退页即断流（旧页 openPage 的 onLeave），不留后台长连接。
 *
 * 接口名走守护自描述词典（`/help` 的 dict），App 不硬编码。
 */
@Composable
fun LogsScreen(
    serviceId: String,
    serviceName: String,
    port: Int,
    running: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val buffer = remember(port) { LogBuffer() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val slackPx = with(LocalDensity.current) { FathomSpace.huge.toPx() }
    var dict by remember { mutableStateOf(PathDict()) }
    var pillRunning by remember(serviceId) { mutableStateOf(running) }
    var busy by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var loadedOnce by remember { mutableStateOf(false) }

    /** 是否停在最新一行附近（旧页口径：距底 < 32dp 才算贴底）。 */
    fun atBottom(): Boolean {
        val info = listState.layoutInfo
        if (info.totalItemsCount == 0) return true
        val last = info.visibleItemsInfo.lastOrNull() ?: return true
        if (last.index != info.totalItemsCount - 1) return false
        return last.offset + last.size - info.viewportEndOffset <= slackPx.toInt()
    }

    suspend fun pinToBottom() {
        if (buffer.entries.isNotEmpty()) listState.scrollToItem(buffer.entries.lastIndex)
    }

    /** 实时流追加一行：原本贴底才跟着滚。 */
    suspend fun appendLive(raw: String, detail: JSONObject?) {
        val stick = atBottom()
        if (buffer.add(raw, detail, detail?.optInt("n", -1) ?: -1) && stick) pinToBottom()
    }

    /** 历史分页：old=false 拉最新一页，old=true 往前翻一页。 */
    suspend fun loadPage(old: Boolean) {
        // 上一页还在飞就先跳过；下拉刷新不能因此留着转圈
        if (busy || (old && !buffer.earlier)) {
            refreshing = false
            return
        }
        busy = true
        val suffix = if (buffer.before == Int.MAX_VALUE) "" else "&before=${buffer.before}"
        try {
            val d = JSONObject(GuardApi.raw("/api/v1/logs?port=$port&limit=20$suffix"))
            val lines = d.optJSONArray("lines") ?: JSONArray()
            val details = d.optJSONArray("details")
            buffer.before = d.optInt("nextBefore", 0)
            buffer.earlier = d.optBoolean("hasEarlier", false)
            // 回包是最旧→最新：倒序插到顶部，插完顺序与回包一致
            for (i in lines.length() - 1 downTo 0) {
                val detail = if (details != null && i < details.length()) details.optJSONObject(i) else null
                buffer.add(lines.optString(i), detail, detail?.optInt("n", -1) ?: -1, atTop = true)
            }
            loadedOnce = true
            // 首屏/刷新落到最新一行；翻更早时视口由 LazyColumn 按 key 自己锚住，不手动挪
            if (!old) pinToBottom()
        } catch (e: Exception) {
            buffer.addNotice("日志加载失败：${e.message ?: "无响应"}", atTop = true)
            loadedOnce = true
        } finally {
            busy = false
            refreshing = false
        }
    }

    /**
     * 实时流循环：4xx＝守护明确不供这个端口的流（临时服务不在清单里），说清楚就不再重连；
     * 其余断流（含读超时）照旧提示一行、2 秒后重连。
     */
    suspend fun streamLoop() {
        while (currentCoroutineContext().isActive) {
            var rejected = false
            try {
                GuardApi.sseLines("/api/v1/logs/stream?port=$port&tail=0").collect { payload ->
                    val obj = runCatching { JSONObject(payload) }.getOrNull() ?: return@collect
                    val raw = obj.optString("line")
                    if (raw.isEmpty()) return@collect
                    appendLive(raw, obj.optJSONObject("detail"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                rejected = e.message?.startsWith("HTTP 4") == true
            }
            if (rejected) {
                appendLive("— 该服务没有实时日志流（端口不在守护服务清单内）—", null)
                return
            }
            appendLive("— 实时连接断开，2 秒后重连 —", null)
            delay(2000)
        }
    }

    LaunchedEffect(port) { loadPage(old = false) }

    // 退页即断流：和旧页 openPage(onLeave = { stopLogStream() }) 同一个口径
    DisposableEffect(port) {
        val job = scope.launch { streamLoop() }
        onDispose { job.cancel() }
    }

    // 接口名词典（/help 的 dict）：拉不到就保持空表、日志原样显示
    LaunchedEffect(Unit) {
        runCatching { GuardApi.json("/help") }.onSuccess { root ->
            val d = root.optJSONObject("dict") ?: return@onSuccess
            dict = PathDict(
                paths = d.optJSONObject("paths").strMap(),
                segments = d.optJSONObject("segments").strMap(),
                skip = d.optJSONArray("skip")?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optString(it) }.toSet()
                } ?: PathDict().skip,
            )
        }
    }

    // 状态标签：先按入口参数画，再用 /status 校准（守护程序只要连得上就是运行中）
    LaunchedEffect(serviceId) {
        runCatching { GuardApi.raw("/status") }.onSuccess { body ->
            pillRunning = if (serviceId == "daemon") {
                body.isNotBlank()
            } else {
                runCatching {
                    JSONObject(body).optJSONObject("services")?.optJSONObject(serviceId)?.optBoolean("running") == true
                }.getOrDefault(false)
            }
        }
    }

    // 滑到顶就续拉更早一页（旧页：scrollY < 60 触发）
    LaunchedEffect(port) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { index ->
            if (index <= 0 && buffer.entries.isNotEmpty()) loadPage(old = true)
        }
    }

    GuardSubPage(
        title = "$serviceName 日志",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        actions = { StatePill(pillRunning) },
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            buffer.before = Int.MAX_VALUE
            buffer.earlier = true
            scope.launch { loadPage(old = false) }
        },
    ) {
        if (buffer.entries.isEmpty()) {
            if (loadedOnce) {
                SubPageHint("这里还没有日志")
            } else {
                LoadingBlock("正在读取日志…")
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = FathomSpace.pageEdge,
                    top = FathomSpace.xs,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.md,
                ),
            ) {
                items(buffer.entries, key = { it.key }) { entry ->
                    LogRow(entry, port, dict)
                }
            }
        }
    }
}

@Composable
private fun StatePill(running: Boolean) {
    Text(
        text = if (running) "运行中" else "已停止",
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = FathomFonts.Mono,
            fontWeight = FontWeight.SemiBold,
            fontSize = FathomText.micro.sp,
        ),
        color = if (running) FathomColors.Green else FathomColors.Red,
        modifier = Modifier
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(if (running) FathomColors.GreenSoft else FathomColors.RedSoft)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.xs),
    )
}

/** 一行日志：左侧 2dp 边线 + 通道标签 + 正文 + 时间；带 detail 的行点开看输入/输出。 */
@Composable
private fun LogRow(entry: LogEntry, port: Int, dict: PathDict) {
    val style = remember(entry.raw, entry.detail, dict) { decodeLog(entry.raw, entry.detail, dict) }
    val label = remember(style) { styleTypeLabel(style) }
    Column(Modifier.fillMaxWidth().padding(bottom = FathomSpace.xxs)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .then(if (entry.detail != null) Modifier.clickable { entry.expanded = !entry.expanded } else Modifier),
        ) {
            Box(Modifier.width(FathomSpace.xxs).fillMaxHeight().background(FathomColors.Border))
            Row(
                Modifier
                    .weight(1f)
                    .padding(start = FathomSpace.lg, top = FathomSpace.md, bottom = FathomSpace.md),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = label,
                    style = monoLabelStyle().copy(fontWeight = FontWeight.Bold),
                    color = style.kindColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.widthIn(min = FathomSpace.huge).padding(end = FathomSpace.md),
                )
                Text(
                    text = style.message,
                    style = monoLabelStyle(),
                    color = style.messageColor,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = style.time,
                    style = monoLabelStyle(),
                    color = FathomColors.MutedDim,
                    maxLines = 1,
                    modifier = Modifier.padding(start = FathomSpace.md),
                )
            }
        }
        if (entry.expanded) DetailPanel(entry, port)
    }
}

/** 通道标签：有来源通道时「类型 · 来源」双色，老记录没有 via 就只画类型。 */
private fun styleTypeLabel(style: LogStyle): AnnotatedString {
    val via = style.viaLabel
    val viaColor = style.viaColor
    if (via == null || viaColor == null) return AnnotatedString(style.kind)
    return buildAnnotatedString {
        withStyle(SpanStyle(color = style.kindColor)) { append(style.kind) }
        append(" · ")
        withStyle(SpanStyle(color = viaColor)) { append(via) }
    }
}

/** 详情块：首次展开才按行号查守护，展开后一直留着（和旧页的 loaded 标记一致）。 */
@Composable
private fun DetailPanel(entry: LogEntry, port: Int) {
    LaunchedEffect(entry.expanded) {
        if (!entry.expanded || entry.fetch != null) return@LaunchedEffect
        entry.fetch = DetailFetch.Loading
        entry.fetch = try {
            val root = GuardApi.json("/api/v1/logs/detail?port=$port&n=${entry.lineNo}")
            val detail = root.optJSONObject("detail")
            if (detail == null) DetailFetch.Failed("这条日志没有接口详情") else DetailFetch.Loaded(detail)
        } catch (e: Exception) {
            DetailFetch.Failed("详情加载失败：${e.message ?: "无响应"}")
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = FathomSpace.sm)
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.lg),
    ) {
        when (val fetch = entry.fetch) {
            null, DetailFetch.Loading ->
                LoadingHint("正在加载日志详情…")
            is DetailFetch.Failed ->
                Text(fetch.message, style = detailStyle(), color = FathomColors.Muted)
            is DetailFetch.Loaded -> {
                ViaLine(fetch.detail)
                DetailField("输入", fetch.detail.opt("in"))
                DetailField("输出", fetch.detail.opt("out"))
            }
        }
    }
}

@Composable
private fun ViaLine(detail: JSONObject) {
    val via = detail.optString("via")
    if (via.isBlank()) return
    val src = detail.optString("src").takeIf { it.isNotBlank() && it != "null" }
    val label = when (via) {
        "tunnel" -> "隧道"
        "lan" -> "局域网"
        "local" -> "本机"
        else -> via
    }.let { if (src != null) "$src · $it" else it }
    val color = when (via) {
        "tunnel" -> FathomColors.Amber
        "lan" -> FathomColors.Green
        else -> FathomColors.Muted
    }
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = FathomColors.Muted)) { append("接口类型") }
            append(" · ")
            withStyle(SpanStyle(color = color)) { append(label) }
        },
        style = detailStyle(),
        modifier = Modifier.padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
    )
}

/** 输入/输出两段：值非空时渲染成树，空值显示占位。 */
@Composable
private fun DetailField(title: String, value: Any?) {
    Text(
        text = title,
        style = detailStyle().copy(fontWeight = FontWeight.SemiBold),
        color = FathomColors.Muted,
        modifier = Modifier.padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
    )
    if (value == null || (value is JSONObject && value.length() == 0)) {
        Text(
            text = "（无）",
            style = detailStyle(),
            color = FathomColors.Muted,
            modifier = Modifier.padding(start = FathomSpace.lg, bottom = FathomSpace.sm),
        )
        return
    }
    DetailNode("请求", value, 0)
}

/** 详情树的一个节点：对象/数组可折叠（默认只展开最外层），叶行按类型染色。 */
@Composable
private fun DetailNode(key: String, value: Any?, depth: Int) {
    val indent = FathomSpace.sm + FathomSpace.lg * depth.toFloat()
    val container = value is JSONObject || value is JSONArray
    if (container) {
        val size = if (value is JSONObject) value.length() else (value as JSONArray).length()
        val summary = if (value is JSONObject) "$key · 对象{$size}" else "$key · 数组[$size]"
        if (size == 0) {
            Text(
                text = "$summary （空）",
                style = detailStyle(),
                color = FathomColors.Muted,
                modifier = Modifier.padding(start = indent, top = FathomSpace.xxs, end = FathomSpace.sm),
            )
            return
        }
        var open by remember { mutableStateOf(depth == 0) }
        Text(
            text = (if (open) "▾ " else "▸ ") + summary,
            style = detailStyle(),
            color = FathomColors.Accent,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { open = !open }
                .padding(start = indent, top = FathomSpace.xxs, end = FathomSpace.sm),
        )
        if (open) {
            if (value is JSONObject) {
                for (childKey in value.keys()) {
                    key(childKey) { DetailNode(childKey, value.opt(childKey), depth + 1) }
                }
            } else {
                val arr = value as JSONArray
                for (i in 0 until arr.length()) {
                    key(i) { DetailNode("[$i]", arr.opt(i), depth + 1) }
                }
            }
        }
        return
    }
    val text = when {
        key == "_truncated" && value == true -> "⚠ 内容过大，已截断"
        key == "_bytes" -> "$key · ${detailValueText(value)} 字节"
        key == "_text" -> "原文前段：" + detailValueText(value)
        key == "_hint" -> "（静态资源 " + detailValueText(value) + "）"
        else -> "$key  ${detailValueText(value)}"
    }
    val color = when {
        key == "_truncated" && value == true -> FathomColors.Amber
        key == "_text" -> FathomColors.White
        key == "_hint" -> FathomColors.Muted
        else -> detailColor(value)
    }
    Text(
        text = text,
        style = detailStyle(),
        color = color,
        modifier = Modifier.padding(start = indent, top = FathomSpace.xxs, end = FathomSpace.sm),
    )
}

// ---- 样式 ----

@Composable
private fun monoLabelStyle(): TextStyle =
    MaterialTheme.typography.labelSmall.copy(
        fontFamily = FathomFonts.Mono,
        fontSize = FathomText.micro.sp,
    )

@Composable
private fun detailStyle(): TextStyle =
    MaterialTheme.typography.labelSmall.copy(
        fontFamily = FathomFonts.Mono,
        fontSize = FathomText.caption.sp,
    )

private fun detailColor(value: Any?): Color = when {
    value == null -> FathomColors.Muted
    value is Boolean -> FathomColors.Amber
    value is Number -> FathomColors.Purple
    value is String -> FathomColors.Green
    else -> FathomColors.White
}

private fun detailValueText(value: Any?): String = when {
    value == null -> "null"
    value is String -> if (value.isEmpty()) "\"\"" else value
    value is Double -> if (value == value.toLong().toDouble() && kotlin.math.abs(value) < 1e15) {
        value.toLong().toString()
    } else value.toString()
    else -> value.toString()
}

// ---- 日志行解析（照抄旧 logRow 的判断顺序） ----

private val TS_RE = Regex("^(\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?Z?)\\s+(.*)$")
private val METHOD_RE = Regex("\\b(GET|POST|PUT|PATCH|DELETE|OPTIONS|HEAD)\\b")
private val PREFIX_RE = Regex("^\\[[IWE]\\] \\[[^\\]]*\\]\\s*")
private val HEX_RE = Regex("\\[[0-9a-f]{16}\\]\\s*")

private data class LogStyle(
    val time: String,
    val kind: String,
    val kindColor: Color,
    val viaLabel: String?,
    val viaColor: Color?,
    val message: String,
    val messageColor: Color,
)

private fun decodeLog(raw: String, detail: JSONObject?, dict: PathDict): LogStyle {
    val parsed = TS_RE.find(raw)
    val instant = parsed?.groupValues?.get(1)
    val body = parsed?.groupValues?.get(2) ?: raw
    val method = METHOD_RE.find(body)?.groupValues?.get(1)
    val endpoint = method
        ?.let { methodName ->
            Regex("\\b$methodName\\s+([^\\s]+)").find(body)?.groupValues?.get(1)
                ?.substringBefore('?')
                ?.ifBlank { "/" }
        }
        ?.let { translatePath(it, dict) }
    val kind = when {
        method != null -> method
        body.startsWith("[错误]") || body.contains(" ERROR ", ignoreCase = true) -> "错误"
        body.startsWith("[警告]") || body.startsWith("[W]") || body.contains(" WARN ", ignoreCase = true) -> "警告"
        body.startsWith("[E]") -> "错误"
        body.startsWith("[I]") -> "连接"
        body.startsWith("[守护程序]") -> "守护"
        else -> "信息"
    }
    val kindColor = when (kind) {
        "GET" -> FathomColors.Green
        "POST" -> FathomColors.Accent
        "PUT", "PATCH" -> FathomColors.Amber
        "DELETE" -> FathomColors.Red
        "OPTIONS", "HEAD" -> FathomColors.Muted
        "错误" -> FathomColors.Red
        "警告" -> FathomColors.Amber
        "守护" -> FathomColors.Purple
        "连接" -> FathomColors.Green
        else -> FathomColors.Muted
    }
    // 来源通道：局域网=绿、隧道=琥珀、本机=灰；调用来源设备拼在通道前（老记录无 via/src 不标）
    val via = detail?.optString("via")
    val src = detail?.optString("src")?.takeIf { it.isNotBlank() && it != "null" }
    val viaLabel = when (via) {
        "tunnel" -> "隧道"
        "lan" -> "局域网"
        "local" -> "本机"
        else -> null
    }?.let { if (src != null) "$src · $it" else it }
    val viaColor = when (via) {
        "tunnel" -> FathomColors.Amber
        "lan" -> FathomColors.Green
        "local" -> FathomColors.Muted
        else -> null
    }
    val cleaned = if (endpoint == null) {
        val stripped = body.replace(PREFIX_RE, "").replace(HEX_RE, "").trim()
        stripped.ifBlank { body.trim() }
    } else {
        endpoint
    }
    val message = cleaned.removePrefix("[错误] ").removePrefix("[警告] ").trim()
    val messageColor = when (kind) {
        "错误" -> FathomColors.Red
        "警告" -> FathomColors.Amber
        else -> FathomColors.FgSoft
    }
    return LogStyle(
        time = formatTimestamp(instant),
        kind = kind,
        kindColor = kindColor,
        viaLabel = viaLabel,
        viaColor = viaColor,
        message = message,
        messageColor = messageColor,
    )
}

private fun formatTimestamp(value: String?): String {
    if (value.isNullOrBlank()) return "—"
    return try {
        if (value.endsWith("Z")) {
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSX", Locale.US)
            parser.timeZone = TimeZone.getTimeZone("UTC")
            val date = try {
                parser.parse(value)
            } catch (_: Exception) {
                val fallback = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssX", Locale.US)
                fallback.timeZone = TimeZone.getTimeZone("UTC")
                fallback.parse(value)
            }
            SimpleDateFormat("MM-dd HH:mm", Locale.US).format(date ?: Date())
        } else {
            val norm = value.replace('T', ' ')
            val date = try {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).parse(norm)
            } catch (_: Exception) {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(norm)
            }
            SimpleDateFormat("MM-dd HH:mm", Locale.US).format(date ?: Date())
        }
    } catch (_: Exception) {
        value.take(19).replace('T', ' ')
    }
}

// ---- 接口名词典（/help 自描述，App 不硬编码） ----

private val DEFAULT_SKIP = setOf("public", "vendor", "dist", "node_modules")

private data class PathDict(
    val paths: Map<String, String> = emptyMap(),
    val segments: Map<String, String> = emptyMap(),
    val skip: Set<String> = DEFAULT_SKIP,
)

private val STATIC_EXT = setOf(
    "html", "htm", "css", "js", "mjs", "map", "png", "jpg", "jpeg", "gif", "svg", "ico",
    "webp", "woff", "woff2", "ttf", "txt", "json", "xml", "zst", "wasm", "mp4",
)

private fun JSONObject?.strMap(): Map<String, String> {
    if (this == null) return emptyMap()
    val out = LinkedHashMap<String, String>()
    val it = keys()
    while (it.hasNext()) {
        val key = it.next()
        out[key] = optString(key)
    }
    return out
}

/** 接口路径 → 中文：整路径优先，逐段其次；静态资源段统一「静态文件」，版本段略过。 */
private fun translatePath(path: String, dict: PathDict): String {
    dict.paths[path]?.let { return it }
    val parts = path.split('/').filter { it.isNotBlank() }.mapNotNull { seg ->
        when {
            seg == "v1" || seg == "api" || seg in dict.skip -> null
            seg.toLongOrNull() != null -> ":$seg"
            dict.segments[seg] != null -> dict.segments[seg]
            seg.substringAfterLast('.', "").lowercase() in STATIC_EXT -> "静态文件"
            else -> seg
        }
    }
    return parts.joinToString(" · ").ifBlank { path }
}

// ---- 页内状态 ----

private sealed class DetailFetch {
    object Loading : DetailFetch()
    class Failed(val message: String) : DetailFetch()
    class Loaded(val detail: JSONObject) : DetailFetch()
}

/** 一行日志；展开态与详情回包挂在条目上，滚出屏幕再滚回来不丢。 */
private class LogEntry(
    val key: String,
    val raw: String,
    val lineNo: Int,
    val detail: JSONObject?,
) {
    var expanded by mutableStateOf(false)
    var fetch by mutableStateOf<DetailFetch?>(null)
}

/** 页内日志缓冲：去重口径与分页指针照抄旧页（有行号按行号、老日志按原文）。 */
private class LogBuffer {
    val entries = mutableStateListOf<LogEntry>()
    private val lineNos = HashSet<Int>()
    private val legacy = HashSet<String>()
    private var seq = 0
    var before = Int.MAX_VALUE
    var earlier = true

    /** 返回 true 表示真的插入了新行。 */
    fun add(raw: String, detail: JSONObject?, lineNo: Int, atTop: Boolean = false): Boolean {
        if (lineNo >= 0 && !lineNos.add(lineNo)) return false
        if (lineNo < 0 && !legacy.add(raw)) return false
        put(LogEntry(nextKey(), raw, lineNo, detail), atTop)
        return true
    }

    /** 失败/解析提示：旧页直接 addView，不去重，重复出现也要看得见。 */
    fun addNotice(raw: String, atTop: Boolean = false) {
        put(LogEntry(nextKey(), raw, -1, null), atTop)
    }

    private fun nextKey(): String = "l${seq++}"

    private fun put(entry: LogEntry, atTop: Boolean) {
        if (atTop) entries.add(0, entry) else entries.add(entry)
    }
}
