package com.lbzz.servicemanager.ui.feature.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.ripple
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
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomDivider
import com.lbzz.guard.components.AnimatedNumber
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.fathomResize
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomToggleSwitch
import com.lbzz.guard.components.FathomVerticalDivider
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.pressFeedback
import com.lbzz.guard.components.FathomGridSlot
import com.lbzz.guard.components.FathomReorderGrid
import com.lbzz.guard.components.ScrollPause
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.servicemanager.QuotaDirect
import com.lbzz.servicemanager.R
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * 首页（Compose 版，对应旧 page_services）。
 *
 * 形态与旧首页一致：设备（Mac 指标 + 平板/手机）→ 工具坞（核心功能）→ 模型/余额组 → 服务整体，
 * 末尾是清单驱动的常用工具宫格。卡片顺序存端上偏好（home_order），长按进编辑态可拖动换序。
 *
 * 数据全部来自守护：/status、/api/v1/tools、/api/v1/models、/api/v1/tunnel/overview、
 * /api/v1/providers/credentials。读不到就如实写"读取中/读取失败：原因"，不拿假数据占位。
 */

private val homeDefaultOrder = listOf(
    FathomGridSlot("device_section", 1),
    FathomGridSlot("core_tools_dock", 1),
    FathomGridSlot("model_balance_group", 2),
    FathomGridSlot("service_list", 3),
)

/** 端上顺序：只认已知卡 id；旧版的 mac_card / device_group 合并成 device_section。 */
private fun loadHomeOrder(context: Context): List<FathomGridSlot> {
    val prefs = context.getSharedPreferences("home_order", Context.MODE_PRIVATE)
    val raw = prefs.getString("order", "").orEmpty()
    if (raw.isBlank()) return homeDefaultOrder
    val parsed = raw.split("|").mapNotNull { piece ->
        val bits = piece.split(":")
        val id = when (val rawId = bits.getOrElse(0) { "" }) {
            "mac_card", "device_group" -> "device_section"
            else -> rawId
        }
        if (homeDefaultOrder.none { it.id == id }) return@mapNotNull null
        FathomGridSlot(id, bits.getOrElse(1) { "1" }.toIntOrNull()?.coerceIn(1, 3) ?: 1)
    }.distinctBy { it.id }
    val full = parsed + homeDefaultOrder.filter { d -> parsed.none { it.id == d.id } }
    // 列信息丢失（旧格式只存 id，或历史版本把列全写成 1）会让所有卡挤进第 1 列：
    // 三栏布局里第 2、3 列永远空着，拖过去没有目标卡可落，抬手又弹回原处——
    // 表现就是"拖不到别的列"，同时卡片被压成一列、看起来像不见了。
    // 修复只补列、不动顺序：顺序是用户的，列是布局的。
    // 只修补一次（format 升版后不再动）：用户真把卡片都排进一列也是合法排布，
    // 每次启动都重写会把这份排布"秒改回去"，表现就是偶发的排序错乱。
    if (prefs.getInt("format", 1) < HOME_ORDER_FORMAT) {
        val repaired = if (full.size > 1 && full.map { it.column }.distinct().size == 1) {
            full.map { it.copy(column = homeDefaultOrder.firstOrNull { d -> d.id == it.id }?.column ?: 1) }
        } else {
            full
        }
        saveHomeOrder(context, repaired)
        return repaired
    }
    return full
}

private const val HOME_ORDER_FORMAT = 2

