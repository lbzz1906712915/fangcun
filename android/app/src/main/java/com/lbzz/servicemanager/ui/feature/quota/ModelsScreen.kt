package com.lbzz.servicemanager.ui.feature.quota

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipPadding
import com.lbzz.guard.components.FathomChipShape
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * 「模型」页（原 buildModelsPage + paintModelGroups + showModelPickerDialog）。
 *
 * 口径照旧（2026-11-07 / 2026-11-02 用户定）：
 * - 页面只列分组卡，点分组进模型弹窗选模型；选中的分组亮蓝底、组名亮蓝；
 * - 每张卡三种胶囊：未连接（琥珀）/ N 个（绿）/ 无可用（灰）；
 * - 弹窗只列库里启用的模型，价格只取上游真给的 pricing，绝不按名字猜；选中行亮蓝竖轨 + 勾；
 * - 选完写本地 chat_model 偏好并推给守护（POST /api/v1/bridge/model），下一发聊天即生效。
 *
 * 数据源只有 GET /api/v1/models：进页面读一次、下拉再读一次，不轮询。
 */

/** 模型清单的内存缓存：进页面秒开上一份，刷新失败时如实标注"已显示上次清单"。 */
internal object ModelsCache {
    @Volatile
    var root: JSONObject? = null
}

private const val CHAT_MODEL_PREFS = "chat_model"

/** 卡片流最小列宽（旧 applyCardFlow 的 260dp 口径）：手机一列、平板按宽平分。 */
private val FlowMinWidth = 260.dp

private val CardShape = RoundedCornerShape(FathomRadius.card)

/** 额度页的供应商 id → 模型库分组 id（旧 modelProviderId，口径唯一）。 */
internal fun modelProviderId(quotaId: String): String = when (quotaId) {
    "deepseek" -> "deepseek-official"
    else -> quotaId
}

/** 分组/额度卡上的供应商名以模型库配置为准，配置里没有才退回回包里的名字。 */
internal fun configuredProviderName(quotaId: String, fallback: String): String {
    val groups = ModelsCache.root?.optJSONArray("providers") ?: return fallback
    val target = modelProviderId(quotaId)
    for (i in 0 until groups.length()) {
        val group = groups.optJSONObject(i) ?: continue
        if (group.optString("id") == target) return group.optString("name").ifBlank { fallback }
    }
    return fallback
}

/** 额度页只借这份清单取名字：读一次进缓存，失败就沿用上次，不阻塞额度。 */
internal suspend fun refreshModelsCache() {
    val root = runCatching { GuardApi.json("/api/v1/models") }.getOrNull() ?: return
    if (root.optJSONArray("providers") != null) ModelsCache.root = root
}

