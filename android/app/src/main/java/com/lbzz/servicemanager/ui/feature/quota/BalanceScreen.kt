package com.lbzz.servicemanager.ui.feature.quota

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomBreakpoint
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.AnimatedNumber
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipPadding
import com.lbzz.guard.components.FathomChipShape
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.fathomResize
import com.lbzz.guard.components.LoadingHint
import com.lbzz.servicemanager.QuotaDirect
import com.lbzz.servicemanager.ui.components.GuardSubPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume

/**
 * 「余额」页（原 buildBalancePage + loadQuotaInto + paintQuotaRow/paintQuotaBody）。
 *
 * 口径照旧：
 * - 只报额度，不选模型（2026-11-05 用户定）；三段一进来就摆出来，每家回包单独填那一段，
 *   先到先展示，全到齐才收下拉态；整页总超时 40 秒，超时的那段如实写「读取超时」。
 * - 密钥随模型配置列表（GET /api/v1/models 各分组的 quota 段）下发，内存里缓存一次，额度由手机直连各家，不经守护、不预取。
 *   OpenCode Go 是订阅制，只报本周/本月两个周期的已用百分比与重置时刻。
 *   Command Code 同样只报本周/本月（2026-11-23 用户定，两家都不再显示短周期窗口）。
 * - TokenHub 卡 2026-11-14、b.ai 卡 2026-12-18 按用户要求整组删除（模型分组、密钥下发、opencode provider 一并摘掉）。
 */

/** 额度页的卡序：TokenHub 2026-11-14、b.ai 2026-12-18 整组删除，2026-11-15 加入 Command Code（cmd）。 */
private val QuotaOrder = listOf("opencode-go", "cmd")

/**
 * 模型浮层里各分组右端那枚额度（2026-11-25 用户定；原来摆在聊天页顶栏，同日撤下）：
 * 口径随分组走——OpenCode Go 与 Command Code 是总额度（本月）已用百分比，
 * TokenHub 是套餐已用百分比（(总额度 − 剩余) ÷ 总额度），Free 分组没有额度卡。点这枚数字进余额页。
 * 百分比只摆数字、前面不带字（2026-11-25 用户定：看总额度，不要周额度）。
 * 与余额页同一份模型配置缓存：读不到就摆「--」，不拿 0 冒充。
 * 额度是即时量，只在聊天页起来、从余额页返回时各取一次，不轮询。
 */
internal object TopQuota {
    var percents by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    /** 订阅已到期的分组：摆「过期」而不是百分比（2026-12-18 用户定）。 */
    var expired by mutableStateOf<Set<String>>(emptySet())
        private set

    /** 各家全没读到：顶栏那枚数字变灰，不假装还有数。 */
    var failed by mutableStateOf(false)
        private set

    /** 本轮额度回包是否全部收齐：自动压缩遇到额度托管的模型先等这个结果，别在过期确认前误压。 */
    var loaded by mutableStateOf(false)
        private set

    private var loading = false
    private var activeLoad: CompletableDeferred<Unit>? = null
    private var epoch = 0
    private val main = Handler(Looper.getMainLooper())

    /** 切设备：上一台的额度读数作废，在途回包按 epoch 丢弃。 */
    fun clearForDevice() {
        epoch += 1
        percents = emptyMap()
        expired = emptySet()
        failed = false
        loaded = false
        loading = false
        activeLoad = null
        groupQuotaIds = emptyMap()
    }

    /** 模型配置列表里划分组 id → 额度卡 id；随模型清单刷新。 */
    @Volatile
    private var groupQuotaIds: Map<String, String> = emptyMap()

    /** 模型库分组 id → 额度卡 id；没有额度卡的分组返回 null。 */
    private fun quotaIdOf(provider: String?): String? =
        provider?.let { groupQuotaIds[it] } ?: when (provider) {
            "cmd" -> "cmd"
            "opengo-deepseek" -> "opencode-go"
            "opencode-go" -> "opencode-go"
            "tokenhub" -> "tokenhub"
            else -> null
        }

    /** 这个分组的模型有没有对应的额度状态（过期/正常）。 */
    fun isManaged(provider: String?): Boolean = quotaIdOf(provider) != null

    /** 这个分组是否已经确认过期：过期时不自动压缩，先把额度问题摆出来。 */
    fun isExpired(provider: String?): Boolean = quotaIdOf(provider)?.let { it in expired } ?: false

