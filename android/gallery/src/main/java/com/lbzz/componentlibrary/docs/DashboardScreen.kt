package com.lbzz.componentlibrary.docs

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.R
import com.lbzz.componentlibrary.logs.LogsScreen
import com.lbzz.componentlibrary.tunnel.TunnelScreen
import com.lbzz.guard.components.AnimatedNumber
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomCatalog
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDangerAt
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomGridSlot
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomReorderGrid
import com.lbzz.guard.components.FathomSlider
import com.lbzz.guard.components.FathomSegmented
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomToggleSwitch
import com.lbzz.guard.components.FathomWarnAt
import com.lbzz.guard.components.LocalFathomBackdrop
import com.lbzz.guard.components.fathomBackdropSource
import com.lbzz.guard.components.fathomLevelOf
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.rememberFathomBackdrop
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.guard.components.runCatchingCancellable
import com.lbzz.guard.components.tone
import com.lbzz.guard.update.GuardChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * AI资产首页 = 仪表盘（2026-11-25 用户定）：把方寸 App 的三张东西搬过来——
 * Mac 指标、服务、环境。
 *
 * 页面形态与方寸首页一致（2026-11-25 用户定）：Mac 指标常驻，服务与环境各占入口卡的一格，
 * 只报「几项 / 全部正常」这类汇总数；清单默认收起，点格子进对应子页面看（服务含
 * 自动重启总开关与逐行启停，环境含版本与检查，Mac 含音量与进程）。页面本身不再平铺两条长清单。
 *
 * 侧边栏去掉后（2026-12-04 用户定），中枢 / 组件库 / 文件 / 记忆都做成首页卡片，
 * 组件库卡上的数就是登记表里的组件条数，点卡进清单页。
 *
 * 数据同方寸一处口径：`GET /api/v1/snapshot`（服务、设备指标、autoRelaunch）与
 * `GET /api/v1/units?kind=runtime`（运行时）；启停走 unit actions，检查走
 * `POST /api/v1/units/{id}/actions/check`，与方寸是同一套接口，不在端上另算。
 */

// ---- 数据 -----------------------------------------------------------------

/** 服务行：方寸 `GuardService` 里仪表盘用得上的那几个字段。 */
internal data class DashService(
    val id: String,
    val name: String,
    val port: Int,
    val running: Boolean,
    val healthy: Boolean,
    val process: String,
    /** 排班支撑的服务：启停落到任务单元上，服务本身没有 start/stop。 */
    val taskId: String,
    /** 守护实测有没有接口日志：false 的行不点进日志页（进去只会是空白）。 */
    val hasLogs: Boolean,
)

/** Mac 指标：缺字段留 null，界面写「--」，不拿 0 冒充读数。 */
internal data class DashMetrics(
    val cpu: Double?,
    val memory: Double?,
    val disk: Double?,
    val battery: Double?,
    val uptimeSeconds: Double?,
)

internal data class DashSnapshot(
    val version: String,
    val autoRelaunch: Boolean?,
    val services: List<DashService>,
    val mac: DashMetrics?,
    val macName: String,
)

/** 环境的一条更新日志，来自 runtimes.json 声明并随运行时单元下发。 */
internal data class DashRuntimeLog(
    val version: String,
    val date: String,
    val note: String,
)

/** 运行时（环境）：版本真相在守护的运行时台账，端上不猜。 */
internal data class DashRuntime(
    val id: String,
    val label: String,
    val version: String,
    val targetVersion: String,
    val channel: String,
    val provider: String,
    val missing: Boolean,
    val description: String,
    val changelog: List<DashRuntimeLog>,
)

/** 临时区（`~/Project/.tmp`）：条目数与文件总占用，文件卡上就报这两个数。 */
internal data class DashFiles(val count: Int, val sizeBytes: Long)

/** 记忆根：篇数与最近写入的那一篇（按 `updated` 取最大，时间串同格式可直比）。 */
internal data class DashMemory(val count: Int, val latest: String, val updated: String)

/** `GET /api/v1/files?path=~/Project/.tmp`：目录条目数 + 非目录的总字节数。 */
private fun parseFiles(root: JSONObject): DashFiles {
    val arr = root.optJSONArray("entries") ?: JSONArray()
    var bytes = 0L
    for (i in 0 until arr.length()) {
        val entry = arr.optJSONObject(i) ?: continue
        if (!entry.optBoolean("dir")) bytes += entry.optLong("size", 0L)
    }
    return DashFiles(count = root.optInt("count", arr.length()), sizeBytes = bytes)
}

/** 记忆 index → 篇数与最近一篇：口径与记忆页同一份解析（README 与归档不计）。 */
private fun parseMemoryCard(root: JSONObject): DashMemory {
    val catalog = parseMemory(root)
    val latest = catalog.entries.maxByOrNull { it.updated }
    return DashMemory(
        count = catalog.entries.size,
        latest = latest?.name.orEmpty(),
        updated = latest?.updated.orEmpty(),
    )
}

/** 字节数 → 一句话（文件卡只到一位小数，够看量级）。 */
private fun sizeLabel(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / 1073741824.0)
    bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / 1048576.0)
    bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

/** 卡片顺序：存过的按存的来，没见过的新卡接在后面，认不出的旧 id 丢掉。 */
private val DashCardIds = listOf("device", "mac", "services", "env", "hub", "library", "files", "memory", "settings")

/** 后加的卡：老顺序里没有它，按锚点插进去，不甩到最末（卡 → 插在它后面）。 */
private val DashNewCards = listOf("hub" to "env", "library" to "hub", "settings" to "memory")

private fun cardSlots(raw: String?): List<FathomGridSlot> {
    // 老版本的「服务/环境」是一张卡（dock）：拆成两张时按 services、env 还原位置
    val saved = raw.orEmpty().split(',').map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { token ->
            val id = token.substringBefore('@')
            // 平板分栏记在 id 后面（id@列号）；老数据只有 id，列号留给排布时按宽度补
            val column = token.substringAfter('@', "").toIntOrNull() ?: 0
            FathomGridSlot(id, column)
        }
        .flatMap { if (it.id == "dock") listOf(FathomGridSlot("services"), FathomGridSlot("env")) else listOf(it) }
        .filter { it.id in DashCardIds }
    val order = if (saved.isEmpty()) {
        DashCardIds.map { FathomGridSlot(it, 0) }
    } else {
        saved.toMutableList().also { list ->
            for ((id, after) in DashNewCards) {
                if (list.any { it.id == id }) continue
                val at = list.indexOfFirst { it.id == after }.let { if (it >= 0) it + 1 else list.size }
                list.add(at, FathomGridSlot(id, 0))
            }
        }
    }
    val withDevice = order.toMutableList().also { list ->
        if (list.none { it.id == "device" }) list.add(0, FathomGridSlot("device", 0))
    }
    return (withDevice + DashCardIds.map { FathomGridSlot(it, 0) })
        .distinctBy { it.id }
}

