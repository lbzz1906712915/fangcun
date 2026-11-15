package com.lbzz.servicemanager.ui.feature.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.lbzz.guard.components.GuardBar
import com.lbzz.guard.components.GuardBreakpoint
import com.lbzz.guard.components.AnimatedNumber
import com.lbzz.guard.components.GuardCard
import com.lbzz.guard.components.GuardColors
import com.lbzz.guard.components.GuardPullRefresh
import com.lbzz.guard.components.GuardRadius
import com.lbzz.guard.components.GuardSpace
import com.lbzz.guard.components.GuardToggleSwitch
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.ScrollPause
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.PillButton
import com.lbzz.guard.components.PillTone
import com.lbzz.servicemanager.QuotaDirect
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.components.AppMark
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.GuardDevice
import com.lbzz.servicemanager.ui.data.GuardService
import com.lbzz.servicemanager.ui.data.GuardSnapshot
import com.lbzz.servicemanager.ui.data.GuardTool
import com.lbzz.servicemanager.ui.data.ModelCatalog
import com.lbzz.servicemanager.ui.data.TunnelUsage
import com.lbzz.servicemanager.ui.data.parseModels
import com.lbzz.servicemanager.ui.data.parseStatus
import com.lbzz.servicemanager.ui.data.parseTools
import com.lbzz.servicemanager.ui.data.parseTunnel
import com.lbzz.servicemanager.ui.shell.LocalGuardNav
import com.lbzz.servicemanager.ui.shell.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * 首页（Compose 版，对应旧 page_services）。
 *
 * 形态与旧首页一致：设备（Mac 指标 + 平板/手机）→ 核心坞 → 模型/余额组 → 扩展入口 → 服务整体，
 * 末尾是清单驱动的常用工具宫格。卡片顺序存端上偏好（home_order），长按进编辑态可拖动换序。
 *
 * 数据全部来自守护：/status、/api/v1/tools、/api/v1/models、/api/v1/tunnel/overview、
 * /api/v1/providers/credentials。读不到就如实写"读取中/读取失败：原因"，不拿假数据占位。
 */

private data class HomeSlot(val id: String, val col: Int)

private val homeDefaultOrder = listOf(
    HomeSlot("device_section", 1),
    HomeSlot("core_tools_dock", 1),
    HomeSlot("model_balance_group", 2),
    HomeSlot("h5_tools_entry", 2),
    HomeSlot("service_list", 3),
)

/** 端上顺序：只认已知卡 id；旧版的 mac_card / device_group 合并成 device_section。 */
private fun loadHomeOrder(context: Context): List<HomeSlot> {
    val raw = context.getSharedPreferences("home_order", Context.MODE_PRIVATE)
        .getString("order", "").orEmpty()
    if (raw.isBlank()) return homeDefaultOrder
    val parsed = raw.split("|").mapNotNull { piece ->
        val bits = piece.split(":")
        val id = when (val rawId = bits.getOrElse(0) { "" }) {
            "mac_card", "device_group" -> "device_section"
            else -> rawId
        }
        if (homeDefaultOrder.none { it.id == id }) return@mapNotNull null
        HomeSlot(id, bits.getOrElse(1) { "1" }.toIntOrNull()?.coerceIn(1, 3) ?: 1)
    }.distinctBy { it.id }
    val full = parsed + homeDefaultOrder.filter { d -> parsed.none { it.id == d.id } }
    // 列信息丢失（旧格式只存 id，或某次写入把列全写成 1）会让所有卡挤进第 1 列：
    // 三栏布局里第 2、3 列永远空着，拖过去没有目标卡可落，抬手又弹回原处——
    // 表现就是"拖不到别的列"，同时卡片被压成一列、看起来像不见了。
    // 修复只补列、不动顺序：顺序是用户的，列是布局的。
    if (full.size > 1 && full.map { it.col }.distinct().size == 1) {
        return full.map { it.copy(col = homeDefaultOrder.firstOrNull { d -> d.id == it.id }?.col ?: 1) }
    }
    return full
}

private fun saveHomeOrder(context: Context, order: List<HomeSlot>) {
    context.getSharedPreferences("home_order", Context.MODE_PRIVATE)
        .edit()
        .putString("order", order.joinToString("|") { it.id + ":" + it.col })
        .apply()
}

/** 换序结果：落到目标卡前/后，列跟随目标列（跨列拖动即认目标列）。 */
private data class DropTarget(val targetId: String?, val before: Boolean, val col: Int)

private fun moveSlot(order: List<HomeSlot>, id: String, target: DropTarget): List<HomeSlot> {
    val from = order.indexOfFirst { it.id == id }
    if (from < 0) return order
    val rest = order.toMutableList().also { it.removeAt(from) }
    val slot = order[from].copy(col = target.col)
    val ti = target.targetId?.let { tid -> rest.indexOfFirst { it.id == tid } } ?: -1
    if (ti >= 0) {
        rest.add(if (target.before) ti else ti + 1, slot)
    } else {
        // 空列（或列内暂时没卡）：落到这一列的末尾，不能因为没有目标卡就原地不动
        val lastInCol = rest.indexOfLast { it.col == target.col }
        rest.add(if (lastInCol >= 0) lastInCol + 1 else rest.size, slot)
    }
    return rest
}

/**
 * 抬手落点：先按横坐标判定落在哪一列（列容器自己登记，空列也算），
 * 再在这一列里找压住的卡；压不中就取竖向最近的卡，列内没卡就落到该列末尾。
 *
 * 2026-11-15 修：旧实现从全部卡里挑欧氏距离最近的，空列里没有卡可挑，
 * 抬手永远解析回原列，"拖不到别的列"。
 */
