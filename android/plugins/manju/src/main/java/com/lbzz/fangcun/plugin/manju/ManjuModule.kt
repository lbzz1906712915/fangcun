package com.lbzz.fangcun.plugin.manju

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSegmented
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomText
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.guard.plugin.FangcunToolCard
import com.lbzz.guard.plugin.ModuleHost
import com.lbzz.guard.plugin.ToolCardSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate

private enum class ManjuTab(val label: String) { Follow("追更"), Find("搜索") }

/** 封面标签比极小号再小两号（9sp），角标不抢封面。 */
private fun TextStyle.tagSmall(): TextStyle = copy(
    fontSize = (FathomText.micro - 2f).sp,
    lineHeight = FathomText.micro.sp,
)

private data class ManjuItem(
    val id: String,
    val title: String,
    val keyword: String,
    val cover: String,
    val viewed: Boolean,
    val hasNew: Boolean,
    val change: String,
    val newEpisodes: Int,
    val pending: Boolean,
    val premiereAt: String,
    val seasonLabel: String,
    val seasonIndex: Int,
    val episodeCount: Int,
    val nextSeasonIndex: Int,
    val nextSeasonTitle: String,
    val nextSeasonLabel: String,
    val upcoming: Boolean,
    val rightText: String,
    val followed: Boolean,
    val reserveCount: String,
    val followedAt: String,
)

private fun List<ManjuItem>.sortedFollows(): List<ManjuItem> =
    sortedWith(compareBy<ManjuItem> { if (it.viewed) 1 else 0 }.thenByDescending { it.followedAt })

private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key, "").let { if (it == "null") "" else it }

private fun parseItems(arr: JSONArray?): List<ManjuItem> {
    if (arr == null) return emptyList()
    val out = ArrayList<ManjuItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val id = o.str("id")
        if (id.isEmpty()) continue
        out += ManjuItem(
            id = id,
            title = o.str("title"),
            keyword = o.str("keyword"),
            cover = o.str("cover"),
            viewed = o.optBoolean("viewed"),
            hasNew = o.optBoolean("hasNew"),
            change = o.str("change"),
            newEpisodes = o.optInt("newEpisodes"),
            pending = o.optBoolean("pending"),
            premiereAt = o.str("premiereAt"),
            seasonLabel = o.str("seasonLabel"),
            seasonIndex = o.optInt("seasonIndex"),
            episodeCount = o.optInt("episodeCount"),
            nextSeasonIndex = o.optInt("nextSeasonIndex"),
            nextSeasonTitle = o.str("nextSeasonTitle"),
            nextSeasonLabel = o.str("nextSeasonLabel"),
            upcoming = o.optBoolean("upcoming"),
            rightText = o.str("rightText"),
            followed = o.optBoolean("followed"),
            reserveCount = o.str("reserveCount"),
            followedAt = o.str("followedAt"),
        )
    }
    return out
}

private fun dayLabel(iso: String): String {
    if (iso.length < 10) return ""
    return runCatching {
        val d = LocalDate.parse(iso.take(10))
        "${d.monthValue}-${d.dayOfMonth}"
    }.getOrDefault("")
}

private fun waitingNext(item: ManjuItem): Boolean =
    item.nextSeasonIndex > 0 && item.viewed && !item.hasNew

private fun nameOf(item: ManjuItem): String =
    if (waitingNext(item) && item.nextSeasonTitle.isNotBlank()) item.nextSeasonTitle else item.title

private fun shortSeason(label: String, index: Int): String {
    val raw = label.ifBlank { if (index > 0) "第${index}季" else "" }
    if (raw.isEmpty()) return ""
    val body = raw.removePrefix("第")
    return if (body.endsWith("季")) body else body + "季"
}

private fun epText(item: ManjuItem): String {
    if (item.pending) {
        val day = dayLabel(item.premiereAt)
        return if (day.isNotEmpty()) "待播 · $day" else "待播"
    }
    if (waitingNext(item)) {
        return shortSeason(item.nextSeasonLabel, item.nextSeasonIndex)
    }
    return shortSeason(item.seasonLabel, item.seasonIndex.coerceAtLeast(1))
}

