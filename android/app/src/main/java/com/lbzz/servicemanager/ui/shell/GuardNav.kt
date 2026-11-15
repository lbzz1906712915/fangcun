package com.lbzz.servicemanager.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.lbzz.guard.components.GuardColors
import com.lbzz.guard.components.GuardSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.GuardTool
import com.lbzz.servicemanager.ui.data.parseTools
import com.lbzz.servicemanager.ui.feature.audio.ScriptAudioScreen
import com.lbzz.servicemanager.ui.feature.browser.BrowserScreen
import com.lbzz.servicemanager.ui.feature.docs.DocumentsScreen
import com.lbzz.servicemanager.ui.feature.extensions.ExtensionsScreen
import com.lbzz.servicemanager.ui.feature.extensions.H5Screen
import com.lbzz.servicemanager.ui.feature.files.FilesScreen
import com.lbzz.servicemanager.ui.feature.library.ComponentLibraryScreen
import com.lbzz.servicemanager.ui.feature.logs.LogsScreen
import com.lbzz.servicemanager.ui.feature.mac.MacProcessesScreen
import com.lbzz.servicemanager.ui.feature.pomodoro.PomodoroScreen
import com.lbzz.servicemanager.ui.feature.quota.BalanceScreen
import com.lbzz.servicemanager.ui.feature.quota.ModelsScreen
import com.lbzz.servicemanager.ui.feature.reader.ReaderScreen
import com.lbzz.servicemanager.ui.feature.schedule.ScheduleScreen
import com.lbzz.servicemanager.ui.feature.settings.SettingsScreen
import com.lbzz.servicemanager.ui.feature.tools.ToolFormScreen
import com.lbzz.servicemanager.ui.feature.tunnel.TunnelScreen

/**
 * 子页面路由表（Compose 侧唯一一份）。
 *
 * 契约：子页面浮在「聊天 / 首页」两页之上，栈不拆、返回一层层退。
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

/** 子页面栈：只存路由，渲染由 [GuardScreenHost] 决定；不缓存页面实例（Compose 自己会记住状态）。 */
class GuardNavState {
    var stack by mutableStateOf<List<Route>>(emptyList())
        private set

    val top: Route? get() = stack.lastOrNull()

    fun push(route: Route) {
        if (stack.lastOrNull() == route) return
        stack = stack + route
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

/** 子页面容器：整页盖在 pager 上，进栈从右侧滑入，出栈向右滑出（与旧外壳 260~300ms 的观感一致）。 */
@Composable
fun GuardNavHost(nav: GuardNavState, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = nav.stack.isNotEmpty(),
        modifier = modifier.fillMaxSize(),
        enter = slideInHorizontally(animationSpec = tween(280)) { it },
        exit = slideOutHorizontally(animationSpec = tween(240)) { it },
    ) {
        val route = nav.top ?: return@AnimatedVisibility
        Box(Modifier.fillMaxSize().background(GuardColors.Bg)) {
            GuardScreenHost(route, onBack = { nav.pop() })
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
        // 首页核心坞的「文档」按钮带 id=api_docs（清单口径沿用旧名），落到统一文档页：
        // 接口只是第一个板块，其余板块与「组件库」都在这里。纯接口清单只是其中一个板块。
        route.id == "api_docs" || route.id == "documents" -> DocumentsScreen(onBack = onBack)
        route.id.startsWith("api_docs_module:") ->
            DocumentsScreen(onBack = onBack, initialModule = route.id.substringAfter(':'))
        route.id.startsWith("components") ->
            ComponentLibraryScreen(docId = route.id.substringAfter(':', "组件库"), onBack = onBack)

        // ---- 首页卡片与核心坞 ----
        route.id == "files" -> FilesScreen(onBack = onBack)
        route.id == "quota" || route.id == "models" -> ModelsScreen(onBack = onBack)
        route.id == "balance" -> BalanceScreen(onBack = onBack)
        route.id == "schedule" -> ScheduleScreen(onBack = onBack)
        route.id == "browser" -> BrowserScreen(
            onBack = onBack,
            startUrl = route.extra.ifBlank { null },
            // 从别的 App 点链接进来的：返回直接退回原 App，不把人留在书签首页
            external = route.external,
        )
        route.id == "tunnel" -> TunnelScreen(onBack = onBack)
        route.id == "extensions" -> ExtensionsScreen(
            onOpenTool = { _, name, h5 -> nav.push(Route("h5:$h5", name)) },
            onBack = onBack,
        )
        route.id == "pomodoro" -> PomodoroScreen(onBack = onBack)
        route.id == "script_audio" -> ScriptAudioScreen(onBack = onBack)
        route.id == "settings" -> SettingsScreen(onBack = onBack)

        // ---- 带参数页面 ----
        route.id.startsWith("h5:") -> H5Screen(
            toolName = route.title,
            h5Path = route.id.substringAfter("h5:"),
            onBack = onBack,
        )
        route.id.startsWith("reader:") -> ReaderScreen(
            path = route.id.removePrefix("reader:"),
            onBack = onBack,
        )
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
        // 清单里这一条是扩展工具（h5）：宫格点进来直接开 H5 容器，不进表单页
        t != null && t.h5.isNotBlank() -> H5Screen(
            toolName = t.name,
            h5Path = t.h5,
            onBack = onBack,
        )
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
                    color = GuardColors.Red,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = GuardSpace.pageEdge),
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
                color = GuardColors.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = GuardSpace.pageEdge),
            )
        }
    }
}