    /** 已过期时给用户的一句额度警告；没过期或还没查清返回 null。 */
    fun expiredMessage(provider: String?): String? {
        if (!isExpired(provider)) return null
        val raw = provider.orEmpty()
        val name = configuredProviderName(raw, raw).ifBlank { "当前模型" }
        return "$name 订阅已过期，暂无可用额度，请切换模型或续订"
    }

    /** 顶栏文本：订阅制摆「42%」（总额度已用，不带字），到期摆「过期」，Free 分组摆「免费」，未读到摆 null。 */
    fun text(provider: String?): String? {
        if (provider == "opencode-free") return "免费"
        return when (val id = quotaIdOf(provider)) {
            null -> null
            else -> if (id in expired) "过期" else percents[id]?.let { "$it%" }
        }
    }

    suspend fun load(context: Context) {
        if (loading) {
            // 已有一次在拉就等它带回结果，不要在额度还没查清时直接返回
            activeLoad?.await()
            if (loaded || loading) return
        }
        val myEpoch = epoch
        loading = true
        val gate = CompletableDeferred<Unit>()
        activeLoad = gate
        // 每次重取先清掉上一轮结果：不能把上次的 100% 或过期状态留到这一次回包
        percents = emptyMap()
        expired = emptySet()
        failed = false
        loaded = false
        try {
            val root = ModelsCache.current(context) ?: refreshModelsCache(context)
            if (myEpoch != epoch) return
            val quota = quotaConfigFromModels(root)
            if (quota == null) {
                groupQuotaIds = emptyMap()
                failed = true
                loaded = true
                return
            }
            groupQuotaIds = quota.groupQuotaId
            suspendCancellableCoroutine { cont ->
                QuotaDirect.fetchEach(
                    quota.credentials,
                    onOne = { provider ->
                        val id = provider.optString("id")
                        // TokenHub 摆套餐已用百分比（(总额度 − 剩余) ÷ 总额度）；其余订阅制看总额度已用：
                        // 先取本月，本月没有数再退回本周，两条都没有就是读不到
                        val percent = if (id == "tokenhub") {
                            if (provider.has("usedPercent") && !provider.isNull("usedPercent")) {
                                provider.optInt("usedPercent").coerceIn(0, 100)
                            } else null
                        } else {
                            percentOf(provider.optJSONObject("monthly"))
                                ?: percentOf(provider.optJSONObject("weekly"))
                        }
                        val isExpired = provider.optBoolean("expired")
                        main.post {
                            if (myEpoch != epoch) return@post
                            if (isExpired) {
                                expired = expired + id
                                percents = percents - id
                            } else {
                                expired = expired - id
                                if (percent != null) percents = percents + (id to percent)
                            }
                            failed = percents.isEmpty() && expired.isEmpty()
                        }
                    },
                    onAll = { _ ->
                        main.post {
                            if (myEpoch == epoch) {
                                failed = percents.isEmpty() && expired.isEmpty()
                                loaded = true
                            }
                            if (cont.isActive) cont.resume(Unit)
                        }
                    },
                )
            }
        } finally {
            if (myEpoch == epoch) {
                loading = false
                if (activeLoad === gate) activeLoad = null
            }
            gate.complete(Unit)
        }
    }
}

