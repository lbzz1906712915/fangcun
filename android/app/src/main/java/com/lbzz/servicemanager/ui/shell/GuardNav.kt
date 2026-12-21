package com.lbzz.servicemanager.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import com.lbzz.guard.components.FathomBottomDrawer
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.files.FathomFileScreen
import com.lbzz.servicemanager.ui.components.LocalGuardSubPageInDrawer
import com.lbzz.servicemanager.ui.feature.quota.BalanceScreen
import com.lbzz.servicemanager.ui.feature.reader.readerFileSource
import com.lbzz.servicemanager.ui.feature.rules.RulesScreen
import com.lbzz.servicemanager.ui.feature.skills.SkillsScreen
import com.lbzz.servicemanager.ui.feature.schedule.ScheduleScreen
import com.lbzz.servicemanager.ui.feature.settings.SettingsScreen

/**
 * 子页面路由表（Compose 侧唯一一份）。
 *
 * 契约：子页面浮在聊天页之上，一般返回一层层退；
 * 预览类页面（阅读页）例外——同类只留一层，返回直接回聊天页，见 [GuardNavState.push]。
 * 页面按 id 寻址，id 与 `/api/v1/tools` 的工具 id 对齐；新增页面只需 [GuardScreenHost]
 * 加一行分支，App 其余部分不认识具体页面。
 */
data class Route(
    val id: String,
    val title: String = id,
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
        // 只留一层子页面（2026-11-19 用户定）：在任何子页面里再点开别的页面，
        // 直接顶掉当前页，不在上面叠嵌套。返回一下就是聊天页，不用连按几次返回。
        stack = listOf(route)
    }

    /** 返回一层；栈已空返回 false（交给系统退出）。 */
    fun pop(): Boolean {
        if (stack.isEmpty()) return false
        stack = stack.dropLast(1)
        return true
    }

    /** 一次退到底（"回聊天页"这类跨页动作）：栈清空。 */
    fun clearAll() {
        stack = emptyList()
    }
}

val LocalGuardNav = staticCompositionLocalOf<GuardNavState> {
    error("GuardNavState 未提供：子页面必须挂在 GuardApp 里")
}

/**
 * 子页面容器。
 *
 * 两种承载形态（2026-11-22 用户定）：
 * - **底部抽屉**（[BottomDrawerRoutes]）：只有列表的页面上来就是一块 70% 高的玻璃抽屉，
 *   底下的聊天页还看得见，点遮罩或系统返回就滑下去；不占整屏，也不做整页位移。
 *   抽屉里不放页头：没有标题、也没有左上角返回（2026-11-22 用户定）。
 * - **整页滑入**（其余页面）：文件页、阅读页、日志页、设置页这些表单/双栏/预览页保持原样，
 *   从右侧滑入、返回滑出（与旧外壳 260~300ms 的观感一致）。
 *
 * 两层都压在聊天页上且互不清场（2026-11-15 用户定）：收起子页面回聊天页，
 * 仍留在组合里的那份状态照旧，回来还是原来那一页、原来的滚动位置。
 *
 * 两层同时存在是必要的：从列表抽屉里点进日志页（整页）时，抽屉在下层滑出、
 * 整页在上层滑入，两段动画各自播完，不会互相打断。
 */
@Composable
fun GuardNavHost(nav: GuardNavState, modifier: Modifier = Modifier) {
    // 退场动画期间栈已经空了，但那一页还得继续画出去：两个承载形态各记最后一次的路由
    var keptDrawer by remember { mutableStateOf<Route?>(null) }
    var keptPage by remember { mutableStateOf<Route?>(null) }
    val top = nav.top
    val drawerTop = top?.takeIf { it.id in BottomDrawerRoutes }
    LaunchedEffect(top) {
        if (top != null) {
            if (top.id in BottomDrawerRoutes) keptDrawer = top else keptPage = top
        }
    }
    val onBack: () -> Unit = { nav.pop() }

    // 预测性返回预览（2026-12-02 用户定）已经收进组件库的页面层：这里只把「按返回该退哪一层」
    // 交给它，缩纸卡、露底页、松手才退这些口径全 App 共用一份（FathomPageLayer / FathomBottomDrawer）。
    Box(modifier.fillMaxSize()) {
        FathomBottomDrawer(
            visible = drawerTop != null,
            onDismiss = onBack,
            predictiveBack = if (drawerTop != null) onBack else null,
        ) {
            val route = drawerTop ?: keptDrawer
            if (route != null) {
                // 抽屉里没有状态栏可让、也不铺页面底色：面板本身就是玻璃
                CompositionLocalProvider(LocalGuardSubPageInDrawer provides true) {
                    key(route.id) { GuardScreenHost(route, onBack) }
                }
            }
        }
        FathomPageLayer(
            visible = drawerTop == null && top != null,
            predictiveBack = if (drawerTop == null && top != null) onBack else null,
        ) {
            val route = if (drawerTop == null) top else keptPage
            if (route != null) {
                // 按路由 id 建键：换页就是换一棵子组合树，旧页的 WebView / MediaPlayer / 图片
                // 随组合一起销毁，不会因为"同一个调用点"被复用下来（2026-11-18 用户定）。
                key(route.id) { GuardScreenHost(route, onBack) }
            }
        }
    }
}

/**
 * 走底部抽屉的路由（只有列表的页面）。
 *
 * 判定口径（2026-11-22 用户定）：页面主体就是一列可滚动的条目、没有整页表单或双栏详情时才进抽屉。
 * 文件页（自带工具栏与多选）、日志页（左列表右详情/行内展开）、设置页（表单）与阅读页保持整页。
 */
private val BottomDrawerRoutes = setOf(
    "balance",
)

/**
 * 路由 → 页面。
 *
 * 全 App 的页面都在这一张表里：侧栏入口与聊天页顶栏按 id 直接压路由，这里按 id 对应页面；
 * 查不到的 id 才落占位页，如实说没有这一页——不假装页面能用，也不假装它"还在迁移"。
 */
@Composable
private fun GuardScreenHost(route: Route, onBack: () -> Unit) {
    val nav = LocalGuardNav.current
    when {
        // ---- 侧栏与聊天页顶栏入口 ----
        route.id == "balance" -> BalanceScreen(onBack = onBack)
        route.id == "schedule" -> ScheduleScreen(onBack = onBack)
        route.id == "rules" -> RulesScreen(onBack = onBack)
        route.id == "skills" -> SkillsScreen(onBack = onBack)
        route.id == "settings" -> SettingsScreen(onBack = onBack)

        // ---- 带参数页面 ----
        // 阅读页不参与嵌套（2026-11-18 用户定）：它是从文件清单点进来的一层，
        // 返回就直接回聊天页，不管之前从哪一路进来；系统返回键同口径，
        // 否则按钮回主页、返回键退一层，两层行为对不上。
        route.id.startsWith(ReaderRoutePrefix) -> {
            val context = LocalContext.current
            FathomFileScreen(
                path = route.id.removePrefix(ReaderRoutePrefix),
                source = remember(context) { readerFileSource(context) },
                onBack = { nav.clearAll() },
            )
        }

        // 查不到 id 才落占位页：如实说明这一页不在 App 的路由表里
        else -> PendingScreen(route, onBack)
    }
}

@Composable
private fun PendingScreen(route: Route, onBack: () -> Unit) {
    com.lbzz.servicemanager.ui.components.GuardSubPage(
        title = route.title,
        onBack = onBack,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "找不到「${route.title}」这一页（id=${route.id}），页面打不开",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = FathomSpace.pageEdge),
            )
        }
    }
}
