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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.docs.ApiDocsScreen
import com.lbzz.componentlibrary.docs.ApiTarget
import com.lbzz.componentlibrary.docs.DashboardScreen
import com.lbzz.componentlibrary.docs.DevelopScreen
import com.lbzz.componentlibrary.docs.OcrScreen
import com.lbzz.componentlibrary.docs.DocsAddressScreen
import com.lbzz.componentlibrary.docs.DocsApi
import com.lbzz.componentlibrary.docs.DocsChrome
import com.lbzz.componentlibrary.docs.DocsFont
import com.lbzz.componentlibrary.docs.DocsFontScreen
import com.lbzz.componentlibrary.docs.DocsSettingsScreen
import com.lbzz.componentlibrary.docs.DocSearchState
import com.lbzz.componentlibrary.docs.DocSearchScreen
import com.lbzz.componentlibrary.docs.DocSnippetScreen
import com.lbzz.componentlibrary.docs.DocSnippetState
import com.lbzz.guard.components.FathomCatalog
import com.lbzz.componentlibrary.docs.DocsTheme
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
import org.json.JSONArray

/** 侧边栏里的一份 md 文档（来自 `/api/v1/documents`，组件库那一份已排除）。 */
internal data class DocEntry(
    val id: String,
    val title: String,
    /** 服务端分组：根目录的文档是「开发」，子目录名就是分组；旧服务端没这个字段时按开发算。 */
    val group: String = GROUP_DEV,
    val updated: String = "",
)

/** 文档分组口径（与 `guard/documents.py` 一致）。 */
internal const val GROUP_DEV = "开发"

/** 板块：仪表盘（首页）/ 中枢 / 搜索 / 某份文档 / 组件库 / 字体 / 开发功能 / OCR。 */
private sealed interface DevSection {
    /** 首页：仪表盘（Mac 指标 + 服务 + 环境 + 中枢 / 文件 / 记忆卡），2026-11-25 用户定。 */
    data object Home : DevSection
    /** 文件页：电脑侧文件浏览、预览与批量操作，从方寸整页接管（2026-11-25 用户定）。 */
    data object Files : DevSection
    /** 全局搜索（原首页，2026-11-25 搬到仪表盘之后）。 */
    data object Search : DevSection
    data class Doc(
        val id: String,
        val title: String,
        val anchor: String?,
        val sectionOnly: Boolean,
    ) : DevSection
    data object Library : DevSection
    /** 「开发功能」：组件库、字体与文档的入口页（功能模块已单列成侧边栏「中枢」）。 */
    data object Develop : DevSection
    /** 「OCR」：先占位，内容留空。 */
    data object Ocr : DevSection
    /** 「记忆」板块：只读列表（按类型分组），点一条进整篇。 */
    data object Memory : DevSection
    /** 一篇记忆的整篇；从搜索结果进来时 anchor 是命中的段标题。 */
    data class MemoryDoc(val file: String, val name: String) : DevSection
    /** 搜索命中的那一段（记忆/技能/接口/工具/文档）：只渲染这一段，不取整份文件。 */
    data object Snippet : DevSection
    /** 菜单里的那个组件（真样品 + 参数 + 用法），从搜索结果命中组件时进来。 */
    data class Component(val name: String) : DevSection
    /** 中枢（功能模块接口）；target 非空时是搜索点进来的那条接口，进去直接定位。 */
    data class Api(val target: ApiTarget?) : DevSection
    data object Font : DevSection
}

/** 组件库是一页（菜单里的那个组件库），不是文档：清单里只有服务端给的 md 板块。 */
private const val PICK_LIBRARY = "library"

