package com.lbzz.servicemanager.ui.feature.quota

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipPadding
import com.lbzz.guard.components.FathomChipShape
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.servicemanager.ui.data.modelPriceText
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.ModelPickHidden
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * 「模型」页（原 buildModelsPage + paintModelGroups + showModelPickerDialog）。
 *
 * 口径照旧（2026-11-07 / 2026-11-02 用户定）：
 * - 页面只列分组，点分组头展开/收起这组模型（折叠栏，2026-11-23 用户定，不再弹窗）；
 * - 当前分组亮蓝副标题、组名右侧状态胶囊：未连接（琥珀）/ N 个（绿）/ 无可用（灰）；
 * - 展开后只列库里启用的模型，价格只取上游真给的 pricing，绝不按名字猜；选中行亮蓝竖轨 + 勾；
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

/**
 * 聊天模型选择的进程内真源：抽屉里点一下就算选中，首页模型卡读这里立即跟着换，
 * 不用等抽屉关掉再回首页重读偏好。真正落盘仍在 chat_model 偏好里，聊天发送照旧读它。
 */
internal object ChatModelSelection {
    var current: Pair<String, String>? by mutableStateOf(null)
        private set

    /** 当前模型的思考强度档位（OpenCode model variant）；null=引擎默认。 */
    var variant: String? by mutableStateOf(null)
        private set

    fun update(value: Pair<String, String>?, nextVariant: String? = null) {
        current = value
        variant = nextVariant
    }
}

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
    // 折叠栏：记展开的分组 id；默认全收起（2026-11-23 用户定，点组头只开合）
    var expanded by remember { mutableStateOf(emptySet<String>()) }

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
                // 默认全收起：选择只由点子里的模型行触发，点组头不改选择
                // 旧选择不在库里才换默认：换了就顺手推给守护（提炼等定时任务跟着走）
                if (ensured != null && ensured != before) {
                    scope.launch { pushSelection(ensured.first, ensured.second) }
                }
                message = summaryText(root)
            }
            .onFailure { message = readFailText(it.message ?: "读取失败") }
        refreshing = false
    }

    /** 点展开里的模型行才算选中：一落盘就生效，首页模型卡同步换（点组头只开合，走不到这里） */
    fun select(group: ModelGroup, item: ModelItem) {
        // 同一个模型再点一下保留已选的思考强度；换模型则回默认档
        val keep = readVariant(context)
            ?.takeIf { selection?.first == group.id && selection?.second == item.id }
        writeSelection(context, group.id, item.id, keep)
        selection = group.id to item.id
        scope.launch { pushSelection(group.id, item.id, keep) }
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
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                top = FathomSpace.xxs,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxl,
            ),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        ) {
            items(groups, key = { it.id }) { group ->
                ModelGroupSection(
                    group = group,
                    expanded = group.id in expanded,
                    currentProvider = selection?.first,
                    currentModel = selection?.second,
                    onToggle = {
                        expanded = if (group.id in expanded) expanded - group.id else expanded + group.id
                    },
                    onPick = { item -> select(group, item) },
                )
            }
        }
    }
}

