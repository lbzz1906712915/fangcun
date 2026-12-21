package com.lbzz.componentlibrary.docs

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.R
import com.lbzz.guard.components.FathomBackdrop
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.fathomOverflowFade
import com.lbzz.guard.components.FathomDrawerSide
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomSideNav
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomToggleSwitch
import com.lbzz.guard.components.fathomBackdropSource
import com.lbzz.guard.components.fathomSidebarSwipe
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.LoadingHint
import com.lbzz.guard.components.MarkdownView
import kotlinx.coroutines.launch
import org.json.JSONObject

/** 左栏宽度：平板固定这一档，跟正文之间一条 1dp 分隔线。 */
private val ApiNavWidth = 260.dp

/** 右栏当前看的东西：没有选择时是总览，点模块看模块，点接口看接口。 */
internal sealed interface ApiPick {
    data class Module(val name: String) : ApiPick
    data class Route(val module: String, val route: ApiRoute) : ApiPick
}

/**
 * 「接口」页：左边模块 / 接口两级树，右边接口正文。
 *
 * 2026-11-16 改版：页面标题与板块切换交给 App 侧边栏，这里顶部只剩侧边栏开关；
 * 正文从一整篇 md 拆成一张张卡片——入参、出参、示例、说明各一张，末尾是调用情况。
 * 调用地址只在标题行露路径（不写基址：地址由守护下发，局域网优先、失败退隧道）；
 * 标题行的「复制地址」点完会变蓝提示「已复制」。
 *
 * 接口行右侧的外网开关是服务端状态（`POST /api/v1/tunnel/route`），不是端上偏好：
 * 开着这条接口带设备标识就能从外网直接调，关着只在本机回环与局域网可用。
 *
 * 会变的数据不进静态文件：调用频率在标题行右侧，调用情况是文末卡片，都取 `/api/v1/api-docs`。
 *
 * 从首页「中枢」卡进来是总览：模块默认收起，点了再展开。
 */
