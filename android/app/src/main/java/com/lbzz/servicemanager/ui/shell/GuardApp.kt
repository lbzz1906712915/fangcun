package com.lbzz.servicemanager.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomGlassMenuHost
import com.lbzz.guard.components.FathomGlassMenuState
import com.lbzz.guard.components.LocalFathomBackdrop
import com.lbzz.guard.components.LocalFathomGlassMenu
import com.lbzz.guard.components.fathomSidebarSwipe
import com.lbzz.guard.components.rememberFathomBackdrop
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.ui.components.findActivity
import com.lbzz.servicemanager.plugin.PluginManager
import com.lbzz.servicemanager.ui.feature.chat.ChatScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 外壳（全 App 的最终形态）。
 *
 * 2026-11-25 用户定：原来第 2 页整页的「工具页」拿掉——文件、定时任务两个入口下到侧栏
 * （贴在设置上方各占一排，带数量），其余工具不再有界面入口；模型与余额改由聊天页进（模型：顶栏选择器弹浮层；余额：浮层里点分组用量）。
 *
 * 手机：只有聊天一页。子页面一律走 [GuardNavHost] 的栈：列表页从屏幕底部滑出抽屉，
 * 表单/双栏/预览页从右侧滑入；退干净就回聊天页。
 * 平板：会话侧栏 + 聊天两栏，不再有第三栏；子页面压在同一侧、盖住聊天区。
 *
 * 抽屉与页面栈互不清场（2026-11-15 用户定）：滑走再回来还是原来那一页、原来的滚动位置。
 *
 * 2026-11-14 已切启动入口：MAIN/LAUNCHER 在本 Activity，旧 MainActivity 与全部
 * View 页面、XML 布局已删——这里是全 App 唯一的界面层。
 */