/**
 * 列号补齐：存过的列号照用；没存过的（老顺序、刚加的卡）按当前宽度给——
 * 平板按行铺三列，手机一律单列（2026-12-05 用户定：平板三列）。
 *
 * 手机必须把列号压成 1：宫格单列时按列号稳定排序，带着平板那套 1/2/3 会按列重排，
 * 上平板排过的顺序到手机上就散了。
 */
/** Windows 精简版没有的服务/指标：只在当前控制设备为 Windows 时隐藏，切回 Mac 自动回来。 */
private val WindowsHiddenCards = setOf("mac", "hub")

private fun isWindowsDevice(context: Context): Boolean =
    GuardChannel.activeDevice(context).platform == "windows"

private fun slotsFor(slots: List<FathomGridSlot>, wide: Boolean): List<FathomGridSlot> =
    slots.mapIndexed { index, slot ->
        val column = when {
            !wide -> 1
            slot.column > 0 -> slot.column
            else -> index % 3 + 1
        }
        slot.copy(column = column)
    }

private data class CheckInfo(val latest: String?, val updateAvailable: Boolean, val note: String?)

private val RuntimeNames = mapOf(
    "python" to "Python",
    "node" to "Node.js",
    "jdk" to "JDK",
    "gradle" to "Gradle",
    "android-sdk" to "Android SDK",
    "frpc" to "frpc",
    "uv" to "uv",
    "opencode" to "OpenCode",
    "go" to "Go",
)

/** 快照 → 服务行：只认 `servicesOrder` 里的槽位，纯排班任务不进服务卡（与方寸同口径）。 */
private fun parseSnapshot(root: JSONObject): DashSnapshot {
    val units = root.optJSONArray("units") ?: JSONArray()
    val byId = HashMap<String, JSONObject>()
    for (i in 0 until units.length()) {
        val u = units.optJSONObject(i) ?: continue
        val id = u.optString("id")
        if (id.isNotBlank()) byId[id] = u
    }
    val services = ArrayList<DashService>()
    val order = root.optJSONArray("servicesOrder") ?: JSONArray()
    for (i in 0 until order.length()) {
        val id = order.optString(i)
        val unit = byId[id] ?: continue
        val detail = unit.optJSONObject("detail") ?: JSONObject()
        val status = unit.optString("status")
        services.add(
            DashService(
                id = id,
                name = unit.optString("name").ifBlank { detail.optString("name") }.ifBlank { id },
                port = detail.optInt("port").takeIf { it > 0 } ?: unit.optInt("port"),
                running = status != "stopped" && status != "disabled" &&
                    detail.optBoolean("running", status != "stopped"),
                healthy = unit.optBoolean("healthy"),
                process = detail.optString("process"),
                taskId = unit.optString("taskId").takeUnless { it.isBlank() || it == "null" }.orEmpty(),
                hasLogs = detail.optBoolean("hasLogs", detail.optInt("port") > 0),
            ),
        )
    }
    val macUnit = (root.optJSONArray("devices") ?: JSONArray()).let { arr ->
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .firstOrNull { it.optString("key") == "mac" }
    }
    val m = macUnit?.optJSONObject("metrics")
    return DashSnapshot(
        version = root.optString("version"),
        autoRelaunch = if (root.has("autoRelaunch") && !root.isNull("autoRelaunch")) {
            root.optBoolean("autoRelaunch")
        } else {
            null
        },
        services = services,
        mac = m?.let {
            DashMetrics(
                cpu = it.optDoubleOrNull("cpuPercent"),
                memory = it.optDoubleOrNull("memoryPercent"),
                disk = it.optDoubleOrNull("diskPercent"),
                battery = it.optDoubleOrNull("batteryPercent"),
                uptimeSeconds = it.optDoubleOrNull("uptimeSeconds"),
            )
        },
        macName = macUnit?.optString("name").orEmpty().ifBlank { "我的 Mac" },
    )
}

/** 运行时清单：只取 kind=runtime 的单元，状态是 missing 的标「未安装」。 */
private fun parseRuntimes(root: JSONObject): List<DashRuntime> {
    val arr = root.optJSONArray("units") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        if (o.optString("kind") != "runtime") return@mapNotNull null
        val id = o.optString("id")
        val status = o.optString("status")
        val logs = o.optJSONArray("changelog") ?: JSONArray()
        DashRuntime(
            id = id,
            label = RuntimeNames[id] ?: id,
            version = o.optString("version").ifBlank { status },
            targetVersion = o.optString("targetVersion"),
            channel = o.optString("channel").ifBlank { "stable" },
            provider = o.optString("provider").ifBlank { "manual" },
            missing = status == "missing",
            description = o.optString("description").takeUnless { it == "null" }.orEmpty(),
            changelog = (0 until logs.length()).mapNotNull { idx ->
                val log = logs.optJSONObject(idx) ?: return@mapNotNull null
                val note = log.optString("note").takeUnless { it == "null" }.orEmpty()
                if (note.isBlank()) return@mapNotNull null
                DashRuntimeLog(
                    version = log.optString("version"),
                    date = log.optString("date").takeUnless { it == "null" }.orEmpty(),
                    note = note,
                )
            },
        )
    }
}

private fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key).takeUnless { it.isNaN() } else null

/** Mac 进程行：只留可关闭、CPU+内存合计 ≥1% 的进程（与方寸原来的 Mac 进程页同一口径）。 */
internal data class DashProc(
    val name: String,
    val pid: Int,
    val cpu: Double,
    val memory: Double,
)

/** 系统输出音量：`GET /api/v1/mac/volume` 的读数，与菜单栏音量滑块同一个数。 */
internal data class DashVolume(
    val volume: Int,
    val muted: Boolean,
)

private fun parseVolume(root: JSONObject): DashVolume = DashVolume(
    volume = root.optInt("volume", 0).coerceIn(0, 100),
    muted = root.optBoolean("muted", false),
)

