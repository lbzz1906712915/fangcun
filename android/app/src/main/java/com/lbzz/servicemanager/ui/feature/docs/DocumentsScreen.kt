package com.lbzz.servicemanager.ui.feature.docs

import android.net.Uri
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.DocArticle
import com.lbzz.guard.components.DocBlock
import com.lbzz.guard.components.DocKeyValue
import com.lbzz.guard.components.GuardBreakpoint
import com.lbzz.guard.components.GuardColors
import com.lbzz.guard.components.GuardFonts
import com.lbzz.guard.components.GuardRadius
import com.lbzz.guard.components.GuardSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.PillButton
import com.lbzz.guard.components.PillTone
import com.lbzz.guard.components.gallery.ComponentGallery
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.launch

/** 左栏宽度：平板固定这一档，跟正文之间一条 1dp 分隔线。 */
private val DocNavWidth = 260.dp

/** 正文最大阅读宽度：平板横屏铺满一行太长，超宽就居中限宽。 */
private val DocTextMax = 880.dp

/**
 * 「文档」页 = 一个文档站工作区（2026-11-15 重构）。
 *
 * 结构：顶栏右上角下拉切大类（「接口文档」固定第一项，其余全部来自 `Document/` 下的 md，
 * 丢一个文件就多一个大类）；平板左栏固定导航、右栏正文，手机导航收在上方可折叠的
 * 「目录」里、正文整宽（按 [GuardBreakpoint.tablet] 判，不按机型）。
 *
 * 正文一律静态：md 大类读 `Document/` 下的 md，接口正文读守护生成的 `Document/api-docs/` 模块文件
 * （`GET /api/v1/api-docs/md?method=&path=`）；两类都用同一个 [DocArticle] 渲染——
 * 正文改文件即生效，不用重装 App。会变的数据不进文件：调用频率在标题行右侧、
 * 调用情况是文末数据块，都取 `GET /api/v1/api-docs`。
 *
 * 左栏内容随大类换：
 * - 接口文档：模块 → 接口两级树，选模块看概览、选接口看正文（地址/入参/出参/示例/说明
 *   + 调用情况），标题行可就地复制 `METHOD path`；
 * - md 大类：标题树（点标题滚到那一段）；「组件库」额外给一项「组件预览」，挂真样品
 *   [ComponentGallery]——预览只有真组件才算数，H5 复刻一份必然漂，所以不做 H5。
 *
 * 数据都在本页拉（左栏和右栏共用同一份）：`/api/v1/documents`、`/api/v1/documents/{id}`、
 * `/api/v1/api-docs`、`/api/v1/api-docs/md`。
 */