@Composable
fun ModelsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cached = ModelsCache.root

    var groups by remember { mutableStateOf(cached?.let { parseModelGroups(it) } ?: emptyList()) }
    var selection by remember { mutableStateOf(readSelection(context)) }
    var message by remember { mutableStateOf("正在读取模型分组…") }
    var refreshing by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<ModelGroup?>(null) }

    suspend fun load() {
        message = "正在读取模型分组…"
        val before = readSelection(context)
        runCatching { GuardApi.json("/api/v1/models") }
            .onSuccess { root ->
                if (root.optJSONArray("providers") == null) {
                    message = readFailText("回包异常")
                    refreshing = false
                    return@onSuccess
                }
                ModelsCache.root = root
                val parsed = parseModelGroups(root)
                groups = parsed
                val ensured = ensureSelection(context, parsed, parseDefault(root))
                selection = ensured ?: readSelection(context)
                // 旧选择不在库里才换默认：换了就顺手推给守护（提炼等定时任务跟着走）
                if (ensured != null && ensured != before) {
                    scope.launch { pushSelection(ensured.first, ensured.second) }
                }
                message = summaryText(root)
            }
            .onFailure { message = readFailText(it.message ?: "读取失败") }
        refreshing = false
    }

    LaunchedEffect(Unit) { load() }

    GuardSubPage(
        title = "模型",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch {
                try {
                    load()
                } finally {
                    refreshing = false
                }
            }
        },
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.MutedDim,
            modifier = Modifier.padding(
                start = FathomSpace.pageEdge + FathomSpace.xs,
                top = FathomSpace.sm,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxs,
            ),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = FlowMinWidth),
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                top = FathomSpace.xxs,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxl,
            ),
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            items(groups, key = { it.id }) { group ->
                ModelGroupCard(
                    group = group,
                    currentProvider = selection?.first,
                    currentModel = selection?.second,
                    onOpen = { picker = group },
                )
            }
        }
    }

    val target = picker
    if (target != null) {
        val enabled = target.models.filter { it.enabled }
        AlertDialog(
            onDismissRequest = { picker = null },
            title = {
                Text(
                    text = "${target.name} · 模型",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = FathomColors.White,
                )
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when {
                        enabled.isEmpty() -> PickerHint(
                            if (!target.configured) "这条分组未连接：配好密钥后模型才可选" else "这家没有可选模型",
                        )
                        else -> {
                            Text(
                                text = "可选模型 · ${enabled.size} 个 · 点选即用于聊天",
                                style = MaterialTheme.typography.labelSmall,
                                color = FathomColors.Muted,
                                modifier = Modifier.padding(bottom = FathomSpace.xs),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
                                enabled.forEach { item ->
                                    val picked = selection?.first == target.id && selection?.second == item.id
                                    ModelOptionRow(
                                        item = item,
                                        picked = picked,
                                        opengoGroup = target.source == "opengo",
                                        onPick = {
                                            writeSelection(context, target.id, item.id)
                                            selection = target.id to item.id
                                            scope.launch { pushSelection(target.id, item.id) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { picker = null }) {
                    Text("关闭", style = MaterialTheme.typography.labelLarge, color = FathomColors.Accent)
                }
            },
            containerColor = FathomColors.Card,
        )
    }
}

/** 分组卡：组名 + 状态胶囊 + 一行说明；点卡进这组的模型弹窗（不改分组）。 */
@Composable
private fun ModelGroupCard(
    group: ModelGroup,
    currentProvider: String?,
    currentModel: String?,
    onOpen: () -> Unit,
) {
    val current = currentProvider == group.id
    val enabledCount = group.models.count { it.enabled }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(if (current) FathomColors.AccentSoft else FathomColors.Card)
            .clickable(onClick = onOpen)
            .padding(FathomSpace.xl),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = group.name,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                color = if (current) FathomColors.AccentHi else FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(FathomSpace.md))
            val (pillText, pillColor, pillBg) = when {
                !group.configured -> Triple("未连接", FathomColors.Amber, FathomColors.AmberSoft)
                enabledCount > 0 -> Triple("$enabledCount 个", FathomColors.Green, FathomColors.GreenSoft)
                else -> Triple("无可用", FathomColors.Muted, FathomColors.Muted.copy(alpha = 0.13f))
            }
            StatusPill(pillText, pillColor, pillBg)
        }
        Text(
            text = when {
                !group.configured -> "未连接 · 配好密钥即可选"
                current -> "当前使用 · ${group.models.firstOrNull { it.id == currentModel && it.enabled }?.name.orEmpty()}".trim()
                else -> "$enabledCount 个可选模型 · 点选进入"
            },
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.MutedDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = FathomSpace.xs),
        )
    }
}

/** 模型行：点整行即选中；选中行左侧亮蓝竖轨 + 右侧勾，未选中显示用途说明。 */
@Composable
private fun ModelOptionRow(
    item: ModelItem,
    picked: Boolean,
    opengoGroup: Boolean,
    onPick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (picked) FathomColors.AccentSoft else FathomColors.CardInner)
            .clickable(onClick = onPick),
    ) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            if (picked) {
                Box(
                    Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(FathomColors.AccentHi),
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = FathomSpace.md, top = FathomSpace.lg, bottom = FathomSpace.lg, end = FathomSpace.lg),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (picked) FathomColors.AccentHi else FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.price.isNotBlank()) {
                    Text(
                        text = item.price,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                        color = FathomColors.Accent,
                        maxLines = 1,
                        modifier = Modifier.padding(top = FathomSpace.xxs),
                    )
                }
                if (!picked && !opengoGroup && item.description.isNotBlank()) {
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = FathomSpace.xxs),
                    )
                }
            }
            if (picked) {
                Text(
                    text = "✓",
                    style = MaterialTheme.typography.labelLarge,
                    color = FathomColors.AccentHi,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .padding(end = FathomSpace.lg),
                )
            }
        }
    }
}

@Composable
private fun PickerHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = FathomColors.MutedDim,
        modifier = Modifier.padding(vertical = FathomSpace.md),
    )
}

/** 状态胶囊：文字 + 软底，走组件库 FathomChip（等宽粗体、行圆角）。 */
@Composable
private fun StatusPill(text: String, color: Color, background: Color) {
    FathomChip(
        text = text,
        color = color,
        background = background,
        shape = FathomChipShape.Row,
        padding = FathomChipPadding.Normal,
        textStyle = MaterialTheme.typography.labelSmall.copy(
            fontFamily = FathomFonts.Mono,
            fontWeight = FontWeight.Bold,
        ),
    )
}

private data class ModelGroup(
    val id: String,
    val name: String,
    val configured: Boolean,
    val source: String,
    val models: List<ModelItem>,
)

private data class ModelItem(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val description: String,
    val price: String,
)

