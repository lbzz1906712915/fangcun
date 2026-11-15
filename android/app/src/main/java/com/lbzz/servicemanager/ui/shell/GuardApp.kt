package com.lbzz.servicemanager.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.lbzz.guard.components.GuardColors
import com.lbzz.servicemanager.ui.feature.chat.ChatScreen
import com.lbzz.servicemanager.ui.feature.home.HomeScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 新外壳（全 App 的最终形态）。
 *
 * 契约：导航纯滑动——第 1 页聊天（左）、第 2 页首页（右），启动落聊天页；
 * 子页面一律走 [GuardNavHost] 的栈，不再嵌 View、不再回跳旧外壳。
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

    CompositionLocalProvider(LocalGuardNav provides nav) {
        Box(modifier.fillMaxSize().background(GuardColors.Bg)) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                // 子页面盖在上面时不吃横滑，避免翻页和页面内操作打架（同旧壳 updatePagerInput）
                userScrollEnabled = nav.stack.isEmpty(),
            ) { index ->
                Box(Modifier.fillMaxSize()) {
                    when (index) {
                        0 -> ChatScreen()
                        1 -> HomeScreen(active = pager.currentPage == 1)
                    }
                }
            }
            GuardNavHost(nav)
        }

        // 站外入口（分享/通知/文件器）先登记路由，外壳起来后再压栈：入口不认识页面栈结构
        LaunchedEffect(Unit) {
            while (true) {
                GuardLaunch.consume()?.let { nav.push(it) }
                // 页面要求回聊天页（文件页引用附件）：退干净子页再滑回第 1 页
                if (GuardShell.consumeChatRequest()) {
                    nav.clearAll()
                    pager.animateScrollToPage(0)
                }
                delay(120)
            }
        }

        // 返回：先退子页面一层，栈空后首页退聊天页，聊天页再交系统
        BackHandler(enabled = nav.stack.isNotEmpty()) { nav.pop() }
        BackHandler(enabled = nav.stack.isEmpty() && pager.currentPage == 1) {
            scope.launch { pager.animateScrollToPage(0) }
        }
    }
}