private fun dropTarget(
    id: String,
    point: Offset,
    order: List<HomeSlot>,
    bounds: Map<String, Rect>,
    colBounds: Map<Int, Rect>,
    singleColumn: Boolean = false,
): DropTarget? {
    if (singleColumn) {
        // 手机是单列竖排：没有列可判，只认落点压住的卡或竖向最近的卡，列沿用目标卡的
        val all = order.filter { it.id != id && bounds[it.id] != null }
        if (all.isEmpty()) return null
        val target = all.firstOrNull { bounds.getValue(it.id).contains(point) }
            ?: all.minByOrNull { (bounds.getValue(it.id).center - point).getDistance() }
            ?: return null
        return DropTarget(target.id, point.y < bounds.getValue(target.id).center.y, target.col)
    }
    if (colBounds.isEmpty()) return null
    val col = colBounds.entries.firstOrNull { point.x >= it.value.left && point.x <= it.value.right }?.key
        ?: colBounds.entries.minByOrNull { entry ->
            when {
                point.x < entry.value.left -> entry.value.left - point.x
                point.x > entry.value.right -> point.x - entry.value.right
                else -> 0f
            }
        }?.key
        ?: return null
    val inCol = order.filter { it.id != id && it.col.coerceIn(1, 3) == col && bounds[it.id] != null }
    if (inCol.isEmpty()) return DropTarget(null, false, col)
    inCol.firstOrNull { bounds.getValue(it.id).contains(point) }?.let {
        return DropTarget(it.id, point.y < bounds.getValue(it.id).center.y, col)
    }
    val nearest = inCol.minByOrNull { (bounds.getValue(it.id).center - point).getDistance() } ?: return null
    return DropTarget(nearest.id, point.y < bounds.getValue(nearest.id).center.y, col)
}

/** 模型分组 → 额度口径（旧 quotaIdOfModelProvider 同口径）。 */
private fun quotaIdOf(pid: String?): String? = when {
    pid.isNullOrBlank() -> null
    pid.startsWith("opengo-") -> "opencode-go"
    pid == "deepseek-official" -> "deepseek"
    else -> pid
}

/** 免费档没有额度口径：模型名带 -free 或直接挂在免费分组。 */
private fun isFreeModel(provider: String, model: String): Boolean =
    model.endsWith("-free") || provider == "opencode-free"

