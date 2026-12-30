package com.lbzz.fangcun.plugin.modules

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.ExpandableCard
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomDivider
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomSubPageList
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.guard.plugin.FangcunToolCard
import com.lbzz.guard.plugin.ModuleDevice
import com.lbzz.guard.plugin.ModuleHost
import com.lbzz.guard.plugin.ToolCardSpec
import com.lbzz.guard.plugin.collectLinesWithRetry
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class FeatureModule(
    val id: String,
    val name: String,
    val description: String,
    val required: Boolean,
    val enabled: Boolean,
    val installable: Boolean,
    val sizeBytes: Long,
    val version: String,
    val latestVersion: String,
    val updateAvailable: Boolean,
    val status: String,
    val error: String,
)

private data class DeviceModules(
    val loading: Boolean = true,
    val error: String? = null,
    val modules: List<FeatureModule> = emptyList(),
)

private fun parseModules(root: JSONObject): List<FeatureModule> {
    val arr = root.optJSONArray("modules") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        FeatureModule(
            id = o.optString("id"),
            name = o.optString("name").ifBlank { o.optString("id") },
            description = o.optString("description"),
            required = o.optBoolean("required"),
            enabled = o.optBoolean("enabled"),
            installable = o.optBoolean("installable"),
            sizeBytes = o.optLong("sizeBytes"),
            version = o.optString("version"),
            latestVersion = o.optString("latestVersion"),
            updateAvailable = o.optBoolean("updateAvailable"),
            status = o.optString("status"),
            error = o.optString("error"),
        )
    }
}

/** 模块管理热更模块：内置，页面与工具页读数都走底座 ModuleHost。 */
class ModulesModule : FangcunModule, FangcunToolCard {
    @Composable
    override fun Content(host: ModuleHost, onBack: () -> Unit) {
        ModulesScreen(host, onBack)
    }

    @Composable
    override fun ToolCard(host: ModuleHost): ToolCardSpec {
        val spec by produceState(
            initialValue = ToolCardSpec("模块", "读取中…", value = "--", icon = "tools_modules"),
            host,
        ) {
            value = try {
                val arr = host.json("/api/v1/modules").optJSONArray("modules")
                var total = 0
                var enabled = 0
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        total++
                        if (item.optBoolean("enabled")) enabled++
                    }
                }
                ToolCardSpec(
                    title = "模块",
                    description = when {
                        total == 0 -> "暂无模块"
                        enabled == total -> "全部启用"
                        else -> "${total - enabled} 个未启用"
                    },
                    value = if (total > 0) "$enabled/$total" else "--",
                    icon = "tools_modules",
                )
            } catch (e: Exception) {
                ToolCardSpec("模块", "读取失败", value = "--", warn = true, icon = "tools_modules")
            }
        }
        return spec
    }
}

