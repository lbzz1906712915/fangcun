package com.lbzz.servicemanager.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.GuardTool
import com.lbzz.servicemanager.ui.data.parseTools
import com.lbzz.servicemanager.ui.feature.audio.ScriptAudioScreen
import com.lbzz.servicemanager.ui.feature.files.FilesScreen
import com.lbzz.servicemanager.ui.feature.logs.LogsScreen
import com.lbzz.servicemanager.ui.feature.mac.MacProcessesScreen
import com.lbzz.servicemanager.ui.feature.pomodoro.PomodoroScreen
import com.lbzz.servicemanager.ui.feature.quota.BalanceScreen
import com.lbzz.servicemanager.ui.feature.quota.ModelsScreen
import com.lbzz.servicemanager.ui.feature.reader.ReaderScreen
import com.lbzz.servicemanager.ui.feature.schedule.ScheduleScreen
import com.lbzz.servicemanager.ui.feature.services.ServicesScreen
import com.lbzz.servicemanager.ui.feature.settings.EnvScreen
import com.lbzz.servicemanager.ui.feature.settings.SettingsScreen
import com.lbzz.servicemanager.ui.feature.tools.ToolFormScreen
import com.lbzz.servicemanager.ui.feature.tunnel.TunnelScreen

/**
 * 子页面路由表（Compose 侧唯一一份）。
 *
 * 契约：子页面浮在「聊天 / 首页」两页之上，一般返回一层层退；
 * 预览类页面（阅读页）例外——同类只留一层，返回直接回工具主页，见 [GuardNavState.push]。
 * 页面按 id 寻址，id 与 `/api/v1/tools` 的工具 id 对齐；新增页面只需 [GuardScreenHost]
 * 加一行分支，App 其余部分不认识具体页面。
 */
data class Route(
    val id: String,
    val title: String = id,
    /** 页面参数（如某服务的日志页要服务 id/端口/是否在跑），不进标题、不参与相等判断以外的逻辑。 */
    val extra: String = "",
    /**
     * 这次打开是「从别的 App 点链接进来」的（系统默认浏览器的口径）。
     *
     * 只有浏览页认这个位：它决定返回是回方寸自己的界面，还是直接退回去链接的那个 App。
     * 别处留默认 false，页面不用关心自己是怎么进来的。
     */
    val external: Boolean = false,
)

/** 阅读页路由前缀：`reader:<绝对路径>`。 */
const val ReaderRoutePrefix = "reader:"

/** 子页面栈：只存路由，渲染由 [GuardScreenHost] 决定；不缓存页面实例（Compose 自己会记住状态）。 */
class GuardNavState {
    var stack by mutableStateOf<List<Route>>(emptyList())
        private set

    val top: Route? get() = stack.lastOrNull()

    fun push(route: Route) {
        if (stack.lastOrNull() == route) return
        // 预览页只留一层（2026-11-18 用户定）：在一份文档里点开另一份，直接顶掉旧页。
        // 叠起来既要点好几次返回，旧的 WebView/播放器/PDF 也白占内存。
        val replacingPreview = route.id.startsWith(ReaderRoutePrefix) &&
            stack.lastOrNull()?.id?.startsWith(ReaderRoutePrefix) == true
        stack = if (replacingPreview) stack.dropLast(1) + route else stack + route
    }

    /** 返回一层；栈已空返回 false（交给系统退出）。 */
    fun pop(): Boolean {
        if (stack.isEmpty()) return false
        stack = stack.dropLast(1)
        return true
    }

    /** 一次退到底（"回聊天页"这类跨页动作）：栈清空，pager 回第 1 页由调用方自己滑。 */
    fun clearAll() {
        stack = emptyList()
    }
}

val LocalGuardNav = staticCompositionLocalOf<GuardNavState> {
    error("GuardNavState 未提供：子页面必须挂在 GuardApp 里")
}

/**
 * 子页面容器：挂在首页那一侧（pager 第 2 页里面），随整页一起滑进滑出，
 * 不再盖住聊天页。进栈从右侧滑入，出栈向右滑出（与旧外壳 260~300ms 的观感一致）。
 *
 * 这样两块页面互不清场（2026-11-15 用户定）：滑到聊天页时子页面留在组合里，
 * 滑回首页还是原来那一页、原来的滚动位置；回聊天页不需要清栈。
 */
@Composable
fun GuardNavHost(nav: GuardNavState, modifier: Modifier = Modifier) {
    // 退场动画期间栈已经空了，但那一页还得继续滑出去：记住最后一个非空路由，
    // visible=false 时用旧路由渲染，动画放完才随组合一起消失。
    var kept by remember { mutableStateOf<Route?>(null) }
    val top = nav.top
    LaunchedEffect(top) { if (top != null) kept = top }
    val route = top ?: kept
    FathomPageLayer(visible = top != null, modifier = modifier) {
        if (route != null) {
            // 按路由 id 建键：换页就是换一棵子组合树，旧页的 WebView / MediaPlayer / 图片
            // 随组合一起销毁，不会因为"同一个调用点"被复用下来（2026-11-18 用户定）。
            key(route.id) { GuardScreenHost(route, onBack = { nav.pop() }) }
        }
    }
}

/**
 * 路由 → 页面。
 *
 * 全 App 的页面都在这一张表里：清单驱动的工具（宫格/核心坞 push `tool:<id>`）落到 [ToolRoute]，
 * 其余页面按 id 直接对应。查不到的 id 才落占位页，如实说清单里没有这一条——
 * 不假装页面能用，也不假装它"还在迁移"。
 */
