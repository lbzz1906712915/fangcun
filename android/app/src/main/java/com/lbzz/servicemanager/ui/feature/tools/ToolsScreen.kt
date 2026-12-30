package com.lbzz.servicemanager.ui.feature.tools

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomGridSlot
import com.lbzz.guard.components.FathomReorderGrid
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.guard.plugin.FangcunToolCard
import com.lbzz.guard.plugin.ToolCardSpec
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.plugin.GuardModuleHost
import com.lbzz.servicemanager.plugin.PluginManager
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.shell.LocalGuardNav
import com.lbzz.servicemanager.ui.shell.Route
import com.lbzz.servicemanager.ui.shell.SidebarCard
import com.lbzz.servicemanager.ui.shell.SidebarDock
import com.lbzz.servicemanager.ui.shell.ToolSlot
import com.lbzz.servicemanager.ui.shell.ToolSlots
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TOOLS_PREFS = "guard_tools_order"
private const val TOOLS_ORDER_KEY = "slots"

/** 工具子页面：卡片支持长按拖拽换序，顺序按本机偏好保存；卡片内容与读数取热更模块包。 */
@Composable
fun ToolsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val nav = LocalGuardNav.current
    GuardChannel.revision
    val pluginRevision = PluginManager.revision
    var syncTick by remember { mutableIntStateOf(0) }
    var reopenTick by remember { mutableIntStateOf(0) }
    val topId = nav.top?.id
    LaunchedEffect(topId) { if (topId == "tools") reopenTick++ }
    LaunchedEffect(Unit) {
        SidebarDock.load()
        withContext(Dispatchers.IO) { runCatching { PluginManager.sync(context) } }
        syncTick++
    }
    val installed = SidebarDock.installed.orEmpty()
    val slots = ToolSlots.filter { it.moduleId in installed }
    val slotById = slots.associateBy { it.id }
    val ids = slots.map { it.id }
    val prefs = remember(context) { context.getSharedPreferences(TOOLS_PREFS, Context.MODE_PRIVATE) }
    var saved by remember {
        mutableStateOf(parseSavedSlots(prefs.getString(TOOLS_ORDER_KEY, "").orEmpty()))
    }
    var editing by remember { mutableStateOf(false) }
    val sharedKey = pluginRevision * 1000 + syncTick

    GuardSubPage(title = "工具", onBack = onBack, modifier = modifier) { topInset ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= FathomBreakpoint.tablet
            val columns = if (wide) 3 else 1
            val gridSlots = normalizeSlots(saved, ids, columns)
            Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState(), enabled = !editing)
                        .padding(top = topInset + FathomSpace.md),
                ) {
                    FathomReorderGrid(
                        slots = gridSlots,
                        editing = editing,
                        onEditingChange = { editing = it },
                        onSlotsChange = { next ->
                            val clean = if (columns == 1) next.map { it.copy(column = 1) } else next
                            saved = clean.map { it.id to it.column }
                            prefs.edit()
                                .putString(TOOLS_ORDER_KEY, clean.joinToString(";") { "${it.id}:${it.column}" })
                                .apply()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = FathomSpace.pageEdge),
                        columns = columns,
                    ) { id ->
                        val slot = slotById[id]
                        if (slot != null) {
                            ToolCardHost(
                                slot = slot,
                                editing = editing,
                                refreshKey = reopenTick,
                                sharedKey = sharedKey,
                                onClick = { title -> nav.push(Route(slot.id, title)) },
                            )
                        }
                    }
                    Spacer(Modifier.height(FathomSpace.xxxl))
                }
            }
        }
    }
}

@Composable
private fun ToolCardHost(
    slot: ToolSlot,
    editing: Boolean,
    refreshKey: Int,
    sharedKey: Int,
    onClick: (String) -> Unit,
) {
    key(slot.id, refreshKey, sharedKey) {
        val spec = toolCardSpec(slot)
        if (spec == null) {
            FathomCard {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
                ) {
                    Text(
                        text = "正在加载…",
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Muted,
                    )
                }
            }
        } else {
            ToolCard(spec = spec, editing = editing) { onClick(spec.title) }
        }
    }
}

@Composable
private fun toolCardSpec(slot: ToolSlot): ToolCardSpec? {
    if (slot.base) {
        return when (slot.id) {
            "files" -> SidebarDock.files?.toSpec("文件", "file_dir")
            else -> null
        }
    }
    val context = LocalContext.current
    var module by remember(slot.id) { mutableStateOf<FangcunModule?>(null) }
    LaunchedEffect(slot.id) {
        module = withContext(Dispatchers.IO) {
            runCatching { PluginManager.load(context, slot.id) }.getOrNull()
        }
    }
    val provider = module as? FangcunToolCard ?: return null
    return provider.ToolCard(GuardModuleHost)
}

private fun SidebarCard.toSpec(title: String, icon: String): ToolCardSpec =
    ToolCardSpec(title, note, value, unit, warn, icon)

@Composable
private fun ToolCard(spec: ToolCardSpec, editing: Boolean, onClick: () -> Unit) {
    val value = listOf(spec.value, spec.unit).filter { it.isNotBlank() }.joinToString(" ")
    val icon = GuardModuleHost.iconPainter(spec.icon)
    FathomCard(onClick = if (editing) null else onClick) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Image(
                        painter = icon,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        colorFilter = ColorFilter.tint(if (spec.warn) FathomColors.Amber else FathomColors.Muted),
                    )
                    Spacer(Modifier.width(FathomSpace.xs))
                }
                Text(
                    text = spec.title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (value.isNotBlank()) {
                    Spacer(Modifier.width(FathomSpace.sm))
                    Text(
                        text = value,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (spec.warn) FathomColors.Amber else FathomColors.AccentHi,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = spec.description,
                style = MaterialTheme.typography.labelSmall,
                color = if (spec.warn) FathomColors.Amber else FathomColors.MutedDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = FathomSpace.xs),
            )
        }
    }
}

private fun parseSavedSlots(raw: String): List<Pair<String, Int>> =
    raw.split(';').mapNotNull { part ->
        val bits = part.split(':')
        val id = bits.getOrNull(0)?.trim().orEmpty()
        if (id.isEmpty()) null else id to (bits.getOrNull(1)?.toIntOrNull() ?: 1)
    }

private fun normalizeSlots(saved: List<Pair<String, Int>>, ids: List<String>, columns: Int): List<FathomGridSlot> {
    val known = ids.toSet()
    val out = ArrayList<FathomGridSlot>(ids.size)
    val seen = HashSet<String>()
    saved.forEach { (id, col) ->
        if (id in known && seen.add(id)) {
            out += FathomGridSlot(id, if (columns == 1) 1 else col.coerceIn(1, columns))
        }
    }
    ids.forEach { id ->
        if (seen.add(id)) out += FathomGridSlot(id, 1)
    }
    return out
}