/** `GET /api/v1/mac/processes`：closable=false 的系统/守护进程不列，不到 1% 的不列，按合计降序。 */
private fun parseProcesses(root: JSONObject): List<DashProc> {
    val arr = root.optJSONArray("processes") ?: return emptyList()
    val out = ArrayList<DashProc>(arr.length())
    for (i in 0 until arr.length()) {
        val p = arr.optJSONObject(i) ?: continue
        if (!p.optBoolean("closable", false)) continue
        val cpu = p.optDouble("cpuPercent", 0.0)
        val memory = p.optDouble("memoryPercent", 0.0)
        if (cpu + memory < 1.0) continue
        out.add(
            DashProc(
                name = p.optString("name").ifBlank { "未知进程" },
                pid = p.optInt("pid"),
                cpu = cpu,
                memory = memory,
            ),
        )
    }
    return out.sortedByDescending { it.cpu + it.memory }
}

// ---- 页面 -----------------------------------------------------------------

@Composable
internal fun DashboardScreen(
    onOpenSettings: () -> Unit,
    onOpenHub: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenMemory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var snapshot by remember { mutableStateOf<DashSnapshot?>(null) }
    var runtimes by remember { mutableStateOf<List<DashRuntime>?>(null) }
    var files by remember { mutableStateOf<DashFiles?>(null) }
    var memory by remember { mutableStateOf<DashMemory?>(null) }
    // 中枢（功能模块）的篇数：与中枢页同一份 `/api/v1/api-docs` 解析，卡上只报个数
    var hubModules by remember { mutableStateOf<Int?>(null) }
    // 卡片顺序：长按任意卡进编辑态拖动换位，抬手存本地（"dashboard" 偏好里的 card_order），
    // 下次起壳照存的来；新加的卡自动接在末尾（2026-11-25 用户定）。
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("dashboard", Context.MODE_PRIVATE) }
    var slots by remember { mutableStateOf(cardSlots(prefs.getString("card_order", null))) }
    var editing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var autoBusy by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var envBusy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var checkingAll by remember { mutableStateOf(false) }
    // Mac 进程页：打开时才去取（与方寸原来的 Mac 进程页同一接口、同一过滤口径）。
    var procs by remember { mutableStateOf<List<DashProc>?>(null) }
    var procsError by remember { mutableStateOf<String?>(null) }
    var procsLoading by remember { mutableStateOf(false) }
    var closingProc by remember { mutableStateOf<DashProc?>(null) }
    // 系统音量：点进 Mac 卡后页顶部的滑条，拖动只改显示、松手才提交（与字号滑条同一条口径）。
    var volume by remember { mutableStateOf<DashVolume?>(null) }
    var volumeDraft by remember { mutableStateOf<Float?>(null) }
    var volumeBusy by remember { mutableStateOf(false) }
    // 首页三张卡各自进一层子页面：Mac 进程、服务、环境。
    var macOpen by rememberSaveable { mutableStateOf(false) }
    var servicesOpen by rememberSaveable { mutableStateOf(false) }
    var envOpen by rememberSaveable { mutableStateOf(false) }
    // 从服务页点进去的两层：服务日志（按服务看实时流）与隧道流量明细。
    // 都压在服务页这一层上面，返回先回服务页。
    var logService by remember { mutableStateOf<DashService?>(null) }
    var tunnelOpen by rememberSaveable { mutableStateOf(false) }
    val checks = remember { mutableStateMapOf<String, CheckInfo>() }
    val notice = rememberFathomNotice()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    // 订阅设备版本：控制设备卡片切换 Mac/Windows 后整套读数、卡片显隐都要跟着换。
    val deviceRevision = GuardChannel.revision
    val windowsDevice = isWindowsDevice(context)

    suspend fun load() {
        runCatchingCancellable { parseSnapshot(DocsApi.json("/api/v1/snapshot")) }
            .onSuccess { snapshot = it; error = null }
            .onFailure { error = it.message ?: "读取失败" }
        runCatchingCancellable { parseRuntimes(DocsApi.json("/api/v1/units?kind=runtime")) }
            .onSuccess { runtimes = it }
            .onFailure {
                runtimes = runtimes ?: emptyList()
                notice.show("环境清单读取失败：${it.message ?: "无响应"}", isError = true)
            }
        // 两张入口卡的数字：临时区（条数 + 总占用）与记忆（篇数 + 最近一篇）。
        // 读不到就保持上一次的数，卡上写「--」，不拿 0 冒充。
        runCatchingCancellable { parseFiles(DocsApi.files("/api/v1/files?path=~/Project")) }
            .onSuccess { files = it }
        runCatchingCancellable { parseMemoryCard(DocsApi.memoryIndex()) }
            .onSuccess { memory = it }
        // 中枢卡只报功能模块个数：与中枢页同一份解析，模块清单变了这里跟着变。
        // Windows 精简版不提供接口文档接口，中枢卡本身也不显示，不再发这次请求。
        if (isWindowsDevice(context)) {
            hubModules = null
        } else {
            runCatchingCancellable { parseApiDocs(DocsApi.json("/api/v1/api-docs")) }
                .onSuccess { hubModules = it.size }
        }
    }

    suspend fun loadProcs() {
        procsLoading = true
        runCatchingCancellable { parseProcesses(DocsApi.json("/api/v1/mac/processes")) }
            .onSuccess { procs = it; procsError = null }
            .onFailure { procsError = it.message ?: "读取失败" }
        procsLoading = false
    }

    suspend fun loadVolume() {
        runCatchingCancellable { parseVolume(DocsApi.json("/api/v1/mac/volume")) }
            .onSuccess { volume = it; volumeDraft = null }
    }

    fun commitVolume(level: Float) {
        if (volumeBusy) return
        volumeBusy = true
        scope.launch {
            val want = level.roundToInt().coerceIn(0, 100)
            // 拖一下就是想听到声音（与系统音量滑块同一手感）：静音状态下顺手解静音
            val body = JSONObject().put("volume", want)
            if (volume?.muted == true) body.put("muted", false)
            val ok = runCatchingCancellable {
                parseVolume(DocsApi.post("/api/v1/mac/volume", body))
            }.onSuccess { volume = it }.isSuccess
            volumeBusy = false
            volumeDraft = null
            if (!ok) notice.show("音量设置失败：守护没确认", isError = true)
        }
    }

    LaunchedEffect(deviceRevision) {
        // 切设备后上一台的读数全部作废，重新按新设备拉。
        snapshot = null
        runtimes = null
        files = null
        memory = null
        hubModules = null
        procs = null
        procsError = null
        volume = null
        volumeDraft = null
        checks.clear()
        load()
        if (!isWindowsDevice(context)) loadVolume()
    }
    LaunchedEffect(macOpen) {
        // 每次进 Mac 进程页都取一份新读数：进程占用与音量都是即时量，不该拿上次的
        if (macOpen && !isWindowsDevice(context)) {
            loadProcs()
            loadVolume()
        }
    }

    fun setAutoRelaunch(want: Boolean) {
        if (autoBusy) return
        autoBusy = true
        scope.launch {
            val ok = runCatchingCancellable {
                DocsApi.post("/api/v1/settings", JSONObject().put("autoRelaunch", want))
            }.isSuccess
            autoBusy = false
            if (ok) load() else notice.show("切换自动重启失败：无响应", isError = true)
        }
    }

    fun toggleService(service: DashService, want: Boolean) {
        if (service.id in busy) return
        busy = busy + service.id
        scope.launch {
            val path = if (service.taskId.isNotBlank()) {
                "/api/v1/units/${service.taskId}/actions/${if (want) "enable" else "disable"}"
            } else {
                "/api/v1/units/${service.id}/actions/${if (want) "start" else "stop"}"
            }
            val ok = runCatchingCancellable { DocsApi.post(path) }.isSuccess
            busy = busy - service.id
            if (ok) load() else notice.show("${service.name} 操作失败：后端未确认状态", isError = true)
        }
    }

    suspend fun checkOne(runtime: DashRuntime) {
        if (runtime.missing) return
        runCatchingCancellable { DocsApi.post("/api/v1/units/${runtime.id}/actions/check", timeoutMs = 30_000) }
            .onSuccess { out ->
                checks[runtime.id] = CheckInfo(
                    latest = out.optString("latest").takeIf { it.isNotBlank() && it != "null" },
                    updateAvailable = out.optBoolean("updateAvailable"),
                    note = out.optString("note").takeIf { it.isNotBlank() && it != "null" },
                )
            }
            .onFailure { notice.show("${runtime.label} 检查失败：${it.message ?: "无响应"}", isError = true) }
    }

    fun installRuntime(runtime: DashRuntime) {
        if (runtime.id in envBusy) return
        envBusy = envBusy + runtime.id
        scope.launch {
            val result = runCatchingCancellable {
                DocsApi.post("/api/v1/units/${runtime.id}/actions/update", timeoutMs = 20 * 60 * 1000)
            }
            envBusy = envBusy - runtime.id
            result.onSuccess {
                checks.remove(runtime.id)
                load()
                notice.show("${runtime.label} 已安装")
            }.onFailure {
                notice.show("${runtime.label} 下载失败：${it.message ?: "无响应"}", isError = true)
            }
        }
    }

    fun checkAll() {
        if (checkingAll) return
        val targets = runtimes.orEmpty().filter { !it.missing }
        if (targets.isEmpty()) return
        checkingAll = true
        scope.launch {
            try {
                targets.map { runtime -> async { checkOne(runtime) } }.awaitAll()
            } finally {
                checkingAll = false
            }
        }
    }

    val services = snapshot?.services.orEmpty()
    val hiddenCards = if (windowsDevice) WindowsHiddenCards else emptySet()
    val visibleSlots = slots.filterNot { it.id in hiddenCards }

    // 从服务页点进去的两层：先隧道明细、再服务日志；两层都叠在服务页上，
    // 返回先回服务页，走同一套页面转场（按住能看纸卡预览）。退场期间日志页的 service 不能清空，留一份。
    var keptLog by remember { mutableStateOf<DashService?>(null) }
    LaunchedEffect(logService) { if (logService != null) keptLog = logService }
    val logTarget = logService

    Box(modifier.fillMaxSize()) {
        // 下拉刷新包住整页（含页头）：指示器从 App 最上方滑出，不从卡片区顶部冒出来。
        // 状态栏由这一层让开，里面的 DocsPageColumn 不再让（2026-12-04 用户定）
        FathomPullRefresh(
            refreshing = refreshing,
            onRefresh = {
                refreshing = true
                scope.launch {
                    try {
                        load()
                    } finally {
                        refreshing = false
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            val inheritedBackdrop = LocalFathomBackdrop.current
            val ownBackdrop = rememberFathomBackdrop()
            val backdrop = inheritedBackdrop ?: ownBackdrop
            val density = LocalDensity.current
            val statusBarInset = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .padding(horizontal = FathomSpace.pageEdge),
                ) {
                    // 平板铺三列、手机单列（2026-12-05 用户定）：按最小宽度判，横竖屏都稳定三列
                    val wide = LocalConfiguration.current.smallestScreenWidthDp.dp >= FathomBreakpoint.tablet
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            // 状态栏内不画内容：录区伸进状态栏会被窗口边界钳住，滚动时最上方跳色
                            .padding(top = statusBarInset)
                            .fathomOverflowFade(listState)
                            .fathomBackdropSource(backdrop),
                        contentPadding = PaddingValues(
                            top = FathomSpace.sm,
                            bottom = FathomSpace.huge,
                        ),
                    ) {
                    if (editing) {
                        item(key = "hint") {
                            Text(
                                text = "拖动卡片调整顺序，点一下退出",
                                style = MaterialTheme.typography.labelSmall,
                                color = FathomColors.MutedDim,
                                modifier = Modifier.padding(
                                    start = FathomSpace.xs,
                                    end = FathomSpace.xs,
                                    top = FathomSpace.xs,
                                    bottom = FathomSpace.xxs,
                                ),
                            )
                        }
                    }
                    // 各卡同在一个可拖拽宫格里：长按进编辑态，拖动换位，顺序存本地
                    item(key = "cards") {
                        FathomReorderGrid(
                            slots = slotsFor(visibleSlots, wide),
                            editing = editing,
                            onEditingChange = { editing = it },
                            onSlotsChange = { next ->
                                // 隐藏的卡片保留原槽位参与落盘，Windows 上拖动不会把 Mac 专属卡从顺序里删掉。
                                val merged = if (hiddenCards.isEmpty()) next else {
                                    val itNext = next.iterator()
                                    val out = ArrayList<FathomGridSlot>()
                                    for (old in slots) {
                                        if (old.id in hiddenCards) out.add(old)
                                        else if (itNext.hasNext()) out.add(itNext.next())
                                    }
                                    while (itNext.hasNext()) out.add(itNext.next())
                                    out
                                }
                                // 列号一起存：平板三列的位置下次起壳要照旧；
                                // 手机上拖动只改先后，不动记着的列号（否则换回平板全挤到第一列）
                                val saved = merged.map { slot ->
                                    if (wide) slot
                                    else slot.copy(
                                        column = slots.firstOrNull { it.id == slot.id }?.column ?: 0,
                                    )
                                }
                                slots = saved
                                prefs.edit()
                                    .putString("card_order", saved.joinToString(",") { "${it.id}@${it.column}" })
                                    .apply()
                            },
                            columns = if (wide) 3 else 1,
                            modifier = Modifier.fillMaxWidth(),
                        ) { id ->
                            when (id) {
                                "device" -> DashDeviceCard(enabled = !editing)
                                "mac" -> MacCard(
                                    snapshot = snapshot,
                                    error = error,
                                    onOpen = { if (!editing) macOpen = true },
                                )
                                "services" -> ServiceCard(
                                    snapshot = snapshot,
                                    error = error,
                                    onClick = if (editing) null else { { servicesOpen = true } },
                                )
                                "env" -> EnvCard(
                                    runtimes = runtimes,
                                    onClick = if (editing) null else { { envOpen = true } },
                                )
                                "hub" -> DashStatCard(
                                    icon = R.drawable.ic_layout_grid,
                                    title = "中枢",
                                    value = hubModules?.toString() ?: "--",
                                    note = if (hubModules == null) "功能模块读取中…" else "个功能模块",
                                    onClick = if (editing) null else onOpenHub,
                                )
                                "library" -> DashStatCard(
                                    icon = R.drawable.ic_tool_package,
                                    title = "组件库",
                                    value = FathomCatalog.entries.size.toString(),
                                    note = "个组件",
                                    onClick = if (editing) null else onOpenLibrary,
                                )
                                "files" -> DashStatCard(
                                    icon = R.drawable.ic_file_dir,
                                    title = "文件",
                                    value = files?.count?.toString() ?: "--",
                                    note = files?.let { "个 · 共 ${sizeLabel(it.sizeBytes)}" }
                                        ?: "AI 目录读取中…",
                                    onClick = if (editing) null else onOpenFiles,
                                )
                                "memory" -> DashStatCard(
                                    icon = R.drawable.ic_memory,
                                    title = "记忆",
                                    value = memory?.count?.toString() ?: "--",
                                    note = memory?.latest?.takeIf { it.isNotBlank() }
                                        ?.let { "条 · 最近《$it》" }
                                        ?: "记忆读取中…",
                                    onClick = if (editing) null else onOpenMemory,
                                )
                                // 设置从右上角齿轮挪成最后一张卡（2026-12-05 用户定）：地址 / 主题 / 字号都在里面
                                "settings" -> DashStatCard(
                                    icon = R.drawable.ic_settings,
                                    title = "设置",
                                    value = null,
                                    note = null,
                                    onClick = if (editing) null else onOpenSettings,
                                )
                            }
                        }
                    }
                    }
                }
                // 页面标题、齿轮与编辑态「完成」都撤了（2026-12-05 / 2026-12-23 用户定）：
                // 拖动松手即自动确认并退出编辑态，不再需要顶栏确认按钮。
            }
        }

        FathomPageLayer(
            visible = macOpen,
            predictiveBack = if (macOpen) ({ macOpen = false }) else null,
        ) {
            MacPage(
                procs = procs,
                error = procsError,
                loading = procsLoading,
                onRefresh = { scope.launch { loadProcs(); loadVolume() } },
                onClose = { closingProc = it },
                volume = volume,
                volumeDraft = volumeDraft,
                volumeBusy = volumeBusy,
                onVolumeChange = { volumeDraft = it },
                onVolumeCommit = ::commitVolume,
                onBack = { macOpen = false },
            )
        }

        FathomPageLayer(
            visible = servicesOpen,
            predictiveBack = if (servicesOpen) ({ servicesOpen = false }) else null,
        ) {
            ServicesPage(
                snapshot = snapshot,
                autoBusy = autoBusy,
                busy = busy,
                onToggleAuto = ::setAutoRelaunch,
                onToggle = ::toggleService,
                onTunnel = { tunnelOpen = true },
                onLogs = { service -> logService = service },
                windows = windowsDevice,
                onBack = { servicesOpen = false },
            )
        }

        FathomPageLayer(
            visible = envOpen,
            predictiveBack = if (envOpen) ({ envOpen = false }) else null,
        ) {
            EnvPage(
                runtimes = runtimes,
                checks = checks,
                checkingAll = checkingAll,
                busy = envBusy,
                onCheckAll = ::checkAll,
                onInstall = ::installRuntime,
                onBack = { envOpen = false },
            )
        }

        FathomPageLayer(
            visible = tunnelOpen,
            predictiveBack = if (tunnelOpen) ({ tunnelOpen = false }) else null,
        ) {
            TunnelScreen(onBack = { tunnelOpen = false }, modifier = Modifier)
        }

        FathomPageLayer(
            visible = logTarget != null,
            predictiveBack = if (logTarget != null) ({ logService = null }) else null,
        ) {
            keptLog?.let { log ->
                LogsScreen(
                    serviceId = log.id,
                    serviceName = log.name,
                    port = log.port,
                    running = log.running,
                    onBack = { logService = null },
                    modifier = Modifier,
                )
            }
        }

        // 提示条压在所有子页面之上，子页面里操作失败也能看见
        FathomNoticeHost(
            state = notice,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    // 关进程先问一句（与方寸原来的 Mac 进程页同一句话、同一个确认按钮）
    val target = closingProc
    if (target != null) {
        FathomDialog(
            onDismiss = { closingProc = null },
            title = "关闭这个进程？",
            message = "关闭「${target.name}」可能导致未保存内容丢失。",
            confirm = FathomDialogAction("确认关闭", tone = FathomButtonTone.Danger) {
                closingProc = null
                scope.launch {
                    runCatchingCancellable {
                        DocsApi.post(
                            "/api/v1/mac/processes/close",
                            JSONObject().put("pid", target.pid),
                        )
                    }
                    loadProcs()
                }
            },
            cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent) {
                closingProc = null
            },
        )
    }
}