@Composable
fun BalanceScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }

    var rows by remember {
        mutableStateOf(QuotaOrder.map { skeletonRow(it) })
    }
    var message by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var serial by remember { mutableStateOf(0L) }
    var arrived by remember { mutableStateOf(0) }
    var arriveStamp by remember { mutableStateOf("") }
    var msgOverridden by remember { mutableStateOf(false) }

    /** 单家回包：只替换那一张卡，其它卡继续骨架；时间锚定在第一家回来那一刻。 */
    val onArrive: (JSONObject) -> Unit = { provider ->
        val id = provider.optString("id")
        // 模型浮层专用的那家（TokenHub）不在本页卡序里：回包只喂 TopQuota，不改这里的计数与时间
        if (id.isNotBlank() && rows.any { it.id == id }) {
            val name = configuredProviderName(id, provider.optString("name", id))
            rows = rows.map { if (it.id == id) toQuotaRow(id, provider, name) else it }
            arrived += 1
            if (arriveStamp.isEmpty()) arriveStamp = nowIsoUtc()
            if (!msgOverridden) message = quotaStampText(arriveStamp, arrived)
        }
    }

    val onFinished: (Boolean) -> Unit = {
        // 总超时：还没回包的那几张如实标「读取超时」，不假装还在读
        rows.filter { it.body is QuotaBody.Skeleton }.forEach { row ->
            onArrive(
                JSONObject()
                    .put("id", row.id)
                    .put("name", row.name)
                    .put("ok", false)
                    .put("message", "读取超时"),
            )
        }
        loading = false
        refreshing = false
    }

    suspend fun load() {
        // 直连最慢要 20 多秒：已经在拉就不叠请求，下拉手势立刻收
        if (loading) {
            refreshing = false
            return
        }
        loading = true
        serial += 1
        val my = serial
        rows = QuotaOrder.map { skeletonRow(it) }
        arrived = 0
        arriveStamp = ""
        msgOverridden = false
        message = "正在读取供应商额度…"
        // 模型配置列表同时带分组显示名与各家额度凭据；拿不到就如实报错
        val root = ModelsCache.current(context) ?: refreshModelsCache(context)
        if (my == serial && root != null) {
            rows = rows.map { it.copy(name = configuredProviderName(it.id, it.name)) }
        }

        val quota = quotaConfigFromModels(root)
        if (quota == null) {
            if (my == serial) {
                rows = emptyList()
                message = if (root == null) "拿不到模型配置（守护未响应）" else "模型配置里没有各家额度密钥"
                msgOverridden = true
                loading = false
                refreshing = false
            }
            return
        }

        // 各家并行、各自回包：回包线程切回主线程再写界面
        val ready = quota.credentials
        QuotaDirect.fetchEach(
            ready,
            onOne = { provider -> main.post { if (my == serial) onArrive(provider) } },
            onAll = { finished -> main.post { if (my == serial) onFinished(finished) } },
        )
    }

    LaunchedEffect(Unit) { load() }

    // 离开页面后到的回包一律不再写界面（旧实现用 serial 判活）
    DisposableEffect(Unit) { onDispose { serial += 1 } }

    GuardSubPage(
        title = "余额",
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = {
            if (!loading) {
                refreshing = true
                scope.launch { load() }
            }
        },
    ) { topInset ->
        Text(
            text = message,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.MutedDim,
            modifier = Modifier.padding(
                start = FathomSpace.pageEdge + FathomSpace.xs,
                top = topInset + FathomSpace.xs,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xxs,
            ),
        )
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // 列数随宽度走（2026-11-15 用户定）：手机单列，平板三段并排各占一列。
            // 三段内容短，不需要懒加载；整页一个滚动容器即可。
            val wide = maxWidth >= FathomBreakpoint.tablet
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = FathomSpace.pageEdge,
                        top = FathomSpace.xxs,
                        end = FathomSpace.pageEdge,
                        bottom = FathomSpace.xl,
                    ),
            ) {
                if (wide) {
                    Row(
                        Modifier.fillMaxWidth().widthIn(max = TabletMaxWidth),
                        horizontalArrangement = Arrangement.spacedBy(FathomSpace.lg),
                        verticalAlignment = Alignment.Top,
                    ) {
                        rows.forEach { row ->
                            Box(Modifier.weight(1f)) { QuotaSection(row, last = true) }
                        }
                    }
                } else {
                    // 手机：单列整宽，段间发丝线；再宽也不超过阅读宽度
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        Column(Modifier.fillMaxWidth().widthIn(max = SectionMaxWidth)) {
                            rows.forEachIndexed { index, row ->
                                QuotaSection(row, last = index == rows.lastIndex)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- 分段列表（版式照 opencode.ai 控制台用量页） ---------------------------

/** 一段的最大宽：手机单列时一段别拉满整屏，收在同一种阅读宽度里。 */
private val SectionMaxWidth = 720.dp
/** 三列并排时的总宽上限：再宽的屏也不把三段摊到两端。 */
private val TabletMaxWidth = 1080.dp
/** 百分比那一列的固定宽：等宽数字右对齐，纵向扫一眼就能比较。 */
private val PercentColumn = 48.dp

/**
 * 一家供应商一张卡（2026-11-22 统一成组件库卡片）：卡头是名字 + 状态胶囊，
 * 卡身是逐行指标——行间靠留白分层，数字一律右对齐；不再用发丝线切段。
 */
@Composable
private fun QuotaSection(row: QuotaRow, last: Boolean) {
    FathomCard(
        Modifier
            .fillMaxWidth()
            .fathomResize(),
    ) {
        Column(Modifier.padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md)) {
            QuotaHeader(row)
            when (val body = row.body) {
                QuotaBody.Skeleton -> {
                    Spacer(Modifier.height(FathomSpace.lg))
                    LoadingHint("正在读取额度…")
                }
                is QuotaBody.Subscriptions -> {
                    Spacer(Modifier.height(FathomSpace.xs))
                    SubscriptionsBlock(body)
                }
                is QuotaBody.Windows -> {
                    Spacer(Modifier.height(FathomSpace.xs))
                    WindowsBlock(body)
                }
            }
        }
    }
    if (!last) Spacer(Modifier.height(FathomSpace.subPageList))
}

/** 段标题：名字在左、状态胶囊在右。不放描述小字（2026-11-15 用户定：描述全删）。 */
@Composable
private fun QuotaHeader(row: QuotaRow) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = row.name,
            // 卡片里的主字统一走正文字号（与其它列表卡一致），不再用段标题字号
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(FathomSpace.md))
        val (pillText, pillColor, pillBg) = when (row.pill) {
            QuotaPill.Loading -> Triple("读取中…", FathomColors.Muted, FathomColors.Muted.copy(alpha = 0.13f))
            QuotaPill.Ok -> Triple("正常", FathomColors.Green, FathomColors.GreenSoft)
            QuotaPill.Expired -> Triple("过期", FathomColors.Red, FathomColors.RedSoft)
            QuotaPill.Fail -> Triple("不可用", FathomColors.Red, FathomColors.RedSoft)
        }
        StatusPill(pillText, pillColor, pillBg)
    }
}