/** 功能模块页：顶部设备 Tab 切换（离线置灰不可点），下方按已安装/未安装分组折叠，已安装默认收起。 */
@Composable
fun ModulesScreen(
    host: ModuleHost,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val notice = rememberFathomNotice()
    val scope = rememberCoroutineScope()
    val devices = host.devices()
    val activeId = host.activeDeviceId().ifBlank { devices.firstOrNull()?.id.orEmpty() }
    var state by remember { mutableStateOf<DeviceModules?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var pendingUninstall by remember { mutableStateOf<FeatureModule?>(null) }
    var installedOpen by remember(activeId) { mutableStateOf(false) }
    var availableOpen by remember(activeId) { mutableStateOf(true) }

    suspend fun load() {
        val result = runCatching {
            parseModules(host.jsonForDevice(activeId, "/api/v1/modules"))
        }
        state = result.fold(
            onSuccess = { DeviceModules(loading = false, modules = it) },
            onFailure = {
                DeviceModules(
                    loading = false,
                    error = it.message?.takeIf { msg -> msg.isNotBlank() } ?: "读取失败",
                )
            },
        )
        refreshing = false
    }

    val editableModules = state?.modules.orEmpty().filter { it.installable }
    val installedModules = editableModules.filter { it.enabled }
    val availableModules = editableModules.filter { !it.enabled }
    val installedNeedsAttention = installedModules.any { it.status != "ready" }

    LaunchedEffect(activeId, installedNeedsAttention) {
        if (installedNeedsAttention) installedOpen = true
    }

    LaunchedEffect(activeId) {
        state = DeviceModules(loading = true)
        load()
        host.collectLinesWithRetry("/api/v1/modules/events", deviceId = activeId) { load() }
    }

    fun toggle(module: FeatureModule, want: Boolean) {
        if (busyId != null) return
        busyId = module.id
        scope.launch {
            try {
                val root = host.jsonForDevice(
                    deviceId = activeId,
                    path = "/api/v1/modules/${module.id}",
                    method = "PUT",
                    body = JSONObject().put("enabled", want).toString(),
                )
                val updated = root.optJSONObject("module")
                val enabled = updated?.optBoolean("enabled", want) ?: want
                val status = updated?.optString("status").orEmpty()
                val error = updated?.optString("error").orEmpty()
                state = state?.copy(
                    modules = state?.modules.orEmpty().map {
                        if (it.id == module.id) {
                            it.copy(enabled = enabled, status = status, error = error)
                        } else {
                            it
                        }
                    },
                )
            } catch (t: Throwable) {
                notice.show(
                    "${module.name}操作失败：${t.message?.takeIf { it.isNotBlank() } ?: "无响应"}",
                    true,
                )
            } finally {
                busyId = null
            }
        }
    }

    fun update(module: FeatureModule) {
        if (busyId != null) return
        busyId = module.id
        scope.launch {
            try {
                val root = host.jsonForDevice(
                    deviceId = activeId,
                    path = "/api/v1/modules/${module.id}/update",
                    method = "POST",
                    body = "{}",
                )
                val updated = root.optJSONObject("module")
                val status = updated?.optString("status").orEmpty()
                val error = updated?.optString("error").orEmpty()
                state = state?.copy(
                    modules = state?.modules.orEmpty().map {
                        if (it.id == module.id) {
                            it.copy(status = status, error = error, updateAvailable = false)
                        } else {
                            it
                        }
                    },
                )
            } catch (t: Throwable) {
                notice.show(
                    "${module.name}更新失败：${t.message?.takeIf { it.isNotBlank() } ?: "无响应"}",
                    true,
                )
            } finally {
                busyId = null
            }
        }
    }

    FathomSubPage(
        title = "功能模块",
        onBack = onBack,
        modifier = modifier,
        refreshing = refreshing,
        onRefresh = {
            if (!refreshing) {
                refreshing = true
                scope.launch { load() }
            }
        },
    ) { topInset ->
        Box(Modifier.fillMaxSize()) {
            FathomSubPageList(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = FathomSpace.pageEdge,
                    end = FathomSpace.pageEdge,
                    top = topInset + FathomSpace.md,
                    bottom = FathomSpace.xxxl,
                ),
            ) {
                item(key = "device-tabs") {
                    DeviceTabs(
                        devices = devices,
                        activeId = activeId,
                        onSelect = { device ->
                            scope.launch { host.selectDevice(device.id) }
                        },
                    )
                }
                val dm = state
                when {
                    dm == null || dm.loading -> item(key = "loading") {
                        FathomListCard(title = "读取中…")
                    }
                    dm.error != null -> item(key = "error") {
                        FathomListCard(
                            title = "读取失败",
                            subtitle = dm.error,
                            subtitleColor = FathomColors.MutedDim,
                        )
                    }
                    dm.modules.isEmpty() -> item(key = "empty") {
                        FathomListCard(title = "暂无功能模块")
                    }
                    else -> {
                        val fixed = dm.modules.filter { !it.installable }
                        if (fixed.isNotEmpty()) {
                            item(key = "modules-fixed") { FixedModulesCard(modules = fixed) }
                        }
                        if (installedModules.isNotEmpty()) {
                            item(key = "modules-installed") {
                                ModuleGroupCard(
                                    title = "已安装 ${installedModules.size}",
                                    expanded = installedOpen,
                                    onToggle = { installedOpen = !installedOpen },
                                    modules = installedModules,
                                    busyId = busyId,
                                    onInstall = { module ->
                                        installedOpen = true
                                        toggle(module, true)
                                    },
                                    onUpdate = { module -> update(module) },
                                    onUninstall = { module -> pendingUninstall = module },
                                )
                            }
                        }
                        if (availableModules.isNotEmpty()) {
                            item(key = "modules-available") {
                                ModuleGroupCard(
                                    title = "未安装 ${availableModules.size}",
                                    expanded = availableOpen,
                                    onToggle = { availableOpen = !availableOpen },
                                    modules = availableModules,
                                    busyId = busyId,
                                    onInstall = { module ->
                                        installedOpen = true
                                        toggle(module, true)
                                    },
                                    onUpdate = { module -> update(module) },
                                    onUninstall = { module -> pendingUninstall = module },
                                )
                            }
                        }
                    }
                }
            }
            FathomNoticeHost(
                state = notice,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    pendingUninstall?.let { module ->
        FathomDialog(
            onDismiss = { pendingUninstall = null },
            title = "卸载${module.name}",
            message = buildString {
                append("将从本机删除已下载的内容")
                if (module.sizeBytes > 0) append("（${formatBytes(module.sizeBytes)}）")
                append("，之后可重新安装")
            },
            confirm = FathomDialogAction(
                label = "卸载",
                tone = FathomButtonTone.Danger,
                onClick = {
                    pendingUninstall = null
                    toggle(module, false)
                },
            ),
            cancel = FathomDialogAction(
                label = "取消",
                tone = FathomButtonTone.Transparent,
                onClick = { pendingUninstall = null },
            ),
        )
    }
}

/** 设备切换 Tab：等宽两段式胶囊，选中项强调浅底，离线项压灰且不接收点按。 */
@Composable
private fun DeviceTabs(
    devices: List<ModuleDevice>,
    activeId: String,
    onSelect: (ModuleDevice) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.CardInner.copy(alpha = 0.45f))
            .border(1.dp, FathomColors.BorderSoft, RoundedCornerShape(FathomRadius.pill))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        devices.forEach { device ->
            val online = device.online
            val selected = device.id == activeId
            val bg by animateColorAsState(
                targetValue = if (selected && online) FathomColors.AccentSoft else FathomColors.Track.copy(alpha = 0f),
                label = "deviceTabBg",
            )
            val fg by animateColorAsState(
                targetValue = when {
                    !online -> FathomColors.MutedDim
                    selected -> FathomColors.AccentHi
                    else -> FathomColors.Muted
                },
                label = "deviceTabFg",
            )
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(FathomRadius.pill))
                    .background(bg)
                    .clickable(enabled = online && !selected, role = Role.Tab) { onSelect(device) }
                    .padding(vertical = FathomSpace.sm),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = device.name,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 内置能力只在第一张小卡里一句话带过，不逐项展开。 */
@Composable
private fun FixedModulesCard(modules: List<FeatureModule>) {
    FathomCard {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        ) {
            Text(
                text = "内置能力",
                style = MaterialTheme.typography.labelMedium,
                color = FathomColors.Muted,
            )
            Spacer(Modifier.height(FathomSpace.xs))
            Text(
                text = "对话、记忆、环境等 ${modules.size} 项基础能力随底座内置，无需安装或卸载",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
        }
    }
}

/** 可折叠模块分组：标头显示组名与数量，抽屉里逐行列清模块与操作。 */
@Composable
private fun ModuleGroupCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modules: List<FeatureModule>,
    busyId: String?,
    onInstall: (FeatureModule) -> Unit,
    onUpdate: (FeatureModule) -> Unit,
    onUninstall: (FeatureModule) -> Unit,
) {
    ExpandableCard(
        title = title,
        expanded = expanded,
        onToggle = onToggle,
    ) {
        Column(Modifier.fillMaxWidth()) {
            modules.forEachIndexed { index, module ->
                if (index > 0) FathomDivider(modifier = Modifier.padding(vertical = FathomSpace.xs))
                ModuleRow(
                    module = module,
                    busy = busyId == module.id,
                    onInstall = { onInstall(module) },
                    onUpdate = { onUpdate(module) },
                    onUninstall = { onUninstall(module) },
                    horizontalPadding = 0.dp,
                    verticalPadding = FathomSpace.sm,
                )
            }
        }
    }
}

@Composable
private fun ModuleRow(
    module: FeatureModule,
    busy: Boolean,
    onInstall: () -> Unit,
    onUpdate: () -> Unit,
    onUninstall: () -> Unit,
    horizontalPadding: Dp = FathomSpace.lg,
    verticalPadding: Dp = FathomSpace.md,
) {
    val meta = ArrayList<String>()
    if (module.version.isNotBlank()) meta += "版本 ${module.version}"
    if (module.installable && module.sizeBytes > 0) {
        meta += "大小 ${formatBytes(module.sizeBytes)}"
    }
    val parts = ArrayList<String>()
    if (module.description.isNotBlank()) parts += module.description
    if (module.updateAvailable && module.latestVersion.isNotBlank()) {
        parts += "可更新至 ${module.latestVersion}"
    }
    when (module.status) {
        "installing" -> parts += "下载中"
        "missing" -> parts += "包文件缺失"
        "failed" -> parts += "安装失败：${module.error.ifBlank { "未知错误" }}"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = module.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.width(FathomSpace.sm))
                    Text(
                        text = meta.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Muted,
                        maxLines = 1,
                    )
                }
            }
            if (parts.isNotEmpty()) {
                Text(
                    text = parts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(top = FathomSpace.xxs),
                )
            }
        }
        Spacer(Modifier.width(FathomSpace.md))
        when {
            module.required -> FathomChip(text = "必需", tone = FathomChipTone.Neutral)
            !module.installable -> FathomChip(text = "内置", tone = FathomChipTone.Neutral)
            module.status == "installing" -> FathomButton(
                text = "下载中…",
                onClick = {},
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Ghost,
                enabled = false,
            )
            module.status == "failed" -> FathomButton(
                text = "重试",
                onClick = onInstall,
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Primary,
                enabled = !busy,
            )
            module.enabled && module.updateAvailable && module.status == "ready" -> FathomButton(
                text = "更新",
                onClick = onUpdate,
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Primary,
                enabled = !busy,
            )
            module.enabled -> FathomButton(
                text = "卸载",
                onClick = onUninstall,
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Danger,
                enabled = !busy,
            )
            else -> FathomButton(
                text = "安装",
                onClick = onInstall,
                size = FathomButtonSize.Small,
                tone = FathomButtonTone.Primary,
                enabled = !busy,
            )
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / 1073741824.0)
    bytes >= 1L shl 20 -> String.format("%.0f MB", bytes / 1048576.0)
    bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