private data class StateBadge(val text: String, val tone: Int)

private fun stateOf(item: ManjuItem): StateBadge = when {
    waitingNext(item) -> StateBadge("未上线", 2)
    item.viewed -> StateBadge("已看", 1)
    else -> StateBadge("未看", 0)
}

private object CoverCache {
    private val cache = LruCache<String, Bitmap>(96)

    fun peek(url: String): Bitmap? = cache.get(url)

    fun put(url: String, bitmap: Bitmap) {
        cache.put(url, bitmap)
    }
}

class ManjuModule : FangcunModule, FangcunToolCard {
    @Composable
    override fun Content(host: ModuleHost, onBack: () -> Unit) {
        ManjuScreen(host, onBack)
    }

    @Composable
    override fun ToolCard(host: ModuleHost): ToolCardSpec {
        val spec by produceState(
            initialValue = ToolCardSpec("漫剧追更", "红果漫剧 · 新集提醒", icon = "tools_manju"),
            host,
        ) {
            value = try {
                val root = host.json("/api/v1/manju/follows")
                val total = root.optInt("count", root.optJSONArray("items")?.length() ?: 0)
                val unviewed = root.optInt("unviewedCount", 0)
                ToolCardSpec(
                    title = "漫剧追更",
                    description = if (total > 0) "共 $total 部" else "还没有追更",
                    value = unviewed.toString(),
                    unit = "部未看",
                    icon = "tools_manju",
                )
            } catch (e: Exception) {
                ToolCardSpec("漫剧追更", "读取失败", value = "--", warn = true, icon = "tools_manju")
            }
        }
        return spec
    }
}