/**
 * 服务卡：只报正常/总数与一句说明，清单点开进服务子页面（2026-11-25 用户定：与环境拆成两张卡）。
 */
/**
 * 控制设备卡：切换控制台当前读写的守机（Mac / Windows）。
 * 另一台离线时置灰点不动；切换后 index 触发整套数据按新设备重拉，Windows 上自动隐藏 Mac 专属卡片。
 */
@Composable
private fun DashDeviceCard(enabled: Boolean) {
    val context = LocalContext.current
    GuardChannel.revision
    val devices = GuardChannel.devices(context).filter { it.platform == "darwin" || it.platform == "windows" }
    if (devices.isEmpty()) return
    val activeId = GuardChannel.activeDevice(context).id
    var online by remember { mutableStateOf(mapOf(activeId to true)) }
    LaunchedEffect(GuardChannel.revision) {
        while (true) {
            val latest = withContext(Dispatchers.IO) {
                coroutineScope {
                    devices.map { device -> async { device.id to GuardChannel.probe(context, device) } }.awaitAll().toMap()
                }
            }
            online = online + latest
            delay(15_000)
        }
    }
    FathomCard {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.lg),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        ) {
            Text(
                text = "控制设备",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.FgSoft,
            )
            FathomSegmented(
                items = devices,
                selected = devices.firstOrNull { it.id == activeId } ?: devices.first(),
                label = { if (it.platform == "windows") "Windows" else "Mac" },
                enabled = { enabled && online[it.id] == true },
                onSelect = { device ->
                    if (online[device.id] == true && device.id != GuardChannel.activeDevice(context).id) {
                        GuardChannel.selectDevice(context, device.id)
                    }
                },
                track = FathomColors.CardInner,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ServiceCard(snapshot: DashSnapshot?, error: String?, onClick: (() -> Unit)?) {
    val services = snapshot?.services.orEmpty()
    val normal = services.count { it.running }
    val abnormal = services.size - normal
    DashStatCard(
        icon = R.drawable.ic_server,
        title = "服务",
        value = if (snapshot == null) "--" else "$normal/${services.size}",
        valueColor = if (abnormal > 0) FathomColors.Amber else FathomColors.White,
        note = when {
            snapshot == null -> if (error != null) "读取失败" else "读取中…"
            services.isEmpty() -> "暂无服务"
            abnormal > 0 -> "正常 $normal · 异常 $abnormal"
            else -> "全部正常"
        },
        onClick = onClick,
    )
}

/**
 * 环境卡：只报运行时个数，清单点开进环境子页面（2026-11-25 用户定：与服务拆成两张卡）。
 */
@Composable
private fun EnvCard(runtimes: List<DashRuntime>?, onClick: (() -> Unit)?) {
    DashStatCard(
        icon = R.drawable.ic_tool_package,
        title = "环境",
        value = runtimes?.size?.toString() ?: "--",
        note = "个运行时",
        onClick = onClick,
    )
}

/**
 * 仪表盘上的入口卡（服务 / 环境 / 中枢 / 组件库 / 文件 / 记忆）唯一版式：
 * 第一排图标＋名字（同一行对齐，箭头在最右），第二排整行「大数字＋说明」；整卡可点（编辑态不给点）。
 */
@Composable
private fun DashStatCard(
    icon: Int,
    title: String,
    value: String?,
    note: String?,
    onClick: (() -> Unit)?,
    valueColor: Color = FathomColors.White,
) {
    FathomCard(onClick = onClick) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.lg),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    colorFilter = ColorFilter.tint(FathomColors.FgSoft),
                )
                Spacer(Modifier.width(FathomSpace.sm))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.FgSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onClick != null) {
                    Image(
                        painter = painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        colorFilter = ColorFilter.tint(FathomColors.MutedDim),
                    )
                }
            }
            if (value != null || note != null) {
                Row(
                    Modifier.padding(top = FathomSpace.sm),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    if (value != null) {
                        AnimatedNumber(
                            value = value,
                            style = MaterialTheme.typography.headlineSmall,
                            color = valueColor,
                        )
                    }
                    if (note != null) {
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.MutedDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(
                                    start = if (value != null) 6.dp else 0.dp,
                                    bottom = if (value != null) 3.dp else 0.dp,
                                )
                                .weight(1f, fill = false),
                        )
                    }
                }
            }
        }
    }
}

