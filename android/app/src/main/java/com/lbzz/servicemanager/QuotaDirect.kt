package com.lbzz.servicemanager

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * 额度页数据源：手机自己直连各家供应商接口，不经守护、不留缓存、不轮询。
 *
 * 调用信息原先在守护 snapshot.py 里，为了喂额度页还挂了一个每 5 分钟的预取线程，
 * 结果就是"刷新"永远读内存旧数（2026-09-18 排查）。现在凭据随 /api/v1/models 的模型配置列表下发
 * （只在内存里缓存一次），之后每次都是真打供应商。
 *
 * 2026-11-15 定口径：三家全部只由手机本机直连，不借 Mac 的局域网代理，也不经守护取数。
 * 手机网络自己能不能通由手机承担；读不到就如实写读不到，不绕道。
 *
 * b.ai 2026-12-18 按用户要求整组删除（额度卡、密钥口径与直连读取一并摘掉）。
 */
object QuotaDirect {
    private const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"
    private const val CONNECT_MS = 6000
    private const val READ_MS = 20000
    private const val OVERALL_S = 40L          // 各家并行，手机网络慢于 Mac，总超时放宽
    // 几家供应商并发读取。
    private val pool = Executors.newFixedThreadPool(8)

    /** creds = 从模型配置列表各分组 quota 段拼出的凭据；done 回的就是额度页原来那套 providers 结构。 */
    fun fetchAll(creds: JSONObject, done: (JSONObject) -> Unit) {
        val providers = creds.optJSONObject("providers") ?: JSONObject()
        val slots = AtomicReferenceArray<JSONObject>(2)
        val latch = CountDownLatch(2)
        val ids = arrayOf("opencode-go", "cmd")
        val jobs = arrayOf(
            { slots.set(0, openCodeGo(providers.optJSONObject("opencode-go"))) },
            { slots.set(1, commandCode(providers.optJSONObject("cmd"))) })
        for (i in ids.indices) {
            val id = ids[i]
            pool.execute {
                try { jobs[i]() } catch (e: Exception) {
                    slots.set(i, failure(id, "直连失败：${e.message ?: "网络错误"}"))
                } finally { latch.countDown() }
            }
        }
        pool.execute {
            val finished = latch.await(OVERALL_S, TimeUnit.SECONDS)
            if (!finished) for (i in ids.indices) if (slots.get(i) == null) slots.set(i, failure(ids[i], "读取超时（$OVERALL_S 秒未返回）"))
            val arr = JSONArray()
            for (i in ids.indices) if (slots.get(i) != null) arr.put(slots.get(i))
            done(JSONObject().put("ok", true).put("updatedAt", nowIsoUtc()).put("providers", arr)
                    .put("message", if (finished) "" else "部分供应商未在 ${OVERALL_S} 秒内返回"))
        }
    }

    /**
     * 各家并发、各自独立回调：每家一回包立即 onOne(provider JSONObject)，让 UI 那一卡
     * 先到先渲染，余额则统一搬到「读取中…」骨架。全到齐再 onAll() 给 UI 释放全局锁。
     *
     * 相比 fetchAll：fetchAll 等三屏齐才一并回包，UI 整页一起刷新——对手机直连 40 秒总超时，
     * 早期已到的供应商还要等最慢一家。fetchEach 把整页加载时长砍到「最慢一家」而不是「
     * 整组串行总耗时」。
     */
    fun fetchEach(creds: JSONObject, onOne: (JSONObject) -> Unit, onAll: (Boolean) -> Unit = {}) {
        val providers = creds.optJSONObject("providers") ?: JSONObject()
        val ids = arrayOf("opencode-go", "cmd", "tokenhub")
        val jobs = arrayOf(
            { openCodeGo(providers.optJSONObject("opencode-go")) },
            { commandCode(providers.optJSONObject("cmd")) },
            { tokenHub(providers.optJSONObject("tokenhub")) })
        val latch = CountDownLatch(ids.size)
        for (i in ids.indices) {
            val id = ids[i]
            pool.execute {
                val r = try { jobs[i]() } catch (e: Exception) { failure(id, "直连失败：${e.message ?: "网络错误"}") }
                onOne(r)
                latch.countDown()
            }
        }
        pool.execute {
            val finished = latch.await(OVERALL_S, TimeUnit.SECONDS)
            onAll(finished)
        }
    }

    /** 单家直连读取：首页余额卡只拉正在用的那一家，不必各家全跑。回包形状与 fetchEach 的单家一致。 */
    fun fetchOne(id: String, creds: JSONObject, onOne: (JSONObject) -> Unit) {
        val providers = creds.optJSONObject("providers") ?: JSONObject()
        pool.execute {
            val r = try {
                when (id) {
                    "opencode-go" -> openCodeGo(providers.optJSONObject("opencode-go"))
                    "cmd" -> commandCode(providers.optJSONObject("cmd"))
                    else -> failure(id, "没有这家的额度口径")
                }
            } catch (e: Exception) { failure(id, "直连失败：${e.message ?: "网络错误"}") }
            onOne(r)
        }
    }