/** 一个可折叠分组：卡头 +（展开时）这组的模型行；点卡头只开合，不改当前选择。 */
@Composable
private fun ModelGroupSection(
    group: ModelGroup,
    expanded: Boolean,
    currentProvider: String?,
    currentModel: String?,
    onToggle: () -> Unit,
    onPick: (ModelItem) -> Unit,
) {
    val current = currentProvider == group.id
    // 与顶栏浮层同一份口径：用户点名拿掉的模型不进可选列表（库里仍留着）
    val enabled = group.models.filter { it.enabled && !ModelPickHidden.contains(group.id, it.id) }
    val enabledCount = enabled.size
    val currentName = group.models.firstOrNull { it.id == currentModel && it.enabled }?.name.orEmpty()
    Column {
        FathomListCard(
            title = group.name,
            subtitle = when {
                !group.configured -> "未连接 · 配好密钥即可选"
                current -> "当前使用 · $currentName"
                expanded -> "点分组头收起"
                else -> "$enabledCount 个可选模型 · 点开挑选"
            },
            // 正在用的那家副标题走强调色，替代旧版整卡铺一层 AccentSoft（整块染色在玻璃上很闷）
            subtitleColor = if (current) FathomColors.AccentHi else FathomColors.MutedDim,
            onClick = onToggle,
            trailing = {
                val (pillText, pillColor, pillBg) = when {
                    !group.configured -> Triple("未连接", FathomColors.Amber, FathomColors.AmberSoft)
                    enabledCount > 0 -> Triple("$enabledCount 个", FathomColors.Green, FathomColors.GreenSoft)
                    else -> Triple("无可用", FathomColors.Muted, FathomColors.Muted.copy(alpha = 0.13f))
                }
                StatusPill(pillText, pillColor, pillBg)
                Spacer(Modifier.width(FathomSpace.sm))
                Image(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = if (expanded) "收起" else "展开",
                    modifier = Modifier.size(16.dp).rotate(if (expanded) 90f else 0f),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(FathomColors.MutedDim),
                )
            },
        )
        AnimatedVisibility(visible = expanded) {
            Column(
                Modifier.padding(
                    start = FathomSpace.md,
                    top = FathomSpace.xs,
                    end = FathomSpace.sm,
                    bottom = FathomSpace.sm,
                ),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            ) {
                if (enabled.isEmpty()) {
                    PickerHint(
                        if (!group.configured) "这条分组未连接：配好密钥后模型才可选" else "这家没有可选模型",
                    )
                } else {
                    enabled.forEach { item ->
                        ModelOptionRow(
                            item = item,
                            picked = current && currentModel == item.id,
                            opengoGroup = group.source == "opengo",
                            onPick = { onPick(item) },
                        )
                    }
                }
            }
        }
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
    // 抽屉里刚点的选择优先：进程内真源比偏好更快，首页模型卡读同一份
    ChatModelSelection.current?.let { return it }
    val prefs = context.getSharedPreferences(CHAT_MODEL_PREFS, Context.MODE_PRIVATE)
    val provider = prefs.getString("provider", null)?.takeIf { it.isNotBlank() } ?: return null
    val model = prefs.getString("model", null)?.takeIf { it.isNotBlank() } ?: return null
    return provider to model
}

/** 当前模型的思考强度档位；null=引擎默认（进程内真源优先，其次偏好）。 */
internal fun readVariant(context: Context): String? {
    if (ChatModelSelection.current != null) return ChatModelSelection.variant
    return context.getSharedPreferences(CHAT_MODEL_PREFS, Context.MODE_PRIVATE)
        .getString("variant", null)?.takeIf { it.isNotBlank() }
}

internal fun writeSelection(
    context: Context,
    provider: String,
    model: String,
    variant: String? = null,
) {
    // 进程内真源先更新：首页模型卡与聊天发消息都对它/偏好一致
    ChatModelSelection.update(provider to model, variant?.takeIf { it.isNotBlank() })
    context.getSharedPreferences(CHAT_MODEL_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString("provider", provider)
        .putString("model", model)
        .apply {
            val v = variant?.takeIf { it.isNotBlank() }
            if (v != null) putString("variant", v) else remove("variant")
        }
        .apply()
}

/**
 * 把当前选择推给守护：提炼等定时任务跟着它执行；失败不提示，聊天请求会顺手补记。
 *
 * variant 一定要出现在请求体里（默认档传空串）：守护把"字段不出现"当沿用旧档，
 * 只有"给了空串"才算用户真的选了默认——否则点「默认」永远退不回默认档。
 */
internal suspend fun pushSelection(provider: String, model: String, variant: String? = null) {
    runCatching {
        val body = JSONObject()
            .put("provider", provider)
            .put("model", model)
            .put("variant", variant?.takeIf { it.isNotBlank() }.orEmpty())
        GuardApi.json(
            "/api/v1/bridge/model",
            method = "POST",
            body = body.toString(),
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