/** 余额卡的一次读取结果；[payload] 是 QuotaDirect 单家回包。 */
private data class BalanceState(
    val qid: String = "",
    val pid: String = "",
    val loading: Boolean = false,
    val note: String = "",
    val error: Boolean = false,
    val payload: JSONObject? = null,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(modifier: Modifier = Modifier, active: Boolean = true) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val nav = LocalGuardNav.current
    val scroll = rememberScrollState()
    // 首页滚动时同样让点阵球停帧
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.isScrollInProgress }.collect { ScrollPause.home(it) }
    }
    val prefs = remember(context) { context.getSharedPreferences("chat_model", Context.MODE_PRIVATE) }

    var snapshot by remember { mutableStateOf<GuardSnapshot?>(null) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var tools by remember { mutableStateOf<List<GuardTool>?>(null) }
    var toolsError by remember { mutableStateOf<String?>(null) }
    var catalog by remember { mutableStateOf<ModelCatalog?>(null) }
    var tunnel by remember { mutableStateOf<TunnelUsage?>(null) }
    var h5Bytes by remember { mutableStateOf<Long?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var busyServices by remember { mutableStateOf<Set<String>>(emptySet()) }
    var autoRelaunchBusy by remember { mutableStateOf(false) }
    var balance by remember { mutableStateOf(BalanceState(loading = true, note = "读取中…")) }
    var balanceKey by remember { mutableStateOf<String?>(null) }

    var editing by remember { mutableStateOf(false) }
    var order by remember { mutableStateOf(loadHomeOrder(context)) }
    val bounds = remember { mutableStateMapOf<String, Rect>() }
    // 三栏各自的矩形：落点先按横坐标判列，空列也认，不能只靠"落在某张卡上"。
    val colBounds = remember { mutableStateMapOf<Int, Rect>() }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var dragStartCenter by remember { mutableStateOf(Offset.Zero) }
    var collapsed by remember {
        // 折叠栏默认全收起（2026-11-14 用户定）：卡片自己的身体不展开就不取数，页面先立起来
        mutableStateOf<Set<String>>(setOf("device_section", "service_list"))
    }
    var loadedOnce by remember { mutableStateOf(false) }
    var wasCovered by remember { mutableStateOf(false) }

    suspend fun loadStatus() {
        runCatching { withContext(Dispatchers.IO) { parseStatus(GuardApi.json("/status")) } }
            .onSuccess { snapshot = it; statusError = null }
            .onFailure {
                statusError = it.message ?: "读取失败"
                message = "连接失败：${it.message ?: "无响应"}"
            }
    }

    suspend fun loadTools() {
        runCatching { withContext(Dispatchers.IO) { parseTools(GuardApi.json("/api/v1/tools")) } }
            .onSuccess { tools = it; toolsError = null }
            .onFailure { toolsError = it.message ?: "读取失败" }
    }

    suspend fun loadModels() {
        runCatching { withContext(Dispatchers.IO) { parseModels(GuardApi.json("/api/v1/models")) } }
            .onSuccess { catalog = it }
    }

    suspend fun loadTunnel() {
        runCatching { withContext(Dispatchers.IO) { parseTunnel(GuardApi.json("/api/v1/tunnel/overview")) } }
            .onSuccess { tunnel = it }
    }

    suspend fun loadH5Bytes() {
        h5Bytes = withContext(Dispatchers.IO) {
            var sum = 0L
            val root = java.io.File(context.filesDir, "h5")
            if (root.isDirectory) root.walkTopDown().forEach { if (it.isFile) sum += it.length() }
            sum
        }
    }

    /** 当前聊天用的模型：端上偏好优先，库里没这个模型时按旧 ensureChatModelSelection 的口径回退。 */
    fun selectedPair(): Pair<String, String>? {
        val p = prefs.getString("provider", null)?.takeIf { it.isNotBlank() }
        val m = prefs.getString("model", null)?.takeIf { it.isNotBlank() }
        if (p != null && m != null) {
            val c = catalog
            if (c == null || c.modelName(p, m) != null) return p to m
        }
        return catalog?.effectiveSelection(p, m)
    }

    suspend fun readBalance(force: Boolean) {
        val c = catalog
        val sel = selectedPair()
        val pid = sel?.first?.takeIf { it.isNotBlank() }
        val model = sel?.second.orEmpty()
        if (pid == null) {
            balance = BalanceState(
                loading = c == null,
                note = if (c == null) "读取中…" else "还没选好模型分组",
            )
            return
        }
        if (isFreeModel(pid, model)) {
            balance = BalanceState(qid = "free", pid = pid, note = "免费")
            return
        }
        val qid = quotaIdOf(pid)
        if (qid == "deepseek") {
            balance = BalanceState(qid = qid, pid = pid, note = "这组没有额度口径")
            return
        }
        if (qid == null) {
            balance = BalanceState(pid = pid, note = "这组没有额度口径")
            return
        }
        val key = "$qid|$pid"
        if (!force && key == balanceKey) return
        balanceKey = key
        // 强制重读保留同组旧值：下拉刷新不该先把卡面清空，等新回包再整块替换
        val keep = balance.payload.takeIf { balance.qid == qid }
        balance = BalanceState(qid = qid, pid = pid, loading = true, payload = keep)
        val creds = runCatching { GuardApi.json("/api/v1/providers/credentials") }.getOrNull()
        if (creds == null) {
            balance = BalanceState(qid = qid, pid = pid, error = true, note = "读取额度凭证失败")
            return
        }
        val payload = try {
            withTimeoutOrNull(15_000) {
                kotlinx.coroutines.suspendCancellableCoroutine<JSONObject> { cont ->
                    QuotaDirect.fetchOne(qid, creds) { result -> runCatching { cont.resume(result) } }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 翻页/切后台会取消在读请求，别把「读取中」永久留在卡上
            balance = BalanceState(qid = qid, pid = pid, note = "读取被中断，点开余额重试", payload = keep)
            throw e
        }
        if (payload == null) {
            // 守护转发隧道实测 25–390 秒，不能把「读取中…」挂几分钟；超时如实说，重试交给余额页
            balance = BalanceState(qid = qid, pid = pid, note = "读取超时，点开余额重试", payload = keep)
            return
        }
        balance = BalanceState(
            qid = qid,
            pid = pid,
            note = payload.optString("message"),
            error = !payload.optBoolean("ok"),
            payload = payload,
        )
    }

    suspend fun refreshAll() {
        refreshing = true
        try {
            coroutineScope {
                launch { loadStatus() }
                launch { loadTools() }
                launch { loadModels() }
                launch { loadH5Bytes() }
                // 隧道用量只在服务卡展开时取（收起着看不见，白占一次接口）
                if ("service_list" !in collapsed) launch { loadTunnel() }
            }
        } finally {
            // 下拉指示只等这一轮要点亮卡片的接口，不等额度隧道
            refreshing = false
        }
        readBalance(force = true)
    }

    // 首页是 pager 第二页，外壳会提前把它组出来（beyondViewportPageCount=1）——
    // 没滑到这页就一个接口都不调，先把聊天页的启动让出来；滑过来才取。
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        if (!loadedOnce) {
            loadedOnce = true
            refreshAll()
        } else {
            loadStatus()
            if ("service_list" !in collapsed) loadTunnel()
            // 首轮刷新被翻页取消时清单会停在 null，回来必须补拉，
            // 否则「正在读取工具清单」会一直挂着（连续两次取消就永久加载）。
            if (tools == null) loadTools()
            if (catalog == null) loadModels()
        }
    }

    // 服务卡展开的那一刻才去拿隧道用量（收起/展开的布尔变化才触发，设备卡开关不会连带重取）
    LaunchedEffect("service_list" in collapsed) {
        if ("service_list" !in collapsed && loadedOnce) loadTunnel()
    }

    LaunchedEffect(message) {
        if (message != null) {
            delay(4000)
            message = null
        }
    }

    // 从子页返回时补一次清单与额度：模型页改了选择、额度页刚刷新过，首页不该停在旧值。
    val stackDepth = nav.stack.size
    LaunchedEffect(stackDepth) {
        if (stackDepth > 0) {
            wasCovered = loadedOnce
        } else if (wasCovered) {
            wasCovered = false
            loadModels()
            loadH5Bytes()
            readBalance(force = true)
        }
    }

    val selected = selectedPair()
    val selectionKey = selected?.let { "${it.first}/${it.second}" }.orEmpty()
    LaunchedEffect(selectionKey, catalog) { readBalance(force = false) }

    // 抖动只在编辑态跑，且以 State 下传、由卡片在 graphicsLayer 里读：
    // 一旦在组合期读值，整页会跟着这个无限动画按帧重组（即使没进编辑态）。
    val shakeAngle: State<Float>? = if (editing) {
        val shake = rememberInfiniteTransition(label = "homeShake")
        shake.animateFloat(
            initialValue = -1.1f,
            targetValue = 1.1f,
            animationSpec = infiniteRepeatable(tween(240, easing = LinearEasing), RepeatMode.Reverse),
            label = "homeShakeAngle",
        )
    } else {
        null
    }

    fun openLogs(id: String, name: String, port: Int, running: Boolean) {
        nav.push(Route("logs:$id", "$name 日志", extra = "$id|$name|$port|$running"))
    }

    fun openWirelessSettings() {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("sa", "无线"))
        }
        val search = Intent(Intent.ACTION_SEARCH)
            .setClassName("com.android.settings", "com.android.settings.Settings")
        if (runCatching { context.startActivity(search); true }.getOrDefault(false)) {
            message = "在搜索框粘贴「无线」，第一条就是无线调试（已复制到剪贴板）"
            return
        }
        val dev = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        if (runCatching { context.startActivity(dev); true }.getOrDefault(false)) return
        runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }

    fun setDeviceBusy(device: GuardDevice, checked: Boolean) {
        scope.launch {
            runCatching {
                GuardApi.json(
                    "/v1/android/busy",
                    "POST",
                    JSONObject().put("deviceSerial", device.key).put("busy", !checked).toString(),
                )
            }.onSuccess { loadStatus() }
                .onFailure { message = "切换失败：${it.message ?: "无响应"}" }
        }
    }

    fun reconnect(device: GuardDevice) {
        message = "正在尝试重连 ${device.name}…"
        scope.launch {
            runCatching {
                GuardApi.json("/v1/android/reconnect", "POST", JSONObject().put("force", true).toString(), 120_000)
            }.onSuccess { loadStatus() }
                .onFailure { message = "${device.name} 重连失败：${it.message}（也可能无线调试确实没开）" }
        }
    }

    fun toggleService(service: GuardService, want: Boolean) {
        if (service.id in busyServices) return
        busyServices = busyServices + service.id
        scope.launch {
            val ok = runCatching {
                if (service.taskId.isNotBlank()) {
                    GuardApi.json(
                        "/api/v1/schedule/tasks/${service.taskId}/enabled",
                        "POST",
                        JSONObject().put("enabled", want).toString(),
                    ).optBoolean("ok", true)
                } else {
                    GuardApi.json("/api/v1/services/${service.id}/${if (want) "start" else "stop"}", "POST")
                        .optBoolean("ok", true)
                }
            }.getOrDefault(false)
            busyServices = busyServices - service.id
            if (ok) {
                loadStatus()
                message = if (want) "服务已启动" else "服务已停止"
            } else {
                message = "操作失败：后端未确认状态"
            }
        }
    }

    fun toggleAutoRelaunch(want: Boolean) {
        if (autoRelaunchBusy) return
        autoRelaunchBusy = true
        scope.launch {
            val ok = runCatching {
                GuardApi.json(
                    "/api/v1/services/auto-relaunch",
                    "POST",
                    JSONObject().put("enabled", want).toString(),
                )
            }.isSuccess
            autoRelaunchBusy = false
            if (ok) loadStatus() else message = "切换失败：无响应"
        }
    }

    val slotBody: @Composable (String) -> Unit = { id ->
        when (id) {
            "device_section" -> DeviceSectionCard(
                snapshot = snapshot,
                error = statusError,
                collapsed = "device_section" in collapsed,
                onToggle = {
                    collapsed = if ("device_section" in collapsed) collapsed - "device_section" else collapsed + "device_section"
                },
                onOpenMac = { nav.push(Route("mac_processes", "Mac 进程")) },
                onBusy = ::setDeviceBusy,
                onReconnect = ::reconnect,
                onWirelessSettings = ::openWirelessSettings,
            )
            "core_tools_dock" -> CoreDockCard(
                tools = tools,
                error = toolsError,
                onOpen = { nav.push(Route(it.id, it.name)) },
            )
            "model_balance_group" -> ModelBalanceCard(
                catalog = catalog,
                selection = selected,
                balance = balance,
                onOpenModels = { nav.push(Route("quota", "模型")) },
                onOpenBalance = { nav.push(Route("balance", "余额")) },
            )
            "h5_tools_entry" -> H5EntryCard(
                tools = tools,
                bytes = h5Bytes,
                onClick = { nav.push(Route("extensions", "扩展")) },
            )
            "service_list" -> ServiceSectionCard(
                snapshot = snapshot,
                autoRelaunchBusy = autoRelaunchBusy,
                busyServices = busyServices,
                tunnel = tunnel,
                collapsed = "service_list" in collapsed,
                onToggle = {
                    collapsed = if ("service_list" in collapsed) collapsed - "service_list" else collapsed + "service_list"
                },
                onDaemonLogs = { openLogs("daemon", "守护程序", 8888, true) },
                onAutoRelaunch = ::toggleAutoRelaunch,
                onServiceLogs = { openLogs(it.id, it.name, it.port, it.running) },
                onServiceToggle = ::toggleService,
                onTunnel = { nav.push(Route("tunnel", "88FRP 隧道")) },
            )
        }
    }

    GuardPullRefresh(
        refreshing = refreshing,
        onRefresh = { if (!editing) scope.launch { refreshAll() } },
        modifier = modifier.fillMaxSize().statusBarsPadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            HomeHeader(editing = editing, onDone = { editing = false }, onSettings = { nav.push(Route("settings", "设置")) })
            message?.let { HomeMessage(it) }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val threeCol = maxWidth >= GuardBreakpoint.threeColumn
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(scroll, enabled = !editing)
                        .padding(horizontal = HomeEdge),
                ) {
                    // 顶部留白放在列容器外面：三列时每列都从同一条基线开始，不能只给第一列加
                    Spacer(Modifier.height(6.dp))
                    if (threeCol) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            repeat(3) { index ->
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .onGloballyPositioned { colBounds[index + 1] = it.boundsInRoot() },
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    order.filter { it.col.coerceIn(1, 3) == index + 1 }.forEach { slot ->
                                        HomeSlotView(
                                            id = slot.id,
                                            editing = editing,
                                            shake = shakeAngle,
                                            drag = if (dragId == slot.id) dragOffset else Offset.Zero,
                                            onBounds = { bounds[slot.id] = it },
                                            onLongPress = {
                                                if (!editing) {
                                                    Haptics.longPress(view)
                                                    editing = true
                                                }
                                            },
                                            onDragStart = {
                                                dragId = slot.id
                                                dragOffset = Offset.Zero
                                                dragStartCenter = bounds[slot.id]?.center ?: Offset.Zero
                                                Haptics.grab(view)
                                            },
                                            onDrag = { dragOffset += it },
                                            onDragEnd = {
                                                val dragged = dragId
                                                if (dragged != null) {
                                                    val point = dragStartCenter + dragOffset
                                                    dropTarget(dragged, point, order, bounds, colBounds)?.let { target ->
                                                        order = moveSlot(order, dragged, target)
                                                        saveHomeOrder(context, order)
                                                    }
                                                }
                                                dragId = null
                                                dragOffset = Offset.Zero
                                            },
                                            onTap = { editing = false },
                                        ) { slotBody(slot.id) }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                }
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            order.sortedBy { it.col }.forEach { slot ->
                                HomeSlotView(
                                    id = slot.id,
                                    editing = editing,
                                    shake = shakeAngle,
                                    drag = if (dragId == slot.id) dragOffset else Offset.Zero,
                                    onBounds = { bounds[slot.id] = it },
                                    onLongPress = {
                                        if (!editing) {
                                            Haptics.longPress(view)
                                            editing = true
                                        }
                                    },
                                    onDragStart = {
                                        dragId = slot.id
                                        dragOffset = Offset.Zero
                                        dragStartCenter = bounds[slot.id]?.center ?: Offset.Zero
                                        Haptics.grab(view)
                                    },
                                    onDrag = { dragOffset += it },
                                    onDragEnd = {
                                        val dragged = dragId
                                        if (dragged != null) {
                                            val point = dragStartCenter + dragOffset
                                            dropTarget(dragged, point, order, bounds, colBounds, singleColumn = true)?.let { target ->
                                                order = moveSlot(order, dragged, target)
                                                saveHomeOrder(context, order)
                                            }
                                        }
                                        dragId = null
                                        dragOffset = Offset.Zero
                                    },
                                    onTap = { editing = false },
                                ) { slotBody(slot.id) }
                            }
                        }
                    }
                    ToolsSection(
                        tools = tools,
                        error = toolsError,
                        columns = if (threeCol) 3 else 2,
                        onOpen = { nav.push(Route(it.id, it.name)) },
                    )
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

/**
 * 工具页顶栏：不放标题与副标题（2026-11-14 用户定，卡片自己说话），
 * 左上角是 App 图标主体当标识，右上角只留一个齿轮进设置；编辑态换成「完成」，退出排序。
 */
@Composable
private fun HomeHeader(editing: Boolean, onDone: () -> Unit, onSettings: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(
                start = HomeEdge,
                top = GuardSpace.xs,
                end = HomeEdge,
                bottom = GuardSpace.xxs,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppMark(
            modifier = Modifier
                .height(22.dp)
                .aspectRatio(508f / 428f),
        )
        Spacer(Modifier.weight(1f))
        if (editing) {
            PillButton(text = "完成", onClick = onDone, tone = PillTone.Ghost)
        } else {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(GuardRadius.pill))
                    .background(GuardColors.Panel)
                    .clickable(role = Role.Button, onClick = onSettings)
                    .semantics { contentDescription = "设置" },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_settings),
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    colorFilter = ColorFilter.tint(GuardColors.FgSoft),
                )
            }
        }
    }
}

