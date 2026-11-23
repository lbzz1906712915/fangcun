package com.lbzz.servicemanager.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.servicemanager.ui.feature.chat.ChatScreen
import com.lbzz.servicemanager.ui.feature.home.HomeScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 平板三栏时工具页的固定宽度（2026-11-18 用户定，不随屏宽伸缩；先 500dp，后按用户要求收到 400dp）。 */
private val ToolsPaneWidth = 400.dp

/** 三栏给聊天正文留的最小宽度：放不下就退回两页滑动，别把聊天挤没。 */
private val ChatPaneMinWidth = 320.dp

/**
 * 新外壳（全 App 的最终形态）。
 *
 * 手机：导航纯滑动——第 1 页聊天（左）、第 2 页首页（右），启动落聊天页；
 * 子页面一律走 [GuardNavHost] 的栈，挂在首页那一侧，不盖住聊天页。
 *
 * 平板（2026-11-18 用户定）：一张纸三栏并排——会话侧栏 + 聊天 + 固定 400dp 工具页，
 * 三块同屏一次看完，不再左右滑动；工具页的子页面栈压在工具栏内，不盖聊天。
 *
 * 两块页面互不清场（2026-11-15 用户定）：从子页面滑到聊天页，栈与页面状态都留着，
 * 滑回来还是原来那一页、原来的滚动位置；滑过去不再清栈，所以"回聊天"就等于翻到第 1 页。
 * 子页面因此不再是浮在整屏之上的遮罩，聊天页永远真实可见、可交互。
 *
 * 2026-11-14 已切启动入口：MAIN/LAUNCHER 在本 Activity，旧 MainActivity 与全部
 * View 页面、XML 布局已删——这里是全 App 唯一的界面层。
 */