    // ---- 各家一次调用 -------------------------------------------------

    /**
     * TokenHub：套餐额度在控制台站（tokenhub.cash），GET /api/me/packages 用同一把 master key 鉴权。
     * 只取回包第一张卡（用户 2026-12-07 定）：total_quota / remaining_quota 算已用百分比。
     */
    private fun tokenHub(cfg: JSONObject?): JSONObject {
        val id = "tokenhub"; val name = "TokenHub"
        val key = cfg?.optString("apiKey").orEmpty()
        if (key.isBlank()) return failure(id, name, "未配置 API Token")
        val base = cfg?.optString("base")?.ifBlank { null } ?: "https://tokenhub.cash"
        val d = getJson("$base/api/me/packages", mapOf("Authorization" to "Bearer $key"))
            ?: return failure(id, name, "TokenHub 套餐读取超时或失败")
        val pkg = d.optJSONArray("packages")?.optJSONObject(0)
            ?: return failure(id, name, "TokenHub 没有套餐")
        val total = numOrNull(pkg.opt("total_quota"))
        val remaining = numOrNull(pkg.opt("remaining_quota"))
        val percent = if (total != null && total > 0 && remaining != null)
            round((total - remaining) / total * 100, 0).toInt().coerceIn(0, 100) else null
        return ok(id, name)
            .put("planName", pkg.optString("plan_display_name"))
            .put("totalQuota", total ?: JSONObject.NULL)
            .put("remainingQuota", remaining ?: JSONObject.NULL)
            .put("usedPercent", percent ?: JSONObject.NULL)
    }

    private fun openCodeGo(cfg: JSONObject?): JSONObject {
        val id = "opencode-go"
        val key = cfg?.optString("apiKey").orEmpty()
        if (key.isBlank()) return failure(id, "未配置 API Token")
        val base = cfg?.optString("base")?.ifBlank { null } ?: "https://opencode.ai"
        val d = getJson("$base/inference/go/v1/usage", mapOf("Authorization" to "Bearer $key"))
            ?: return failure(id, "OpenCode Go 用量读取超时或失败")
        val usage = d.optJSONObject("usage") ?: return failure(id, d.optString("message").ifBlank { "OpenCode Go 用量回包异常" })
        return ok(id, "OpenCode Go").put("rolling", usage.optJSONObject("rolling") ?: JSONObject())
            .put("weekly", usage.optJSONObject("weekly") ?: JSONObject())
            .put("monthly", usage.optJSONObject("monthly") ?: JSONObject())
    }

    /**
     * Command Code（GOAT 订阅）：走命令行客户端 `/usage` 用的同一对只读接口。
     *
     * - `GET /alpha/billing/credits`：5 小时与每周两个滚动窗口的 used/cap/resetAt（毫秒时间戳），
     *   外加剩余月度 credits（monthlyCredits，单位是 plan 的 credit 值，不是美元）。
     * - `GET /alpha/usage/summary`：本计费周期从月度池里划走的 credits（totalMonthlyCredits）。
     *   月度总数只在"已用 + 剩余"里现算，不照抄上游套餐表——套餐档位会随活动变，抄一份就会漂。
     * - `GET /alpha/billing/subscriptions`：月度池自己没有 resetAt，截止时刻取订阅的
     *   currentPeriodEnd（2026-11-21 补：月额度那一行此前空白，就是漏了这一跳）。
     *
     * 三个窗只报已用百分比与重置时刻，与 OpenCode Go 那张卡同一种读法：数字自己说话，不折算成金额。
     */
    private fun commandCode(cfg: JSONObject?): JSONObject {
        val id = "cmd"; val name = "Command Code"
        val key = cfg?.optString("apiKey").orEmpty()
        if (key.isBlank()) return failure(id, name, "未配置 API Key")
        val base = cfg?.optString("base")?.ifBlank { null } ?: "https://api.commandcode.ai"
        val auth = mapOf("Authorization" to "Bearer $key")
        val d = getJson("$base/alpha/billing/credits", auth)
            ?: return failure(id, name, "Command Code 额度读取超时或失败")
        val credits = d.optJSONObject("credits")
            ?: return failure(id, name, "Command Code 额度回包异常")
        val windows = d.optJSONObject("windowLimits")
        val remaining = numOrNull(credits.opt("monthlyCredits"))
        // 月度已用：summary 取不到就只留窗口两段，不拿 0 冒充"本月没花"
        val used = getJson("$base/alpha/usage/summary", auth)
            ?.let { numOrNull(it.opt("totalMonthlyCredits")) }
        val monthlyTotal = if (remaining != null && used != null) remaining + used else null
        // 月度池没有自己的 resetAt：额度周期末就是订阅的 currentPeriodEnd，取不到就空着不猜
        val sub = subscription(base, auth)
        val periodEnd = sub?.optString("currentPeriodEnd")?.ifBlank { null }
        // 订阅到期（2026-12-18 用户定）：到期后额度接口照样回包、百分比照样有数，但付费模型一律
        // 400「insufficient credits」。只摆百分比会让人以为还能用，所以状态单独报出来、端上改摆「过期」。
        val status = sub?.optString("status").orEmpty()
        return ok(id, name)
            .put("fiveHour", windowOf(windows?.optJSONObject("fiveHour")))
            .put("weekly", windowOf(windows?.optJSONObject("weekly")))
            .put("monthly", JSONObject()
                .put("percent", if (monthlyTotal != null && monthlyTotal > 0)
                    round(used!! / monthlyTotal * 100, 0).toInt().coerceIn(0, 100) else JSONObject.NULL)
                .put("resetsAt", periodEnd ?: JSONObject.NULL))
            // 只有 active / trialing 算有效订阅；past_due（欠费）、canceled、unpaid 等一律按到期处理
            .put("expired", status.isNotBlank() && status !in ACTIVE_SUB_STATUS)
            .put("planStatus", status)
            .put("credits", JSONObject()
                .put("monthlyRemaining", remaining ?: JSONObject.NULL)
                .put("monthlyUsed", used ?: JSONObject.NULL))
    }

