package com.lbzz.componentlibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.lbzz.componentlibrary.docs.DreamsScreen
import com.lbzz.guard.components.FathomCatalog
import com.lbzz.componentlibrary.docs.DocsTheme
import com.lbzz.componentlibrary.docs.DocsUiState
import com.lbzz.componentlibrary.docs.LocalDocsChrome
import com.lbzz.componentlibrary.docs.MdDocScreen
import com.lbzz.componentlibrary.docs.MemoryScreen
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
private data class DocEntry(val id: String, val title: String)

/** 板块：搜索（首页）/ 某份文档 / 组件库 / 接口 / 字体。 */
private sealed interface DevSection {
    data object Home : DevSection
    data class Doc(
        val id: String,
        val title: String,
        val anchor: String?,
        val sectionOnly: Boolean,
    ) : DevSection
    data object Library : DevSection
    /** 「记忆」板块：只读列表（按类型分组），点一条进整篇。 */
    data object Memory : DevSection
    /** 一篇记忆的整篇；从搜索结果进来时 anchor 是命中的段标题。 */
    data class MemoryDoc(val file: String, val name: String) : DevSection
    /** 「梦境」板块：每晚巩固班次的报告列表（记忆的二级页），点一条进整篇。 */
    data object Dreams : DevSection
    /** 某一天的梦境报告整篇。 */
    data class DreamDoc(val date: String) : DevSection
    /** 搜索命中的那一段（记忆/技能/接口/工具/文档）：只渲染这一段，不取整份文件。 */
    data object Snippet : DevSection
    /** 菜单里的那个组件（真样品 + 参数 + 用法），从搜索结果命中组件时进来。 */
    data class Component(val name: String) : DevSection
    /** 接口页；target 非空时是搜索点进来的那条接口，进去直接定位。 */
    data class Api(val target: ApiTarget?) : DevSection
    data object Font : DevSection
}

/** 组件库是一页（菜单里的那个组件库），不是文档：清单里只有服务端给的 md 板块。 */
private const val PICK_LIBRARY = "library"

private const val PICK_API = "api"
/** 「记忆」板块的列表页（只读浏览，与工具面的 /v1/memory 同一实现）。 */
private const val PICK_MEMORY = "memory"
/** 「梦境」列表页：记忆的二级页，从记忆页头进去，侧边栏不占一格。 */
private const val PICK_DREAMS = "dreams"
private const val PICK_FONT = "font"

/** 搜索命中段那一页（不是侧边栏项：只有从搜索结果点进来才会到）。 */
private const val PICK_SNIPPET = "snippet"

/** 清单还没取回来时先用这一份兜底，保证侧边栏第一项始终有内容。 */
private val FallbackDoc = DocEntry("开发规范", "开发规范")

/**
 * AI资产 App 的根页面：**首页只有搜索框**（侧边栏第一项也叫「搜索」），全局搜文档按段命中；
 * 侧边栏直达单份文档、组件库、接口与字体，最下方脚栏是设置图标（地址 / 主题 / 字号）。
 *
 * 搜索结果点一条只打开命中的那一段（顶栏「全文」再摊开整份），侧边栏进来是整份文档；
 * 板块与命中段存在 `rememberSaveable` 里，转屏不丢。
 * 接口地址从端上偏好读（没设置时跟着自动选中的那一档），正文里的 `{{base}}` 由各页渲染时替换，
 * 所以换域名只改设置、不重装。
 */