@Composable
fun GuardApp(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 打开侧栏或子页面时收起已展开的输入法：输入框留在原页，键盘不能跟着盖到新层上。
    // 除了清焦点与 Compose 键盘控制，再向窗口要一次收起：部分机型只清焦点不落键盘。
    val dismissKeyboard: () -> Unit = remember(context, view, focusManager, keyboard) {
        {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
            context.findActivity()?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.ime())
            }
        }
    }
    // 设置页改字号要重建 Activity（资源级配置）；重建后把用户送回设置页，别把人甩回聊天页。
    val reopenSettings = remember { GuardSettings.consumeReopenSettings() }
    val nav = remember {
        GuardNavState().apply {
            if (reopenSettings) push(Route("settings", "设置"))
        }
    }

    val rootBackdrop = rememberFathomBackdrop()
    val glassMenu = remember { FathomGlassMenuState() }
    val pendingChat = GuardLaunch.chatRequest
    LaunchedEffect(pendingChat) {
        val sid = pendingChat ?: return@LaunchedEffect
        GuardLaunch.chatRequest = null
        nav.clearAll()
        ChatAgenda.openRequest = sid
    }
    CompositionLocalProvider(
        LocalGuardNav provides nav,
        LocalFathomBackdrop provides rootBackdrop,
        LocalFathomGlassMenu provides glassMenu,
    ) {
        BoxWithConstraints(modifier.fillMaxSize().background(FathomColors.Bg)) {
            val wide = maxWidth >= FathomBreakpoint.tablet
            // 抽屉宽：手机档按屏宽 70%（2026-11-25 用户定，方寸专属），
            // 平板常驻栏在组件库口径 200dp 上加 100dp（2026-12-01 用户定，方寸专属）＝300dp。
            // 面板右侧那条外沿投影的起点用的就是这个宽度，加宽时影子边缘自动跟着走。
            val drawerWidth = if (wide) {
                FathomDrawerWidth.tablet + TabletSidebarExtraWidth
            } else {
                FathomDrawerWidth.ofFraction(maxWidth, FathomDrawerWidth.phoneFraction)
            }
            var drawer by remember { mutableStateOf(false) }
            // 平板常驻栏默认展开，可以收起（与手机同一套把手，2026-11-17 用户定）
            var sidebarOpen by remember { mutableStateOf(true) }
            LaunchedEffect(drawer) { if (drawer) dismissKeyboard() }
            var devicePickerOpen by remember { mutableStateOf(false) }
            var deviceAnchor by remember { mutableStateOf(Rect.Zero) }
            val sidebarActions: @Composable RowScope.() -> Unit = {
                SidebarDeviceAction(
                    onClick = { devicePickerOpen = true },
                    onAnchor = { deviceAnchor = it },
                )
            }
            var sidebarWasOpen by remember { mutableStateOf(sidebarOpen) }
            LaunchedEffect(sidebarOpen) {
                if (wide && sidebarOpen && !sidebarWasOpen) dismissKeyboard()
                sidebarWasOpen = sidebarOpen
            }
            var navDepth by remember { mutableStateOf(nav.stack.size) }
            LaunchedEffect(nav.stack) {
                val depth = nav.stack.size
                if (depth > navDepth) dismissKeyboard()
                navDepth = depth
            }

            // 启动时后台对齐一次功能模块清单，打开模块页时还会再对一次，保证主机换包后自动热更。
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) { runCatching { PluginManager.sync(context) } }
            }

            // 设备在线状态与主机长连接同一口径：前台常驻主机状态事件流，回前台重连即收整表，不再定时探活。
            var appForeground by remember { mutableStateOf(true) }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { appForeground = true }
            LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { appForeground = false }
            LaunchedEffect(appForeground) {
                if (!appForeground) return@LaunchedEffect
                DeviceDock.watch(context)
            }

            // 抽屉里点会话：交给聊天页切过去；手机顺手把抽屉收起来
            fun openFromDrawer(id: String) {
                drawer = false
                // 平板常驻栏点会话时先退干净子页面（2026-12-05 用户定）：
                // 栏一直在，人在子页面上也点得到会话；不退的话底下切了会话，上面还盖着子页面。
                // 手机不适用——抽屉画在子页面下面，子页面开着时根本点不到栏里的会话。
                if (wide) nav.clearAll()
                ChatAgenda.openRequest = id
            }

            // 工具子页面的读数：起壳时取一次，
            // 拉开抽屉、从子页面退干净、切设备再刷——工具里的内容变了，卡上数字跟着变。
            val deviceRevision = GuardChannel.revision
            LaunchedEffect(drawer, sidebarOpen, nav.stack.isEmpty(), deviceRevision) {
                if (drawer || (wide && sidebarOpen) || nav.stack.isEmpty()) {
                    SidebarDock.load()
                }
            }

            Row(Modifier.fillMaxSize()) {
                if (wide) {
                    SessionSidebar(
                        width = drawerWidth,
                        expanded = sidebarOpen,
                        onToggle = { sidebarOpen = !sidebarOpen },
                        onOpen = ::openFromDrawer,
                        // 新建会话：与抽屉里点空 id 同一条路（聊天页收到 "" 就开新会话）
                        onNew = { openFromDrawer("") },
                        onTools = { nav.push(Route("tools", "工具")) },
                        onSettings = { nav.push(Route("settings", "设置")) },
                        footerActions = sidebarActions,
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        // 手机上滑开/滑收会话侧栏（2026-11-26 用户定，全 App 同一口径）：
                        // 往右划拉出左侧栏，往左划把它推回去——与 FathomDrawer 跟手拖的方向一致。
                        // 规则收在组件库 fathomSidebarSwipe 里，方寸只说明自己哪侧开着。
                        // 子页面在前时不生效（抽屉画在子页面下面，开了也看不见）。
                        .fathomSidebarSwipe(
                            startOpen = drawer,
                            endOpen = false,
                            onOpenStart = { drawer = true },
                            onClose = { drawer = false },
                            enabled = !wide && nav.stack.isEmpty(),
                        ),
                ) {
                    ChatScreen(
                        onOpenDrawer = { drawer = true },
                        // 开合入口统一成侧栏外沿的把手（FathomDrawerToggle.Handle），
                        // 页头不再放抽屉按钮；把手悬浮压在正文最左，顶栏让位
                        showDrawerButton = false,
                        handleInset = true,
                    )
                    // 手机档的会话抽屉：平板已由常驻栏顶上，不再需要。
                    if (!wide) {
                        SessionDrawer(
                            visible = drawer,
                            width = drawerWidth,
                            onDismiss = { drawer = false },
                            onToggle = { drawer = !drawer },
                            onOpen = ::openFromDrawer,
                            onNew = { openFromDrawer("") },
                            onTools = {
                                drawer = false
                                nav.push(Route("tools", "工具"))
                            },
                            onSettings = {
                                drawer = false
                                nav.push(Route("settings", "设置"))
                            },
                            footerActions = sidebarActions,
                        )
                    }
                    // 子页面压在聊天页上：整页滑入或底部抽屉，退干净就回到聊天
                    GuardNavHost(nav)
                }
            }

            // 站外入口（分享/通知/文件器）先登记路由，外壳起来后按顺序压栈：入口不认识页面栈结构
            LaunchedEffect(Unit) {
                GuardLaunch.routes.collect { nav.push(it) }
            }

            // 分享面板「引用到聊天」进来：附件条在聊天页底部，停在子页面时看不见，直接退回聊天页
            LaunchedEffect(ShareQuote.received) {
                if (ShareQuote.received > 0) {
                    nav.clearAll()
                    drawer = false
                }
            }

            // 配对弹窗：扫码深链与设置页手动输入都落到这里
            PairingDialogHost()

            // 侧栏脚栏的设备列表：挂在根层，面板贴在设备按钮正上方
            DevicePickerHost(
                open = devicePickerOpen,
                anchor = deviceAnchor,
                onPick = { device ->
                    devicePickerOpen = false
                    val current = GuardChannel.activeDevice(context).id
                    if (device.id != current) {
                        GuardChannel.selectDevice(context, device.id)
                        ChatAgenda.openRequest = ""
                    }
                },
                onDismiss = { devicePickerOpen = false },
            )

            // 会话行长按菜单画在页面这一层，玻璃只糊菜单底下那一块
            FathomGlassMenuHost(state = glassMenu, modifier = Modifier.fillMaxSize())

            // 返回：抽屉开着先收抽屉；子页面的返回由 GuardNavHost 的预测性返回接管
            // （2026-12-02 用户定：按住返回要能看到返回预览，这里不能再抢先注册一个普通返回）。
            // 后注册的先吃：抽屉与子页面同时存在时，返回先收抽屉
            BackHandler(enabled = drawer) { drawer = false }
        }
    }
}

/**
 * 平板常驻会话栏在组件库口径（[FathomDrawerWidth.tablet]）之上额外加出的宽度（2026-12-01 用户定）。
 *
 * 只加在方寸这一层：组件库的 160/200dp 是其它 App 共用的口径，不动。
 */
private val TabletSidebarExtraWidth = 100.dp