private fun saveHomeOrder(context: Context, order: List<FathomGridSlot>) {
    context.getSharedPreferences("home_order", Context.MODE_PRIVATE)
        .edit()
        .putString("order", order.joinToString("|") { it.id + ":" + it.column })
        .putInt("format", HOME_ORDER_FORMAT)
        .apply()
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
    val notice = rememberFathomNotice()
    var refreshing by remember { mutableStateOf(false) }
    var busyServices by remember { mutableStateOf<Set<String>>(emptySet()) }
    var autoRelaunchBusy by remember { mutableStateOf(false) }
    var balance by remember { mutableStateOf(BalanceState(loading = true, note = "读取中…")) }
    var balanceKey by remember { mutableStateOf<String?>(null) }

    var editing by remember { mutableStateOf(false) }
    var order by remember { mutableStateOf(loadHomeOrder(context)) }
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
                notice.show("连接失败：${it.message ?: "无响应"}", isError = true)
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

    // 从子页返回时补一次清单与额度：模型页改了选择、额度页刚刷新过，首页不该停在旧值。
    val stackDepth = nav.stack.size
    LaunchedEffect(stackDepth) {
        if (stackDepth > 0) {
            wasCovered = loadedOnce
        } else if (wasCovered) {
            wasCovered = false
            loadModels()
            // 工具坞的数量是即时值：刚从文件/定时任务页回来要重取，不能在首页停在旧数
            loadTools()
            readBalance(force = true)
        }
    }

    val selected = selectedPair()
    val selectionKey = selected?.let { "${it.first}/${it.second}" }.orEmpty()
    LaunchedEffect(selectionKey, catalog) { readBalance(force = false) }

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
            notice.show("在搜索框粘贴「无线」，第一条就是无线调试（已复制到剪贴板）")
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
                .onFailure { notice.show("切换失败：${it.message ?: "无响应"}", isError = true) }
        }
    }

    fun reconnect(device: GuardDevice) {
        notice.show("正在尝试重连 ${device.name}…")
        scope.launch {
            runCatching {
                GuardApi.json("/v1/android/reconnect", "POST", JSONObject().put("force", true).toString(), 120_000)
            }.onSuccess { loadStatus() }
                .onFailure { notice.show("${device.name} 重连失败：${it.message}（也可能无线调试确实没开）", isError = true) }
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
                notice.show(if (want) "服务已启动" else "服务已停止")
            } else {
                notice.show("操作失败：后端未确认状态", isError = true)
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
            if (ok) loadStatus() else notice.show("切换失败：无响应", isError = true)
        }
    }

    // 长按进编辑态的那一下松手，卡片内部的点击照样会触发（Compose 的 tap 不认「up 已被消费」），
    // 所以编辑态里把卡片上的动作一律当空操作：拖动排序不该顺手把折叠栏翻开或跳页。
    fun idle(block: () -> Unit): () -> Unit = { if (!editing) block() }
    fun <T> idleOn(block: (T) -> Unit): (T) -> Unit = { if (!editing) block(it) }
    fun <A, B> idleOn2(block: (A, B) -> Unit): (A, B) -> Unit = { a, b -> if (!editing) block(a, b) }

    val slotBody: @Composable (String) -> Unit = { id ->
        when (id) {
            "device_section" -> DeviceSectionCard(
                snapshot = snapshot,
                error = statusError,
                collapsed = "device_section" in collapsed,
                onToggle = idle {
                    collapsed = if ("device_section" in collapsed) collapsed - "device_section" else collapsed + "device_section"
                },
                onOpenMac = idle { nav.push(Route("mac_processes", "Mac 进程")) },
                onBusy = idleOn2(::setDeviceBusy),
                onReconnect = idleOn(::reconnect),
                onWirelessSettings = idle(::openWirelessSettings),
            )
            "core_tools_dock" -> CoreDockCard(
                tools = tools,
                error = toolsError,
                onOpen = idleOn { nav.push(Route(it.id, it.name)) },
            )
            "model_balance_group" -> ModelBalanceCard(
                catalog = catalog,
                selection = selected,
                balance = balance,
                onOpenModels = idle { nav.push(Route("quota", "模型")) },
                onOpenBalance = idle { nav.push(Route("balance", "余额")) },
            )
            "service_list" -> ServiceSectionCard(
                snapshot = snapshot,
                autoRelaunchBusy = autoRelaunchBusy,
                busyServices = busyServices,
                tunnel = tunnel,
                collapsed = "service_list" in collapsed,
                onToggle = idle {
                    collapsed = if ("service_list" in collapsed) collapsed - "service_list" else collapsed + "service_list"
                },
                onDaemonLogs = idle { openLogs("daemon", "守护程序", 8888, true) },
                onAutoRelaunch = idleOn(::toggleAutoRelaunch),
                onServiceLogs = idleOn { openLogs(it.id, it.name, it.port, it.running) },
                onServiceToggle = idleOn2(::toggleService),
                onTunnel = idle { nav.push(Route("tunnel", "88FRP 隧道")) },
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
        FathomPullRefresh(
            refreshing = refreshing,
            onRefresh = { if (!editing) scope.launch { refreshAll() } },
            modifier = modifier.fillMaxSize().statusBarsPadding(),
        ) {
            Column(Modifier.fillMaxSize()) {
                HomeHeader(editing = editing, onDone = { editing = false })
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val threeCol = maxWidth >= FathomBreakpoint.threeColumn
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(scroll, enabled = !editing)
                            .padding(horizontal = HomeEdge),
                    ) {
                        // 顶部留白放在列容器外面：三列时每列都从同一条基线开始，不能只给第一列加
                        Spacer(Modifier.height(6.dp))
                        // 三列/单列同一套拖动排序：长按卡片进编辑态，拖动换位、跨列落点由组件判
                        FathomReorderGrid(
                            slots = order,
                            editing = editing,
                            onEditingChange = { editing = it },
                            onSlotsChange = { next ->
                                order = next
                                saveHomeOrder(context, next)
                            },
                            columns = if (threeCol) 3 else 1,
                        ) { id -> slotBody(id) }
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
        // 提示走组件库唯一出口：屏幕下方居中，不占布局、不推卡片
        FathomNoticeHost(
            state = notice,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/**
 * 工具页顶栏：只在编辑态出现，右侧一枚对勾「完成」退出排序（图标与文件查看页的保存同一枚）。
 *
 * 常态不留顶栏：抽屉入口只在聊天页，工具页不再放 App 图标与侧边栏开关（2026-11-16 用户定），
 * 卡片自己说话，省下这一条高度给内容。
 */
@Composable
private fun HomeHeader(editing: Boolean, onDone: () -> Unit) {
    if (!editing) return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(
                start = HomeEdge,
                top = FathomSpace.xs,
                end = HomeEdge,
                bottom = FathomSpace.xxs,
            ),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FathomIconButton(
            icon = painterResource(R.drawable.ic_check),
            contentDescription = "完成",
            onClick = onDone,
            size = FathomButtonSize.Small,
        )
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
    FathomCard(Modifier.fathomResize()) {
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
                color = FathomColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(deviceSummary(devices), style = MaterialTheme.typography.labelSmall, color = FathomColors.MutedDim)
            Spacer(Modifier.width(6.dp))
            Text(
                if (collapsed) "展开" else "收起",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Accent,
            )
        }
        if (!collapsed) {
            Column(
                Modifier
                    .padding(horizontal = 8.dp)
                    // 展开后第一排 Mac 指标要离折叠栏头留一口气，别贴着控制器下沿
                    .padding(top = FathomSpace.md, bottom = 6.dp),
            ) {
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
                        if (index > 0) FathomDivider(Modifier.padding(top = 4.dp))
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
                        color = FathomColors.MutedDim,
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
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                colorFilter = ColorFilter.tint(FathomColors.MutedDim),
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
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
            FathomBar(((value ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f))
        } else {
            Spacer(Modifier.height(FathomSpace.sm))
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
            colorFilter = ColorFilter.tint(FathomColors.Muted),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    device.name.ifBlank { device.key },
                    style = MaterialTheme.typography.titleSmall,
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (device.self) {
                    FathomChip("本机", color = FathomColors.Green, background = FathomColors.GreenSoft, modifier = Modifier.padding(start = 6.dp))
                }
                if (device.discovered == false) {
                    FathomChip("未调试", color = FathomColors.Amber, background = FathomColors.AmberSoft, modifier = Modifier.padding(start = 6.dp))
                }
            }
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (device.discovered == null) {
            Text("读取中…", style = MaterialTheme.typography.labelSmall, color = FathomColors.MutedDim)
        } else {
            FathomToggleSwitch(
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
    FathomCard(Modifier.fathomResize()) {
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
                color = FathomColors.White,
                modifier = Modifier.weight(1f),
            )
            AnimatedNumber(
                value = if (snapshot == null) "读取中…" else "$pct% 运行中",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (collapsed) "展开" else "收起",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Accent,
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
                        FathomDivider(Modifier.padding(top = 2.dp))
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
                .background(FathomColors.Green),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("守护", style = MaterialTheme.typography.titleSmall, color = FathomColors.White)
                Text(
                    "8888",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(start = 6.dp),
                )
                FathomChip("运行中", tone = FathomChipTone.Green, modifier = Modifier.padding(start = 6.dp))
            }
            Text(
                "v${snapshot.version}",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        when (val auto = snapshot.autoRelaunch) {
            null -> Text("读取中…", style = MaterialTheme.typography.labelSmall, color = FathomColors.MutedDim)
            else -> FathomToggleSwitch(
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
    // 没有日志的服务（无线保活、MCP 中枢、OpenCode 引擎）整行点不动：
    // 点进去只会是空白页，入口不该装作可用。
    val canOpen = isTunnel || service.hasLogs
    val baseDetail = tunnelDetail ?: serviceDetail(service)
    val detail = if (!canOpen) "$baseDetail · 无日志" else baseDetail
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                enabled = canOpen,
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
                .background(if (service.running) FathomColors.Green else FathomColors.Red),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    service.name.ifBlank { service.id },
                    style = MaterialTheme.typography.titleSmall,
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (isTunnel) "88FRP" else serviceTag(service),
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1,
                )
            }
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        FathomChip(
            statusText,
            tone = if (service.running) FathomChipTone.Green else FathomChipTone.Red,
        )
        // 总开关开着=全部服务归守护托管（手动停会被 409 拒），行上不给控制器；
        // 关掉总开关才逐行手动启停。排班支撑的服务（如无线设备保活）同样不在行上单独开关。
        val showSwitch = !isTunnel && autoRelaunch == false
        if (showSwitch) {
            Spacer(Modifier.width(6.dp))
            FathomToggleSwitch(
                checked = service.running,
                onCheckedChange = onToggle,
                enabled = !busy,
            )
        } else if (!isTunnel && autoRelaunch == null) {
            Spacer(Modifier.width(6.dp))
            Text("读取中…", style = MaterialTheme.typography.labelSmall, color = FathomColors.MutedDim)
        }
    }
}

/**
 * 工具坞：一张卡分成左右两区，左边文件、右边定时任务，各自可点，中间一条竖线分开。
 * 每区只留名字＋当前数量：文件是临时区待处理条目，定时任务是正在排班的任务数；
 * 数量由守护在 /api/v1/tools 的 core 条目上现算下发（count），拿不到就显示 --。
 */
@Composable
private fun CoreDockCard(
    tools: List<GuardTool>?,
    error: String?,
    onOpen: (GuardTool) -> Unit,
) {
    val core = tools?.filter { it.core }.orEmpty().sortedBy { it.dockRow }.take(2)
    when {
        tools == null -> FathomCard {
            Column(Modifier.padding(vertical = FathomSpace.md)) {
                if (error != null) {
                    CoreHint("核心功能读取失败：$error")
                } else {
                    LoadingHint("正在读取核心功能…")
                }
            }
        }
        core.isEmpty() -> FathomCard {
            Column(Modifier.padding(vertical = FathomSpace.md)) {
                CoreHint("清单里没有核心功能")
            }
        }
        else -> FathomCard {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                core.forEachIndexed { index, tool ->
                    if (index > 0) FathomVerticalDivider()
                    CoreStat(tool, Modifier.weight(1f)) { onOpen(tool) }
                }
            }
        }
    }
}

/** 一区：图标＋名字在上，数量在下；整区可点，按下有缩放和触觉。 */
@Composable
private fun CoreStat(tool: GuardTool, modifier: Modifier, onClick: () -> Unit) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier
            .pressFeedback(interaction, 0.985f)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = FathomColors.Accent),
                role = Role.Button,
            ) {
                Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = FathomSpace.xl, vertical = FathomSpace.lg),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(toolIconRes(tool.icon)),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                colorFilter = ColorFilter.tint(FathomColors.FgSoft),
            )
            Spacer(Modifier.width(FathomSpace.sm))
            Text(
                tool.name,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.FgSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            Modifier.padding(top = FathomSpace.sm),
            verticalAlignment = Alignment.Bottom,
        ) {
            AnimatedNumber(
                value = tool.count?.toString() ?: "--",
                style = MaterialTheme.typography.headlineSmall,
                color = FathomColors.White,
            )
            Text(
                dockCountUnit(tool.id),
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, bottom = 3.dp),
            )
        }
    }
}

/** 数量的口径：只写「多少项什么」，不写解释句。 */
private fun dockCountUnit(id: String): String = when (id) {
    "files" -> "项临时文件"
    "schedule" -> "项在排班"
    else -> "项"
}

@Composable
private fun CoreHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = FathomColors.MutedDim,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    )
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
    FathomCard(Modifier.fathomResize()) {
        Column(Modifier.padding(6.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .clickable { onOpenModels() }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(FathomRadius.row))
                        .background(FathomColors.CardInner),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_tools_model),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        colorFilter = ColorFilter.tint(FathomColors.Accent),
                    )
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    if (catalog == null) {
                        LoadingHint("正在读取模型…")
                    } else {
                        Text(
                            name,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (modelName != null) FathomColors.White else FathomColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            modelEntrySub(catalog, provider),
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.MutedDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Image(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    colorFilter = ColorFilter.tint(FathomColors.MutedDim),
                )
            }
            FathomDivider(Modifier.padding(horizontal = 8.dp))
            // 余额不摆标题与分组名：数字自己说话，整块点开余额页（2026-11-14 用户定）
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .clickable { onOpenBalance() }
                    .padding(horizontal = 12.dp, vertical = 11.dp)
                    .semantics { contentDescription = "查看余额" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 余额行不摆箭头（2026-11-16 用户定）：数字自己说话，整块点开余额页
                Column(Modifier.weight(1f)) { BalanceBody(balance) }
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
        color = if (red) FathomColors.Red else FathomColors.Muted,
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
            color = FathomColors.MutedDim,
            modifier = Modifier.widthIn(min = 48.dp),
        )
        FathomBar(((pct ?: 0) / 100f).coerceIn(0f, 1f), Modifier.weight(1f))
        AnimatedNumber(
            value = if (pct == null) "--" else "$pct%",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = FathomColors.FgSoft,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 40.dp).padding(start = 8.dp),
        )
    }
}