@Composable
internal fun ApiDocsScreen(
    base: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalConfiguration.current.screenWidthDp.dp < FathomBreakpoint.tablet
    var modules by remember { mutableStateOf<List<ApiModule>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pick by remember { mutableStateOf<ApiPick?>(null) }
    var openModules by remember { mutableStateOf(setOf<String>()) }
    var calls by remember { mutableStateOf<ApiRoute?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshToken by remember { mutableStateOf(0) }
    var phoneNav by remember { mutableStateOf(false) }
    // 隧道开关：状态在守护那边，这里只记「正在切哪一条」与上次失败原因，不做本地持久化。
    var tunnelBusy by remember { mutableStateOf<String?>(null) }
    var tunnelError by remember { mutableStateOf<String?>(null) }
    val tunnelScope = rememberCoroutineScope()
    val articleScroll = rememberScrollState()

    // 接口正文缓存：正文是守护生成的静态 md，按 `METHOD path` 缓存
    val routeDocs = remember { mutableStateMapOf<String, String>() }
    val routeDocErrors = remember { mutableStateMapOf<String, String>() }

    suspend fun loadApi() {
        runCatching { parseApiDocs(DocsApi.json("/api/v1/api-docs")) }
            .onSuccess { modules = it; error = null }
            .onFailure { error = it.message ?: "读取失败" }
    }

    /** 开关切成功后同步本地清单，不重拉整份文档；详情页那条也一起换新。 */
    fun applyTunnel(key: String, allowed: Boolean) {
        modules = modules?.map { mod ->
            mod.copy(routes = mod.routes.map { r -> if (r.key == key) r.copy(tunnel = allowed) else r })
        }
        pick = (pick as? ApiPick.Route)?.let { now ->
            if (now.route.key == key) ApiPick.Route(now.module, now.route.copy(tunnel = allowed)) else now
        }
        calls = calls?.let { if (it.key == key) it.copy(tunnel = allowed) else it }
    }

    val onTunnel: (ApiRoute, Boolean) -> Unit = { route, allowed ->
        if (tunnelBusy == null) {
            tunnelBusy = route.key
            tunnelError = null
            tunnelScope.launch {
                runCatching { DocsApi.setTunnel(route.method, route.path, allowed) }
                    .onSuccess { applyTunnel(route.key, allowed) }
                    .onFailure { tunnelError = "这条接口的开关没切成功：${it.message ?: "请求失败"}" }
                tunnelBusy = null
            }
        }
    }

    LaunchedEffect(refreshToken, base) {
        loadApi()
        routeDocs.clear()
        routeDocErrors.clear()
        refreshing = false
    }

    // 选接口时回到正文顶部，别停在上一条的滚动位置
    LaunchedEffect(pick) {
        articleScroll.scrollTo(0)
    }

    val detailRoute = (pick as? ApiPick.Route)?.route
    LaunchedEffect(detailRoute?.key, refreshToken, base) {
        val route = detailRoute ?: return@LaunchedEffect
        if (routeDocs.containsKey(route.key)) return@LaunchedEffect
        runCatching {
            DocsApi.json(
                "/api/v1/api-docs/md?method=${Uri.encode(route.method)}&path=${Uri.encode(route.path)}",
            ).optString("markdown")
        }
            .onSuccess { text ->
                if (text.isBlank()) routeDocErrors[route.key] = "这条接口还没有正文"
                else routeDocs[route.key] = text
            }
            .onFailure { routeDocErrors[route.key] = it.message ?: "读取失败" }
    }

    // 中枢内部是「总览 → 模块 → 接口」三层：返回一律只退一层，不一步跳出去（2026-11-30 用户定）。
    // 接口那层退到它所属模块，模块那层退到总览；总览再按才交给外层回首页。
    val goBack: () -> Unit = {
        pick = when (val now = pick) {
            is ApiPick.Route -> modules?.firstOrNull { m -> m.routes.any { it.key == now.route.key } }
                ?.let { ApiPick.Module(it.name) }
            is ApiPick.Module, null -> null
        }
    }
    // 页头左上角换成返回键的那一层：模块与接口都是点进去的一层，总览不显示
    val depth = when (pick) {
        null -> 0
        is ApiPick.Module -> 1
        is ApiPick.Route -> 2
    }

    // 系统返回键与页头的返回键同一动作：先收手机档的模块目录浮层，再退层级
    BackHandler(enabled = phoneNav || depth > 0) {
        if (phoneNav) phoneNav = false else goBack()
    }

    val page: @Composable () -> Unit = {
        DocsPageScaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = { backdrop, onHeightChanged ->
                DevTopBar(
                    title = "中枢",
                    onBack = if (depth > 0) goBack else onBack,
                    backdrop = backdrop,
                    onHeightChanged = onHeightChanged,
                    actions = {
                        if (compact) {
                            FathomIconButton(
                                icon = painterResource(R.drawable.ic_list),
                                contentDescription = if (phoneNav) "收起功能模块目录" else "展开功能模块目录",
                                active = phoneNav,
                                onClick = { phoneNav = !phoneNav },
                                size = FathomButtonSize.Small,
                                shape = FathomButtonShape.Square,
                            )
                        }
                    },
                )
            },
        ) { topInset, backdrop ->
            ApiArticle(
                modules = modules,
                error = error,
                pick = pick,
                scroll = articleScroll,
                routeDocs = routeDocs,
                routeDocErrors = routeDocErrors,
                onPickModule = { pick = ApiPick.Module(it) },
                onPickRoute = { module, route -> pick = ApiPick.Route(module, route) },
                onOpenCalls = { calls = it },
                onTunnel = onTunnel,
                tunnelBusy = tunnelBusy,
                tunnelError = tunnelError,
                topInset = topInset,
                backdrop = backdrop,
            )
        }
    }

    Box(modifier.fillMaxSize()) {
        FathomPullRefresh(
            refreshing = refreshing,
            onRefresh = {
                refreshing = true
                refreshToken++
            },
            // 手机档：往左划拉出右侧模块目录，往右划推回去（全 App 同一口径）。
            // 这页没有左侧栏：右划不接（onOpenStart 不传），交给外层去拉出主侧栏。
            modifier = Modifier
                .fillMaxSize()
                .fathomSidebarSwipe(
                    startOpen = false,
                    endOpen = phoneNav,
                    onOpenEnd = { phoneNav = true },
                    onClose = { phoneNav = false },
                    enabled = compact,
                ),
        ) {
            // 平板：模块树常驻右栏。整页放进正文栏，页头与接口正文才落在同一条左栏
            if (compact) {
                page()
            } else {
                FathomSideNav(
                    side = FathomDrawerSide.End,
                    width = ApiNavWidth,
                    nav = {
                        ApiNavPane(
                            modules = modules,
                            error = error,
                            pick = pick,
                            openModules = openModules,
                            onModule = { name ->
                                pick = ApiPick.Module(name)
                                openModules = if (name in openModules) openModules - name else openModules + name
                            },
                            onRoute = { module, route ->
                                pick = ApiPick.Route(module, route)
                                openModules = openModules + module
                            },
                            onTunnel = onTunnel,
                            tunnelBusy = tunnelBusy,
                        )
                    },
                    content = page,
                )
            }

            calls?.let { route -> ApiCallsDialog(route) { calls = null } }
        }
        // 手机：模块树是与 App 侧栏同一套的浮层侧栏，通高贴边、盖住顶栏。
        // 它挂在整页最外层（下拉刷新之外），不缩在正文栏里，否则右边空一截、上面被页头压住
        if (compact) {
            DocsPageSidePanel(
                visible = phoneNav,
                onDismiss = { phoneNav = false },
                panel = {
                    ApiNavPane(
                        modules = modules,
                        error = error,
                        pick = pick,
                        openModules = openModules,
                        onModule = { name ->
                            pick = ApiPick.Module(name)
                            openModules = if (name in openModules) openModules - name else openModules + name
                        },
                        onRoute = { module, route ->
                            pick = ApiPick.Route(module, route)
                            openModules = openModules + module
                            phoneNav = false
                        },
                        onTunnel = onTunnel,
                        tunnelBusy = tunnelBusy,
                    )
                },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 左栏
// ---------------------------------------------------------------------------

@Composable
private fun ApiNavPane(
    modules: List<ApiModule>?,
    error: String?,
    pick: ApiPick?,
    openModules: Set<String>,
    onModule: (String) -> Unit,
    onRoute: (String, ApiRoute) -> Unit,
    onTunnel: (ApiRoute, Boolean) -> Unit,
    tunnelBusy: String?,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = FathomSpace.md, vertical = FathomSpace.md),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
    ) {
        if (modules == null) {
            item { NavHint(error?.let { "接口清单加载失败：$it" } ?: "正在读取接口清单…") }
        } else {
            modules.forEach { module ->
                item(key = "m:${module.name}") {
                    NavRow(
                        text = module.name,
                        selected = (pick as? ApiPick.Module)?.name == module.name,
                        trailingCount = module.routes.size,
                        opened = module.name in openModules,
                        onClick = { onModule(module.name) },
                    )
                }
                if (module.name in openModules) {
                    items(module.routes, key = { "r:${module.name}:${it.key}" }) { route ->
                        NavRow(
                            text = "${route.method} ${route.path}",
                            selected = (pick as? ApiPick.Route)?.route?.key == route.key,
                            depth = 1,
                            mono = true,
                            tunnel = route.tunnel,
                            tunnelBusy = tunnelBusy == route.key,
                            tunnelLocked = route.tunnelLocked,
                            onTunnel = { on -> onTunnel(route, on) },
                            onClick = { onRoute(module.name, route) },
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
        style = MaterialTheme.typography.bodySmall,
        color = FathomColors.Muted,
        modifier = Modifier.padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm),
    )
}

@Composable
private fun NavRow(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    depth: Int = 0,
    mono: Boolean = false,
    trailingCount: Int? = null,
    opened: Boolean? = null,
    /** 非 null 就是接口行：右侧摆一个外网开关（点它不选中这一行，只切这条接口）。 */
    tunnel: Boolean? = null,
    tunnelBusy: Boolean = false,
    tunnelLocked: Boolean = false,
    onTunnel: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (selected) FathomColors.Panel else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(
                start = FathomSpace.md + (depth * 12).dp,
                top = FathomSpace.sm,
                end = FathomSpace.md,
                bottom = FathomSpace.sm,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = if (mono) {
                MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono)
            } else {
                MaterialTheme.typography.bodySmall.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
            },
            color = if (selected) FathomColors.AccentHi else FathomColors.FgSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailingCount != null) {
            Text(
                text = trailingCount.toString(),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                color = FathomColors.MutedDim,
            )
            Spacer(Modifier.width(FathomSpace.xs))
        }
        if (opened != null) {
            Text(
                text = if (opened) "▾" else "▸",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Muted,
            )
        }
        if (tunnel != null) {
            Spacer(Modifier.width(FathomSpace.xs))
            FathomToggleSwitch(
                checked = tunnel,
                // 连接/自述入口固定开（关了就再也连不回来）；正在切的那一条先按住
                onCheckedChange = if (tunnelLocked || tunnelBusy) null else onTunnel,
                enabled = !tunnelLocked && !tunnelBusy,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 右栏
// ---------------------------------------------------------------------------

@Composable
private fun ApiArticle(
    modules: List<ApiModule>?,
    error: String?,
    pick: ApiPick?,
    scroll: androidx.compose.foundation.ScrollState,
    routeDocs: Map<String, String>,
    routeDocErrors: Map<String, String>,
    onPickModule: (String) -> Unit,
    onPickRoute: (String, ApiRoute) -> Unit,
    onOpenCalls: (ApiRoute) -> Unit,
    onTunnel: (ApiRoute, Boolean) -> Unit,
    tunnelBusy: String?,
    tunnelError: String?,
    topInset: Dp,
    backdrop: FathomBackdrop?,
) {
    when {
        modules == null && error == null -> LoadingBlock("正在读取接口清单…")
        modules == null -> Box(Modifier.fillMaxSize()) {
            Text(
                text = "接口文档加载失败：$error",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Red,
                modifier = Modifier.padding(start = FathomSpace.pageEdge, top = topInset + FathomSpace.md),
            )
        }
        else -> Column(
            Modifier
                .fillMaxSize()
                .fathomOverflowFade(scroll)
                .verticalScroll(scroll)
                .then(if (backdrop != null) Modifier.fathomBackdropSource(backdrop) else Modifier)
                .padding(top = topInset + DocsLayout.headerToBody, bottom = FathomSpace.huge),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            if (tunnelError != null) {
                Text(
                    text = tunnelError,
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Red,
                )
            }
            when (pick) {
                null -> ApiOverview(modules, onPickModule, onPickRoute)
                is ApiPick.Module -> {
                    val module = modules.firstOrNull { it.name == pick.name }
                    if (module == null) ApiOverview(modules, onPickModule, onPickRoute)
                    else ApiModuleDetail(module, onPickRoute, onTunnel, tunnelBusy)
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

@Composable
private fun ApiOverview(
    modules: List<ApiModule>,
    onPickModule: (String) -> Unit,
    onPickRoute: (String, ApiRoute) -> Unit,
) {
    val total = modules.sumOf { it.routes.size }
    val managed = modules.sumOf { m -> m.routes.count { it.plane == "管理面" } }
    Text("功能模块", style = MaterialTheme.typography.titleMedium, color = FathomColors.White)
    Text(
        text = "${modules.size} 个功能模块 · $total 条接口（管理面 $managed / 工具面 ${total - managed}）",
        style = MaterialTheme.typography.bodySmall,
        color = FathomColors.Muted,
    )
    Text(
        text = "左边按功能模块分组，点模块展开看它下面的接口；点具体接口看它的调用地址、入参、出参与调用示例。" +
            "调用量按功能模块统计，不给单条接口排热度。",
        style = MaterialTheme.typography.bodyMedium,
        color = FathomColors.FgSoft,
    )
    Text(
        text = "每条接口右边的开关是它的外网开关：开着，带着设备标识就能从外网直接调这一条；" +
            "关着，只在本机或家里局域网能用。连接探测、接口清单与开关接口固定开着，免得在外网改错一条就再也连不回来。",
        style = MaterialTheme.typography.bodySmall,
        color = FathomColors.Muted,
    )
    // 功能维度统计：模块近 7 天调用量排序，条长按最高者取比例；没调用过的模块不进榜
    val ranked = modules
        .map { m -> m to m.routes.sumOf { it.recent7 } }
        .filter { it.second > 0 }
        .sortedByDescending { it.second }
    if (ranked.isNotEmpty()) {
        val peak = ranked.first().second
        SectionLabel("近 7 天功能使用")
        ranked.forEach { (module, recent) ->
            ModuleStatRow(module, recent, peak) { onPickModule(module.name) }
        }
    }
}

@Composable
private fun ModuleStatRow(
    module: ApiModule,
    recent: Int,
    peak: Int,
    onClick: () -> Unit,
) {
    val total = module.routes.sumOf { it.total }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = module.name,
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "近 7 天 $recent 次",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.Accent,
            )
        }
        // 条长＝该模块占榜首的比例，只做体量对比，不引入热度分级
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(FathomColors.Track),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(if (peak > 0) recent.toFloat() / peak else 0f)
                    .height(3.dp)
                    .background(FathomColors.Accent),
            )
        }
        Text(
            text = "${module.routes.size} 条接口 · 累计 $total 次",
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.Muted,
        )
    }
}

@Composable
private fun ApiModuleDetail(
    module: ApiModule,
    onPickRoute: (String, ApiRoute) -> Unit,
    onTunnel: (ApiRoute, Boolean) -> Unit,
    tunnelBusy: String?,
) {
    val recent = module.routes.sumOf { it.recent7 }
    val total = module.routes.sumOf { it.total }
    Text(module.name, style = MaterialTheme.typography.titleMedium, color = FathomColors.White)
    Text(
        text = "${module.routes.size} 条接口 · 近 7 天 $recent 次 · 累计 $total 次",
        style = MaterialTheme.typography.bodySmall,
        color = FathomColors.Muted,
    )
    SectionLabel("这个模块的接口")
    module.routes.forEach { route ->
        RouteRow(
            route = route,
            tunnelBusy = tunnelBusy == route.key,
            onTunnel = { on -> onTunnel(route, on) },
            onClick = { onPickRoute(module.name, route) },
        )
    }
}

/**
 * 接口详情：标题行（方法 + 路径 + 调用量 + 复制）之后，一段一张卡片——
 * 调用地址的路径挂在标题行里（不含基址：地址由守护下发，局域网优先、失败退隧道），其余段落来自守护生成的静态 md。
 */
@Composable
private fun ApiRouteArticle(
    route: ApiRoute,
    markdown: String?,
    error: String?,
    onOpenCalls: (ApiRoute) -> Unit,
) {
    // 每张卡都能收起；收起状态按接口记，切到别的接口重来
    val closed = remember(route.key) { mutableStateMapOf<String, Boolean>() }
    val header: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MethodBadge(route.method)
            Spacer(Modifier.width(FathomSpace.sm))
            Text(
                text = route.path,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FathomFonts.Mono,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(FathomSpace.sm))
            Text(
                text = "近 7 天 ${route.recent7} 次 · 累计 ${route.total} 次",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Muted,
            )
            // 只复制路径这段（基址由设置页管，地址里不写死在前面）
            CopyChip(
                text = route.path,
                modifier = Modifier.padding(start = FathomSpace.xs),
                label = "复制地址",
            )
        }
    }

    header()

    when {
        markdown != null -> {
            val sections = remember(markdown) { splitApiSections(markdown) }
            sections.forEach { section ->
                val body = section.body.trim()
                val open = closed[section.title] != true
                when {
                    // 地址在标题行里（含复制），正文这段不再出卡
                    section.title == "调用地址" -> Unit

                    // 只有标题没有内容的段不摆空卡（入参/出参常为空）
                    body.isEmpty() -> Unit

                    else -> DocSectionCard(
                        title = displaySectionTitle(section.title),
                        expanded = open,
                        onToggle = { closed[section.title] = open },
                    ) {
                        // 基址只在「设置」里配：正文不显示不带基址，示例里的 `{{base}}` 也抹成空，
                        // 全篇只留路径（复制地址同样只复制路径）
                        MarkdownView(withBase(body, ""))
                    }
                }
            }
            CallsCard(
                route = route,
                expanded = closed["调用情况"] != true,
                onToggle = { closed["调用情况"] = closed["调用情况"] != true },
                onOpenCalls = onOpenCalls,
            )
        }

        error != null -> FathomCard {
            Text(
                text = "接口正文读取失败：$error",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Red,
                modifier = Modifier.padding(FathomSpace.lg),
            )
        }

        else -> Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        ) {
            LoadingHint("正在读取接口正文…")
        }
    }
}

/** 调用情况卡：会变的用量数据不进静态 md，这里用清单数据现拼。 */
@Composable
private fun CallsCard(
    route: ApiRoute,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenCalls: (ApiRoute) -> Unit,
) {
    DocSectionCard(title = "调用情况", expanded = expanded, onToggle = onToggle) {
        CallLine("累计调用", "${route.total} 次")
        CallLine("近 7 天", "${route.recent7} 次")
        CallLine("最近一次", route.lastUsed)
        CallLine("最近调用记录", "查看", accent = true, onClick = { onOpenCalls(route) })
    }
}

@Composable
private fun CallLine(label: String, value: String, accent: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
            .padding(vertical = FathomSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.MutedDim,
            modifier = Modifier.width(96.dp),
        )
        Spacer(Modifier.width(FathomSpace.sm))
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = if (accent) FathomColors.Accent else FathomColors.FgSoft,
            modifier = Modifier.weight(1f),
        )
        if (onClick != null) {
            Text("›", style = MaterialTheme.typography.labelSmall, color = FathomColors.Muted)
        }
    }
}

/** 一段一张卡：点标头收起/展开，收起态只留标题行（「全部小模块支持收起」）。 */
@Composable
private fun DocSectionCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    FathomCard {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = FathomColors.White,
                    modifier = Modifier.weight(1f),
                )
                if (trailing != null) trailing()
                Spacer(Modifier.width(FathomSpace.xs))
                Text(
                    text = if (expanded) "▾" else "▸",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.Muted,
                )
            }
            if (expanded) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = FathomSpace.lg, end = FathomSpace.lg, bottom = FathomSpace.md),
                ) {
                    content()
                }
            }
        }
    }
}