@Composable
private fun GuardScreenHost(route: Route, onBack: () -> Unit) {
    val nav = LocalGuardNav.current
    when {
        route.id == "mac_processes" -> MacProcessesScreen(onBack = onBack)
        // ---- 首页卡片与核心坞 ----
        route.id == "files" -> FilesScreen(onBack = onBack)
        route.id == "quota" || route.id == "models" -> ModelsScreen(onBack = onBack)
        route.id == "balance" -> BalanceScreen(onBack = onBack)
        route.id == "schedule" -> ScheduleScreen(onBack = onBack)
        // 服务清单：首页 2×2 汇总卡的「服务」格进来
        route.id == "services" -> ServicesScreen(onBack = onBack)
        route.id == "tunnel" -> TunnelScreen(onBack = onBack)
        route.id == "pomodoro" -> PomodoroScreen(onBack = onBack)
        route.id == "script_audio" -> ScriptAudioScreen(onBack = onBack)
        route.id == "settings" -> SettingsScreen(onBack = onBack)
        // 环境管理（运行时版本/通道/回滚）：工具主页宫格 client=env 进来的页面
        route.id == "env" -> EnvScreen(onBack = onBack)

        // ---- 带参数页面 ----
        // 阅读页不参与嵌套（2026-11-18 用户定）：它是从文件清单点进来的一层，
        // 返回就直接回工具主页，不管之前从哪一路进来；系统返回键同口径，
        // 否则按钮回主页、返回键退一层，两层行为对不上。
        route.id.startsWith(ReaderRoutePrefix) -> {
            BackHandler { nav.clearAll() }
            ReaderScreen(
                path = route.id.removePrefix(ReaderRoutePrefix),
                onBack = { nav.clearAll() },
            )
        }
        route.id.startsWith("logs:") -> LogsRoute(route, onBack)

        // ---- 服务端工具：表单 + 执行结果（参数由 /api/v1/tools 声明） ----
        // 首页宫格/核心坞都是按工具 id 压路由的，这里按 id 回查清单；
        // 查不到才落占位页（清单没登记这条 id）。
        else -> ToolRoute(route, onBack)
    }
}

/**
 * 日志页路由：`logs:<服务id>|<服务名>|<端口>|<是否在跑>`。
 *
 * 参数压在一串里而不是给 [Route] 加四个字段，是因为日志页是全 App 唯一带这么多
 * 运行时参数的页面；拆成字段会让其余十几个页面每次构造都多背四个空值。
 */
@Composable
private fun LogsRoute(route: Route, onBack: () -> Unit) {
    val parts = route.extra.split('|')
    LogsScreen(
        serviceId = parts.getOrElse(0) { "" },
        serviceName = parts.getOrElse(1) { route.title },
        port = parts.getOrElse(2) { "0" }.toIntOrNull() ?: 0,
        running = parts.getOrElse(3) { "false" }.toBoolean(),
        onBack = onBack,
    )
}

/** 工具页路由：先按 id 从清单取回声明（端点 + 参数），再交给表单页；查不到就落占位页。 */
@Composable
private fun ToolRoute(route: Route, onBack: () -> Unit) {
    val id = route.id.removePrefix("tool:")
    var tool by remember(id) { mutableStateOf(GuardToolCache.byId(id)) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var loaded by remember(id) { mutableStateOf(GuardToolCache.byId(id) != null) }

    LaunchedEffect(id) {
        if (tool != null) return@LaunchedEffect
        runCatching { parseTools(GuardApi.json("/api/v1/tools")) }
            .onSuccess { list ->
                GuardToolCache.put(list)
                tool = list.firstOrNull { it.id == id }
                loaded = true
            }
            .onFailure {
                error = it.message ?: "读取工具清单失败"
                loaded = true
            }
    }

    val t = tool
    val endpoint = t?.endpoint
    when {
        // 清单里这一条是 App 页面入口（client 指向路由 id）：交给那页自己画
        t != null && t.client.isNotBlank() && t.client != id ->
            GuardScreenHost(Route(t.client, t.name), onBack)
        t != null && endpoint != null -> ToolFormScreen(
            tool = t,
            endpoint = endpoint,
            params = t.params,
            onBack = onBack,
        )
        error != null -> com.lbzz.servicemanager.ui.components.GuardSubPage(title = route.title, onBack = onBack) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = error.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Red,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = FathomSpace.pageEdge),
                )
            }
        }
        // 清单里根本没有这个 id：如实说明，不给假页面
        loaded -> PendingScreen(route, onBack)
        else -> com.lbzz.servicemanager.ui.components.GuardSubPage(title = route.title, onBack = onBack) {
            LoadingBlock("正在读取工具参数…")
        }
    }
}

/** 进程内工具清单缓存：首页拉过一次，进工具页就不必再拉。 */
private object GuardToolCache {
    @Volatile
    private var tools: List<GuardTool> = emptyList()

    fun put(list: List<GuardTool>) {
        tools = list
    }

    fun byId(id: String): GuardTool? = tools.firstOrNull { it.id == id }
}

@Composable
private fun PendingScreen(route: Route, onBack: () -> Unit) {
    com.lbzz.servicemanager.ui.components.GuardSubPage(
        title = route.title,
        onBack = onBack,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "工具清单里没有「${route.title}」（id=${route.id.removePrefix("tool:")}），页面打不开",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = FathomSpace.pageEdge),
            )
        }
    }
}