private const val PICK_API = "api"
/** 「开发功能」入口页：组件库 / 字体 / 文档都收进这一页（2026-11-24 用户定）。 */
private const val PICK_DEV = "dev"
/** 「OCR」模块：先占位，内容留空。 */
private const val PICK_OCR = "ocr"
/** 「文件」板块：电脑侧文件浏览与预览（2026-11-25 从方寸接管）。 */
private const val PICK_FILES = "files"
/** 「搜索」板块：原来就是首页，首页改成仪表盘之后单列一项（2026-11-25 用户定）。 */
private const val PICK_SEARCH = "search"
/** 「记忆」板块的列表页（只读浏览，与工具面的 /v1/memory 同一实现）。 */
private const val PICK_MEMORY = "memory"
private const val PICK_FONT = "font"

/** 搜索命中段那一页（不是侧边栏项：只有从搜索结果点进来才会到）。 */
private const val PICK_SNIPPET = "snippet"

/**
 * AI资产 App 的根页面：**首页是仪表盘**（Mac 指标 + 服务 + 环境，2026-11-25 用户定），
 * 侧边栏第一项也叫「仪表盘」，原搜索页单列成第二项「搜索」。
 *
 * 侧边栏只列模块（2026-11-24 用户定）：仪表盘 / 中枢 / 文件 / 搜索 / 开发功能 / OCR / 记忆。
 * 功能模块单列成「中枢」（2026-11-25 用户定）；开发相关的一切（组件库、字体、文档与子目录）都收进「开发功能」；
 * OCR 先占位。最下方脚栏是设置图标（地址 / 主题 / 字号）。
 *
 * 搜索结果点一条只打开命中的那一段（顶栏「全文」再摊开整份），从模块页进来是整份；
 * 板块与命中段存在 `rememberSaveable` 里，转屏不丢。`origin` 记着是从哪个模块点进来的，
 * 返回先回模块、再回首页。
 * 接口地址从端上偏好读（没设置时跟着自动选中的那一档），正文里的 `{{base}}` 由各页渲染时替换，
 * 所以换域名只改设置、不重装。
 */