@Composable
fun DevDocsApp(modifier: Modifier = Modifier) {
    val context = LocalContext.current

    var docs by remember { mutableStateOf<List<DocEntry>?>(null) }
    var picked by rememberSaveable { mutableStateOf("") }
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
    // 正在看的梦境（日期）：非空就走梦境整篇；转屏不丢
    var dreamDate by rememberSaveable { mutableStateOf("") }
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
                        add(DocEntry(id, item.optString("title").trim().ifEmpty { id }))
                    }
                }
                docs = list
            }
            .onFailure {
                docs = emptyList()
            }
    }

    val entries = docs?.takeIf { it.isNotEmpty() } ?: listOf(FallbackDoc)
    val pickedComponent = componentName?.let { FathomCatalog.entry(it) }
    // 子页面：从列表点进去看的那一层，不再挂侧边栏（2026-11-22 用户定）——
    // 组件详情（组件库清单点进来、或搜索命中组件）、记忆整篇、梦境列表与整篇、搜索命中段、
    // 设置与接口地址。判断口径就是「这页是点进去的一层」：返回与把手不同时出现。
    // 文档/记忆从侧边栏进来是整份（顶层，保留把手），从搜索进来只看命中段（子页，不挂）。
    // 顶层菜单页（搜索、各份文档、组件库清单、功能模块、记忆列表、字体）照旧保留把手。
    // 设置两页虽然是盖上去的页面层，但手机浮层抽屉是内容之上的兄弟层，不一起收掉，
    // 把手就浮在返回键旁边。
    val subPage = pickedComponent != null || (picked == PICK_LIBRARY && libraryDetail) ||
        memoryFile.isNotBlank() || dreamDate.isNotBlank() ||
        picked == PICK_DREAMS || picked == PICK_SNIPPET || sectionOnly ||
        settingsOpen || addressOpen
    val apiTarget = if (apiModule.isNotBlank() && apiMethod.isNotBlank() && apiPath.isNotBlank()) {
        ApiTarget(apiModule, apiMethod, apiPath)
    } else {
        null
    }
    val section: DevSection = if (pickedComponent != null) {
        DevSection.Component(pickedComponent.name)
    } else if (memoryFile.isNotBlank()) {
        DevSection.MemoryDoc(memoryFile, memoryName.ifBlank { memoryFile.removeSuffix(".md") })
    } else if (dreamDate.isNotBlank()) {
        DevSection.DreamDoc(dreamDate)
    } else when (picked) {
        "" -> DevSection.Home
        PICK_LIBRARY -> DevSection.Library
        PICK_API -> DevSection.Api(apiTarget)
        PICK_MEMORY -> DevSection.Memory
        PICK_DREAMS -> DevSection.Dreams
        PICK_FONT -> DevSection.Font
        PICK_SNIPPET -> DevSection.Snippet
        else -> {
            val doc = entries.firstOrNull { it.id == picked }
            if (doc == null) DevSection.Home else DevSection.Doc(doc.id, doc.title, anchor, sectionOnly)
        }
    }

    // 文档页/组件页按返回退到首页（列表与输入框都还在），不用先开侧边栏再点「搜索」
    BackHandler(
        enabled = (picked.isNotEmpty() || componentName != null) && !drawer && !settingsOpen && !addressOpen,
    ) {
        picked = ""
        componentName = null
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
    // 梦境挂在记忆下面：列表退回记忆，整篇退回列表，都不一步跳回首页
    BackHandler(
        enabled = picked == PICK_DREAMS && dreamDate.isBlank() && !drawer && !settingsOpen && !addressOpen,
    ) {
        picked = PICK_MEMORY
    }
    BackHandler(
        enabled = dreamDate.isNotBlank() && !drawer && !settingsOpen && !addressOpen,
    ) {
        dreamDate = ""
    }
    BackHandler(enabled = addressOpen) { addressOpen = false }
    BackHandler(enabled = settingsOpen && !addressOpen) { settingsOpen = false }
    BackHandler(enabled = drawer && !settingsOpen) { drawer = false }

    BoxWithConstraints(modifier.fillMaxSize().background(FathomColors.Bg)) {
        // 侧栏与方寸同一套标准：平板常驻展开（docked、可收起），手机浮层、默认收起；
        // 开合入口都是面板外沿的把手，页头不再放菜单按钮（2026-11-18 用户定）
        val wide = maxWidth >= FathomBreakpoint.tablet
        val drawerWidth = FathomDrawerWidth.of(maxWidth)
        // 平板默认展开，可以收起来
        var sidebarOpen by remember { mutableStateOf(true) }
        val openSettings = {
            drawer = false
            addressOpen = false
            settingsOpen = true
        }
        // 面板内容与脚栏抽一份：平板常驻栏与手机浮层共用，不写两遍
        val drawerContent: @Composable () -> Unit = {
            DevDrawerContent(
                entries = entries,
                picked = picked,
                onPick = { key ->
                    anchor = null
                    sectionOnly = false
                    componentName = null
                    libraryDetail = false
                    // 侧边栏进「接口」看总览；搜索定位要的下次点命中再带上
                    apiModule = ""
                    apiMethod = ""
                    apiPath = ""
                    // 侧边栏进「记忆」看列表；要看某一篇由列表点进去
                    memoryFile = ""
                    memoryName = ""
                    // 梦境挂在记忆下面：从侧栏点记忆或别的板块，梦境整篇也一并收起
                    dreamDate = ""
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
            ),
        ) {
            Row(Modifier.fillMaxSize()) {
                // 平板：常驻在内容左侧，默认展开，点把手收起后这一栏完全让出来；
                // 子页面连这一栏一起收掉，返回上一级时按离开时的开合状态回来
                if (wide && !subPage) {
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
                DevSection.Home -> DocSearchScreen(
                    state = search,
                    base = base,
                    onMenu = { drawer = true },
                    onOpen = { hit ->
                        // 命中组件直接进组件页（真样品 + 参数 + 用法）
                        val entry = hit.component
                        val api = hit.apiTarget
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

                DevSection.Library -> ComponentLibraryApp(
                    onMenu = { drawer = true },
                    onDetail = { libraryDetail = it },
                )

                DevSection.Memory -> MemoryScreen(
                    base = base,
                    onMenu = { drawer = true },
                    onOpenDreams = { picked = PICK_DREAMS },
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

                DevSection.Dreams -> DreamsScreen(
                    base = base,
                    onMenu = { drawer = true },
                    onOpen = { entry -> dreamDate = entry.date },
                    onBackToMemory = { picked = PICK_MEMORY },
                )

                is DevSection.DreamDoc -> {
                    // 正文取 body 不取 markdown：frontmatter 是指标，页头单摆一行，不进正文
                    var meta by remember(now.date) { mutableStateOf<String?>(null) }
                    LaunchedEffect(now.date) {
                        meta = runCatching { DocsApi.dreamDocMeta(now.date) }.getOrNull()
                    }
                    MdDocScreen(
                        id = now.date,
                        title = now.date,
                        base = base,
                        onMenu = { drawer = true },
                        meta = meta,
                        loader = { DocsApi.dreamDoc(now.date) },
                    )
                }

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
            // 手机：浮层抽屉，默认收起；入口与平板同一套把手。
            // 它必须是内容之上的兄弟层，不能塞进上面那行 Row 里——浮层是 fillMaxSize，
            // 放进 Row 会先把整行宽度吃掉，带 weight 的正文就只剩 0 宽（2026-11-18 白屏）
            // 子页面不给入口，也就不挂这一层（2026-11-22 用户定）
            if (!wide && !subPage) {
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

/** 侧边栏内容：搜索（首页）+ 服务端列出的全部文档 + 组件库 + 接口 + 字体（不画标题）。 */
@Composable
private fun DevDrawerContent(
    entries: List<DocEntry>,
    picked: String,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeDoc = entries.firstOrNull { it.id == picked }?.id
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
                text = "搜索",
                selected = picked == "",
                onClick = { onPick("") },
            )
        }
        items(entries, key = { it.id }) { entry ->
            FathomDrawerItem(
                text = entry.title,
                selected = picked != PICK_LIBRARY && picked != PICK_API && picked != PICK_MEMORY &&
                    picked != PICK_DREAMS &&
                    picked != PICK_FONT && entry.id == activeDoc,
                onClick = { onPick(entry.id) },
            )
        }
        item {
            FathomDrawerItem(
                text = "组件库",
                selected = picked == PICK_LIBRARY,
                onClick = { onPick(PICK_LIBRARY) },
            )
        }
        item {
            FathomDrawerItem(
                text = "功能模块",
                selected = picked == PICK_API,
                onClick = { onPick(PICK_API) },
            )
        }
        item {
            FathomDrawerItem(
                text = "记忆",
                selected = picked == PICK_MEMORY || picked == PICK_DREAMS,
                onClick = { onPick(PICK_MEMORY) },
            )
        }
        item {
            FathomDrawerItem(
                text = "字体",
                selected = picked == PICK_FONT,
                onClick = { onPick(PICK_FONT) },
            )
        }
    }
}