@Composable
private fun HomeMessage(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = GuardColors.Red,
        modifier = Modifier.fillMaxWidth().padding(horizontal = HomeEdge, vertical = 2.dp),
    )
}

/** 可排序卡片外壳：非编辑态挂长按，编辑态盖一层透明手势层（拖动换序 / 点按退出）。 */
@Composable
private fun HomeSlotView(
    id: String,
    editing: Boolean,
    shake: State<Float>?,
    drag: Offset,
    onBounds: (Rect) -> Unit,
    onLongPress: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onTap: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .zIndex(if (drag != Offset.Zero) 1f else 0f)
            .offset { IntOffset(drag.x.toInt(), drag.y.toInt()) }
            // 抖动在图层里读：旋转逐帧变化只让这一层失效，不牵动重组
            .graphicsLayer {
                rotationZ = if (editing) shake?.value ?: 0f else 0f
            }
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .pointerInput(id, editing) {
                // 卡片内部全是可点控件，长按要在 Initial 阶段先拿到按下事件，
                // 否则按下就被子控件消费掉了，只有卡片留白能长按。
                if (editing) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val longPressed = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var event = awaitPointerEvent(PointerEventPass.Initial)
                        while (
                            event.changes.all {
                                it.pressed &&
                                    (it.position - down.position).getDistance() < viewConfiguration.touchSlop
                            }
                        ) {
                            event = awaitPointerEvent(PointerEventPass.Initial)
                        }
                        true
                    } == null
                    if (!longPressed) return@awaitEachGesture
                    onLongPress()
                    // 已经算长按，后续事件吃掉，松手别让子控件再触发一次点击
                    var pressed = true
                    while (pressed) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                        pressed = event.changes.any { it.pressed }
                    }
                }
            },
    ) {
        content()
        if (editing) {
            Box(
                Modifier
                    .matchParentSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onTap() }
                    .pointerInput(id) {
                        detectDragGestures(
                            onDragStart = { onDragStart() },
                            onDrag = { change, amount ->
                                change.consume()
                                onDrag(amount)
                            },
                            onDragEnd = onDragEnd,
                            onDragCancel = onDragEnd,
                        )
                    },
            )
        }
    }
}