/** 段标题显示口径：格式类旧标题收短成「入参 / 出参 / 说明」，其余照 md 原样。 */
private fun displaySectionTitle(raw: String): String = when (raw) {
    "入参格式" -> "入参"
    "出参格式" -> "出参"
    "接口基本说明" -> "说明"
    else -> raw
}

/** md 里一段：`### 标题` 到下一个 `###` 之间的正文。 */
private data class ApiSection(val title: String, val body: String)

private val SectionHead = Regex("^###\\s+(.+)$")

private fun splitApiSections(markdown: String): List<ApiSection> {
    val out = ArrayList<ApiSection>()
    var title: String? = null
    val buf = StringBuilder()
    markdown.lineSequence().forEach { line ->
        val match = SectionHead.matchEntire(line.trim())
        if (match != null) {
            if (title != null) out.add(ApiSection(title.orEmpty(), buf.toString().trim()))
            title = match.groupValues[1].trim()
            buf.setLength(0)
        } else if (title != null) {
            buf.append(line).append('\n')
        }
    }
    if (title != null) out.add(ApiSection(title.orEmpty(), buf.toString().trim()))
    return out
}

@Composable
private fun RouteRow(
    route: ApiRoute,
    tunnelBusy: Boolean,
    onTunnel: (Boolean) -> Unit,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MethodBadge(route.method)
        Spacer(Modifier.width(FathomSpace.md))
        Text(
            text = route.path,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(FathomSpace.xs))
        FathomToggleSwitch(
            checked = route.tunnel,
            onCheckedChange = if (route.tunnelLocked || tunnelBusy) null else onTunnel,
            enabled = !route.tunnelLocked && !tunnelBusy,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = FathomColors.Muted,
        modifier = Modifier.padding(top = FathomSpace.sm),
    )
}