    /** 上游一个滚动窗口 → {percent, resetsAt(UTC ISO)}；字段缺就缺，不猜。 */
    private fun windowOf(w: JSONObject?): JSONObject {
        val used = numOrNull(w?.opt("used"))
        val cap = numOrNull(w?.opt("cap"))
        val percent = if (used != null && cap != null && cap > 0)
            round(used / cap * 100, 0).toInt().coerceIn(0, 100) else null
        val resetMs = numOrNull(w?.opt("resetAt"))?.toLong()
        return JSONObject()
            .put("percent", percent ?: JSONObject.NULL)
            .put("resetsAt", resetMs?.let { isoFromMs(it) } ?: JSONObject.NULL)
    }

    /** 订阅详情（GET /alpha/billing/subscriptions 的 data）：月度周期末与订阅状态都从这一跳取。 */
    private fun subscription(base: String, auth: Map<String, String>): JSONObject? =
        getJson("$base/alpha/billing/subscriptions", auth)?.optJSONObject("data")

    /** 有效订阅状态白名单：其余（past_due / canceled / unpaid …）都按「过期」处理。 */
    private val ACTIVE_SUB_STATUS = setOf("active", "trialing")

    private fun isoFromMs(ms: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(ms))

    // ---- HTTP 小工具（一次调用一个连接，绝不用守护那条通道） ----------------

    private fun open(url: String, method: String, headers: Map<String, String>): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = CONNECT_MS
        c.readTimeout = READ_MS
        c.instanceFollowRedirects = false
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("User-Agent", UA)
        for ((k, v) in headers) c.setRequestProperty(k, v)
        return c
    }

    private fun readJson(c: HttpURLConnection): Pair<JSONObject, String>? {
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.let { s -> BufferedInputStream(s).bufferedReader().use { it.readText() } } ?: return null
        val obj = try { JSONObject(text) } catch (e: Exception) { null } ?: return null
        val cookie = c.getHeaderFields()["Set-Cookie"]?.firstOrNull()?.substringBefore(';').orEmpty()
        return obj to cookie
    }

    /** 取不回 JSON 时把网络层原因带出来，提示里要能看出是连不上还是回了非 JSON。 */
    private fun getJsonE(url: String, headers: Map<String, String>): Pair<JSONObject?, String?> =
        try { open(url, "GET", headers).let { readJson(it)?.first to null } } catch (e: Exception) { null to (e.message ?: e.javaClass.simpleName) }

    private fun getJson(url: String, headers: Map<String, String>): JSONObject? =
        getJsonE(url, headers).first

    /** 返回的 JSONObject 额外带一个 cookie 字段，供下一跳带会话用。 */
    private fun postJson(url: String, body: String, headers: Map<String, String>?): JSONObject? {
        return try {
            val c = open(url, "POST", (headers ?: emptyMap()) + mapOf("Content-Type" to "application/json"))
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val (obj, cookie) = readJson(c) ?: return null
            obj.put("cookie", cookie)
        } catch (e: Exception) { null }
    }

    // ---- 结果装配 ---------------------------------------------------------

    private fun numOrNull(v: Any?): Double? = when (v) {
        is Number -> v.toDouble()
        else -> null      // bool 不是额度，字符串也不是额度
    }

    private fun round(v: Double, digits: Int): Double {
        val m = Math.pow(10.0, digits.toDouble())
        return Math.round(v * m) / m
    }

    private fun ok(id: String, name: String = NAMES[id] ?: id): JSONObject =
        JSONObject().put("id", id).put("name", name).put("ok", true).put("message", "")

    private fun failure(id: String, name: String = NAMES[id] ?: id, message: String): JSONObject =
        JSONObject().put("id", id).put("name", name).put("ok", false).put("message", message)

    private fun failure(id: String, message: String) = failure(id, NAMES[id] ?: id, message)

    private fun nowIsoUtc(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date())

    private val NAMES = mapOf("opencode-go" to "OpenCode Go", "cmd" to "Command Code")
}