/** 服务页：自动拉起开关在顶栏右上角，下面逐条服务；托管关掉时行尾给单独启停。 */
@Composable
private fun ServicesPage(
    snapshot: DashSnapshot?,
    autoBusy: Boolean,
    busy: Set<String>,
    onToggleAuto: (Boolean) -> Unit,
    onToggle: (DashService, Boolean) -> Unit,
    onTunnel: () -> Unit,
    onLogs: (DashService) -> Unit,
    windows: Boolean = false,
    onBack: () -> Unit,
) {
    val services = snapshot?.services.orEmpty()
    val auto = snapshot?.autoRelaunch
    FathomSubPage(
        title = "服务",
        onBack = onBack,
        actions = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "自动拉起",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.Muted,
                )
                Spacer(Modifier.width(FathomSpace.sm))
                FathomToggleSwitch(
                    checked = auto == true,
                    onCheckedChange = if (auto == null) null else onToggleAuto,
                    enabled = !autoBusy && auto != null,
                )
            }
        },
    ) { topInset ->
        FathomSubPageList(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                top = topInset + FathomSpace.sm,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxxl,
            ),
        ) {
            items(services, key = { it.id }) { service ->
                ServiceRow(
                    service = service,
                    autoRelaunch = auto,
                    busy = service.id in busy,
                    onToggle = { want -> onToggle(service, want) },
                    // 隧道点开看流量明细，其余服务（有端口）点开看日志：
                    // 原来是服务详情页里的两个按钮，服务页删掉后从这一行接着进（2026-11-25 用户定）。
                    onOpen = when {
                        // 精简版（Windows）不提供隧道明细与日志页接口，服务行只保留启停与状态。
                        windows -> null
                        service.id == "tunnel" -> onTunnel
                        service.hasLogs && service.port > 0 -> { { onLogs(service) } }
                        else -> null
                    },
                )
            }
        }
    }
}