/** 行与行之间：一张卡里的指标行只留白，不画线。 */
@Composable
private fun RowGap() {
    Spacer(Modifier.height(FathomSpace.sm))
}

/**
 * 一行用量：标题（标签 + 右侧重置时刻）压在上面，细条与右对齐数字压一行。
 *
 * 百分比缺省就写「--」，条清零——不拿 0 冒充"没花"。`value` 传了就用它（钱这类不按百分比念）。
 */
@Composable
private fun MeterRow(label: String, percent: Int?, note: String = "", value: String? = null) {
    val missing = percent == null && value == null
    Column(Modifier.fillMaxWidth().padding(vertical = FathomSpace.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.Muted,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (note.isNotBlank()) {
                Text(
                    text = note,
                    // 副说明统一走副文字号（caption），不再压到极小号
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.MutedDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = FathomSpace.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FathomBar(progress = (percent ?: 0) / 100f, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(FathomSpace.md))
            Text(
                text = value ?: percent?.let { "$it%" } ?: "--",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FathomFonts.Mono,
                    fontWeight = FontWeight.Bold,
                ),
                color = if (missing) FathomColors.Muted else FathomColors.FgSoft,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(PercentColumn),
            )
        }
    }
}

/** OpenCode Go：订阅制，只报本周 / 本月两个周期的已用百分比（2026-11-23 用户定，不再显示滚动窗口）。 */
@Composable
private fun SubscriptionsBlock(body: QuotaBody.Subscriptions) {
    if (!body.ok) {
        Text(
            text = body.message.ifBlank { "用量读取失败" },
            style = MaterialTheme.typography.labelSmall,
            color = FathomColors.Red,
        )
        return
    }
    Column(Modifier.fillMaxWidth()) {
        MeterRow(
            label = "本周",
            percent = body.weekly.percent,
            note = body.weekly.resetText(),
        )
        RowGap()
        MeterRow(
            label = "本月",
            percent = body.monthly.percent,
            note = body.monthly.resetText(),
        )
    }
}

/** Command Code：本周 / 本月，两行同一读法（2026-11-23 用户定，不再显示 5 小时窗口）。 */
@Composable
private fun WindowsBlock(body: QuotaBody.Windows) {
    // 订阅到期（2026-12-18 用户定）：百分比还有数也不摆，改成「过期」，否则看着像还能用
    if (body.ok && body.expired) {
        Text(
            text = "过期",
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FathomFonts.Mono,
                fontWeight = FontWeight.Bold,
            ),
            color = FathomColors.Red,
        )
        return
    }
    val any = body.ok && body.windows.any { it.percent != null }
    if (!any) {
        Text(
            text = body.message.ifBlank { "用量读取失败" },
            style = MaterialTheme.typography.labelSmall,
            color = if (body.ok) FathomColors.Muted else FathomColors.Red,
        )
        return
    }
    Column(Modifier.fillMaxWidth()) {
        body.windows.forEachIndexed { i, w ->
            if (i > 0) RowGap()
            MeterRow(label = w.label, percent = w.percent, note = w.resetText())
        }
    }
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

// ---- 数据 -----------------------------------------------------------------

private data class QuotaRow(
    val id: String,
    val name: String,
    val pill: QuotaPill = QuotaPill.Loading,
    val body: QuotaBody = QuotaBody.Skeleton,
)

private enum class QuotaPill { Loading, Ok, Expired, Fail }

/** 进页面先把卡摆出来：名字按配置（配置没回就用 id 兜底），余额区是骨架。 */
private fun skeletonRow(id: String): QuotaRow = QuotaRow(
    id = id,
    name = configuredProviderName(id, id),
)

private sealed interface QuotaBody {
    data object Skeleton : QuotaBody
    data class Subscriptions(
        val ok: Boolean,
        val monthly: Cycle,
        val weekly: Cycle,
        val message: String,
    ) : QuotaBody
    /** Command Code：本周 / 本月两段，只有已用百分比与重置时刻；订阅到期时整段改成「过期」。 */
    data class Windows(
        val ok: Boolean,
        val windows: List<WindowItem>,
        val message: String,
        val expired: Boolean = false,
    ) : QuotaBody
}

/** 上游一个窗口：label 固定三档，百分比可能缺省；右侧只放重置时刻，不加"重置"字样。 */
private data class WindowItem(val label: String, val percent: Int?, val reset: String) {
    fun resetText(): String = reset
}

/** 上游一个周期的用量：百分比可能缺省，重置时刻解析不动就截原始串兜底，不猜。 */
private data class Cycle(val percent: Int?, val reset: String) {
    fun resetText(): String = reset
}

private fun toQuotaRow(id: String, provider: JSONObject, name: String): QuotaRow {
    val ok = provider.optBoolean("ok")
    // 2026-11-15 起各家都是手机本机直连，没有"借代理"这一态：读不到就是不可用，原因写在文案里
    val expired = ok && provider.optBoolean("expired")
    val pill = when {
        !ok -> QuotaPill.Fail
        expired -> QuotaPill.Expired
        else -> QuotaPill.Ok
    }
    return when (id) {
        // TokenHub 2026-11-14、b.ai 2026-12-18 整组删除后剩 OpenCode Go / Command Code；其余 id 按订阅口径兜底
        "cmd" -> QuotaRow(
            id = id,
            name = name,
            pill = pill,
            body = QuotaBody.Windows(
                ok = ok,
                windows = listOf(
                    "本周" to provider.optJSONObject("weekly"),
                    "本月" to provider.optJSONObject("monthly"),
                ).map { (label, obj) -> WindowItem(label, percentOf(obj), resetOf(obj)) },
                message = provider.optString("message").ifBlank { "用量读取失败" },
                expired = expired,
            ),
        )
        else -> QuotaRow(
            id = id,
            name = name,
            pill = pill,
            body = QuotaBody.Subscriptions(
                ok = ok,
                monthly = cycleOf(provider.optJSONObject("monthly")),
                weekly = cycleOf(provider.optJSONObject("weekly")),
                message = provider.optString("message").ifBlank { "用量读取失败" },
            ),
        )
    }
}

/** resetsAt 是 UTC ISO 串，换成手机本地时刻；解析不动就截原始串兜底。 */
private fun cycleOf(obj: JSONObject?): Cycle = Cycle(percentOf(obj), resetOf(obj))

/** 回包里的 percent 可能是 JSON null（上游这档没数），null 就是"没有"，不拿 0 冒充。 */
private fun percentOf(obj: JSONObject?): Int? =
    if (obj != null && obj.has("percent") && !obj.isNull("percent")) {
        obj.optInt("percent").coerceIn(0, 100)
    } else null

private fun resetOf(obj: JSONObject?): String {
    val iso = obj?.optString("resetsAt").orEmpty()
    if (iso.isBlank()) return ""
    return runCatching {
        val src = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val at = src.parse(iso)
        if (at == null) iso.take(10) else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(at)
    }.getOrElse { iso.take(10) }
}

// ---- 文案 -----------------------------------------------------------------

/** 回包上的真实抓取时间（UTC）换成本地时刻：写"什么时候抓的"，不写"刚刚更新"这种无法核对的话。 */
private fun quotaStampText(updatedAt: String, count: Int): String {
    val base = "$count 家服务"
    if (updatedAt.isBlank()) return base
    val at = runCatching {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.parse(updatedAt)
    }.getOrNull() ?: return base
    val local = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(at)
    val age = (System.currentTimeMillis() - at.time) / 1000
    val stamp = when {
        age < 30 -> "刚刚抓取 · $local"
        age < 300 -> "半分钟内抓取 · $local"
        else -> "抓取于 $local（点右上刷新重取）"
    }
    return "$stamp · $base"
}

private fun nowIsoUtc(): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date())