@Composable
fun DevDocsApp(modifier: Modifier = Modifier) {
    val context = LocalContext.current

    var docs by remember { mutableStateOf<List<DocEntry>?>(null) }
    var picked by rememberSaveable { mutableStateOf("") }
    // 从模块页点进子页时记下父入口（开发功能）：返回先回模块，不一步跳首页。
    // 从搜索或侧边栏直接进来时为空，返回照旧回首页。
    var origin by rememberSaveable { mutableStateOf("") }
    // 首页搜索的词与命中放在根页面持有：进文档再返回，列表原样还在（清空只由输入框驱动）
    val search = rememberSaveable(saver = DocSearchState.saver()) { DocSearchState() }
    // 命中的那一段：记忆/技能/接口/工具/文档都进这一页，只渲染这一段
    val snippet = rememberSaveable(saver = DocSnippetState.saver()) { DocSnippetState() }
    // 从搜索结果点进来时要定位的那一段；从侧边栏进文档时清空
    var anchor by rememberSaveable { mutableStateOf<String?>(null) }
    // 搜索点进来只看这一段（顶栏留「全文」），侧边栏进来是整份文档
    var sectionOnly by rememberSaveable { mutableStateOf(false) }
    // 从搜索结果点进某个组件时记组件名：走组件页，不走组件库那份 md
    var componentName by rememberSaveable { mutableStateOf<String?>(null) }
    // 组件库自己也有一层（清单 → 组件页），它的选中状态由 ComponentLibraryApp 持有，
    // 这里只收一个「现在是不是在详情页」的回报，用来决定把手与侧栏出不出现。
    // 它随选中项一起存盘：转屏与进程重启后两边不会对不上，第一帧也不会闪一下把手。
    var libraryDetail by rememberSaveable { mutableStateOf(false) }
    // 搜索命中接口要定位的那条：模块 / 方法 / 路径分开存，转屏不丢；侧边栏进「接口」时清空
    var apiModule by rememberSaveable { mutableStateOf("") }
    var apiMethod by rememberSaveable { mutableStateOf("") }
    var apiPath by rememberSaveable { mutableStateOf("") }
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

    // 文档清单决定侧边栏有哪些文档项；接口不可达时按兜底项展示，不挡住组件库与接口
    LaunchedEffect(Unit) {
        runCatching { DocsApi.json("/api/v1/documents") }
            .onSuccess { obj ->
                val arr = obj.optJSONArray("sections") ?: JSONArray()
                val list = buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val id = item.optString("id").trim()
                        // 只跳过空 id：服务端列出来的每一份都必须出现在侧边栏，
                        // 要换入口就在下面给 picked 换目标页，不许在这里 continue 掉
                        if (id.isEmpty()) continue
                        add(
                            DocEntry(
                                id = id,
                                title = item.optString("title").trim().ifEmpty { id },
                                group = item.optString("group").trim().ifEmpty { GROUP_DEV },
                                updated = item.optString("updatedAt").trim(),
                            ),
                        )
                    }
                }
                docs = list
            }
            .onFailure {
                docs = emptyList()
            }
    }

    val entries = docs.orEmpty()
    // 文档一律进「开发功能」：根目录的归「通用」，各子目录名就是分组（不再有独立模块）
    val pickedComponent = componentName?.let { FathomCatalog.entry(it) }
    // 页内二级页的回报位：页面自己压了第二层（服务日志、隧道明细、文件阅读器）就往这里写 true
    val nestedSubPage = remember { mutableStateOf(false) }
    // 回报 lambda 记一次：每次重组新建会换掉 DocsChrome，把所有读它的页面一起重组
    val reportSubPage: (Boolean) -> Unit = remember { { on -> nestedSubPage.value = on } }

    // 子页面：从列表点进去看的那一层，不再挂侧边栏（2026-11-22 用户定）——
    // 组件详情（组件库清单点进来、或搜索命中组件）、记忆整篇、搜索命中段、
    // 设置与接口地址。判断口径就是「这页是点进去的一层」：返回与把手不同时出现。
    // 文档/记忆从侧边栏进来是整份（顶层，保留把手），从搜索进来只看命中段（子页，不挂）。
    // 顶层菜单页（搜索、开发功能、OCR、记忆列表、组件库清单、功能模块）照旧保留把手；
    // 从模块页点进去的文档也算点进去的一层，返回先回模块（origin 非空）。
    // 设置两页虽然是盖上去的页面层，但手机浮层抽屉是内容之上的兄弟层，不一起收掉，
    // 把手就浮在返回键旁边。
    val subPage = pickedComponent != null || (picked == PICK_LIBRARY && libraryDetail) ||
        memoryFile.isNotBlank() || picked == PICK_SNIPPET || sectionOnly ||
        (origin.isNotEmpty() && picked.isNotEmpty() && picked != PICK_MEMORY &&
            origin != PICK_SEARCH) ||
        settingsOpen || addressOpen ||
        // 页内二级页（服务日志、隧道明细、文件阅读器）由页面自己回报：
        // 首行是返回键，把手浮上去正好压住它，所以同样按子页面处理（2026-11-25 用户定）
        nestedSubPage.value
    val apiTarget = if (apiModule.isNotBlank() && apiMethod.isNotBlank() && apiPath.isNotBlank()) {
        ApiTarget(apiModule, apiMethod, apiPath)
    } else {
        null
    }
    val section: DevSection = if (pickedComponent != null) {
        DevSection.Component(pickedComponent.name)
    } else if (memoryFile.isNotBlank()) {
        DevSection.MemoryDoc(memoryFile, memoryName.ifBlank { memoryFile.removeSuffix(".md") })
    } else when (picked) {
        "" -> DevSection.Home
        PICK_FILES -> DevSection.Files
        PICK_SEARCH -> DevSection.Search
        PICK_DEV -> DevSection.Develop
        PICK_OCR -> DevSection.Ocr
        PICK_LIBRARY -> DevSection.Library
        PICK_API -> DevSection.Api(apiTarget)
        PICK_MEMORY -> DevSection.Memory
        PICK_FONT -> DevSection.Font
        PICK_SNIPPET -> DevSection.Snippet
        else -> {
            val doc = entries.firstOrNull { it.id == picked }
            if (doc == null) DevSection.Home else DevSection.Doc(doc.id, doc.title, anchor, sectionOnly)
        }
    }

    // 子页返回：从开发功能点进来的先回开发功能，搜索命中回搜索页，其余回首页。
    // 文档页/组件页按返回退到首页（列表与输入框都还在），不用先开侧边栏再点「搜索」
    BackHandler(
        enabled = (picked.isNotEmpty() || componentName != null) && !drawer && !settingsOpen && !addressOpen,
    ) {
        componentName = null
        anchor = null
        sectionOnly = false
        memoryFile = ""
        memoryName = ""
        picked = origin
        origin = ""
    }
    // 记忆详情先退回记忆列表，再按一次才回首页（分层返回，不一步跳出去）
    BackHandler(
        enabled = memoryFile.isNotBlank() && !drawer && !settingsOpen && !addressOpen,
    ) {
        memoryFile = ""
        memoryName = ""
        anchor = null
        sectionOnly = false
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
                homeSelected = picked == "" && componentName == null,
                filesSelected = picked == PICK_FILES,
                searchSelected = picked == PICK_SEARCH,
                hubSelected = picked == PICK_API,
                devSelected = picked == PICK_DEV || picked == PICK_LIBRARY ||
                    picked == PICK_FONT || componentName != null ||
                    (origin == PICK_DEV && picked.isNotEmpty()),
                memorySelected = picked == PICK_MEMORY || memoryFile.isNotBlank(),
                ocrSelected = picked == PICK_OCR,
                onPick = { key ->
                    anchor = null
                    sectionOnly = false
                    componentName = null
                    libraryDetail = false
                    // 从侧边栏进任何一页都算顶层：子页返回回首页，不记上一层的模块
                    origin = ""
                    // 侧边栏进「接口」看总览；搜索定位要的下次点命中再带上
                    apiModule = ""
                    apiMethod = ""
                    apiPath = ""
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
                Box(Modifier.weight(1f).fillMaxHeight()) {
            when (val now = section) {
                DevSection.Home -> DashboardScreen(
                    onMenu = { drawer = true },
                    // 中枢卡进功能模块页（与侧栏同一落点）：进去看总览，不带搜索定位
                    onOpenHub = {
                        apiModule = ""
                        apiMethod = ""
                        apiPath = ""
                        picked = PICK_API
                    },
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
                )


                DevSection.Search -> DocSearchScreen(
                    state = search,
                    base = base,
                    onMenu = { drawer = true },
                    onOpen = { hit ->
                        // 命中组件直接进组件页（真样品 + 参数 + 用法）
                        val entry = hit.component
                        val api = hit.apiTarget
                        // 搜索是全局入口，进去后返回回搜索页，不记别的模块来源
                        origin = PICK_SEARCH
                        when {
                            entry != null -> componentName = entry.name
                            // 接口命中进菜单里那一页接口文档，定位到这条接口（同一份正文，不截断）
                            api != null -> {
                                apiModule = api.module
                                apiMethod = api.method
                                apiPath = api.path
                                picked = PICK_API
                            }
                            // 文档命中回文档页只看那一段，顶栏留「全文」
                            hit.docId.isNotBlank() && hit.subtitle.isNotBlank() &&
                                entries.any { it.id == hit.docId } -> {
                                anchor = hit.subtitle
                                sectionOnly = true
                                picked = hit.docId
                            }
                            // 记忆命中进「记忆」板块的整篇并停在命中段（顶栏「全文」摊开整篇）
                            hit.memoryFile.isNotBlank() -> {
                                memoryFile = hit.memoryFile
                                memoryName = hit.main
                                anchor = hit.subtitle.ifBlank { null }
                                sectionOnly = hit.subtitle.isNotBlank()
                                picked = PICK_MEMORY
                            }
                            // 技能/接口/工具没有整篇可摊：只渲染命中的这一段
                            else -> {
                                snippet.load(hit)
                                picked = PICK_SNIPPET
                            }
                        }
                    },
                )

                is DevSection.Doc -> MdDocScreen(
                    id = now.id,
                    title = now.title,
                    base = base,
                    anchor = now.anchor,
                    sectionOnly = now.sectionOnly,
                    onOpenFull = { sectionOnly = false },
                    onMenu = { drawer = true },
                )

                DevSection.Develop -> DevelopScreen(
                    docs = entries,
                    loaded = docs != null,
                    onMenu = { drawer = true },
                    onOpenLibrary = {
                        origin = PICK_DEV
                        picked = PICK_LIBRARY
                    },
                    onOpenFont = {
                        origin = PICK_DEV
                        picked = PICK_FONT
                    },
                    onOpenDoc = { entry ->
                        anchor = null
                        sectionOnly = false
                        origin = PICK_DEV
                        picked = entry.id
                    },
                )

                DevSection.Ocr -> OcrScreen(onMenu = { drawer = true })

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
                        anchor = null
                        sectionOnly = false
                    },
                )

                is DevSection.MemoryDoc -> MdDocScreen(
                    id = now.file,
                    title = now.name,
                    base = base,
                    anchor = anchor?.takeIf { it.isNotBlank() },
                    sectionOnly = sectionOnly,
                    onOpenFull = { sectionOnly = false },
                    onMenu = { drawer = true },
                    loader = { DocsApi.memoryDoc(now.file) },
                )

                is DevSection.Component -> {
                    // 组件名来自登记表，解析不到就什么都不渲染（section 决议时已拦下）
                    FathomCatalog.entry(now.name)?.let { entry ->
                        ComponentDetailScreen(
                            entry = entry,
                            onBack = { componentName = null },
                            onMenu = { drawer = true },
                        )
                    }
                }

                DevSection.Snippet -> DocSnippetScreen(
                    state = snippet,
                    base = base,
                    onMenu = { drawer = true },
                )

                is DevSection.Api -> ApiDocsScreen(
                    base = base,
                    onMenu = { drawer = true },
                    target = now.target,
                )
                DevSection.Font -> DocsFontScreen(onMenu = { drawer = true })
            }

            // 设置两页都走同一套页面转场：设置页盖在内容上，地址页再盖在设置页上；
            // 返回时逐层向右滑出，底层内容原地不动（2026-11-17 用户提「完全跳出去」）。
            FathomPageLayer(visible = settingsOpen) {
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
            FathomPageLayer(visible = addressOpen) {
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
 * 侧边栏内容：只列模块，不逐份列文档（2026-11-24 用户定）。
 *
 * 顺序：仪表盘 / 中枢 / 文件 / 搜索 / 开发功能 / OCR / 记忆。功能模块单列成「中枢」；
 * 开发相关的一切（组件库、字体、文档）都收进「开发功能」的子目录；OCR 先占位。
 */
@Composable
private fun DevDrawerContent(
    homeSelected: Boolean,
    filesSelected: Boolean,
    searchSelected: Boolean,
    hubSelected: Boolean,
    devSelected: Boolean,
    memorySelected: Boolean,
    ocrSelected: Boolean,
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
                text = "搜索",
                selected = searchSelected,
                onClick = { onPick(PICK_SEARCH) },
            )
        }
        item {
            FathomDrawerItem(
                text = "开发功能",
                selected = devSelected,
                onClick = { onPick(PICK_DEV) },
            )
        }
        item {
            FathomDrawerItem(
                text = "OCR",
                selected = ocrSelected,
                onClick = { onPick(PICK_OCR) },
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