@Composable
private fun ManjuScreen(host: ModuleHost, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notice = rememberFathomNotice()
    val haptics = LocalHapticFeedback.current
    val prefs = remember(context) { context.getSharedPreferences("manju_plugin", Context.MODE_PRIVATE) }

    var tab by remember { mutableStateOf(ManjuTab.Follow) }
    var follows by remember { mutableStateOf<List<ManjuItem>>(emptyList()) }
    var followsLoaded by remember { mutableStateOf(false) }
    var followsError by remember { mutableStateOf<String?>(null) }
    var unviewedCount by remember { mutableStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var pickingId by remember { mutableStateOf<String?>(null) }
    var followBusy by remember { mutableStateOf<Set<String>>(emptySet()) }

    var searchState = rememberTextFieldState()
    var searchItems by remember { mutableStateOf<List<ManjuItem>>(emptyList()) }
    var searchKw by remember { mutableStateOf("") }
    var searchRan by remember { mutableStateOf(false) }
    var searchExact by remember { mutableStateOf<Boolean?>(null) }
    var searching by remember { mutableStateOf(false) }
    var reservedTitle by remember { mutableStateOf<String?>(null) }

    val covers = remember { mutableStateMapOf<String, String>() }
    val coverAsked = remember { mutableSetOf<String>() }

    var pendingAcks by remember { mutableStateOf(loadAcks(prefs)) }
    var checking by remember { mutableStateOf(false) }
    var checkedAt by remember { mutableStateOf(0L) }

    fun saveAcks(ids: List<String>) {
        pendingAcks = ids
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        prefs.edit().putString(KEY_ACKS, arr.toString()).apply()
    }

    suspend fun flushAcks() {
        if (pendingAcks.isEmpty()) return
        for (id in pendingAcks.toList()) {
            try {
                host.json("/api/v1/manju/ack", "POST", JSONObject().put("id", id).toString(), 15_000)
                saveAcks(pendingAcks - id)
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (msg.contains("没有") || msg.contains("未追") || msg.contains("404")) {
                    saveAcks(pendingAcks - id)
                } else {
                    break
                }
            }
        }
    }

    fun applyPendingAcks(list: List<ManjuItem>): List<ManjuItem> {
        if (pendingAcks.isEmpty()) return list
        val pending = pendingAcks.toSet()
        return list.map {
            if (it.id in pending) it.copy(viewed = true, hasNew = false, change = "", newEpisodes = 0) else it
        }.sortedFollows()
    }

    suspend fun loadFollows(silent: Boolean = false) {
        try {
            flushAcks()
            val root = host.json("/api/v1/manju/follows")
            val list = applyPendingAcks(parseItems(root.optJSONArray("items")))
            follows = list
            followsLoaded = true
            followsError = null
            unviewedCount = list.count { !it.viewed }
            val ids = list.map { it.id }.toSet()
            if (searchItems.isNotEmpty()) {
                searchItems = searchItems.map { it.copy(followed = it.id in ids) }
            }
        } catch (e: Exception) {
            if (!silent) notice.show("读不到追更清单：${e.message ?: "网络错误"}", true)
            if (!followsLoaded) followsError = e.message ?: "网络错误"
        }
    }

    suspend fun checkOnOpen() {
        if (follows.isEmpty() || checking) return
        val now = System.currentTimeMillis()
        if (now - checkedAt < 30_000L) return
        checking = true
        checkedAt = now
        notice.show("正在检查更新…")
        try {
            host.json("/api/v1/manju/check", "POST", "{}", 120_000)
            loadFollows(silent = true)
        } catch (e: Exception) {
            notice.show("检查更新失败：${e.message ?: "网络错误"}", true)
        } finally {
            checking = false
        }
    }

    suspend fun requestCovers(id: String) {
        if (id.isBlank()) return
        val out = runCatching {
            host.json(
                "/api/v1/manju/covers",
                "POST",
                JSONObject().put("ids", JSONArray().put(id)).toString(),
                20_000,
            )
        }.getOrNull() ?: return
        val arr = out.optJSONArray("items") ?: return
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val cid = o.str("id")
            val cover = o.str("cover")
            if (cid.isNotBlank() && cover.isNotBlank()) covers[cid] = cover
        }
    }

    fun needCover(id: String) {
        if (id.isBlank() || covers.containsKey(id) || covers.containsKey("_none_$id")) return
        if (!coverAsked.add(id)) return
        scope.launch {
            requestCovers(id)
            if (!covers.containsKey(id)) covers["_none_$id"] = ""
        }
    }

    fun toggleFollow(item: ManjuItem) {
        if (item.id in followBusy) return
        followBusy = followBusy + item.id
        scope.launch {
            try {
                if (item.followed) {
                    host.json("/api/v1/manju/unfollow", "POST", JSONObject().put("id", item.id).toString())
                    searchItems = searchItems.map { if (it.id == item.id) it.copy(followed = false) else it }
                } else {
                    val body = JSONObject()
                        .put("id", item.id)
                        .put("premiereAt", item.premiereAt)
                        .put("reserveCount", item.reserveCount)
                    host.json("/api/v1/manju/follow", "POST", body.toString())
                    searchItems = searchItems.map { if (it.id == item.id) it.copy(followed = true) else it }
                    if (item.upcoming || item.pending) notice.show("已预约，上线后自动提醒")
                }
                loadFollows(silent = true)
            } catch (e: Exception) {
                notice.show((if (item.followed) "取消失败：" else "关注失败：") + (e.message ?: "网络错误"), true)
            } finally {
                followBusy = followBusy - item.id
            }
        }
    }

    fun unfollow(id: String) {
        pickingId = null
        scope.launch {
            try {
                host.json("/api/v1/manju/unfollow", "POST", JSONObject().put("id", id).toString())
                loadFollows(silent = true)
                notice.show("已取消追更")
            } catch (e: Exception) {
                notice.show("取消失败：${e.message ?: "网络错误"}", true)
            }
        }
    }

    fun reserveByTitle(kw: String) {
        val title = kw.trim()
        if (title.isEmpty()) return
        scope.launch {
            try {
                host.json("/api/v1/manju/follow", "POST", JSONObject().put("title", title).toString())
                searchItems = emptyList()
                searchExact = null
                searchRan = true
                reservedTitle = title
                loadFollows(silent = true)
            } catch (e: Exception) {
                notice.show("预约失败：${e.message ?: "网络错误"}", true)
            }
        }
    }

    fun openBilipai(item: ManjuItem) {
        if (item.pending) {
            notice.show("《${item.title}》还没上线，开播后会自动亮成未看")
            return
        }
        if (!item.viewed) {
            val next = follows.map {
                if (it.id == item.id) it.copy(viewed = true, hasNew = false, change = "", newEpisodes = 0) else it
            }.sortedFollows()
            follows = next
            unviewedCount = next.count { !it.viewed }
            if (item.id !in pendingAcks) saveAcks(pendingAcks + item.id)
            scope.launch { flushAcks() }
        }
        val kw = URLEncoder.encode(item.keyword.ifBlank { item.title }, "UTF-8")
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("bilipai://search?keyword=$kw"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Exception) {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://search.bilibili.com/all?keyword=$kw"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: Exception) {
                notice.show("没跳过去：手机上没有能打开搜索的应用", true)
            }
        }
    }

    fun doSearch() {
        val kw = searchState.text.toString().trim()
        if (kw.isEmpty() || searching) return
        searching = true
        reservedTitle = null
        searchKw = kw
        searchRan = false
        searchExact = null
        searchItems = emptyList()
        coverAsked.clear()
        scope.launch {
            val seen = HashSet<String>()
            var cursor = ""
            try {
                for (page in 0 until 4) {
                    val path = "/api/v1/manju/search?q=" + URLEncoder.encode(kw, "UTF-8") +
                        if (cursor.isNotEmpty()) "&cursor=" + URLEncoder.encode(cursor, "UTF-8") else ""
                    val r = host.json(path, readTimeoutMs = 20_000)
                    var fresh = 0
                    val add = parseItems(r.optJSONArray("items")).filter { seen.add(it.id) }
                    if (add.isNotEmpty()) {
                        fresh = add.size
                        searchItems = searchItems + add
                    }
                    val hasMore = r.optBoolean("hasMore") && r.str("cursor").isNotEmpty()
                    if (fresh == 0 || !hasMore) break
                    cursor = r.str("cursor")
                }
                val hit = searchItems.filter { it.title.contains(kw) }
                searchExact = hit.isNotEmpty()
                if (hit.isNotEmpty()) searchItems = hit
                searchRan = true
            } catch (e: Exception) {
                val hit = searchItems.filter { it.title.contains(kw) }
                if (hit.isNotEmpty()) {
                    searchExact = true
                    searchItems = hit
                }
                searchRan = true
                notice.show("搜索失败：${e.message ?: "网络错误"}", true)
            } finally {
                searching = false
            }
        }
    }

    LaunchedEffect(Unit) {
        loadFollows()
        checkOnOpen()
    }

    val app = context.applicationContext as? Application
    DisposableEffect(app) {
        if (app == null) {
            onDispose {}
        } else {
            val callbacks = object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    scope.launch {
                        if (tab == ManjuTab.Follow) {
                            loadFollows(silent = true)
                            checkOnOpen()
                        } else {
                            flushAcks()
                        }
                    }
                }
                override fun onActivityCreated(activity: Activity, savedInstanceState: android.os.Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: android.os.Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            }
            app.registerActivityLifecycleCallbacks(callbacks)
            onDispose { app.unregisterActivityLifecycleCallbacks(callbacks) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        FathomSubPage(
            title = "漫剧追更",
            onBack = onBack,
            refreshing = refreshing,
            onRefresh = {
                if (!refreshing) {
                    refreshing = true
                    scope.launch {
                        loadFollows()
                        if (tab == ManjuTab.Follow) checkOnOpen()
                        refreshing = false
                    }
                }
            },
        ) { topInset ->
            Column(Modifier.fillMaxSize().padding(top = topInset)) {
                FathomSegmented(
                    items = listOf(ManjuTab.Follow, ManjuTab.Find),
                    selected = tab,
                    onSelect = { next ->
                        if (next != tab) {
                            pickingId = null
                            tab = next
                            if (next == ManjuTab.Follow) {
                                scope.launch {
                                    loadFollows(silent = true)
                                    checkOnOpen()
                                }
                            } else if (searchRan) {
                                scope.launch { flushAcks() }
                            }
                        }
                    },
                    label = { it.label },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.xs),
                )
                when (tab) {
                    ManjuTab.Follow -> FollowPane(
                        items = follows,
                        loaded = followsLoaded,
                        error = followsError,
                        pickingId = pickingId,
                        onCancelPick = { pickingId = null },
                        onOpen = { openBilipai(it) },
                        onPick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            pickingId = it.id
                        },
                        onUnfollow = { unfollow(it.id) },
                        covers = covers,
                        onNeedCover = { needCover(it) },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )

                    ManjuTab.Find -> FindPane(
                        state = searchState,
                        searching = searching,
                        started = searchRan,
                        kw = searchKw,
                        items = searchItems,
                        exact = searchExact,
                        reservedTitle = reservedTitle,
                        busy = followBusy,
                        covers = covers,
                        onNeedCover = { needCover(it) },
                        onSearch = { doSearch() },
                        onToggleFollow = { toggleFollow(it) },
                        onReserve = { reserveByTitle(searchKw) },
                        onGoFollow = {
                            reservedTitle = null
                            tab = ManjuTab.Follow
                            scope.launch {
                                loadFollows(silent = true)
                                checkOnOpen()
                            }
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
        }
        FathomNoticeHost(
            state = notice,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun FollowPane(
    items: List<ManjuItem>,
    loaded: Boolean,
    error: String?,
    pickingId: String?,
    onCancelPick: () -> Unit,
    onOpen: (ManjuItem) -> Unit,
    onPick: (ManjuItem) -> Unit,
    onUnfollow: (ManjuItem) -> Unit,
    covers: Map<String, String>,
    onNeedCover: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        when {
            !loaded && error != null -> EmptyHint("读不到追更清单：$error", Modifier.align(Alignment.Center))
            !loaded -> EmptyHint("正在读取追更清单…", Modifier.align(Alignment.Center))
            items.isEmpty() -> EmptyHint(
                "还没有追更的漫剧。\n切到「搜索」页，给想看的剧点追更。",
                Modifier.align(Alignment.Center),
            )
            else -> Column(Modifier.fillMaxSize()) {
                if (pickingId != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.xs)
                            .clip(RoundedCornerShape(FathomRadius.pill))
                            .background(FathomColors.CardInner)
                            .clickable { onCancelPick() }
                            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
                    ) {
                        Text(
                            text = "点封面中间的「移除」取消追更，点别处退出",
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.Muted,
                        )
                    }
                }
                CardGrid(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    items = items,
                    key = { it.id },
                ) { item ->
                    FollowCard(
                        item = item,
                        coverUrl = item.cover.ifBlank { covers[item.id].orEmpty().ifBlank { covers[item.id] ?: "" } },
                        picking = pickingId == item.id,
                        onOpen = { onOpen(item) },
                        onPick = { onPick(item) },
                        onCancelPick = onCancelPick,
                        onUnfollow = { onUnfollow(item) },
                        onNeedCover = { onNeedCover(item.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FollowCard(
    item: ManjuItem,
    coverUrl: String,
    picking: Boolean,
    onOpen: () -> Unit,
    onPick: () -> Unit,
    onCancelPick: () -> Unit,
    onUnfollow: () -> Unit,
    onNeedCover: () -> Unit,
) {
    LaunchedEffect(item.id, item.cover) {
        if (item.cover.isBlank() && coverUrl.isBlank()) onNeedCover()
    }
    val haptics = LocalHapticFeedback.current
    val badge = stateOf(item)
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(11.dp))
                .then(
                    if (item.hasNew) Modifier.border(1.5.dp, FathomColors.Red, RoundedCornerShape(11.dp)) else Modifier,
                )
                .pointerInput(item.id, picking) {
                    detectTapGestures(
                        onTap = {
                            if (picking) onCancelPick() else onOpen()
                        },
                        onLongPress = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onPick()
                        },
                    )
                },
        ) {
            CoverImage(url = coverUrl, title = nameOf(item), modifier = Modifier.fillMaxSize())
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = epText(item),
                    style = MaterialTheme.typography.labelSmall.tagSmall().copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(5.dp))
                        .background(FathomColors.GlassFallback.copy(alpha = 0.68f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
                Spacer(Modifier.width(4.dp))
                StateChip(badge)
            }
            if (picking) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(FathomColors.GlassFallback.copy(alpha = 0.55f)),
                )
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(FathomRadius.sheet))
                        .background(FathomColors.Red)
                        .clickable { onUnfollow() }
                        .padding(horizontal = FathomSpace.xl, vertical = FathomSpace.md),
                ) {
                    Text(
                        text = "移除",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                    )
                }
            }
        }
        Text(
            text = nameOf(item),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = FathomColors.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = FathomSpace.xs)
                .clickable { if (picking) onCancelPick() else onOpen() },
        )
    }
}

@Composable
private fun StateChip(badge: StateBadge) {
    val bg: Color
    val fg: Color
    val borderColor: Color?
    when (badge.tone) {
        0 -> {
            bg = FathomColors.Red
            fg = Color.White
            borderColor = null
        }
        2 -> {
            bg = FathomColors.GlassFallback.copy(alpha = 0.55f)
            fg = FathomColors.Amber
            borderColor = FathomColors.Amber
        }
        else -> {
            bg = FathomColors.GlassFallback.copy(alpha = 0.55f)
            fg = Color.White.copy(alpha = 0.78f)
            borderColor = null
        }
    }
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = badge.text,
        style = MaterialTheme.typography.labelSmall.tagSmall().copy(fontWeight = FontWeight.SemiBold),
        color = fg,
        maxLines = 1,
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

@Composable
private fun FindPane(
    state: androidx.compose.foundation.text.input.TextFieldState,
    searching: Boolean,
    started: Boolean,
    kw: String,
    items: List<ManjuItem>,
    exact: Boolean?,
    reservedTitle: String?,
    busy: Set<String>,
    covers: Map<String, String>,
    onNeedCover: (String) -> Unit,
    onSearch: () -> Unit,
    onToggleFollow: (ManjuItem) -> Unit,
    onReserve: () -> Unit,
    onGoFollow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            FathomInput(
                state = state,
                modifier = Modifier.weight(1f),
                placeholder = "搜漫剧名",
                maxLines = 1,
                verticalPadding = FathomSpace.sm,
                onImeSend = { onSearch() },
            )
            FathomButton(
                text = if (searching) "搜索中…" else "搜索",
                onClick = onSearch,
                size = FathomButtonSize.Medium,
                enabled = !searching,
            )
        }
        val reserved = reservedTitle
        when {
            reserved != null -> Column(
                Modifier.fillMaxSize().padding(horizontal = FathomSpace.pageEdge),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                EmptyHint("已预约《$reserved》\n上游一出现这部剧就会亮成未看。")
                Spacer(Modifier.height(FathomSpace.lg))
                FathomButton(text = "去看追更清单", onClick = onGoFollow)
            }
            searching && items.isEmpty() -> EmptyHint("搜索中…", Modifier.fillMaxSize())
            !started -> EmptyHint("输入剧名搜一下", Modifier.fillMaxSize())
            items.isEmpty() -> Column(
                Modifier.fillMaxSize().padding(horizontal = FathomSpace.pageEdge),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                EmptyHint("没搜到同名漫剧\n它可能还没上线，先预约，上线后自动提醒。")
                Spacer(Modifier.height(FathomSpace.lg))
                FathomButton(text = "预约《$kw》", onClick = onReserve, tone = FathomButtonTone.Outline)
            }
            else -> CardGrid(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                items = items,
                key = { it.id },
                header = {
                    Text(
                        text = "找到 ${items.size} 部" + if (searching) "（还在翻）" else "",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = FathomColors.Muted,
                        modifier = Modifier.padding(horizontal = FathomSpace.xs, vertical = FathomSpace.xs),
                    )
                    if (exact == false && kw.isNotBlank()) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = FathomSpace.sm)
                                .border(1.dp, FathomColors.Border, RoundedCornerShape(11.dp))
                                .padding(FathomSpace.md),
                        ) {
                            Text(
                                text = "没有叫《$kw》的连载剧——可能还没上线。",
                                style = MaterialTheme.typography.labelSmall,
                                color = FathomColors.Muted,
                            )
                            Spacer(Modifier.height(FathomSpace.sm))
                            FathomButton(
                                text = "预约这部剧，上线后提醒",
                                onClick = onReserve,
                                tone = FathomButtonTone.Outline,
                                size = FathomButtonSize.Small,
                            )
                        }
                    }
                },
            ) { item ->
                FindCard(
                    item = item,
                    coverUrl = item.cover.ifBlank { covers[item.id].orEmpty().ifBlank { covers[item.id] ?: "" } },
                    busy = item.id in busy,
                    onToggleFollow = { onToggleFollow(item) },
                    onNeedCover = { onNeedCover(item.id) },
                )
            }
        }
    }
}

