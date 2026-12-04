package com.lbzz.componentlibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.docs.ApiDocsScreen
import com.lbzz.componentlibrary.docs.DashboardScreen
import com.lbzz.componentlibrary.docs.DocsAddressScreen
import com.lbzz.componentlibrary.docs.DocsApi
import com.lbzz.componentlibrary.docs.DocsChrome
import com.lbzz.componentlibrary.docs.DocsSettingsScreen
import com.lbzz.componentlibrary.docs.DocsUiState
import com.lbzz.componentlibrary.docs.LocalDocsChrome
import com.lbzz.componentlibrary.docs.MdDocScreen
import com.lbzz.componentlibrary.docs.MemoryScreen
import com.lbzz.componentlibrary.files.FilesScreen
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawer
import com.lbzz.guard.components.FathomDrawerHandleWidth
import com.lbzz.guard.components.FathomDrawerItem
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomDrawerToggle
import com.lbzz.guard.components.FathomDrawerWidth
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.fathomSidebarSwipe

/** 板块：仪表盘（首页）/ 中枢 / 文件 / 组件库 / 记忆。 */
private sealed interface DevSection {
    /** 首页：仪表盘（Mac 指标 + 服务 + 环境 + 中枢 / 文件 / 记忆卡），2026-11-25 用户定。 */
    data object Home : DevSection
    /** 文件页：电脑侧文件浏览、预览与批量操作，从方寸整页接管（2026-11-25 用户定）。 */
    data object Files : DevSection
    data object Library : DevSection
    /** 「记忆」板块：只读列表（按类型分组），点一条进整篇。 */
    data object Memory : DevSection
    /** 一篇记忆的整篇。 */
    data class MemoryDoc(val file: String, val name: String) : DevSection
    /** 中枢（功能模块接口）。 */
    data object Api : DevSection
}

/** 组件库是一页（菜单里的那个组件库）：清单与详情都由登记表驱动。 */
private const val PICK_LIBRARY = "library"

private const val PICK_API = "api"
/** 「文件」板块：电脑侧文件浏览与预览（2026-11-25 从方寸接管）。 */
private const val PICK_FILES = "files"
/** 「记忆」板块的列表页（只读浏览，与工具面的 /v1/memory 同一实现）。 */
private const val PICK_MEMORY = "memory"

/**
 * AI资产 App 的根页面：**首页是仪表盘**（Mac 指标 + 服务 + 环境，2026-11-25 用户定）。
 *
 * 侧边栏只列模块（2026-11-24 用户定）：仪表盘 / 中枢 / 文件 / 组件库 / 记忆。
 * 功能模块单列成「中枢」（2026-11-25 用户定）；组件库 2026-12-03 起直接挂侧边栏，不再过入口页。
 * 最下方脚栏是设置图标（地址 / 主题 / 字号）。
 *
 * 资产全景图（神经网络页）2026-12-04 从本 App 摘掉：浏览器「应用」栏里已经能开同一张图，
 * 一份页面只留一个入口，App 内不再内嵌 WebView 容器。
 *
 * 全局搜索已下线（2026-11-26 用户定）：App 里没有搜索页，找东西走侧边栏与各模块自己的清单。
 * 板块存在 `rememberSaveable` 里，转屏不丢。
 * 接口地址从端上偏好读（没设置时跟着自动选中的那一档），正文里的 `{{base}}` 由各页渲染时替换，
 * 所以换域名只改设置、不重装。
 */