@Composable
fun GuardApp(modifier: Modifier = Modifier) {
    // 设置页改字号要重建 Activity（资源级配置）；重建后把用户送回设置页、pager 放回工具页，
    // 不让数字字号这种操作把人甩回聊天页。
    val reopenSettings = remember { GuardSettings.consumeReopenSettings() }
    val pager = rememberPagerState(initialPage = if (reopenSettings) 1 else 0, pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val nav = remember {
        GuardNavState().apply {
            if (reopenSettings) push(Route("settings", "设置"))
        }
    }
    // 子页面是从哪一页打开的：退干净时回那一页，别把从聊天页进来的人甩到首页
    var originPage by remember { mutableStateOf(1) }
    var lastDepth by remember { mutableStateOf(nav.stack.size) }
    var lastTopId by remember { mutableStateOf(nav.top?.id) }

    CompositionLocalProvider(LocalGuardNav provides nav) {
        BoxWithConstraints(modifier.fillMaxSize().background(FathomColors.Bg)) {
            val wide = maxWidth >= FathomBreakpoint.tablet
            // 组件库唯一口径：手机 160dp、平板 200dp
            val drawerWidth = FathomDrawerWidth.of(maxWidth)
            // 平板三栏：侧栏 + 聊天 + 400dp 工具页。窄到聊天正文不足最小宽时退回两页滑动。
            val threePane = wide && maxWidth >= drawerWidth + ToolsPaneWidth + ChatPaneMinWidth
            var drawer by remember { mutableStateOf(false) }
            // 平板常驻栏默认展开，可以收起（与手机同一套把手，2026-11-17 用户定）
            var sidebarOpen by remember { mutableStateOf(true) }
            val threePaneNow by rememberUpdatedState(threePane)

            // 抽屉里点会话：先把请求交给聊天页，手机还要滑回第 1 页（平板聊天栏一直在）
            fun openFromDrawer(id: String) {
                drawer = false
                ChatAgenda.openRequest = id
                if (!threePane) scope.launch { pager.animateScrollToPage(0) }
            }

            if (threePane) {
                Row(Modifier.fillMaxSize()) {
                    SessionSidebar(
                        width = drawerWidth,
                        expanded = sidebarOpen,
                        onToggle = { sidebarOpen = !sidebarOpen },
                        onOpen = ::openFromDrawer,
                        onSettings = { nav.push(Route("settings", "设置")) },
                    )
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        ChatScreen(
                            onOpenDrawer = {},
                            // 开合入口统一成侧栏外沿的把手（FathomDrawerToggle.Handle），
                            // 页头不再放抽屉按钮；把手悬浮压在正文最左，顶栏让位
                            showDrawerButton = false,
                            handleInset = true,
                        )
                    }
                    // 聊天与工具之间的分界：两块都是同底色，没有这条线会糊成一片
                    Box(Modifier.width(1.dp).fillMaxHeight().background(FathomColors.BorderSoft))
                    // 工具模块：固定 400dp，自己的页面栈压在这一栏内，不盖聊天
                    Box(Modifier.width(ToolsPaneWidth).fillMaxHeight()) {
                        HomeScreen(active = true)
                        GuardNavHost(nav)
                    }
                }
            } else {
                // 手机（以及窄到放不下三栏的平板）：一张纸、左右两页滑动
                // 滑到工具页就顺手把抽屉收起：那页没有入口，开着回来时会突然弹出一层
                LaunchedEffect(pager.currentPage) {
                    if (pager.currentPage != 0) drawer = false
                }
                // 阅读页里的图片/SVG/PDF/网页自己要吃横向手势（拖动看图、双指缩放）：
                // 这时先关掉翻页，否则捏合到一半就被翻到聊天页，手势全断。
                val readerOpen = nav.top?.id?.startsWith(ReaderRoutePrefix) == true
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                    // 抽屉开着时不许翻页：这一页上的左右拖属于抽屉自己（拖它开合），
                    // 漏给翻页不但两张纸一起动，翻页还会给自己开一层离屏渲染——
                    // 抽屉那块系统原生 backdrop 就只能采到自己这一层，玻璃立刻变成不模糊的灰板
                    // （2026-11-22 用户报「侧边栏展开后拉着继续往右滑，模糊状态就会消失」）。
                    // 底部抽屉同理：它压在首页半屏上，翻页会把整块抽屉一起拖走，玻璃也一起失效。
                    userScrollEnabled = !readerOpen && !drawer && !isBottomDrawerRoute(nav.top?.id),
                ) { index ->
                    when (index) {
                        // 聊天模块：左边一栏会话侧栏（平板常驻、手机是抽屉），右边聊天正文
                        0 -> Box(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxSize()) {
                                if (wide) {
                                    SessionSidebar(
                                        width = drawerWidth,
                                        expanded = sidebarOpen,
                                        onToggle = { sidebarOpen = !sidebarOpen },
                                        onOpen = ::openFromDrawer,
                                        onSettings = { nav.push(Route("settings", "设置")) },
                                    )
                                }
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    ChatScreen(
                                        onOpenDrawer = { drawer = true },
                                        showDrawerButton = false,
                                        handleInset = true,
                                    )
                                    // 手机档的会话抽屉：平板已由常驻栏顶上，不再需要。
                                    // 放在聊天页里面，滑到工具页时跟这一页一起滑走。
                                    if (!wide) {
                                        SessionDrawer(
                                            visible = drawer,
                                            width = drawerWidth,
                                            onDismiss = { drawer = false },
                                            onToggle = { drawer = !drawer },
                                            onOpen = ::openFromDrawer,
                                            onSettings = {
                                                drawer = false
                                                nav.push(Route("settings", "设置"))
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        // 工具模块：整页宽度，没有侧栏；子页面跟这一页同住，滑走时整块跟走。
                        // 必须包一层 Box：一页只能有一个根节点。直接并列两个时 Pager 会把它们当成两页，
                        // 页序号整体错位，压进来的子页面被摆到视口外——表现就是所有工具都点不进去。
                        1 -> Box(Modifier.fillMaxSize()) {
                            HomeScreen(active = pager.currentPage == 1)
                            GuardNavHost(nav)
                        }
                    }
                }
            }

            // 站外入口（分享/通知/文件器）先登记路由，外壳起来后再压栈：入口不认识页面栈结构
            LaunchedEffect(Unit) {
                while (true) {
                    GuardLaunch.consume()?.let { nav.push(it) }
                    // 页面要求回聊天页（文件页引用附件）：退干净子页再滑回第 1 页；
                    // 平板三栏聊天一直在，清栈就够了
                    if (GuardShell.consumeChatRequest()) {
                        originPage = 0
                        nav.clearAll()
                        if (!threePaneNow) pager.animateScrollToPage(0)
                    }
                    delay(120)
                }
            }

            // 别的 App 点链接选方寸进来：下载条挂在聊天页底部，所以先把人送到第 1 页；
            // 平板三栏不用滑，下载条本来就看得见
            LaunchedEffect(LinkDownload.pending) {
                if (LinkDownload.pending != null && !threePane && pager.currentPage != 0) {
                    pager.animateScrollToPage(0)
                }
            }

            // 子页面属于首页那一侧：从聊天页压进来要先滑出首页，否则页面看不见；
            // 栈退干净时回到进来那一页。平板三栏没有翻页动作，只记深度。
            // 栈深不变但顶上换了页（聊天里点文件预览：文件页被顶掉换成阅读页）也要滑过去，
            // 只按栈深触发的话人就停在聊天页、什么都看不到（2026-11-23 用户报）。
            LaunchedEffect(nav.stack.size, nav.top?.id) {
                val depth = nav.stack.size
                val topId = nav.top?.id
                if (!threePaneNow) {
                    if (lastDepth == 0 && depth > 0) {
                        originPage = pager.currentPage
                        if (pager.currentPage == 0) pager.animateScrollToPage(1)
                    } else if (depth > 0 && topId != lastTopId && pager.currentPage == 0) {
                        pager.animateScrollToPage(1)
                    } else if (lastDepth > 0 && depth == 0 && pager.currentPage != originPage) {
                        pager.animateScrollToPage(originPage)
                    }
                }
                lastDepth = depth
                lastTopId = topId
            }

            // 返回：抽屉开着先收抽屉；首页上有子页面就退一层；退干净后首页回聊天页；
            // 聊天页交系统退出（栈留在首页那侧不清，滑回去还是原页面）。
            // 平板三栏没有翻页这一步，退干净就交系统。
            BackHandler(enabled = nav.stack.isNotEmpty() && (threePane || pager.currentPage == 1)) {
                // 页面自己能吃这次返回就先给它（文件页先回上一级），到顶了才退子页面
                if (nav.backInterceptor?.invoke() == true) return@BackHandler
                nav.pop()
            }
            BackHandler(enabled = !threePane && nav.stack.isEmpty() && pager.currentPage == 1) {
                scope.launch { pager.animateScrollToPage(0) }
            }
            BackHandler(enabled = drawer) { drawer = false }
        }
    }
}
