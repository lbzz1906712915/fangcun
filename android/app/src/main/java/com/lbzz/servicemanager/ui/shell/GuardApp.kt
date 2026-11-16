package com.lbzz.servicemanager.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.servicemanager.ui.feature.chat.ChatScreen
import com.lbzz.servicemanager.ui.feature.home.HomeScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 新外壳（全 App 的最终形态）。
 *
 * 契约：导航纯滑动——第 1 页聊天（左）、第 2 页首页（右），启动落聊天页；
 * 子页面一律走 [GuardNavHost] 的栈，挂在首页那一侧，不盖住聊天页。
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

    CompositionLocalProvider(LocalGuardNav provides nav) {
        var drawer by remember { mutableStateOf(false) }
        // 抽屉里点会话：先切回聊天页，再把请求交给聊天页（它在页 0，一直组合着）
        fun openFromDrawer(id: String) {
            drawer = false
            ChatAgenda.openRequest = id
            scope.launch { pager.animateScrollToPage(0) }
        }
        BoxWithConstraints(modifier.fillMaxSize().background(FathomColors.Bg)) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
            ) { index ->
                Box(Modifier.fillMaxSize()) {
                    when (index) {
                        0 -> ChatScreen(onOpenDrawer = { drawer = true })
                        // 子页面跟首页同一页：滑到聊天页时整块滑走但留在组合里，滑回来原样还原
                        1 -> {
                            HomeScreen(active = pager.currentPage == 1)
                            GuardNavHost(nav)
                        }
                    }
                }
            }
            // 抽屉盖在两页之上共用：聊天页、工具页左上角同一个入口
            SessionDrawer(
                visible = drawer,
                // 会话标题一行放不下（34% 屏宽只够半句），走宽一档：手机 45%、平板 344dp
                width = FathomDrawerWidth.of(maxWidth, wide = true),
                onDismiss = { drawer = false },
                onOpen = ::openFromDrawer,
                onNewChat = { openFromDrawer("") },
                onSettings = {
                    drawer = false
                    nav.push(Route("settings", "设置"))
                },
            )
        }

        // 站外入口（分享/通知/文件器）先登记路由，外壳起来后再压栈：入口不认识页面栈结构
        LaunchedEffect(Unit) {
            while (true) {
                GuardLaunch.consume()?.let { nav.push(it) }
                // 页面要求回聊天页（文件页引用附件）：退干净子页再滑回第 1 页
                if (GuardShell.consumeChatRequest()) {
                    originPage = 0
                    nav.clearAll()
                    pager.animateScrollToPage(0)
                }
                delay(120)
            }
        }

        // 子页面属于首页那一侧：从聊天页压进来要先滑出首页，否则页面看不见；
        // 栈退干净时回到进来那一页。
        LaunchedEffect(nav.stack.size) {
            val depth = nav.stack.size
            if (lastDepth == 0 && depth > 0) {
                originPage = pager.currentPage
                if (pager.currentPage == 0) pager.animateScrollToPage(1)
            } else if (lastDepth > 0 && depth == 0 && pager.currentPage != originPage) {
                pager.animateScrollToPage(originPage)
            }
            lastDepth = depth
        }

        // 返回：抽屉开着先收抽屉；首页上有子页面就退一层；退干净后首页回聊天页；聊天页交系统退出
        // （栈留在首页那侧不清，滑回去还是原页面）
        BackHandler(enabled = nav.stack.isNotEmpty() && pager.currentPage == 1) { nav.pop() }
        BackHandler(enabled = nav.stack.isEmpty() && pager.currentPage == 1) {
            scope.launch { pager.animateScrollToPage(0) }
        }
        BackHandler(enabled = drawer) { drawer = false }
    }
}