@Composable
fun DevDocsApp(modifier: Modifier = Modifier) {
    val context = LocalContext.current

    var picked by rememberSaveable { mutableStateOf("") }
    // 组件库自己也有一层（清单 → 组件页），它的选中状态由 ComponentLibraryApp 持有，
    // 这里只收一个「现在是不是在详情页」的回报，用来决定把手与侧栏出不出现。
    // 它随选中项一起存盘：转屏与进程重启后两边不会对不上，第一帧也不会闪一下把手。
    var libraryDetail by rememberSaveable { mutableStateOf(false) }
    // 正在看的记忆（记忆根内的文件名与显示名）：非空就走记忆详情页；转屏不丢
    var memoryFile by rememberSaveable { mutableStateOf("") }
    var memoryName by rememberSaveable { mutableStateOf("") }
    // 文件页进来时直接落的目录：从仪表盘「文件」卡进落在临时区，从侧栏进走默认落点
    var filesStart by rememberSaveable { mutableStateOf("") }
    var drawer by remember { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var addressOpen by rememberSaveable { mutableStateOf(false) }
    var configured by remember { mutableStateOf(DocsApi.configuredBase(context)) }
    var base by remember { mutableStateOf(DocsApi.displayBase(context)) }

    // 页内二级页的回报位：页面自己压了第二层（服务日志、隧道明细、文件阅读器）就往这里写 true
    val nestedSubPage = remember { mutableStateOf(false) }
    // 回报 lambda 记一次：每次重组新建会换掉 DocsChrome，把所有读它的页面一起重组
    val reportSubPage: (Boolean) -> Unit = remember { { on -> nestedSubPage.value = on } }

    // 子页面：从列表点进去看的那一层，不再挂侧边栏（2026-11-22 用户定）——
    // 组件详情（组件库清单点进来）、记忆整篇、设置与接口地址。
    // 判断口径就是「这页是点进去的一层」：返回与把手不同时出现。
    // 记忆从侧边栏进来是列表（顶层，保留把手）。
    // 设置两页虽然是盖上去的页面层，但手机浮层抽屉是内容之上的兄弟层，不一起收掉，
    // 把手就浮在返回键旁边。
    val subPage = (picked == PICK_LIBRARY && libraryDetail) || memoryFile.isNotBlank() ||
        settingsOpen || addressOpen ||
        // 页内二级页（服务日志、隧道明细、文件阅读器）由页面自己回报：
        // 首行是返回键，把手浮上去正好压住它，所以同样按子页面处理（2026-11-25 用户定）
        nestedSubPage.value
    val section: DevSection = if (memoryFile.isNotBlank()) {
        DevSection.MemoryDoc(memoryFile, memoryName.ifBlank { memoryFile.removeSuffix(".md") })
    } else when (picked) {
        "" -> DevSection.Home
        PICK_FILES -> DevSection.Files
        PICK_LIBRARY -> DevSection.Library
        PICK_API -> DevSection.Api
        PICK_MEMORY -> DevSection.Memory
        else -> DevSection.Home
    }

    // 别的 App 点文件/链接、在「打开方式」里选了 AI资产：外壳切到文件页，由文件页取这条路径定位并打开，
    // 或挂出「下载到电脑」这条待办（两件事都落在文件页上，别让人在首页找不到入口）
    LaunchedEffect(AppIntents.pendingOpenFile, AppIntents.pendingLink) {
        if (AppIntents.pendingOpenFile.isNotBlank() || AppIntents.pendingLink != null) {
            memoryFile = ""
            memoryName = ""
            picked = PICK_FILES
        }
    }

    // 子页返回：回首页。记忆整篇按返回退回记忆列表。
    BackHandler(
        enabled = picked.isNotEmpty() && !drawer && !settingsOpen && !addressOpen,
    ) {
        memoryFile = ""
        memoryName = ""
        picked = ""
    }
    // 记忆详情先退回记忆列表，再按一次才回首页（分层返回，不一步跳出去）
    BackHandler(
        enabled = memoryFile.isNotBlank() && !drawer && !settingsOpen && !addressOpen,
    ) {
        memoryFile = ""
        memoryName = ""
    }
    BackHandler(enabled = addressOpen) { addressOpen = false }
    BackHandler(enabled = settingsOpen && !addressOpen) { settingsOpen = false }
    BackHandler(enabled = drawer && !settingsOpen) { drawer = false }

    BoxWithConstraints(modifier.fillMaxSize().background(FathomColors.Bg)) {
        // 侧栏与方寸同一套标准：开合入口都是面板外沿的把手，页头不再放菜单按钮（2026-11-18）
        val wide = maxWidth >= FathomBreakpoint.tablet
        val drawerWidth = FathomDrawerWidth.of(maxWidth)
        // 常驻不常驻看「并排后正文还剩多少」，不只看屏宽（2026-11-25 用户定）：
        // 把手只该作用在页头，子页面正文要满宽。并排后正文不足一列（600dp）就退成
        // 手机档的浮层——把手压在页头、正文满宽，侧栏点开才盖到内容上。
        // 例：777dp 折叠屏并排后只剩 577dp，按浮层走；1280dp 平板仍常驻分栏。
        val dockedSidebar = wide && maxWidth - drawerWidth >= FathomBreakpoint.tablet
        // 常驻档默认展开、可以收起来；浮层档不看这个状态（浮层由 drawer 控制，默认收起）
        var sidebarOpen by remember { mutableStateOf(true) }
        val openSettings = {
            drawer = false
            addressOpen = false
            settingsOpen = true
        }
        // 面板内容与脚栏抽一份：平板常驻栏与手机浮层共用，不写两遍
        val drawerContent: @Composable () -> Unit = {
            DevDrawerContent(
                homeSelected = picked == "",
                filesSelected = picked == PICK_FILES,
                hubSelected = picked == PICK_API,
                librarySelected = picked == PICK_LIBRARY,
                memorySelected = picked == PICK_MEMORY || memoryFile.isNotBlank(),
                onPick = { key ->
                    libraryDetail = false
                    // 侧边栏进「记忆」看列表；要看某一篇由列表点进去
                    memoryFile = ""
                    memoryName = ""
                    // 侧边栏进「文件」走默认落点；仪表盘卡片那条路自己带目录
                    filesStart = ""
                    picked = key
                    drawer = false
                },
            )
        }
        CompositionLocalProvider(
            LocalDocsChrome provides DocsChrome(
                // 把手替掉了页头那个菜单按钮：它悬浮在页头最左、不占列宽，正文照常从 pageEdge 起，
                // 只有标题行让到把手右边。栏内已经有 pageEdge，这里只补差额，
                // 结果＝标题左沿在把手右沿外 sm 处（跟方寸同一档）。
                // 子页面没有把手，标题行不让位（2026-11-22 用户定）
                showMenu = false,
                startInset = if (subPage) 0.dp
                else FathomDrawerHandleWidth + FathomSpace.sm - FathomSpace.pageEdge,
                onSubPage = reportSubPage,
            ),
        ) {
            Row(Modifier.fillMaxSize()) {
                // 平板：常驻在内容左侧，默认展开，点把手收起后这一栏完全让出来；
                // 子页面连这一栏一起收掉，返回上一级时按离开时的开合状态回来
                if (dockedSidebar && !subPage) {
                    FathomDrawer(
                        visible = sidebarOpen,
                        onDismiss = { sidebarOpen = false },
                        side = FathomDrawerSide.Start,
                        width = drawerWidth,
                        docked = true,
                        toggle = FathomDrawerToggle.Handle,
                        onToggle = { sidebarOpen = !sidebarOpen },
                        content = drawerContent,
                        onSettings = openSettings,
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        // 侧栏滑动手势（全 App 同一口径）：往右划拉出左侧菜单栏，往左划把它推回去。
                        // 平板常驻档与子页面不挂（常驻栏不是浮层，子页面不该被拉出菜单）。
                        .fathomSidebarSwipe(
                            startOpen = drawer,
                            endOpen = false,
                            onOpenStart = { drawer = true },
                            onClose = { drawer = false },
                            enabled = !dockedSidebar && !subPage,
                        ),
                ) {
            when (val now = section) {
                DevSection.Home -> DashboardScreen(
                    onMenu = { drawer = true },
                    // 中枢卡进功能模块页（与侧栏同一落点）
                    onOpenHub = { picked = PICK_API },
                    // 文件卡落在临时区（卡上的数就是那里的），记忆卡进记忆列表
                    onOpenFiles = {
                        filesStart = "~/AI/.tmp"
                        picked = PICK_FILES
                    },
                    onOpenMemory = { picked = PICK_MEMORY },
                )

                DevSection.Files -> FilesScreen(
                    onMenu = { drawer = true },
                    initialPath = filesStart,
                    // 别的 App「打开方式」选的 AI资产：外壳先把它落到文件页，页内打开后清掉
                    openPath = AppIntents.pendingOpenFile,
                    onOpenHandled = { AppIntents.consumeOpenFile() },
                )


                DevSection.Library -> ComponentLibraryApp(
                    onMenu = { drawer = true },
                    onDetail = { libraryDetail = it },
                )

                DevSection.Memory -> MemoryScreen(
                    base = base,
                    onMenu = { drawer = true },
                    onOpen = { entry ->
                        memoryFile = entry.file
                        memoryName = entry.name
                    },
                )

                is DevSection.MemoryDoc -> MdDocScreen(
                    id = now.file,
                    title = now.name,
                    base = base,
                    onMenu = { drawer = true },
                    loader = { DocsApi.memoryDoc(now.file) },
                )

                DevSection.Api -> ApiDocsScreen(
                    base = base,
                    onMenu = { drawer = true },
                )
            }

            // 设置两页都走同一套页面转场：设置页盖在内容上，地址页再盖在设置页上；
            // 返回时逐层向右滑出，底层内容原地不动（2026-11-17 用户提「完全跳出去」）。
            // 返回手势按住时逐层缩成纸卡、露出下一层（2026-12-02 用户定：口径在组件库，
            // 纸卡不透明）；地址页在最上面，它开着时设置页不抢手势。
            FathomPageLayer(
                visible = settingsOpen,
                predictiveBack = if (settingsOpen && !addressOpen) ({ settingsOpen = false }) else null,
            ) {
                DocsSettingsScreen(
                    configured = configured,
                    effective = base,
                    theme = DocsUiState.theme,
                    font = DocsUiState.font,
                    onBack = { settingsOpen = false },
                    onOpenAddress = { addressOpen = true },
                    onTheme = { DocsUiState.setTheme(context, it) },
                    onFont = { DocsUiState.setFont(context, it) },
                )
            }
            FathomPageLayer(
                visible = addressOpen,
                predictiveBack = if (addressOpen) ({ addressOpen = false }) else null,
            ) {
                DocsAddressScreen(
                    configured = configured,
                    effective = base,
                    onBack = { addressOpen = false },
                    onSaved = { value ->
                        configured = value
                        base = DocsApi.displayBase(context)
                    },
                )
            }
                }
            }
            // 浮层抽屉（手机档，以及并排后正文不够宽的宽屏）：默认收起，入口与常驻档同一套把手。
            // 它必须是内容之上的兄弟层，不能塞进上面那行 Row 里——浮层是 fillMaxSize，
            // 放进 Row 会先把整行宽度吃掉，带 weight 的正文就只剩 0 宽（2026-11-18 白屏）
            // 子页面不给入口，也就不挂这一层（2026-11-22 用户定）
            if (!dockedSidebar && !subPage) {
                FathomDrawer(
                    visible = drawer,
                    onDismiss = { drawer = false },
                    side = FathomDrawerSide.Start,
                    width = drawerWidth,
                    toggle = FathomDrawerToggle.Handle,
                    onToggle = { drawer = !drawer },
                    content = drawerContent,
                    onSettings = openSettings,
                )
            }
        }
    }
}

/**
 * 侧边栏内容：只列模块，不逐份列内容（2026-11-24 用户定）。
 *
 * 顺序：仪表盘 / 中枢 / 文件 / 组件库 / 记忆。功能模块单列成「中枢」。
 */
@Composable
private fun DevDrawerContent(
    homeSelected: Boolean,
    filesSelected: Boolean,
    hubSelected: Boolean,
    librarySelected: Boolean,
    memorySelected: Boolean,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = FathomSpace.sm,
            vertical = FathomSpace.sm,
        ),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
    ) {
        item {
            FathomDrawerItem(
                text = "仪表盘",
                selected = homeSelected,
                onClick = { onPick("") },
            )
        }
        item {
            FathomDrawerItem(
                text = "中枢",
                selected = hubSelected,
                onClick = { onPick(PICK_API) },
            )
        }
        item {
            FathomDrawerItem(
                text = "文件",
                selected = filesSelected,
                onClick = { onPick(PICK_FILES) },
            )
        }
        item {
            FathomDrawerItem(
                text = "组件库",
                selected = librarySelected,
                onClick = { onPick(PICK_LIBRARY) },
            )
        }
        item {
            FathomDrawerItem(
                text = "记忆",
                selected = memorySelected,
                onClick = { onPick(PICK_MEMORY) },
            )
        }
    }
}