/** 工具页左右边距：顶栏、提示行、卡片列、区块标题共用这一条，第一列才和上面的图标齐平。 */
private val HomeEdge = 14.dp

/** 常用工具宫格：清单驱动，排除工具坞（核心）/ 分组 / 模型长条 / 入口卡。 */
@Composable
private fun ToolsSection(
    tools: List<GuardTool>?,
    error: String?,
    columns: Int,
    onOpen: (GuardTool) -> Unit,
) {
    val grid = tools?.filter {
        it.group.isEmpty() && !it.homeStrip && !it.core &&
            !it.homeCard && !it.homeEntry && it.client != "quota"
    }.orEmpty()
    if (tools != null && grid.isEmpty()) return
    // 清单没到之前不画标题：标题 + 一行「正在读取」会让人以为这一块本身出了问题
    if (tools != null) {
        Text(
            "常用工具",
            style = MaterialTheme.typography.titleSmall,
            color = FathomColors.White,
            modifier = Modifier.padding(top = 18.dp, bottom = 7.dp),
        )
    }
    when {
        tools == null -> if (error != null) {
            Text(
                "工具清单读取失败：$error",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Red,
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
    FathomCard(modifier.defaultMinSize(minHeight = 84.dp), onClick = onClick) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(toolIconRes(tool.icon)),
                contentDescription = tool.name,
                modifier = Modifier.size(36.dp),
                colorFilter = ColorFilter.tint(FathomColors.Accent),
            )
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(
                    tool.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (tool.description.isNotBlank()) {
                    Text(
                        tool.description,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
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

/** 工具图标：清单只给名字，按 ic_tools_<icon> 找本地矢量图，找不到退回文档图标。 */
@Composable
private fun toolIconRes(icon: String): Int {
    val context = LocalContext.current
    return remember(icon) {
        context.resources.getIdentifier("ic_tools_$icon", "drawable", context.packageName)
            .takeIf { it != 0 } ?: R.drawable.ic_tools_docs
    }
}