private fun parseModelGroups(root: JSONObject): List<ModelGroup> {
    val arr = root.optJSONArray("providers") ?: return emptyList()
    val out = ArrayList<ModelGroup>(arr.length())
    for (i in 0 until arr.length()) {
        val group = arr.optJSONObject(i) ?: continue
        val id = group.optString("id")
        if (id.isBlank()) continue
        out.add(
            ModelGroup(
                id = id,
                name = group.optString("name").ifBlank { id },
                configured = group.optBoolean("configured", true),
                source = group.optString("source"),
                models = group.optJSONArray("models").toModelItems(),
            ),
        )
    }
    return out
}

private fun JSONArray?.toModelItems(): List<ModelItem> {
    if (this == null) return emptyList()
    val out = ArrayList<ModelItem>(length())
    for (i in 0 until length()) {
        val m = optJSONObject(i) ?: continue
        val id = m.optString("id")
        if (id.isBlank()) continue
        out.add(
            ModelItem(
                id = id,
                name = m.optString("name").ifBlank { id },
                enabled = m.optBoolean("enabled"),
                description = m.optString("description"),
                price = modelPriceText(m),
            ),
        )
    }
    return out
}

/**
 * 模型行上的计费标注：只取守护 /api/v1/models 透出的上游 cost（USD / 百万 token），
 * 只显示「输入-输出」两个数，上游没给价格就整行留空，绝不按名字猜价。
 */
private fun modelPriceText(item: JSONObject): String {
    val pr = item.optJSONObject("pricing") ?: return ""
    val input = if (pr.has("inputPerMillion")) pr.optDouble("inputPerMillion", -1.0) else -1.0
    val output = if (pr.has("outputPerMillion")) pr.optDouble("outputPerMillion", -1.0) else -1.0
    if (input < 0 && output < 0) return ""
    fun money(v: Double): String = if (v == v.toLong().toDouble()) "${v.toLong()}" else "$v"
    return if (input >= 0 && output >= 0) "${money(input)}-${money(output)}"
    else if (input >= 0) "${money(input)}-"
    else "-${money(output)}"
}

private fun parseDefault(root: JSONObject): Pair<String, String>? {
    val def = root.optJSONObject("default") ?: return null
    val provider = def.optString("provider").takeIf { it.isNotBlank() } ?: return null
    val model = def.optString("model").takeIf { it.isNotBlank() } ?: return null
    return provider to model
}

private fun enabledPairs(groups: List<ModelGroup>): List<Pair<String, String>> {
    val out = ArrayList<Pair<String, String>>()
    for (group in groups) {
        for (model in group.models) if (model.enabled) out.add(group.id to model.id)
    }
    return out
}

/** 保证"当前选择"永远是一个真实存在的模型：旧选择不在库里就换成默认/第一个可用模型。 */
private fun ensureSelection(
    context: Context,
    groups: List<ModelGroup>,
    default: Pair<String, String>?,
): Pair<String, String>? {
    val available = enabledPairs(groups)
    if (available.isEmpty()) return null
    val current = readSelection(context)
    if (current != null && current in available) return current
    val pick = default?.takeIf { it in available } ?: available.first()
    writeSelection(context, pick.first, pick.second)
    return pick
}

private fun readSelection(context: Context): Pair<String, String>? {
    val prefs = context.getSharedPreferences(CHAT_MODEL_PREFS, Context.MODE_PRIVATE)
    val provider = prefs.getString("provider", null)?.takeIf { it.isNotBlank() } ?: return null
    val model = prefs.getString("model", null)?.takeIf { it.isNotBlank() } ?: return null
    return provider to model
}

private fun writeSelection(context: Context, provider: String, model: String) {
    context.getSharedPreferences(CHAT_MODEL_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString("provider", provider)
        .putString("model", model)
        .apply()
}

/** 把当前选择推给守护：提炼等定时任务跟着它执行；失败不提示，聊天请求会顺手补记。 */
private suspend fun pushSelection(provider: String, model: String) {
    runCatching {
        GuardApi.json(
            "/api/v1/bridge/model",
            method = "POST",
            body = JSONObject().put("provider", provider).put("model", model).toString(),
        )
    }
}

private fun readFailText(error: String): String =
    if (ModelsCache.root == null) "读不到模型清单：$error" else "已显示上次清单 · 刷新失败：$error"

/** 页头说明照旧：下一发聊天即用新模型；顺带如实带上部分来源异常与守护备注。 */
private fun summaryText(root: JSONObject): String {
    val engineError = root.optString("engineError")
    val notes = root.optJSONArray("notes")
    val noteText = (0 until (notes?.length() ?: 0))
        .mapNotNull { notes?.optString(it)?.takeIf { t -> t.isNotBlank() } }
        .joinToString(" · ")
    return "点分组选模型 · 下一发聊天即用新模型" +
        (if (engineError.isNotBlank()) " · 部分来源异常：$engineError" else "") +
        (if (noteText.isNotBlank()) " · $noteText" else "")
}
