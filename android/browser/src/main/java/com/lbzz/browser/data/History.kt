package com.lbzz.browser.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一条浏览历史：标题可以晚到（网页 onReceivedTitle 比 onPageFinished 晚），所以允许空。 */
data class HistoryEntry(
    val url: String,
    val title: String,
    val visitedAt: Long,
)

/**
 * 浏览历史：只留在手机上，只留 48 小时（2026-11-20 用户定）。
 *
 * 口径：
 * 1. 无痕标签一条都不记——由调用方（会话层）判断，这一层不做例外；
 * 2. 过 48 小时的条目在读、写、定时清理时都会当场删掉，不留"过期但还在列表里"的中间态；
 * 3. 同一个地址只留一条：再访就把时间提到最前，不堆出一串同站记录；
 * 4. 上限 200 条，防止长时间浏览把 SharedPreferences 撑大。
 */
object BrowserHistory {

    private const val PREFS = "browser_history"
    private const val KEY = "items"
    private const val MAX = 200

    /** 保留时长：48 小时。 */
    const val RETENTION_MS = 48L * 60L * 60L * 1000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 读清单：顺手把过期的删掉，再按时间倒序给。 */
    suspend fun load(context: Context): List<HistoryEntry> = withContext(Dispatchers.IO) {
        val all = raw(context)
        val now = System.currentTimeMillis()
        val alive = all.filter { now - it.visitedAt in 0 until RETENTION_MS }
        if (alive.size != all.size) write(context, alive)
        alive.sortedByDescending { it.visitedAt }
    }

    /** 记一次访问：同地址提到最前，时间刷新成这次；新标题为空时留住原来的（标题常常比提交晚到）。 */
    suspend fun record(context: Context, url: String, title: String) = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext
        val now = System.currentTimeMillis()
        val all = raw(context)
        val kept = all.filter { now - it.visitedAt in 0 until RETENTION_MS && it.url != url }
        val old = all.firstOrNull { it.url == url }?.title.orEmpty()
        val nextTitle = title.ifBlank { old }
        write(context, (listOf(HistoryEntry(url, nextTitle, now)) + kept).take(MAX))
    }

    /**
     * 标题晚到：只补标题，不动时间。
     * 标题是网页自己给的，常常在 onPageFinished 之后才到；不补的话历史里一排全是网址。
     */
    suspend fun retitle(context: Context, url: String, title: String) = withContext(Dispatchers.IO) {
        if (title.isBlank()) return@withContext
        val all = raw(context)
        val idx = all.indexOfFirst { it.url == url }
        if (idx < 0 || all[idx].title == title) return@withContext
        val next = all.toMutableList()
        next[idx] = next[idx].copy(title = title)
        write(context, next)
    }

    /** 删掉选中/指定的若干条（只删记录，不碰任何文件）。 */
    suspend fun remove(context: Context, urls: Set<String>) = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) return@withContext
        write(context, raw(context).filterNot { it.url in urls })
    }

    /** 清空全部。 */
    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        prefs(context).edit().remove(KEY).apply()
    }

    // ---- 存取 ----------------------------------------------------------------

    private fun raw(context: Context): List<HistoryEntry> {
        val text = prefs(context).getString(KEY, null) ?: return emptyList()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<HistoryEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (url.isBlank()) continue
            out.add(
                HistoryEntry(
                    url = url,
                    title = o.optString("title"),
                    visitedAt = o.optLong("visitedAt"),
                ),
            )
        }
        return out
    }

    private fun write(context: Context, items: List<HistoryEntry>) {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject()
                    .put("url", item.url)
                    .put("title", item.title)
                    .put("visitedAt", item.visitedAt),
            )
        }
        prefs(context).edit().putString(KEY, arr.toString()).apply()
    }

    /** 相对时间：历史里"刚刚 / 12 分钟前 / 3 小时前"比绝对时刻好读。 */
    fun fmtAgo(visitedAt: Long, now: Long = System.currentTimeMillis()): String {
        val diff = (now - visitedAt).coerceAtLeast(0)
        val minutes = diff / 60_000
        return when {
            minutes < 1 -> "刚刚"
            minutes < 60 -> "$minutes 分钟前"
            diff < RETENTION_MS -> "${diff / 3_600_000} 小时前"
            else -> SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(visitedAt))
        }
    }
}
