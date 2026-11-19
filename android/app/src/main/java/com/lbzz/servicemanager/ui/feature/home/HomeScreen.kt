package com.lbzz.servicemanager.ui.feature.home

import android.content.Context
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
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
import com.lbzz.servicemanager.ui.data.GuardSnapshot
import com.lbzz.servicemanager.ui.data.GuardTool
import com.lbzz.servicemanager.ui.data.ModelCatalog
import com.lbzz.servicemanager.ui.data.parseModels
import com.lbzz.servicemanager.ui.data.parseSnapshot
import com.lbzz.servicemanager.ui.data.parseTools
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
 * 形态：设备（Mac 指标，常驻不折叠）→ 2×2 汇总卡（文件/定时任务/服务/环境）→ 模型/余额组，
 * 末尾是清单驱动的常用工具宫格。服务清单与环境管理都是点汇总卡进子页面。
 * 卡片顺序存端上偏好（home_order），长按进编辑态可拖动换序。
 *
 * 数据全部来自守护：/api/v1/snapshot（资产面一次取全）、/api/v1/tools、/api/v1/models、
 * /api/v1/providers/credentials。读不到就如实写"读取中/读取失败：原因"，不拿假数据占位。
 */

private val homeDefaultOrder = listOf(
    FathomGridSlot("device_section", 1),
    FathomGridSlot("quick_dock", 1),
    FathomGridSlot("model_balance_group", 2),
)

/**
 * 端上顺序：只认已知卡 id；旧版的 mac_card / device_group 合并成 device_section，
 * 旧版分开的 core_tools_dock + service_env_dock 合并成一张 2×2 的 quick_dock，
 * 旧版 service_list（服务清单）已独立成子页面，不再占首页格子。
 */
private fun loadHomeOrder(context: Context): List<FathomGridSlot> {
    val prefs = context.getSharedPreferences("home_order", Context.MODE_PRIVATE)
    val raw = prefs.getString("order", "").orEmpty()
    if (raw.isBlank()) return homeDefaultOrder
    val parsed = raw.split("|").mapNotNull { piece ->
        val bits = piece.split(":")
        val id = when (val rawId = bits.getOrElse(0) { "" }) {
            "mac_card", "device_group" -> "device_section"
            "core_tools_dock", "service_env_dock" -> "quick_dock"
            else -> rawId
        }
        if (homeDefaultOrder.none { it.id == id }) return@mapNotNull null
        FathomGridSlot(id, bits.getOrElse(1) { "1" }.toIntOrNull()?.coerceIn(1, 3) ?: 1)
    }.distinctBy { it.id }
    val merged = (parsed + homeDefaultOrder.filter { d -> parsed.none { it.id == d.id } }).toMutableList()
    // 列信息丢失（旧格式只存 id，或历史版本把列全写成 1）会让所有卡挤进第 1 列：
    // 三栏布局里第 2、3 列永远空着，拖过去没有目标卡可落，抬手又弹回原处——
    // 表现就是"拖不到别的列"，同时卡片被压成一列、看起来像不见了。
    // 修复只补列、不动顺序：顺序是用户的，列是布局的。
    // 只修补一次（format 升版后不再动）：用户真把卡片都排进一列也是合法排布，
    // 每次启动都重写会把这份排布"秒改回去"，表现就是偶发的排序错乱。
    if (prefs.getInt("format", 1) < HOME_ORDER_FORMAT) {
        val repaired = if (merged.size > 1 && merged.map { it.column }.distinct().size == 1) {
            merged.map { it.copy(column = homeDefaultOrder.firstOrNull { d -> d.id == it.id }?.column ?: 1) }
        } else {
            merged
        }
        saveHomeOrder(context, repaired)
        return repaired
    }
    return merged
}