@Composable
private fun FindCard(
    item: ManjuItem,
    coverUrl: String,
    busy: Boolean,
    onToggleFollow: () -> Unit,
    onNeedCover: () -> Unit,
) {
    LaunchedEffect(item.id, item.cover) {
        if (item.cover.isBlank() && coverUrl.isBlank()) onNeedCover()
    }
    val right = if (item.upcoming) {
        val day = dayLabel(item.premiereAt)
        if (day.isNotEmpty()) "待播 · $day 上线" else "待播"
    } else {
        item.rightText.ifBlank { if (item.episodeCount > 0) "${item.episodeCount} 集" else "" }
    }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(11.dp))
                .border(1.dp, FathomColors.BorderSoft, RoundedCornerShape(11.dp)),
        ) {
            CoverImage(url = coverUrl, title = item.title, modifier = Modifier.fillMaxSize())
        }
        Text(
            text = item.title,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = FathomColors.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(top = FathomSpace.xs),
        )
        if (right.isNotBlank()) {
            Text(
                text = right,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
            )
        }
        Spacer(Modifier.height(FathomSpace.xs))
        FathomButton(
            text = when {
                item.followed -> "已追更"
                item.upcoming -> "预约"
                else -> "追更"
            },
            onClick = onToggleFollow,
            modifier = Modifier.fillMaxWidth(),
            tone = if (item.followed) FathomButtonTone.Secondary else FathomButtonTone.Primary,
            size = FathomButtonSize.Small,
            enabled = !busy,
        )
    }
}