/** 环境页：检查更新在顶栏右上角，下面逐条运行时。 */
@Composable
private fun EnvPage(
    runtimes: List<DashRuntime>?,
    checks: Map<String, CheckInfo>,
    checkingAll: Boolean,
    busy: Set<String>,
    onCheckAll: () -> Unit,
    onInstall: (DashRuntime) -> Unit,
    onBack: () -> Unit,
) {
    var detail by remember { mutableStateOf<DashRuntime?>(null) }
    FathomSubPage(
        title = "环境",
        onBack = onBack,
        actions = {
            FathomButton(
                text = if (checkingAll) "检查中…" else "检查更新",
                onClick = onCheckAll,
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Ghost,
                enabled = !checkingAll && runtimes.orEmpty().any { !it.missing },
            )
        },
    ) { topInset ->
        FathomSubPageList(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                top = topInset + FathomSpace.sm,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxxl,
            ),
        ) {
            items(runtimes.orEmpty(), key = { it.id }) { runtime ->
                RuntimeRow(
                    runtime = runtime,
                    check = checks[runtime.id],
                    busy = runtime.id in busy,
                    onInstall = { onInstall(runtime) },
                    onClick = { detail = runtime },
                )
            }
        }
    }
    detail?.let { runtime ->
        RuntimeDetailDialog(runtime = runtime, onDismiss = { detail = null })
    }
}

