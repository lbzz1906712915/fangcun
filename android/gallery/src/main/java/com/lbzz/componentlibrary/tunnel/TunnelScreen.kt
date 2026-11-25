package com.lbzz.componentlibrary.tunnel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipShape
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.componentlibrary.R
import com.lbzz.componentlibrary.docs.DocsApi
import com.lbzz.componentlibrary.docs.DocsPageColumn
import com.lbzz.componentlibrary.docs.DevHeaderRow
import com.lbzz.guard.components.SectionLabel
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 隧道页（原 page_tunnel）。
 *
 * 数据只来自 GET /api/v1/tunnel/overview，不编造：签到卡（剩余流量 + 签到状态 + 延迟）、
 * 通道列表（真连探测状态）、官方按天流量 2×2（今天/7 天/30 天/本月额度）。
 * 手动签到 POST /api/v1/tunnel/checkin（守护每天 0 点另有一班自动签到）。
 *
 * 口径照旧：ok=false 只换下面那行说明，不清已有数据；请求失败才清空；
 * 运行与否只认 `status == "运行中"`（面板 is_active 常年 null）；
 * 赠送余额那两行只在真有未兑换余额时出现。
 */
@Composable
fun TunnelScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var view by remember { mutableStateOf<TunnelView?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var detailText by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var latency by remember { mutableStateOf("延迟 测试中…") }
    var latencyBusy by remember { mutableStateOf(false) }
    var checkinBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    /** 拉总览：成功顺手把延迟那格刷成这一发的往返耗时（旧实现同一口径）。 */
    suspend fun load(notice: String? = null) {
        latency = "延迟 测试中…"
        latencyBusy = true
        val started = System.nanoTime()
        val result = runCatching { DocsApi.raw("/api/v1/tunnel/overview") }
        val elapsed = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        latencyBusy = false
        latency = if (result.isFailure) "延迟 失败 · 点击重试" else "延迟 $elapsed ms · 点击刷新"

        val body = result.getOrNull()
        when {
            result.isFailure -> {
                view = null
                detailText = "获取失败：${result.exceptionOrNull()?.message ?: "读取失败"}"
            }
            else -> {
                val root = runCatching { JSONObject(body!!) }.getOrNull()
                when {
                    root == null -> detailText = "返回数据格式错误"
                    !root.optBoolean("ok") -> {
                        // 未启用/面板报错：只换说明，已有数据留在页上（旧实现同口径）
                        detailText = root.optString("message", "读取失败")
                    }
                    else -> {
                        val parsed = root.toTunnelView()
                        view = parsed
                        detailText = notice ?: parsed.detail
                    }
                }
            }
        }
        loaded = true
        refreshing = false
    }

    LaunchedEffect(Unit) { load() }

    /** 只测延迟：旧实现的延迟格点一下单发 refresh=1，不碰页面上的数字与列表。 */
    fun measureLatency() {
        if (latencyBusy) return
        scope.launch {
            latencyBusy = true
            latency = "延迟 测试中…"
            val started = System.nanoTime()
            val error = runCatching { DocsApi.raw("/api/v1/tunnel/overview?refresh=1") }.exceptionOrNull()
            latency = if (error != null) {
                "延迟 失败 · 点击重试"
            } else {
                "延迟 ${((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)} ms · 点击刷新"
            }
            latencyBusy = false
        }
    }

    /** 手动签到：拿到回包那句话就写进说明行，然后整页重读一次（余额/状态都变了）。 */
    fun checkin() {
        if (checkinBusy || view == null) return
        checkinBusy = true
        scope.launch {
            val outcome = runCatching { DocsApi.json("/api/v1/tunnel/checkin", method = "POST") }
            checkinBusy = false
            val message = outcome.fold(
                onSuccess = { it.optString("message").ifBlank { "签到完成" } },
                onFailure = { "签到失败：${it.message ?: "网络错误"}" },
            )
            load(notice = message)
        }
    }

    DocsPageColumn(modifier.fillMaxSize()) {
        DevHeaderRow {
            FathomIconButton(
                icon = painterResource(R.drawable.ic_back),
                contentDescription = "返回",
                onClick = onBack,
                size = FathomButtonSize.Small,
                shape = FathomButtonShape.Square,
            )
            Spacer(Modifier.width(FathomSpace.sm))
            Text(
                text = "隧道",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        FathomPullRefresh(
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
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // 平板通道卡横向铺开、手机单列：与旧 applyCardFlow(list, 300, 3) 同一判定
            val widthDp = maxWidth.value
            val columns = if (widthDp >= 600f) (widthDp / 300f).toInt().coerceIn(1, 3) else 1
            val channels = view?.channels.orEmpty()
            val failed = loaded && view == null
            val remaining = when {
                view != null -> view!!.remaining
                failed -> "剩余流量 读取失败"
                else -> "剩余流量 读取中…"
            }
            val stateText = when {
                checkinBusy -> "签到中…"
                view != null -> if (view!!.signed) "已签到" else "未签到"
                failed -> "读取失败"
                else -> "读取中…"
            }
            val stateColor = when {
                checkinBusy -> FathomColors.Muted
                view != null -> if (view!!.signed) FathomColors.Green else FathomColors.Red
                else -> FathomColors.Muted
            }
            val stateBg = when {
                checkinBusy -> FathomColors.AccentSoft
                view != null -> if (view!!.signed) FathomColors.GreenSoft else FathomColors.RedSoft
                else -> FathomColors.AccentSoft
            }

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = FathomSpace.pageEdge,
                    top = FathomSpace.lg,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.md,
                ),
            ) {
                item {
                    SignCard(
                        remaining = remaining,
                        stateText = stateText,
                        stateColor = stateColor,
                        stateBg = stateBg,
                        giftDetail = view?.giftDetail,
                        latency = latency,
                        latencyEnabled = !latencyBusy,
                        checkinEnabled = view != null && !checkinBusy,
                        onCheckin = { checkin() },
                        onLatency = { measureLatency() },
                    )
                }
                item { SectionLabel("通道", Modifier.padding(top = FathomSpace.lg)) }
                // 旧实现：通道列表为空时列表位置什么都不画，这里照旧不编空态文案
                itemsIndexed(channels.chunked(columns)) { _, line ->
                    Row(Modifier.fillMaxWidth().padding(bottom = FathomSpace.md)) {
                        for (i in 0 until columns) {
                            if (i > 0) Spacer(Modifier.width(FathomSpace.md))
                            val channel = line.getOrNull(i)
                            if (channel != null) {
                                TunnelChannelCard(channel, Modifier.weight(1f))
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                item { SectionLabel("官方按天流量", Modifier.padding(top = FathomSpace.lg)) }
                item {
                    TrafficCard(
                        today = view?.today ?: "--",
                        week = view?.week ?: "--",
                        month = view?.month ?: "--",
                        percent = view?.percent,
                    )
                }
                val detail = detailText
                if (detail != null) {
                    item {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                            color = FathomColors.Amber,
                            modifier = Modifier.padding(start = FathomSpace.xs, top = FathomSpace.md),
                        )
                    }
                }
            }
        }
        }
    }
}

/** 签到卡：剩余流量 + 签到状态胶囊（点它手动签到）+ 赠送余额说明 + 延迟格。 */
@Composable
private fun SignCard(
    remaining: String,
    stateText: String,
    stateColor: Color,
    stateBg: Color,
    giftDetail: String?,
    latency: String,
    latencyEnabled: Boolean,
    checkinEnabled: Boolean,
    onCheckin: () -> Unit,
    onLatency: () -> Unit,
) {
    FathomCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(FathomSpace.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = remaining,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = FathomColors.White,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(FathomSpace.md))
                StatusChip(
                    text = stateText,
                    color = stateColor,
                    background = stateBg,
                    onClick = if (checkinEnabled) onCheckin else null,
                    description = "手动签到",
                )
            }
            if (giftDetail != null) {
                Text(
                    text = giftDetail,
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            Box(
                Modifier
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(FathomColors.CardInner)
                    .border(1.dp, FathomColors.Border, RoundedCornerShape(9.dp))
                    .clickable(enabled = latencyEnabled, role = Role.Button) { onLatency() }
                    .padding(horizontal = 10.dp, vertical = FathomSpace.sm),
            ) {
                Text(
                    text = latency,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                    color = FathomColors.Accent,
                )
            }
        }
    }
}

/** 一张通道卡：名称 + 远端端口 + 状态胶囊（绿=在线、灰=未知、红=离线/其它）。 */
@Composable
private fun TunnelChannelCard(channel: TunnelChannel, modifier: Modifier = Modifier) {
    val online = channel.status == "运行中"
    val unknown = channel.status == "未知" || channel.status == "状态未知"
    val label = when {
        online -> "在线"
        channel.status == "已断开" -> "离线"
        unknown -> "未知"
        channel.status.length > 4 -> channel.status.take(3) + "…"
        else -> channel.status
    }
    val color = when {
        online -> FathomColors.Green
        unknown -> FathomColors.Muted
        else -> FathomColors.Red
    }
    val background = when {
        online -> FathomColors.GreenSoft
        unknown -> FathomColors.AccentSoft
        else -> FathomColors.RedSoft
    }
    FathomListCard(
        modifier = modifier,
        title = channel.name,
        subtitle = "远端 :${channel.remotePort}",
        subtitleColor = FathomColors.MutedDim,
        trailing = { StatusChip(text = label, color = color, background = background) },
    )
}

/** 官方按天流量：2×2 指标格，最后一格是本月额度条 + 百分比。 */
@Composable
private fun TrafficCard(today: String, week: String, month: String, percent: Int?) {
    FathomCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(FathomSpace.lg)) {
            Row {
                MetricBox("今天", today, Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                MetricBox("7 天", week, Modifier.weight(1f))
            }
            Row(Modifier.padding(top = 10.dp)) {
                MetricBox("30 天", month, Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                QuotaBox(percent, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MetricBox(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(FathomSpace.lg),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.MutedDim,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = FathomFonts.Mono,
                fontWeight = FontWeight.SemiBold,
            ),
            color = FathomColors.White,
            maxLines = 1,
            modifier = Modifier.padding(top = FathomSpace.xxs),
        )
    }
}

@Composable
private fun QuotaBox(percent: Int?, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(FathomSpace.lg),
    ) {
        Text(
            text = "本月额度",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.MutedDim,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = FathomSpace.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FathomBar(progress = (percent ?: 0) / 100f, modifier = Modifier.weight(1f))
            Text(
                text = if (percent != null) "$percent%" else "--%",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FathomFonts.Mono,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = FathomColors.White,
                maxLines = 1,
                modifier = Modifier.padding(start = FathomSpace.md),
            )
        }
    }
}

/** 状态胶囊：实心底 + 同色字；给了 onClick 就是可点的（签到状态那格）。 */
@Composable
private fun StatusChip(
    text: String,
    color: Color,
    background: Color,
    onClick: (() -> Unit)? = null,
    description: String? = null,
) {
    FathomChip(
        text = text,
        color = color,
        background = background,
        shape = FathomChipShape.Square,
        padH = FathomSpace.md,
        padV = 3.dp,
        textStyle = MaterialTheme.typography.labelSmall.copy(
            fontFamily = FathomFonts.Mono,
            fontWeight = FontWeight.SemiBold,
        ),
        onClick = onClick,
        onClickLabel = description,
        role = Role.Button,
    )
}

private data class TunnelChannel(
    val name: String,
    val remotePort: Int,
    val status: String,
)

private data class TunnelView(
    val remaining: String,
    val signed: Boolean,
    val channels: List<TunnelChannel>,
    val today: String,
    val week: String,
    val month: String,
    val percent: Int?,
    val giftDetail: String?,
    val detail: String?,
)

/** 总览回包 → 页面模型；格式化口径照抄旧实现（GB/MB 两档、百分比取整并夹在 0..100）。 */
private fun JSONObject.toTunnelView(): TunnelView {
    val used = optDouble("usedGb", 0.0)
    val limit = optDouble("limitGb", 0.0)
    val remaining = (limit - used).coerceAtLeast(0.0)
    val traffic = optJSONObject("traffic")
    val gift = if (isNull("giftTrafficGb")) Double.NaN else optDouble("giftTrafficGb", Double.NaN)
    val giftShown = !gift.isNaN() && gift > 0.0001

    val channels = ArrayList<TunnelChannel>()
    optJSONArray("tunnels")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            channels.add(
                TunnelChannel(
                    name = o.optString("name"),
                    remotePort = o.optInt("remotePort"),
                    status = o.optString("status", "状态未知"),
                ),
            )
        }
    }

    return TunnelView(
        remaining = if (limit > 0) "剩余流量 ${gbValue(remaining)}" else "剩余流量 --",
        signed = optBoolean("signedInToday", false),
        channels = channels,
        today = traffic?.let { gb(it.optLong("today")) } ?: "--",
        week = traffic?.let { gb(it.optLong("sevenDays")) } ?: "--",
        month = traffic?.let { gb(it.optLong("thirtyDays")) } ?: "--",
        percent = if (limit > 0) (used / limit * 100).toInt().coerceIn(0, 100) else null,
        giftDetail = if (giftShown) "赠送余额 ${gbValue(gift)} · 点签到自动兑换进套餐" else null,
        detail = if (giftShown) "赠送余额 ${gbValue(gift)} 未兑换，签到后自动并入套餐" else null,
    )
}

/** 字节 → "x.x MB" / "x.xx GB"（1024 进制，旧实现同口径）。 */
private fun gb(bytes: Long): String {
    val mb = bytes / 1048576.0
    return if (mb >= 1024) "%.2f GB".format(mb / 1024.0) else "%.1f MB".format(mb)
}

/** 已经换算好的 GB 值 → 文案：≥1 GB 用两位小数，小于 1 GB 折成整数 MB。 */
private fun gbValue(gb: Double): String =
    if (gb >= 1.0) "%.2f GB".format(gb) else "%.0f MB".format(gb * 1024.0)