private const val HOME_ORDER_FORMAT = 3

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
    val notice = rememberFathomNotice()
    var refreshing by remember { mutableStateOf(false) }
    var balance by remember { mutableStateOf(BalanceState(loading = true, note = "读取中…")) }
    var balanceKey by remember { mutableStateOf<String?>(null) }

    var editing by remember { mutableStateOf(false) }
    var order by remember { mutableStateOf(loadHomeOrder(context)) }
    var loadedOnce by remember { mutableStateOf(false) }
    var wasCovered by remember { mutableStateOf(false) }

    suspend fun loadStatus() {
        runCatching { withContext(Dispatchers.IO) { parseSnapshot(GuardApi.json("/api/v1/snapshot")) } }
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
            // 首轮刷新被翻页取消时清单会停在 null，回来必须补拉，
            // 否则「正在读取工具清单」会一直挂着（连续两次取消就永久加载）。
            if (tools == null) loadTools()
            if (catalog == null) loadModels()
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
            // 工具坞的数量是即时值：刚从文件/定时任务页回来要重取，不能在首页停在旧数
            loadTools()
            readBalance(force = true)
        }
    }

    val selected = selectedPair()
    val selectionKey = selected?.let { "${it.first}/${it.second}" }.orEmpty()
    LaunchedEffect(selectionKey, catalog) { readBalance(force = false) }

    // 长按进编辑态的那一下松手，卡片内部的点击照样会触发（Compose 的 tap 不认「up 已被消费」），
    // 所以编辑态里把卡片上的动作一律当空操作：拖动排序不该顺手翻开或跳页。
    fun idle(block: () -> Unit): () -> Unit = { if (!editing) block() }
    fun <T> idleOn(block: (T) -> Unit): (T) -> Unit = { if (!editing) block(it) }

    val slotBody: @Composable (String) -> Unit = { id ->
        when (id) {
            "device_section" -> DeviceSectionCard(
                snapshot = snapshot,
                error = statusError,
                onOpenMac = idle { nav.push(Route("mac_processes", "Mac 进程")) },
            )
            "quick_dock" -> QuickDockCard(
                tools = tools,
                snapshot = snapshot,
                statusError = statusError,
                onOpenTool = idleOn { nav.push(Route(it.id, it.name)) },
                onServices = idle { nav.push(Route("services", "服务")) },
                onEnv = idle { nav.push(Route("env", "环境管理")) },
            )
            "model_balance_group" -> ModelBalanceCard(
                catalog = catalog,
                selection = selected,
                balance = balance,
                onOpenModels = idle { nav.push(Route("quota", "模型")) },
                onOpenBalance = idle { nav.push(Route("balance", "余额")) },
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

/** 设备整体：Mac 指标 3×2，常驻展示（2026-11-19 用户定：不再做折叠栏，指标直接摆在外面）。 */
@Composable
private fun DeviceSectionCard(
    snapshot: GuardSnapshot?,
    error: String?,
    onOpenMac: () -> Unit,
) {
    val mac = snapshot?.devices?.firstOrNull { it.key == "mac" }
    FathomCard(Modifier.fathomResize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 12.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "设备",
                style = MaterialTheme.typography.titleSmall,
                color = FathomColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(
                "Mac",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
        }
        Column(
            Modifier
                .padding(horizontal = 8.dp)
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
            if (snapshot == null && error == null) {
                LoadingHint(
                    "正在读取设备…",
                    Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                )
            } else if (error != null) {
                Text(
                    "设备读取失败：$error",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                )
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
    // 六格必须等高：汉字回退字体的行盒比数字高（「8天1时」那格会高出约 2dp），
    // 行高按本机字体实测的最大行盒定死，不跟着每格内容走。
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall
    val valueStyle = MaterialTheme.typography.titleMedium
    val density = LocalDensity.current
    val rowHeight = remember(measurer, density, labelStyle, valueStyle) {
        with(density) {
            listOf(
                measurer.measure("天", labelStyle, maxLines = 1).size.height,
                measurer.measure("天", valueStyle, maxLines = 1).size.height,
            ).max().toDp()
        }
    }
    Column(
        modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(9.dp),
    ) {
        Row(Modifier.height(rowHeight), verticalAlignment = Alignment.CenterVertically) {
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

/**
 * 首页 2×2 汇总卡：上排文件 / 定时任务，下排服务 / 环境。
 *
 * 每格只留「名字 + 数字 + 一句说明」：文件与定时任务的数字由 /api/v1/tools 的 core 条目现算，
 * 服务是 running/总数、环境是运行时个数（同一份 snapshot）。整格可点：
 * 文件/定时任务进各自页面，服务进服务清单页，环境进环境管理页。
 */
@Composable
private fun QuickDockCard(
    tools: List<GuardTool>?,
    snapshot: GuardSnapshot?,
    statusError: String?,
    onOpenTool: (GuardTool) -> Unit,
    onServices: () -> Unit,
    onEnv: () -> Unit,
) {
    val core = remember(tools) { tools?.filter { it.core }?.sortedBy { it.dockRow }?.take(2).orEmpty() }
    val files = core.firstOrNull { it.id == "files" } ?: core.getOrNull(0)
    val schedule = core.firstOrNull { it.id == "schedule" } ?: core.getOrNull(1)
    val services = snapshot?.services.orEmpty()
    val normal = services.count { it.running }
    val abnormal = services.size - normal
    FathomCard {
        Column {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                QuickStat(
                    icon = files?.let { toolIconRes(it.icon) },
                    title = files?.name ?: "文件",
                    value = files?.count?.toString() ?: "--",
                    note = "项临时文件",
                    modifier = Modifier.weight(1f),
                ) { if (files != null) onOpenTool(files) }
                FathomVerticalDivider()
                QuickStat(
                    icon = schedule?.let { toolIconRes(it.icon) },
                    title = schedule?.name ?: "定时任务",
                    value = schedule?.count?.toString() ?: "--",
                    note = "项在排班",
                    modifier = Modifier.weight(1f),
                ) { if (schedule != null) onOpenTool(schedule) }
            }
            FathomDivider()
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                QuickStat(
                    icon = R.drawable.ic_server,
                    title = "服务",
                    value = if (snapshot == null) "--" else "$normal/${services.size}",
                    valueColor = if (abnormal > 0) FathomColors.Amber else FathomColors.White,
                    note = when {
                        snapshot == null -> if (statusError != null) "读取失败" else "读取中…"
                        services.isEmpty() -> "暂无服务"
                        abnormal > 0 -> "正常 $normal · 异常 $abnormal"
                        else -> "全部正常"
                    },
                    modifier = Modifier.weight(1f),
                    onClick = onServices,
                )
                FathomVerticalDivider()
                QuickStat(
                    icon = R.drawable.ic_tool_package,
                    title = "环境",
                    value = snapshot?.runtimes?.toString() ?: "--",
                    note = "个运行时",
                    modifier = Modifier.weight(1f),
                    onClick = onEnv,
                )
            }
        }
    }
}

/** 2×2 里的一格：图标＋名字在上，大数字与说明同一排，整格可点。 */
@Composable
private fun QuickStat(
    icon: Int?,
    title: String,
    value: String,
    note: String,
    modifier: Modifier,
    valueColor: Color = FathomColors.White,
    onClick: () -> Unit,
) {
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
            if (icon != null) {
                Image(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    colorFilter = ColorFilter.tint(FathomColors.FgSoft),
                )
                Spacer(Modifier.width(FathomSpace.sm))
            }
            Text(
                title,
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
                value = value,
                style = MaterialTheme.typography.headlineSmall,
                color = valueColor,
            )
            Text(
                note,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, bottom = 3.dp).weight(1f, fill = false),
            )
        }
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

/** 指标值：整数不带小数点（18%），其余保留一位（25.5°C）；没有数据写「不可用」。 */
private fun fmtMetric(value: Double?, unit: String): String {
    if (value == null) return "不可用"
    val text = if (value == value.toLong().toDouble()) value.toLong().toString() else String.format("%.1f", value)
    return text + unit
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