@Composable
fun DocumentsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
    /** 直接落到某个接口模块（首页接口卡/旧路由 `api_docs_module:` 进来时用）。 */
    initialModule: String? = null,
) {
    val scope = rememberCoroutineScope()
    val compact = LocalConfiguration.current.screenWidthDp.dp < GuardBreakpoint.tablet

    var groups by remember { mutableStateOf(listOf<DocGroup>(DocGroup.Api)) }
    var group by remember { mutableStateOf<DocGroup>(DocGroup.Api) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshToken by remember { mutableStateOf(0) }

    // 接口清单
    var modules by remember { mutableStateOf<List<ApiModule>?>(null) }
    var apiError by remember { mutableStateOf<String?>(null) }
    var apiPick by remember(initialModule) {
        mutableStateOf<ApiPick?>(initialModule?.let { ApiPick.Module(it) })
    }
    var openModules by remember(initialModule) {
        mutableStateOf(if (initialModule == null) setOf<String>() else setOf(initialModule))
    }
    var calls by remember { mutableStateOf<ApiRoute?>(null) }

    // md 正文缓存（切大类再切回来不重复请求）
    val docs = remember { mutableStateMapOf<String, String>() }
    val docErrors = remember { mutableStateMapOf<String, String>() }

    // 接口正文缓存：正文是守护生成的静态 md（改内容不用重装 App），按 `METHOD path` 缓存
    val routeDocs = remember { mutableStateMapOf<String, String>() }
    val routeDocErrors = remember { mutableStateMapOf<String, String>() }

    var phoneNav by remember { mutableStateOf(true) }
    var showGallery by remember { mutableStateOf(false) }

    val articleScroll = rememberScrollState()

    val md = group as? DocGroup.Md
    val mdText = md?.let { docs[it.id] }
    val headings = remember(mdText) { mdText?.let { mdHeadings(it) }.orEmpty() }
    // 标题 → 滚动内容里的纵向位置；由 MarkdownView 排版时回填，纯读写不需要重建界面
    val offsets = remember(mdText) { HashMap<String, Int>() }

    suspend fun loadGroups() {
        val next = arrayListOf<DocGroup>(DocGroup.Api)
        runCatching { GuardApi.json("/api/v1/documents") }.onSuccess { root ->
            val arr = root.optJSONArray("sections")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isBlank()) continue
                    next.add(DocGroup.Md(id, o.optString("title").ifBlank { id }))
                }
            }
        }
        groups = next
        // 当前大类被删了就退回接口文档，别停在一个不存在的板块上
        val cur = group as? DocGroup.Md
        if (cur != null && next.none { it is DocGroup.Md && it.id == cur.id }) group = DocGroup.Api
        refreshing = false
    }

    suspend fun loadApi() {
        runCatching { parseApiDocs(GuardApi.json("/api/v1/api-docs")) }
            .onSuccess { modules = it; apiError = null }
            .onFailure { apiError = it.message ?: "读取失败" }
    }

    LaunchedEffect(refreshToken) {
        loadGroups()
        loadApi()
    }

    // 正文按需拉：只有当前大类要看正文时才请求
    LaunchedEffect(md?.id) {
        val target = md ?: return@LaunchedEffect
        if (docs.containsKey(target.id)) return@LaunchedEffect
        runCatching { GuardApi.json("/api/v1/documents/${Uri.encode(target.id)}").optString("markdown") }
            .onSuccess { text ->
                if (text.isBlank()) docErrors[target.id] = "这个板块还没有内容" else docs[target.id] = text
            }
            .onFailure { docErrors[target.id] = it.message ?: "读取失败" }
    }

    // 接口详情正文：守护生成的静态 md 切片，选中时才请求，同一接口切回来命中缓存
    val detailRoute = (apiPick as? ApiPick.Route)?.route
    LaunchedEffect(detailRoute?.key) {
        val route = detailRoute ?: return@LaunchedEffect
        if (routeDocs.containsKey(route.key)) return@LaunchedEffect
        runCatching {
            GuardApi.json(
                "/api/v1/api-docs/md?method=${Uri.encode(route.method)}&path=${Uri.encode(route.path)}",
            ).optString("markdown")
        }
            .onSuccess { text ->
                if (text.isBlank()) routeDocErrors[route.key] = "这条接口还没有正文"
                else routeDocs[route.key] = text
            }
            .onFailure { routeDocErrors[route.key] = it.message ?: "读取失败" }
    }

    val scrollToHeading: (String) -> Unit = { raw ->
        scope.launch {
            // 刚切大类时排版还没量出来，等一两帧再取位置（最多 20 帧，拿不到就不滚）
            var y = offsets[raw]
            var tries = 0
            while (y == null && tries < 20) {
                withFrameNanos { }
                y = offsets[raw]
                tries++
            }
            if (y != null) articleScroll.animateScrollTo(y)
        }
    }

    val nav = NavState(
        group = group,
        modules = modules,
        modulesError = apiError,
        pick = apiPick,
        openModules = openModules,
        headings = headings,
        showGallery = showGallery,
        scroll = articleScroll,
        offsets = offsets,
        mdLoading = mdText == null && md?.let { docErrors[it.id] } == null,
        mdError = md?.let { docErrors[it.id] },
        onModule = { name ->
            apiPick = ApiPick.Module(name)
            openModules = if (name in openModules) openModules - name else openModules + name
        },
        onRoute = { module, route ->
            apiPick = ApiPick.Route(module, route)
            openModules = openModules + module
            if (compact) phoneNav = false
        },
        onGallery = { showGallery = true },
        onHeading = { raw ->
            showGallery = false
            if (compact) phoneNav = false
            scrollToHeading(raw)
        },
    )

    GuardSubPage(
        title = "文档",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            refreshToken++
        },
        actions = {
            // 手机上导航没有常驻位，给一个明摆着的开关；平板有左栏，不需要
            if (compact) {
                PillButton(
                    text = if (phoneNav) "收起目录" else "目录",
                    onClick = { phoneNav = !phoneNav },
                    tone = PillTone.Ghost,
                )
                Spacer(Modifier.width(GuardSpace.sm))
            }
            GroupMenu(groups = groups, current = group, onPick = { group = it })
        },
    ) {
        val article: @Composable () -> Unit = {
            DocPane(
                group = group,
                mdText = mdText,
                mdError = md?.let { docErrors[it.id] },
                offsets = offsets,
                scroll = articleScroll,
                showGallery = showGallery,
                modules = modules,
                apiError = apiError,
                pick = apiPick,
                onPickRoute = { module, route -> apiPick = ApiPick.Route(module, route) },
                onOpenCalls = { calls = it },
                routeDocs = routeDocs,
                routeDocErrors = routeDocErrors,
            )
        }

        if (compact) {
            Column(Modifier.fillMaxSize()) {
                if (phoneNav) {
                    // 手机上是「抽屉」位：高度按条目估，短目录不留一大片空白，长目录封顶 300dp 自己滚
                    val rows = when (val g = group) {
                        is DocGroup.Api -> modules?.sumOf { 1 + if (it.name in openModules) it.routes.size else 0 } ?: 1
                        is DocGroup.Md -> headings.size + if (g.id == "组件库") 1 else 0
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(((rows.coerceAtLeast(1) * 34) + 16).dp.coerceAtMost(300.dp)),
                    ) {
                        DocNavPane(nav)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(GuardColors.Border))
                }
                Box(Modifier.fillMaxWidth().weight(1f)) { article() }
            }
        } else {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(DocNavWidth).fillMaxHeight()) { DocNavPane(nav) }
                Box(Modifier.width(1.dp).fillMaxHeight().background(GuardColors.Border))
                Box(Modifier.weight(1f).fillMaxHeight()) { article() }
            }
        }

        calls?.let { route -> ApiCallsDialog(route) { calls = null } }
    }
}