/** 环境详情弹窗：一句话用途 + 最近的更新日志。 */
@Composable
private fun RuntimeDetailDialog(runtime: DashRuntime, onDismiss: () -> Unit) {
    FathomDialog(
        onDismiss = onDismiss,
        title = runtime.label,
        message = runtime.description.takeIf { it.isNotBlank() },
        confirm = FathomDialogAction("知道了") { onDismiss() },
        content = {
            Column(
                Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
            ) {
                Text(
                    text = "最近更新",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                )
                if (runtime.changelog.isEmpty()) {
                    Text(
                        text = "暂无更新日志",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.MutedDim,
                    )
                } else {
                    runtime.changelog.forEach { log ->
                        Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = log.version,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = FathomColors.White,
                                )
                                if (log.date.isNotBlank()) {
                                    Spacer(Modifier.width(FathomSpace.sm))
                                    Text(
                                        text = log.date,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = FathomColors.MutedDim,
                                    )
                                }
                            }
                            Text(
                                text = log.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = FathomColors.FgSoft,
                            )
                        }
                    }
                }
            }
        },
    )
}

/**
 * Mac 进程页：进程级清单（一个 PID 一条），点「关闭」先确认再发关闭请求。
 *
 * 与方寸原来的 Mac 进程页同一口径：`closable=false` 的系统/守护进程不列，
 * CPU+内存合计不到 1% 的不列，按合计降序。
 */
@Composable
private fun MacPage(
    procs: List<DashProc>?,
    error: String?,
    loading: Boolean,
    onRefresh: () -> Unit,
    onClose: (DashProc) -> Unit,
    volume: DashVolume?,
    volumeDraft: Float?,
    volumeBusy: Boolean,
    onVolumeChange: (Float) -> Unit,
    onVolumeCommit: (Float) -> Unit,
    onBack: () -> Unit,
) {
    FathomSubPage(
        title = "Mac 进程",
        onBack = onBack,
        actions = {
            FathomButton(
                text = if (loading) "刷新中…" else "刷新",
                onClick = onRefresh,
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Ghost,
                enabled = !loading,
            )
        },
    ) { topInset ->
        FathomSubPageList(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                top = topInset + FathomSpace.sm,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxxl,
            ),
        ) {
            // 音量在第一项（2026-11-28 用户定）：点进 Mac 卡就能调，卡面只报指标
            item(key = "volume") {
                VolumeRow(
                    volume = volume,
                    draft = volumeDraft,
                    busy = volumeBusy,
                    onChange = onVolumeChange,
                    onCommit = onVolumeCommit,
                )
            }
            when {
                error != null -> item(key = "error") {
                    Text(
                        text = "读取失败：$error",
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Amber,
                        modifier = Modifier.padding(vertical = FathomSpace.md),
                    )
                }
                procs == null -> item(key = "loading") {
                    Text(
                        text = "正在读取 Mac 进程…",
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                        modifier = Modifier.padding(vertical = FathomSpace.md),
                    )
                }
            }
            val list = procs.orEmpty()
            items(list, key = { it.pid }) { proc ->
                FathomListCard(
                    title = proc.name,
                    subtitle = "pid ${proc.pid}",
                    subtitleColor = FathomColors.MutedDim,
                    trailing = {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "CPU ${proc.cpu.toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = FathomColors.Accent,
                            )
                            Text(
                                text = "内存 ${proc.memory.toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = FathomColors.Muted,
                            )
                        }
                        Spacer(Modifier.width(FathomSpace.md))
                        FathomButton(
                            text = "关闭",
                            onClick = { onClose(proc) },
                            size = FathomButtonSize.Small,
                            tone = FathomButtonTone.Danger,
                        )
                    },
                )
            }
            if (procs != null && list.isEmpty() && error == null) {
                item(key = "empty") {
                    Text(
                        text = "没有占用超过 1% 的进程",
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                        modifier = Modifier.padding(vertical = FathomSpace.md),
                    )
                }
            }
        }
    }
}

/**
 * 音量一行（Mac 指标卡的第一行）：标题 + 当前百分比 + 一条滑条，控制的是 Mac 当前输出音量。
 *
 * 拖的时候只动预览（百分比与轨道跟着走），松手才提交（2026-11-28 用户定：卡片最上方）。
 * 读不到读数时滑条置灰、写「--」，不拿 0 冒充（Windows 守护同理）。
 */
@Composable
private fun VolumeRow(
    volume: DashVolume?,
    draft: Float?,
    busy: Boolean,
    onChange: (Float) -> Unit,
    onCommit: (Float) -> Unit,
) {
    val actual = (volume?.volume ?: 0).toFloat()
    val shown = draft ?: actual
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.sm),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.ic_volume),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                colorFilter = ColorFilter.tint(FathomColors.MutedDim),
            )
            Text(
                text = "音量",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                modifier = Modifier.padding(start = 5.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = when {
                    volume == null -> "--"
                    busy -> "${shown.roundToInt()}% · 设置中"
                    volume.muted -> "${shown.roundToInt()}% · 静音"
                    else -> "${shown.roundToInt()}%"
                },
                style = MaterialTheme.typography.titleSmall,
                color = if (volume?.muted == true) FathomColors.Muted else FathomColors.White,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(FathomSpace.xs))
        FathomSlider(
            value = shown,
            onValueChange = onChange,
            valueRange = 0f..100f,
            steps = 0,
            onValueChangeFinished = { onCommit(shown) },
            enabled = volume != null && !busy,
        )
    }
}


/**
 * Mac 指标卡：CPU / 内存 / 磁盘 / 电量四格铺满（与方寸首页同一排布、同一分档线），最上方是音量。
 *
 * 电量是剩余量、越低越糟，阈值要反过来；其余三项越高越警告。
 * 整卡可点：进 Mac 进程子页面看进程（2026-11-25 用户定），卡面本身只报指标。
 */