/** 设备整体：Mac 指标 3×2 + 平板/手机行，一张卡里（旧 mac_card 与 device_group 合并）。 */
@Composable
private fun DeviceSectionCard(
    snapshot: GuardSnapshot?,
    error: String?,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onOpenMac: () -> Unit,
    onBusy: (GuardDevice, Boolean) -> Unit,
    onReconnect: (GuardDevice) -> Unit,
    onWirelessSettings: () -> Unit,
) {
    val devices = snapshot?.devices
    val mac = devices?.firstOrNull { it.key == "mac" }
    val rows = devices?.filter { it.key != "mac" }.orEmpty()
    GuardCard(Modifier.animateContentSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { onToggle() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "设备",
                style = MaterialTheme.typography.titleSmall,
                color = GuardColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(deviceSummary(devices), style = MaterialTheme.typography.labelSmall, color = GuardColors.MutedDim)
            Spacer(Modifier.width(6.dp))
            Text(
                if (collapsed) "展开" else "收起",
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.Accent,
            )
        }
        if (!collapsed) {
            Column(Modifier.padding(horizontal = 8.dp).padding(bottom = 6.dp)) {
                Row(Modifier.fillMaxWidth().clickable { onOpenMac() }) {
                    MetricBox("CPU", R.drawable.ic_cpu, mac?.metrics?.cpu, "%", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    MetricBox("内存", R.drawable.ic_memory, mac?.metrics?.memory, "%", Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().clickable { onOpenMac() }) {
                    MetricBox("磁盘", R.drawable.ic_disk, mac?.metrics?.disk, "%", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    MetricBox("温度", R.drawable.ic_temp, mac?.metrics?.temperature, "°C", Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().clickable { onOpenMac() }) {
                    MetricBox("电量", R.drawable.ic_battery, mac?.metrics?.battery, "%", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    // 开机时长不是占比：条位留空只占高，值按天/小时折算（与其他格底边齐平）
                    MetricBox(
                        "开机",
                        R.drawable.ic_clock,
                        mac?.metrics?.uptimeSeconds,
                        "",
                        Modifier.weight(1f),
                        bar = false,
                        text = fmtUptime(mac?.metrics?.uptimeSeconds),
                    )
                }
                if (rows.isNotEmpty()) {
                    rows.forEachIndexed { index, device ->
                        if (index > 0) HomeDivider(Modifier.padding(top = 4.dp))
                        DeviceRow(
                            device = device,
                            onBusy = onBusy,
                            onReconnect = onReconnect,
                            onWirelessSettings = onWirelessSettings,
                        )
                    }
                } else if (snapshot == null && error == null) {
                    LoadingHint(
                        "正在读取设备…",
                        Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                    )
                } else {
                    Text(
                        if (error != null) "设备读取失败：$error" else "没有设备",
                        style = MaterialTheme.typography.labelSmall,
                        color = GuardColors.MutedDim,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricBox(
    label: String,
    icon: Int,
    value: Double?,
    unit: String,
    modifier: Modifier = Modifier,
    /** false：这一格不是占比（如开机时长），不画进度条，但条位照样留高，保证并排两格底边齐平。 */
    bar: Boolean = true,
    /** 值文本：默认按 value+unit 拼；非百分比的指标自己折算后传进来。 */
    text: String = fmtMetric(value, unit),
) {
    Column(
        modifier
            .clip(RoundedCornerShape(GuardRadius.row))
            .background(GuardColors.CardInner)
            .padding(9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                colorFilter = ColorFilter.tint(GuardColors.MutedDim),
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.MutedDim,
                modifier = Modifier.padding(start = 5.dp),
            )
            Spacer(Modifier.weight(1f))
            AnimatedNumber(
                value = text,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Spacer(Modifier.height(7.dp))
        if (bar) {
            GuardBar(((value ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f))
        } else {
            Spacer(Modifier.height(GuardSpace.sm))
        }
    }
}

/** 开机时长：不足 1 小时给分钟，不足 1 天给小时，再往上给「N天M时」；读不到照实写不可用。 */
private fun fmtUptime(seconds: Double?): String {
    val total = seconds?.toLong() ?: return "不可用"
    if (total <= 0) return "不可用"
    val hours = total / 3600
    return when {
        hours < 1 -> "${(total / 60).coerceAtLeast(1)}分"
        hours < 24 -> "${hours}小时"
        hours % 24 == 0L -> "${hours / 24}天"
        else -> "${hours / 24}天${hours % 24}时"
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeviceRow(
    device: GuardDevice,
    onBusy: (GuardDevice, Boolean) -> Unit,
    onReconnect: (GuardDevice) -> Unit,
    onWirelessSettings: () -> Unit,
) {
    val detail = listOf(device.statusText, device.hint)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
        .ifBlank { device.serial }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    when (device.discovered) {
                        false -> if (device.self) onWirelessSettings() else onReconnect(device)
                        else -> Unit
                    }
                },
                onLongClick = null,
            )
            .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(if (device.key == "phone") R.drawable.ic_phone else R.drawable.ic_tablet),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            colorFilter = ColorFilter.tint(GuardColors.Muted),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    device.name.ifBlank { device.key },
                    style = MaterialTheme.typography.titleSmall,
                    color = GuardColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (device.self) {
                    TagPill("本机", GuardColors.GreenSoft, GuardColors.Green, Modifier.padding(start = 6.dp))
                }
                if (device.discovered == false) {
                    TagPill("未调试", GuardColors.AmberSoft, GuardColors.Amber, Modifier.padding(start = 6.dp))
                }
            }
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (device.discovered == null) {
            Text("读取中…", style = MaterialTheme.typography.labelSmall, color = GuardColors.MutedDim)
        } else {
            GuardToggleSwitch(
                checked = !device.busy,
                onCheckedChange = { onBusy(device, it) },
                enabled = true,
            )
        }
    }
}

/** 服务整体：守护行（保活开关）+ 服务行（含隧道）。 */
@Composable
private fun ServiceSectionCard(
    snapshot: GuardSnapshot?,
    autoRelaunchBusy: Boolean,
    busyServices: Set<String>,
    tunnel: TunnelUsage?,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onDaemonLogs: () -> Unit,
    onAutoRelaunch: (Boolean) -> Unit,
    onServiceLogs: (GuardService) -> Unit,
    onServiceToggle: (GuardService, Boolean) -> Unit,
    onTunnel: () -> Unit,
) {
    val services = snapshot?.services.orEmpty()
    val running = services.count { it.running }
    val pct = ((running + 1) * 100) / (services.size + 1)
    GuardCard(Modifier.animateContentSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { onToggle() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "服务",
                style = MaterialTheme.typography.titleSmall,
                color = GuardColors.White,
                modifier = Modifier.weight(1f),
            )
            AnimatedNumber(
                value = if (snapshot == null) "读取中…" else "$pct% 运行中",
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.MutedDim,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (collapsed) "展开" else "收起",
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.Accent,
            )
        }
        if (!collapsed) {
            Column(Modifier.padding(bottom = 4.dp)) {
                if (snapshot == null) {
                    LoadingHint(
                        "正在读取 /status",
                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                } else {
                    DaemonRow(
                        snapshot = snapshot,
                        autoRelaunchBusy = autoRelaunchBusy,
                        onLogs = onDaemonLogs,
                        onAutoRelaunch = onAutoRelaunch,
                    )
                    services.forEach { service ->
                        HomeDivider(Modifier.padding(top = 2.dp))
                        ServiceRow(
                            service = service,
                            autoRelaunch = snapshot.autoRelaunch,
                            busy = service.id in busyServices,
                            tunnelDetail = if (service.id == "tunnel") tunnelDetailText(tunnel) else null,
                            onLogs = { onServiceLogs(service) },
                            onToggle = { onServiceToggle(service, it) },
                            onTunnel = onTunnel,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DaemonRow(
    snapshot: GuardSnapshot,
    autoRelaunchBusy: Boolean,
    onLogs: () -> Unit,
    onAutoRelaunch: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onLogs() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(GuardColors.Green),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("守护", style = MaterialTheme.typography.titleSmall, color = GuardColors.White)
                Text(
                    "8888",
                    style = MaterialTheme.typography.labelSmall,
                    color = GuardColors.MutedDim,
                    modifier = Modifier.padding(start = 6.dp),
                )
                TagPill("运行中", GuardColors.GreenSoft, GuardColors.Green, Modifier.padding(start = 6.dp))
            }
            Text(
                "v${snapshot.version}",
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        when (val auto = snapshot.autoRelaunch) {
            null -> Text("读取中…", style = MaterialTheme.typography.labelSmall, color = GuardColors.MutedDim)
            else -> GuardToggleSwitch(
                checked = auto,
                onCheckedChange = onAutoRelaunch,
                enabled = !autoRelaunchBusy,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ServiceRow(
    service: GuardService,
    autoRelaunch: Boolean?,
    busy: Boolean,
    tunnelDetail: String?,
    onLogs: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onTunnel: () -> Unit,
) {
    val isTunnel = service.id == "tunnel"
    val statusText = if (service.running) "运行中" else "已停止"
    val statusColor = if (service.running) GuardColors.Green else GuardColors.Red
    val statusBg = if (service.running) GuardColors.GreenSoft else GuardColors.RedSoft
    val detail = tunnelDetail ?: serviceDetail(service)
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (isTunnel) onTunnel() else onLogs() },
                onLongClick = null,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (service.running) GuardColors.Green else GuardColors.Red),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    service.name.ifBlank { service.id },
                    style = MaterialTheme.typography.titleSmall,
                    color = GuardColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (isTunnel) "88FRP" else serviceTag(service),
                    style = MaterialTheme.typography.labelSmall,
                    color = GuardColors.MutedDim,
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1,
                )
            }
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        TagPill(statusText, statusBg, statusColor)
        // 总开关开着=全部服务归守护托管（手动停会被 409 拒），行上不给控制器；
        // 关掉总开关才逐行手动启停。排班支撑的服务（如无线设备保活）同样不在行上单独开关。
        val showSwitch = !isTunnel && autoRelaunch == false
        if (showSwitch) {
            Spacer(Modifier.width(6.dp))
            GuardToggleSwitch(
                checked = service.running,
                onCheckedChange = onToggle,
                enabled = !busy,
            )
        } else if (!isTunnel && autoRelaunch == null) {
            Spacer(Modifier.width(6.dp))
            Text("读取中…", style = MaterialTheme.typography.labelSmall, color = GuardColors.MutedDim)
        }
    }
}

/** 核心坞：清单 core=true 的条目按 dockRow 分行，一排最多四格。 */
@Composable
private fun CoreDockCard(tools: List<GuardTool>?, error: String?, onOpen: (GuardTool) -> Unit) {
    val core = tools?.filter { it.core }.orEmpty().sortedBy { it.dockRow }
    GuardCard {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 10.dp)) {
            when {
                tools == null -> if (error != null) {
                    CoreHint("核心功能读取失败：$error")
                } else {
                    // 加载提示落在宫格将来占的位置，不写成一整行文字
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        LoadingHint("正在读取核心功能…")
                    }
                }
                core.isEmpty() -> CoreHint("清单里没有核心功能")
                else -> {
                    val rows = core.groupBy { it.dockRow }.toSortedMap()
                    rows.values.forEachIndexed { index, items ->
                        if (index > 0) Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth()) {
                            items.forEach { tool ->
                                CoreCell(tool, Modifier.weight(1f)) { onOpen(tool) }
                            }
                            repeat(4 - items.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoreHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = GuardColors.MutedDim,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    )
}

@Composable
private fun CoreCell(tool: GuardTool, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(GuardRadius.row))
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(GuardRadius.row))
                .background(GuardColors.CardInner),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(toolIconRes(tool.icon)),
                contentDescription = tool.name,
                modifier = Modifier.size(22.dp),
                colorFilter = ColorFilter.tint(GuardColors.Accent),
            )
        }
        Text(
            tool.name,
            style = MaterialTheme.typography.labelSmall,
            color = GuardColors.FgSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** 模型 + 余额一张卡：上模型入口、下余额块（旧 model_balance_group）。 */
@Composable
private fun ModelBalanceCard(
    catalog: ModelCatalog?,
    selection: Pair<String, String>?,
    balance: BalanceState,
    onOpenModels: () -> Unit,
    onOpenBalance: () -> Unit,
) {
    val provider = selection?.first
    val modelName = if (catalog == null) null else selection?.let { catalog.modelName(it.first, it.second) }
    val name = when {
        catalog == null -> "读取中…"
        modelName != null -> modelName
        else -> "未选择"
    }
    GuardCard {
        Column(Modifier.padding(6.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(GuardRadius.row))
                    .clickable { onOpenModels() }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(GuardRadius.row))
                        .background(GuardColors.CardInner),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_tools_model),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        colorFilter = ColorFilter.tint(GuardColors.Accent),
                    )
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    if (catalog == null) {
                        LoadingHint("正在读取模型…")
                    } else {
                        Text(
                            name,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (modelName != null) GuardColors.White else GuardColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            modelEntrySub(catalog, provider),
                            style = MaterialTheme.typography.labelSmall,
                            color = GuardColors.MutedDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Image(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    colorFilter = ColorFilter.tint(GuardColors.MutedDim),
                )
            }
            HomeDivider(Modifier.padding(horizontal = 8.dp))
            // 余额不摆标题与分组名：数字自己说话，整块点开余额页（2026-11-14 用户定）
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(GuardRadius.row))
                    .clickable { onOpenBalance() }
                    .padding(horizontal = 12.dp, vertical = 11.dp)
                    .semantics { contentDescription = "查看余额" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) { BalanceBody(balance) }
                Spacer(Modifier.width(6.dp))
                Image(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    colorFilter = ColorFilter.tint(GuardColors.MutedDim),
                )
            }
        }
    }
}

@Composable
private fun BalanceBody(state: BalanceState) {
    val payload = state.payload
    when {
        payload == null -> if (state.loading) {
            LoadingHint("正在读取余额…")
        } else {
            BalanceNote(state.note.ifBlank { "暂无可报口径" }, red = state.error)
        }
        !payload.optBoolean("ok") -> BalanceNote(
            payload.optString("message").ifBlank { "额度读取失败" },
            red = true,
        )
        payload.opt("credits") is Number -> if (payload.isNull("credits")) {
            BalanceNote("额度字段缺失", red = true)
        } else {
            BalanceMoney(
                "¥" + String.format(
                    "%.2f",
                    payload.optLong("credits").coerceAtLeast(0) / 1_000_000.0 * (75.10 / 10.0),
                ),
            )
        }
        payload.has("cny") -> if (payload.isNull("cny")) {
            BalanceNote("额度字段缺失", red = true)
        } else {
            BalanceMoney(
                "¥" + String.format("%.2f", payload.optDouble("cny", 0.0)) +
                    " · " + formatThousands(payload.optLong("quota")) + " 点",
            )
        }
        state.qid == "opencode-go" -> Column {
            BalanceBarRow("滚动窗口", pctOf(payload, "rolling"))
            BalanceBarRow("本周", pctOf(payload, "weekly"))
            BalanceBarRow("本月", pctOf(payload, "monthly"))
        }
        state.qid == "cmd" -> Column {
            BalanceBarRow("5 小时", pctOf(payload, "fiveHour"))
            BalanceBarRow("本周", pctOf(payload, "weekly"))
            BalanceBarRow("本月", pctOf(payload, "monthly"))
        }
        else -> BalanceNote(state.note.ifBlank { "暂无可报口径" })
    }
}

@Composable
private fun BalanceNote(text: String, red: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = if (red) GuardColors.Red else GuardColors.Muted,
        maxLines = 2,
    )
}

@Composable
private fun BalanceMoney(text: String) {
    AnimatedNumber(
        value = text,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
    )
}

@Composable
private fun BalanceBarRow(label: String, pct: Int?) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = GuardColors.MutedDim,
            modifier = Modifier.widthIn(min = 48.dp),
        )
        GuardBar(((pct ?: 0) / 100f).coerceIn(0f, 1f), Modifier.weight(1f))
        AnimatedNumber(
            value = if (pct == null) "--" else "$pct%",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = GuardColors.FgSoft,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 40.dp).padding(start = 8.dp),
        )
    }
}

/** 「扩展」入口卡：工具数与本机已占体积。 */
@Composable
private fun H5EntryCard(tools: List<GuardTool>?, bytes: Long?, onClick: () -> Unit) {
    val count = tools?.count { it.h5.isNotBlank() }
    val sub = if (tools == null) "正在读取工具清单…" else "${count ?: 0} 个 · 本机已占 ${fmtBytes(bytes ?: 0L)}"
    GuardCard(onClick = onClick) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(GuardRadius.row))
                    .background(GuardColors.CardInner),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_tools_docs),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(GuardColors.Accent),
                )
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("扩展", style = MaterialTheme.typography.titleSmall, color = GuardColors.White)
                Text(
                    sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = GuardColors.MutedDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Image(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                colorFilter = ColorFilter.tint(GuardColors.MutedDim),
            )
        }
    }
}

/** 工具页左右边距：顶栏、提示行、卡片列、区块标题共用这一条，第一列才和上面的图标齐平。 */
private val HomeEdge = 14.dp

/** 常用工具宫格：清单驱动，排除核心坞 / 扩展 / 分组 / 模型长条 / 入口卡。 */
@Composable
private fun ToolsSection(
    tools: List<GuardTool>?,
    error: String?,
    columns: Int,
    onOpen: (GuardTool) -> Unit,
) {
    val grid = tools?.filter {
        it.group.isEmpty() && !it.homeStrip && !it.core && it.h5.isEmpty() &&
            !it.homeCard && !it.homeEntry && it.client != "quota"
    }.orEmpty()
    if (tools != null && grid.isEmpty()) return
    // 清单没到之前不画「扩展」标题：标题 + 一行「正在读取」会让人以为这一块本身出了问题
    if (tools != null) {
        Text(
            "扩展",
            style = MaterialTheme.typography.titleSmall,
            color = GuardColors.White,
            modifier = Modifier.padding(top = 18.dp, bottom = 7.dp),
        )
    }
    when {
        tools == null -> if (error != null) {
            Text(
                "工具清单读取失败：$error",
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.Red,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        } else {
            LoadingBlock("正在读取工具清单…")
        }
        else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            grid.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { tool ->
                        ToolCard(tool, Modifier.weight(1f)) { onOpen(tool) }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(tool: GuardTool, modifier: Modifier, onClick: () -> Unit) {
    GuardCard(modifier.defaultMinSize(minHeight = 84.dp), onClick = onClick) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(toolIconRes(tool.icon)),
                contentDescription = tool.name,
                modifier = Modifier.size(36.dp),
                colorFilter = ColorFilter.tint(GuardColors.Accent),
            )
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(
                    tool.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = GuardColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (tool.description.isNotBlank()) {
                    Text(
                        tool.description,
                        style = MaterialTheme.typography.labelSmall,
                        color = GuardColors.MutedDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

/** 设备副标题：非 mac 设备里离线/未出结果的计数。读取中如实写「读取中…」。 */
private fun deviceSummary(devices: List<GuardDevice>?): String {
    if (devices == null) return "读取中…"
    val rows = devices.filter { it.key != "mac" }
    if (rows.isEmpty()) return "没有设备"
    if (rows.any { it.discovered == null }) return "读取中…"
    val offline = rows.count { it.discovered == false }
    return if (offline == 0) "${rows.size} 台 · 全部在线" else "${rows.size} 台 · $offline 离线"
}

/** 指标值：整数不带小数点（18%），其余保留一位（25.5°C）；没有数据写「不可用」。 */
private fun fmtMetric(value: Double?, unit: String): String {
    if (value == null) return "不可用"
    val text = if (value == value.toLong().toDouble()) value.toLong().toString() else String.format("%.1f", value)
    return text + unit
}

/** 本机已占体积：与旧页 fmtBytes 同口径（MB → KB → B）。 */
private fun fmtBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1fMB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format("%.0fKB", bytes / 1024.0)
    else -> "${bytes}B"
}

/** 服务副行：优先守护下发的 detail，其次「进程 · 生命周期」，内置服写明归属。 */
/** 行副行只报这个服务用什么写的（python3/node/frpc…），不塞巡检、说明类长句。 */
private fun serviceDetail(service: GuardService): String =
    when (service.process.lowercase()) {
        "python3", "python", "guard" -> "Python3"
        "node", "nodejs" -> "Node"
        "frpc" -> "Go"
        "opencode" -> "TypeScript"
        "" -> "—"
        else -> service.process
    }

/** 服务名旁的短标签：有 tag 用 tag，否则报端口，没端口报「进程」。 */
private fun serviceTag(service: GuardService): String =
    service.tag.ifBlank { if (service.port > 0) service.port.toString() else "进程" }

/** 隧道行副行：已用 / 总量，总量未知就写 -- 而不是编一个数。 */
private fun tunnelDetailText(tunnel: TunnelUsage?): String {
    if (tunnel == null) return "读取流量中…"
    if (!tunnel.ok && tunnel.message.isNotBlank()) return tunnel.message
    val used = String.format("%.3f", tunnel.usedGb)
    val limit = if (tunnel.limitGb > 0) String.format("%.0f", tunnel.limitGb) else "--"
    return "已用 $used / $limit GB"
}

/** 额度窗口百分比：回包里没有 percent 就返回 null，渲染成「--」。 */
private fun pctOf(payload: JSONObject, key: String): Int? =
    payload.optJSONObject(key)
        ?.takeIf { it.has("percent") && !it.isNull("percent") }
        ?.let { it.optInt("percent").coerceIn(0, 100) }

/** 大额点数加千分位，卡上不至于读成一串数字。 */
private fun formatThousands(value: Long): String =
    String.format("%,d", value.coerceAtLeast(0))

/** 模型入口副行：清单没到就写读取中，到了没选就是点按选择。 */
private fun modelEntrySub(catalog: ModelCatalog?, provider: String?): String = when {
    catalog == null -> "模型 · 读取清单"
    provider.isNullOrBlank() -> "模型 · 点按选择"
    else -> "模型 · ${catalog.groupName(provider)} 分组"
}

/** 小号状态标签（运行中 / 本机 / 未调试）。 */
@Composable
private fun TagPill(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(GuardRadius.pill))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

/** 卡内 1dp 分隔线。 */
@Composable
private fun HomeDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(GuardColors.Border))
}

/** 工具图标：清单只给名字，按 ic_tools_<icon> 找本地矢量图，找不到退回文档图标。 */
@Composable
private fun toolIconRes(icon: String): Int {
    val context = LocalContext.current
    return remember(icon) {
        context.resources.getIdentifier("ic_tools_$icon", "drawable", context.packageName)
            .takeIf { it != 0 } ?: R.drawable.ic_tools_docs
    }
}