// ---------------------------------------------------------------------------
// 大类
// ---------------------------------------------------------------------------

/** 一个大类：接口文档（App 内固定）或 `Document/` 里的一份 md。 */
private sealed class DocGroup {
    val title: String
        get() = when (this) {
            is Api -> "接口文档"
            is Md -> label
        }

    object Api : DocGroup()

    data class Md(val id: String, val label: String) : DocGroup()
}

/** 左栏当前选中：模块概览 or 某条接口。 */
private sealed class ApiPick {
    data class Module(val name: String) : ApiPick()
    data class Route(val module: String, val route: ApiRoute) : ApiPick()
}

/** 顶栏右上角的大类下拉：当前大类 + ▾，点开列全部大类。 */
@Composable
private fun GroupMenu(groups: List<DocGroup>, current: DocGroup, onPick: (DocGroup) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .clip(RoundedCornerShape(GuardRadius.pill))
                .background(GuardColors.Panel)
                .clickable { open = true }
                .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = current.title,
                style = MaterialTheme.typography.labelLarge,
                color = GuardColors.FgSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(GuardSpace.xs))
            Text("▾", style = MaterialTheme.typography.labelSmall, color = GuardColors.Muted)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = GuardColors.Panel) {
            groups.forEach { item ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (item.title == current.title) GuardColors.Accent else GuardColors.FgSoft,
                        )
                    },
                    onClick = {
                        open = false
                        if (item.title != current.title) onPick(item)
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 左栏
// ---------------------------------------------------------------------------

/** 左栏要的全部东西：侧栏与手机「目录」复用同一份，不在两处各拼一遍。 */
private class NavState(
    val group: DocGroup,
    val modules: List<ApiModule>?,
    val modulesError: String?,
    val pick: ApiPick?,
    val openModules: Set<String>,
    val headings: List<MdHeading>,
    val showGallery: Boolean,
    val scroll: ScrollState,
    val offsets: Map<String, Int>,
    val mdLoading: Boolean,
    val mdError: String?,
    val onModule: (String) -> Unit,
    val onRoute: (String, ApiRoute) -> Unit,
    val onGallery: () -> Unit,
    val onHeading: (String) -> Unit,
)

@Composable
private fun DocNavPane(state: NavState, modifier: Modifier = Modifier) {
    // 滚动位置只在这里读：读在左栏自己的作用域里，不会让整页每帧重组
    val activeHeading = remember(state.headings, state.scroll.value) {
        state.headings.lastOrNull { (state.offsets[it.raw] ?: Int.MAX_VALUE) <= state.scroll.value + 96 }
            ?: state.headings.firstOrNull()
    }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = GuardSpace.md, vertical = GuardSpace.md),
        verticalArrangement = Arrangement.spacedBy(GuardSpace.xxs),
    ) {
        when (val g = state.group) {
            is DocGroup.Api -> {
                val modules = state.modules
                if (modules == null) {
                    item {
                        NavHint(state.modulesError?.let { "接口清单加载失败：$it" } ?: "正在读取接口清单…")
                    }
                } else {
                    modules.forEach { module ->
                        item(key = "m:${module.name}") {
                            NavRow(
                                text = module.name,
                                selected = (state.pick as? ApiPick.Module)?.name == module.name,
                                trailingCount = module.routes.size,
                                opened = module.name in state.openModules,
                                onClick = { state.onModule(module.name) },
                            )
                        }
                        if (module.name in state.openModules) {
                            items(module.routes, key = { "r:${module.name}:${it.key}" }) { route ->
                                NavRow(
                                    text = "${route.method} ${route.path}",
                                    selected = (state.pick as? ApiPick.Route)?.route?.key == route.key,
                                    depth = 1,
                                    mono = true,
                                    dotColor = heatColor(route.heat),
                                    onClick = { state.onRoute(module.name, route) },
                                )
                            }
                        }
                    }
                }
            }

            is DocGroup.Md -> {
                if (g.id == "组件库") {
                    item(key = "@gallery") {
                        NavRow(
                            text = "组件预览",
                            selected = state.showGallery,
                            onClick = state.onGallery,
                        )
                    }
                }
                if (state.headings.isEmpty()) {
                    item {
                        NavHint(
                            when {
                                state.mdError != null -> "正文读取失败：${state.mdError}"
                                state.mdLoading -> "正在读取目录…"
                                else -> "这篇没有小标题"
                            },
                        )
                    }
                } else {
                    items(state.headings, key = { "h:${it.raw}" }) { heading ->
                        NavRow(
                            text = heading.plain,
                            selected = !state.showGallery && heading.raw == activeHeading?.raw,
                            depth = heading.level - 1,
                            onClick = { state.onHeading(heading.raw) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NavHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = GuardColors.Muted,
        modifier = Modifier.padding(horizontal = GuardSpace.md, vertical = GuardSpace.sm),
    )
}

@Composable
private fun NavRow(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    depth: Int = 0,
    mono: Boolean = false,
    /** 模块行右侧的路由数；null 不显示 */
    trailingCount: Int? = null,
    /** 模块行左边的展开箭头状态；null 不是可展开的行 */
    opened: Boolean? = null,
    /** 路由行的热度色点；null 不画 */
    dotColor: Color? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(GuardRadius.row))
            .background(if (selected) GuardColors.Panel else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(
                start = GuardSpace.md + (depth * 12).dp,
                top = GuardSpace.sm,
                end = GuardSpace.md,
                bottom = GuardSpace.sm,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dotColor != null) {
            Box(Modifier.width(6.dp).height(6.dp).clip(RoundedCornerShape(GuardRadius.full)).background(dotColor))
            Spacer(Modifier.width(GuardSpace.sm))
        }
        Text(
            text = text,
            style = if (mono) {
                MaterialTheme.typography.labelSmall.copy(fontFamily = GuardFonts.Mono)
            } else {
                MaterialTheme.typography.bodySmall.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
            },
            color = if (selected) GuardColors.AccentHi else GuardColors.FgSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailingCount != null) {
            Text(
                text = trailingCount.toString(),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = GuardFonts.Mono),
                color = GuardColors.MutedDim,
            )
            Spacer(Modifier.width(GuardSpace.xs))
        }
        if (opened != null) {
            Text(
                text = if (opened) "▾" else "▸",
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.Muted,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 右栏
// ---------------------------------------------------------------------------

/**
 * 右栏：按当前大类决定摆什么。正文一律交给组件库的 [DocArticle] 渲染，
 * 这里只负责选内容（接口详情 / md 正文 / 组件预览）和滚动容器。
 */
@Composable
private fun DocPane(
    group: DocGroup,
    mdText: String?,
    mdError: String?,
    offsets: MutableMap<String, Int>,
    scroll: ScrollState,
    showGallery: Boolean,
    modules: List<ApiModule>?,
    apiError: String?,
    pick: ApiPick?,
    onPickRoute: (String, ApiRoute) -> Unit,
    onOpenCalls: (ApiRoute) -> Unit,
    routeDocs: MutableMap<String, String>,
    routeDocErrors: MutableMap<String, String>,
) {
    when (group) {
        is DocGroup.Api -> ApiArticle(modules, apiError, pick, onPickRoute, onOpenCalls, routeDocs, routeDocErrors)
        is DocGroup.Md -> when {
            showGallery -> ComponentGallery(Modifier.fillMaxSize())
            mdText != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .widthIn(max = DocTextMax)
                        .fillMaxSize()
                        .verticalScroll(scroll)
                        .padding(
                            start = GuardSpace.pageEdge,
                            top = GuardSpace.xs,
                            end = GuardSpace.pageEdge,
                            bottom = GuardSpace.huge,
                        ),
                ) {
                    // 文档站所有大类共用同一个正文组件：md 给正文，会变的数据走数据块
                    DocArticle(
                        markdown = mdText,
                        onHeadingOffset = { raw, y -> offsets[raw] = y },
                    )
                }
            }
            mdError != null -> Box(Modifier.fillMaxSize()) {
                Text(
                    text = mdError,
                    style = MaterialTheme.typography.bodySmall,
                    color = GuardColors.Red,
                    modifier = Modifier.padding(start = GuardSpace.pageEdge, top = GuardSpace.md),
                )
            }
            else -> LoadingBlock("正在读取文档…")
        }
    }
}

@Composable
private fun ApiArticle(
    modules: List<ApiModule>?,
    error: String?,
    pick: ApiPick?,
    onPickRoute: (String, ApiRoute) -> Unit,
    onOpenCalls: (ApiRoute) -> Unit,
    routeDocs: MutableMap<String, String>,
    routeDocErrors: MutableMap<String, String>,
) {
    when {
        modules == null && error == null -> LoadingBlock("正在读取接口清单…")
        modules == null -> Box(Modifier.fillMaxSize()) {
            Text(
                text = "接口文档加载失败：$error",
                style = MaterialTheme.typography.bodySmall,
                color = GuardColors.Red,
                modifier = Modifier.padding(start = GuardSpace.pageEdge, top = GuardSpace.md),
            )
        }
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = DocTextMax)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = GuardSpace.pageEdge,
                        top = GuardSpace.xs,
                        end = GuardSpace.pageEdge,
                        bottom = GuardSpace.huge,
                    ),
                verticalArrangement = Arrangement.spacedBy(GuardSpace.md),
            ) {
                when (pick) {
                    null -> ApiOverview(modules, onPickRoute)
                    is ApiPick.Module -> {
                        val module = modules.firstOrNull { it.name == pick.name }
                        if (module == null) ApiOverview(modules, onPickRoute)
                        else ApiModuleDetail(module, onPickRoute)
                    }
                    is ApiPick.Route -> ApiRouteArticle(
                        route = pick.route,
                        markdown = routeDocs[pick.route.key],
                        error = routeDocErrors[pick.route.key],
                        onOpenCalls = onOpenCalls,
                    )
                }
            }
        }
    }
}

@Composable
private fun ApiOverview(modules: List<ApiModule>, onPickRoute: (String, ApiRoute) -> Unit) {
    val total = modules.sumOf { it.routes.size }
    val managed = modules.sumOf { m -> m.routes.count { it.plane == "管理面" } }
    Text("接口文档", style = MaterialTheme.typography.titleMedium, color = GuardColors.White)
    Text(
        text = "${modules.size} 个模块 · $total 条接口（管理面 $managed / 工具面 ${total - managed}）",
        style = MaterialTheme.typography.bodySmall,
        color = GuardColors.Muted,
    )
    Text(
        text = "左边按模块分组，点模块展开看它下面的接口；点具体接口看它的调用地址、入参、出参、" +
            "调用示例与调用量。行首的色点是调用频率：越亮表示近 7 天被调得越多。",
        style = MaterialTheme.typography.bodySmall,
        color = GuardColors.FgSoft,
    )
    val hot = modules.flatMap { m -> m.routes.map { m.name to it } }
        .sortedByDescending { it.second.heat }
        .take(5)
    if (hot.isNotEmpty()) {
        SectionLabel("近 7 天最热")
        hot.forEach { (module, route) ->
            RouteRow(route) { onPickRoute(module, route) }
        }
    }
}

@Composable
private fun ApiModuleDetail(module: ApiModule, onPickRoute: (String, ApiRoute) -> Unit) {
    val maxHeat = module.routes.maxOfOrNull { it.heat } ?: 0f
    Text(module.name, style = MaterialTheme.typography.titleMedium, color = GuardColors.White)
    Text(
        text = "${module.routes.size} 条接口 · ${heatLabel(maxHeat)}",
        style = MaterialTheme.typography.bodySmall,
        color = heatColor(maxHeat),
    )
    SectionLabel("这个模块的接口")
    module.routes.forEach { route ->
        RouteRow(route) { onPickRoute(module.name, route) }
    }
}

/**
 * 接口详情：正文来自守护生成的静态 md（`GET /api/v1/api-docs/md?method=&path=`），
 * 顺序是 调用地址 → 入参格式 → 出参格式 → 调用示例 → 接口基本说明；会变的调用量拼成文末数据块。
 * 改字段说明只改规格或那份 md，不用重装 App。
 *
 * 标题行右侧是调用频率（沸点/过热…），旁边一个小号「复制」——地址下面不再压一整块大按钮。
 */
@Composable
private fun ApiRouteArticle(
    route: ApiRoute,
    markdown: String?,
    error: String?,
    onOpenCalls: (ApiRoute) -> Unit,
) {
    val context = LocalContext.current
    val header: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MethodBadge(route.method)
            Spacer(Modifier.width(GuardSpace.sm))
            Text(
                text = route.path,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = GuardFonts.Mono,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = GuardColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(GuardSpace.sm))
            HeatDot(route.heat)
            Spacer(Modifier.width(GuardSpace.xs))
            Text(
                text = heatLabel(route.heat),
                style = MaterialTheme.typography.labelSmall,
                color = heatColor(route.heat),
            )
            Spacer(Modifier.width(GuardSpace.xs))
            Text(
                text = "复制",
                style = MaterialTheme.typography.labelSmall,
                color = GuardColors.Muted,
                modifier = Modifier
                    .clip(RoundedCornerShape(GuardRadius.row))
                    .clickable { copyToClipboard(context, route.key) }
                    .padding(horizontal = GuardSpace.sm, vertical = GuardSpace.xs),
            )
        }
    }
    when {
        markdown != null -> DocArticle(
            markdown = markdown,
            header = header,
            blocks = listOf(
                DocBlock.Keys(
                    "调用情况",
                    listOf(
                        DocKeyValue("累计调用", "${route.total} 次"),
                        DocKeyValue("近 7 天", "${route.recent7} 次"),
                        DocKeyValue("最近一次", route.lastUsed),
                        DocKeyValue("最近调用记录", "查看", onClick = { onOpenCalls(route) }),
                    ),
                ),
            ),
        )

        error != null -> Column(verticalArrangement = Arrangement.spacedBy(GuardSpace.sm)) {
            header()
            Text("接口正文读取失败：$error", style = MaterialTheme.typography.bodySmall, color = GuardColors.Red)
        }

        else -> Column(verticalArrangement = Arrangement.spacedBy(GuardSpace.sm)) {
            header()
            LoadingHint("正在读取接口正文…")
        }
    }
}