@Composable
private fun MacCard(
    snapshot: DashSnapshot?,
    error: String?,
    onOpen: () -> Unit,
) {
    val mac = snapshot?.mac
    val uptime = uptimeText(mac?.uptimeSeconds)
    FathomCard(onClick = onOpen) {
        Column(Modifier.fillMaxWidth().padding(horizontal = FathomSpace.sm).padding(top = FathomSpace.sm)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FathomSpace.xs, vertical = FathomSpace.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = snapshot?.macName ?: "Mac",
                    style = MaterialTheme.typography.titleSmall,
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                if (uptime.isNotBlank()) {
                    Text(
                        text = "已开机 $uptime",
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                    )
                }
                // 卡可点进子页面看进程：给一个小箭头，别让人靠猜
                Image(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = "查看进程",
                    modifier = Modifier.padding(start = FathomSpace.xs).size(14.dp),
                    colorFilter = ColorFilter.tint(FathomColors.MutedDim),
                )
            }
            Spacer(Modifier.height(FathomSpace.xs))
            Row(Modifier.fillMaxWidth()) {
                MetricBox("CPU", R.drawable.ic_cpu, mac?.cpu, Modifier.weight(1f))
                Spacer(Modifier.width(FathomSpace.sm))
                MetricBox("内存", R.drawable.ic_memory, mac?.memory, Modifier.weight(1f))
            }
            Spacer(Modifier.height(FathomSpace.sm))
            Row(Modifier.fillMaxWidth()) {
                MetricBox("磁盘", R.drawable.ic_disk, mac?.disk, Modifier.weight(1f))
                Spacer(Modifier.width(FathomSpace.sm))
                MetricBox(
                    "电量",
                    R.drawable.ic_battery,
                    mac?.battery,
                    Modifier.weight(1f),
                    lowerIsWorse = true,
                )
            }
            when {
                snapshot == null && error == null -> Text(
                    "正在读取设备…",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(horizontal = FathomSpace.xs, vertical = FathomSpace.sm),
                )
                error != null -> Text(
                    "设备读取失败：$error",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(horizontal = FathomSpace.xs, vertical = FathomSpace.sm),
                )
                mac == null -> Text(
                    "守护没回设备指标",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(horizontal = FathomSpace.xs, vertical = FathomSpace.sm),
                )
                else -> Spacer(Modifier.height(FathomSpace.sm))
            }
        }
    }
}

/** 电量这类「越低越糟」的指标：低于 25% 警告、10% 危险（与方寸首页同一条线）。 */
private const val BatteryWarnBelow = 25.0
private const val BatteryDangerBelow = 10.0

@Composable
private fun MetricBox(
    label: String,
    icon: Int,
    value: Double?,
    modifier: Modifier = Modifier,
    lowerIsWorse: Boolean = false,
) {
    val level = fathomLevelOf(
        percent = value,
        warnAt = if (lowerIsWorse) BatteryWarnBelow else FathomWarnAt,
        dangerAt = if (lowerIsWorse) BatteryDangerBelow else FathomDangerAt,
        lowerIsWorse = lowerIsWorse,
    )
    Column(
        modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                colorFilter = ColorFilter.tint(FathomColors.MutedDim),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
                modifier = Modifier.padding(start = 5.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = value?.let { "${it.toInt()}%" } ?: "--",
                style = MaterialTheme.typography.titleSmall,
                color = level.tone,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(FathomSpace.xs))
        FathomBar(((value ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f), level = level)
    }
}

/** 服务行：名字 + 运行状态胶囊，副行是端口与服务进程；托管关掉时右侧给单独启停。 */
@Composable
private fun ServiceRow(
    service: DashService,
    autoRelaunch: Boolean?,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpen: (() -> Unit)? = null,
) {
    FathomListCard(
        title = service.name,
        subtitle = listOfNotNull(
            if (service.port > 0) "端口 ${service.port}" else null,
            processLabel(service.process),
            if (!service.running && !service.healthy) "健康检查未通过" else null,
        ).joinToString(" · ").ifBlank { "—" },
        titleTrailing = {
            FathomChip(
                if (service.running) "运行中" else "已停止",
                tone = if (service.running) FathomChipTone.Green else FathomChipTone.Red,
            )
        },
        onClick = onOpen,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 托管开着时服务由 AI 拉起，行上不给开关；隧道没有独立启停入口（与方寸同口径）
                when {
                    service.id == "tunnel" -> Unit
                    autoRelaunch == false -> FathomToggleSwitch(
                        checked = service.running,
                        onCheckedChange = onToggle,
                        enabled = !busy,
                    )
                    autoRelaunch == null -> Text(
                        "读取中…",
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                    )
                }
                if (onOpen != null) {
                    Spacer(Modifier.width(FathomSpace.sm))
                    Image(
                        painter = painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        colorFilter = ColorFilter.tint(FathomColors.MutedDim),
                    )
                }
            }
        },
    )
}

/** 运行时行：名字 + 状态副行，右侧版本；缺失时右侧改成下载按钮，整行点开详情。 */
@Composable
private fun RuntimeRow(
    runtime: DashRuntime,
    check: CheckInfo?,
    busy: Boolean,
    onInstall: () -> Unit,
    onClick: () -> Unit,
) {
    val hint = runtimeHint(runtime, check)
    FathomListCard(
        title = runtime.label,
        subtitle = hint.first,
        subtitleColor = hint.second,
        onClick = onClick,
        trailing = {
            if (runtime.missing) {
                FathomButton(
                    text = if (busy) "下载中…" else "下载",
                    onClick = onInstall,
                    size = FathomButtonSize.Small,
                    tone = FathomButtonTone.Primary,
                    enabled = !busy,
                )
            } else {
                Text(
                    text = runtime.version,
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

private fun runtimeHint(runtime: DashRuntime, check: CheckInfo?): Pair<String, Color> {
    if (runtime.missing) {
        val target = runtime.targetVersion.takeIf { it.isNotBlank() }
        val text = if (target != null) "目录里还没有这个运行时，可下载 $target" else "目录里还没有这个运行时"
        return text to FathomColors.Amber
    }
    if (check != null) {
        if (check.updateAvailable && check.latest != null) {
            return "可更新到 ${check.latest}" to FathomColors.AccentHi
        }
        if (check.note != null) return check.note to FathomColors.Amber
        if (check.latest != null) return "已是最新 ${check.latest}" to FathomColors.Green
        return "上游没有返回可用版本" to FathomColors.Amber
    }
    return (if (runtime.channel == "pinned") "锁定通道：${runtime.provider}" else runtime.provider) to
        FathomColors.MutedDim
}

/** 服务进程 → 语言名（副行说清用什么写的，不塞巡检说明）。 */
private fun processLabel(process: String): String = when (process.lowercase()) {
    "python3", "python", "guard" -> "Python3"
    "node", "nodejs" -> "Node"
    "frpc" -> "Go"
    "opencode" -> "TypeScript"
    "" -> ""
    else -> process
}

/** 开机时长：天 + 小时，不足一小时给分钟。 */
private fun uptimeText(seconds: Double?): String {
    if (seconds == null || seconds <= 0) return ""
    val total = seconds.toLong()
    val days = total / 86_400
    val hours = (total % 86_400) / 3_600
    return when {
        days > 0 -> "$days 天 $hours 小时"
        hours > 0 -> "$hours 小时"
        else -> "${(total / 60).coerceAtLeast(1)} 分钟"
    }
}