@Composable
private fun CardGrid(
    modifier: Modifier,
    items: List<ManjuItem>,
    key: (ManjuItem) -> Any,
    header: (@Composable () -> Unit)? = null,
    cell: @Composable (ManjuItem) -> Unit,
) {
    BoxWithConstraints(modifier) {
        val cellWidth = (maxWidth * 0.13f).coerceIn(96.dp, 200.dp)
        val columns = (((maxWidth + 7.dp) / (cellWidth + 7.dp)).toInt()).coerceAtLeast(1)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = FathomSpace.pageEdge,
                end = FathomSpace.pageEdge,
                top = FathomSpace.xs,
                bottom = FathomSpace.xxxl,
            ),
            verticalArrangement = Arrangement.spacedBy(9.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (header != null) {
                item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { header() }
            }
            items(items, key = key) { item -> cell(item) }
        }
    }
}

@Composable
private fun CoverImage(url: String, title: String, modifier: Modifier = Modifier) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(CoverCache.peek(url)?.asImageBitmap()) }
    LaunchedEffect(url) {
        if (url.isBlank() || bitmap != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val conn = URL(url).openConnection()
                conn.connectTimeout = 6000
                conn.readTimeout = 10000
                (conn as? java.net.HttpURLConnection)?.setRequestProperty("User-Agent", "Mozilla/5.0")
                conn.getInputStream().use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
        if (loaded != null) {
            CoverCache.put(url, loaded)
            bitmap = loaded.asImageBitmap()
        }
    }
    Box(
        modifier = modifier.background(FathomColors.CardInner),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = title.trim().take(1),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = FathomColors.Muted,
            )
        }
    }
}

@Composable
private fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = FathomColors.Muted,
        textAlign = TextAlign.Center,
        modifier = modifier.padding(horizontal = FathomSpace.xl, vertical = FathomSpace.lg),
    )
}

private const val KEY_ACKS = "pending_ack"

private fun loadAcks(prefs: android.content.SharedPreferences): List<String> {
    val raw = prefs.getString(KEY_ACKS, "") ?: return emptyList()
    if (raw.isBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
    }.getOrDefault(emptyList())
}