@Composable
private fun RouteRow(route: ApiRoute, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(GuardRadius.row))
            .background(GuardColors.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MethodBadge(route.method)
        Spacer(Modifier.width(GuardSpace.md))
        Text(
            text = route.path,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = GuardFonts.Mono),
            color = GuardColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(GuardSpace.sm))
        HeatDot(route.heat)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = GuardColors.Muted,
        modifier = Modifier.padding(top = GuardSpace.sm),
    )
}

// ---------------------------------------------------------------------------
// md 标题树
// ---------------------------------------------------------------------------

private data class MdHeading(val level: Int, val raw: String) {
    /** 左栏显示用：去掉行内标记（`**粗体**`、`` `代码` ``）。 */
    val plain: String get() = raw.replace("**", "").replace("`", "").trim()
}

private val HEADING_LINE = Regex("^(#{1,3})\\s+(.*)$")

/** 从 md 里抽标题（只取一二级），跳过 ``` 围栏里的内容——代码注释里的 # 不是标题。 */
private fun mdHeadings(markdown: String): List<MdHeading> {
    val out = ArrayList<MdHeading>()
    var fenced = false
    markdown.lineSequence().forEach { line ->
        val trimmed = line.trim()
        if (trimmed.startsWith("```")) {
            fenced = !fenced
            return@forEach
        }
        if (fenced) return@forEach
        val match = HEADING_LINE.matchEntire(trimmed) ?: return@forEach
        val level = match.groupValues[1].length
        if (level > 2) return@forEach
        out.add(MdHeading(level, match.groupValues[2].trim()))
    }
    return out
}
