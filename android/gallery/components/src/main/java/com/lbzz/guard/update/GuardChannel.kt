package com.lbzz.guard.update

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 守护地址表：一台设备一条记录，所有 App 共用这一份。
 *
 * 设备身份取 discovery 的 instanceId（装机的稳定标识），名字取 host（机器名）；
 * 一台机器可能同时有局域网与公网隧道两条路由，所以设备下面再挂路由，局域网在前。
 *
 * 两个来源，任一拿到就整表落盘：
 * - /api/v1/discovery：连着的应用顺路刷新当前设备的路由（带 instanceId/host/edition）；
 * - /dl/versions.json 顶层 routes：公开清单，任何 App 都能读，更新检查靠它。
 *
 * 切换设备只是换「当前设备」的指针，后续请求都走它的路由表；
 * [generation] 变化时 ControlLink 会丢掉已经固化的地址，立即改用新设备。
 *
 * [BOOTSTRAP] 只在一次都没连上过守护时兜底（装机自举），不参与日常寻址。
 */
object GuardChannel {

    private const val PREFS = "guard_channel"
    private const val KEY_DEVICES = "devices"
    private const val KEY_ACTIVE = "active"
    private const val KEY_ROUTES = "routes"

    /** 拉 discovery 的频率：节点换得很慢，10 分钟一次足够。 */
    private const val REFRESH_INTERVAL_MS = 10 * 60 * 1000L

    /** 拉失败（离线、白名单拒绝）时 1 分钟后再试：不留 10 分钟的空窗。 */
    private const val RETRY_INTERVAL_MS = 60 * 1000L

    data class Route(val base: String, val transport: String)

    data class Device(
        val id: String,
        val name: String,
        val platform: String = "",
        val edition: String = "",
        val routes: List<Route> = emptyList(),
    ) {
        /** 卡片上那一行：机器名 + 平台；名字空时退回路由主机。 */
        val title: String
            get() = name.ifBlank {
                routes.firstOrNull()?.base?.let { runCatching { URL(it).host }.getOrNull() } ?: id
            }

        val subtitle: String
            get() = listOfNotNull(
                when (platform) {
                    "windows" -> "Windows"
                    "darwin" -> "Mac"
                    "" -> null
                    else -> platform
                },
                if (edition == "lite") "精简版" else null,
                routes.firstOrNull { it.transport == "lan" }?.base
                    ?: routes.firstOrNull()?.base,
            ).joinToString(" · ")
    }

    /** 装机自举种子：一台设备都没记过时才用。 */
    private val BOOTSTRAP = listOf(
        Route("http://192.168.1.65:8888", "lan"),
        Route("http://8.137.212.122:16178", "frp"),
    )

    private const val BUILTIN_MAC = "builtin:mac"
    private const val BUILTIN_WINDOWS = "builtin:windows"

    /**
     * 两台常驻守机的内置地址：抽屉里的 Mac ｜ Windows 开关一上来就两台都在，
     * 不用先去设置里加设备。discovery 认出同平台的机器时用认出来的那份（带 instanceId 与真实路由），
     * 内置这份只补缺位。
     */
    private val BUILTIN = listOf(
        Device(BUILTIN_MAC, "Mac", "darwin", "full", BOOTSTRAP),
        Device(
            // 那台机器只跑隧道（可能连自己的局域网都没有），所以内置地址只给公网入口：
            // 它自述里的 192.168.1.13 是它自己的网段，在家这边连不通，先试只会白等一次超时。
            BUILTIN_WINDOWS, "Windows", "windows", "lite",
            listOf(Route("http://8.137.212.122:57313", "frp")),
        ),
    )

    /** 内置的两台守机：设置里删不掉，也不落盘。 */
    fun isBuiltin(id: String) = id == BUILTIN_MAC || id == BUILTIN_WINDOWS

    @Volatile
    private var devicesCache: List<Device>? = null

    @Volatile
    private var activeCache: String? = null

    /** 设备切换代数：变了就说明地址表整体换了，调用方要丢掉已固化的地址。 */
    @Volatile
    var generation = 0
        private set

    /**
     * 设备表版本：加/删/切设备后 +1，供 Compose 订阅。
     * [generation] 是给 ControlLink 判失效的普通变量，改了不会触发重组。
     */
    var revision by mutableStateOf(0)
        private set

    fun devices(context: Context): List<Device> {
        val cached = devicesCache ?: synchronized(this) {
            devicesCache ?: load(context).also { devicesCache = it }
        }
        val active = activeId(context)
        val mac = cached.firstOrNull { it.platform == "darwin" && it.id == active }
            ?: cached.firstOrNull { it.platform == "darwin" }
            ?: BUILTIN.firstOrNull { it.id == BUILTIN_MAC }
        val windows = cached.firstOrNull { it.platform == "windows" && it.id == active }
            ?: cached.firstOrNull { it.platform == "windows" }
            ?: BUILTIN.firstOrNull { it.id == BUILTIN_WINDOWS }
        // Mac 在前、Windows 在后，开关的左右就是这两台；其他平台（如果有）排在后面。
        return listOfNotNull(mac, windows) +
            cached.filter { it.platform != "darwin" && it.platform != "windows" }
    }

    private fun fallbackDevice(): Device {
        val id = BOOTSTRAP.firstOrNull()?.base.orEmpty()
        return Device(id = id, name = "未连接过守护", routes = BOOTSTRAP)
    }

    fun activeId(context: Context): String =
        activeCache ?: synchronized(this) {
            activeCache ?: prefs(context).getString(KEY_ACTIVE, null).also { activeCache = it }
        }.orEmpty()

    fun activeDevice(context: Context): Device {
        val all = devices(context)
        val id = activeId(context)
        return all.firstOrNull { it.id == id } ?: all.firstOrNull() ?: fallbackDevice()
    }

    /** 整张地址表，局域网在前；没缓存过就返回自举种子。 */
    fun routes(context: Context): List<Route> =
        activeDevice(context).routes.ifEmpty { BOOTSTRAP }

    /**
     * 可连候选地址（按优先级）：只取当前设备的地址表。
     * 自举种子是 Mac 的地址，只有当前设备是 Mac 时才追加兜底；
     * 否则切到 Windows 后会把 Mac 局域网地址混进来，卡片和数据就偷偷读回 Mac 了。
     */
    fun candidates(context: Context): List<String> {
        val active = activeDevice(context)
        val own = active.routes.ifEmpty { BOOTSTRAP }.map { it.base }
        val fallback = if (active.platform == "windows") emptyList() else BOOTSTRAP.map { it.base }
        return (own + fallback).distinct()
    }

    /**
     * 某台设备现在连不连得上：只打它的 discovery，按自己的路由表逐条试。
     * 开关用它把离线设备灰掉，避免切过去才发现连不上。
     */
    fun probe(context: Context, device: Device, connectMs: Int = 1200, readMs: Int = 2000): Boolean {
        val bases = device.routes.ifEmpty { BOOTSTRAP }.map { it.base }
        return bases.any { base ->
            getJson("$base/api/v1/discovery", context, connectMs, readMs) != null
        }
    }

    /** 当前该用的公网隧道地址：缓存优先，没有缓存才落到自举种子。 */
    fun current(context: Context): String =
        routes(context).firstOrNull { it.transport == "frp" }?.base.orEmpty()

    /** 局域网直连候选：给「回家后换回局域网」的后台探测用。 */
    fun lanCandidates(context: Context): List<String> =
        routes(context).filter { it.transport == "lan" }.map { it.base }

    fun isLite(context: Context): Boolean =
        runCatching { activeDevice(context).edition == "lite" }.getOrDefault(false)

    /** 判断某个地址是不是局域网：只看地址本身，不依赖缓存顺序。 */
    fun isLan(base: String): Boolean {
        val host = runCatching { URL(base).host }.getOrNull() ?: return false
        return host == "localhost" || host.endsWith(".local") ||
            host.startsWith("192.168.") || host.startsWith("10.") ||
            (host.startsWith("172.") &&
                host.split('.').getOrNull(1)?.toIntOrNull()?.let { it in 16..31 } == true)
    }

    /**
     * 切换当前设备。地址表没变的重复点击不涨代数——否则每次点都会把已固化的地址清掉。
     */
    fun selectDevice(context: Context, id: String) {
        if (id.isBlank() || id == activeId(context)) return
        synchronized(this) {
            if (id == activeCache) return
            prefs(context).edit().putString(KEY_ACTIVE, id).apply()
            activeCache = id
            generation += 1
            revision += 1
        }
    }

    /**
     * 手工添加设备：填 IP:8888（或完整 http 地址），当场读一次 discovery 认身份。
     *
     * 这是 Windows 设备第一次接进来的唯一入口：App 手上没有它的任何地址，
     * 局域网广播也不是每台路由器都放行，所以必须能手填并即时验证。
     *
     * @return 读到的设备
     * @throws IllegalArgumentException 地址不通或不是守护
     */
    fun addDevice(context: Context, input: String): Device {
        val base = normalize(input)
        val json = getJson("$base/api/v1/discovery", context, 2500, 4000)
            ?: throw IllegalArgumentException("连不上 $base，检查 IP、端口和防火墙")
        val device = rememberDiscovery(context, json, base)
            ?: throw IllegalArgumentException("$base 没有回设备标识，不像是守护地址")
        selectDevice(context, device.id)
        return device
    }

    /** 去掉设备记录；删的是当前设备时退回第一台。内置的两台删不掉。 */
    fun removeDevice(context: Context, id: String) {
        if (id.isBlank() || isBuiltin(id)) return
        synchronized(this) {
            val wasActive = activeId(context) == id
            val left = devices(context).filterNot { it.id == id }
            if (left.isEmpty()) return
            save(context, left, if (wasActive) left.first().id else activeId(context))
            if (wasActive) generation += 1
        }
    }

    private fun normalize(input: String): String {
        var text = input.trim().trimEnd('/')
        if (text.isEmpty()) throw IllegalArgumentException("地址不能为空")
        if (!text.startsWith("http://") && !text.startsWith("https://")) text = "http://$text"
        if (runCatching { URL(text) }.isFailure) throw IllegalArgumentException("地址格式不对：$input")
        return text
    }

    /**
     * 读更新清单：按候选顺序找第一条能读通的地址，顺手把清单里的路由表落盘。
     *
     * 只有这里会 speculative 探测候选：更新检查是低频动作，先探再读比"缓存地址失败
     * 再换"少一次超时（2026-12-15 实录取证：抱着家里的局域网地址在蜂窝网干等 4 秒）。
     */
    data class Manifest(val base: String, val json: JSONObject)

    /**
     * 更新清单永远从 Mac 的更新通道读：APK 只发布在 Mac 的 /dl 下，
     * Windows 精简版不托管安装包；控制台切到 Windows 时也不能去读 Windows 的 /dl。
     */
    private fun updateCandidates(context: Context): List<String> {
        val mac = devices(context).firstOrNull { it.platform == "darwin" }
        val own = mac?.routes.orEmpty().map { it.base }
        return (own + BOOTSTRAP.map { it.base }).distinct()
    }

    fun readManifest(context: Context): Manifest? {
        for (base in updateCandidates(context)) {
            val body = getJson("$base/dl/versions.json", context, 2000, 6000) ?: continue
            rememberManifestRoutes(context, body, base)
            return Manifest(base, body)
        }
        return null
    }

    /** 把 versions.json 顶层的 routes（或旧版 tunnel 单值）记到当前设备下面。 */
    fun rememberManifestRoutes(context: Context, manifest: JSONObject, base: String? = null) {
        val routes = mutableListOf<Route>()
        val arr = manifest.optJSONArray("routes")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("baseUrl").trim().trimEnd('/')
                if (!url.startsWith("http")) continue
                routes.add(Route(url, o.optString("transport").ifBlank {
                    if (isLan(url)) "lan" else "frp"
                }))
            }
        }
        if (routes.isEmpty()) {
            val tunnel = manifest.optString("tunnel").trim().trimEnd('/')
            if (tunnel.startsWith("http")) routes.add(Route(tunnel, "frp"))
        }
        if (routes.isEmpty()) return
        synchronized(this) {
            // 清单里带的是 Mac 更新通道的路由，只更新 Mac 设备，不能写到当前选中的 Windows 上。
            val mac = devices(context).firstOrNull { it.platform == "darwin" } ?: return
            val real = devices(context).filterNot { isBuiltin(it.id) }
            if (real.none { it.id == mac.id }) return
            save(context, real.map {
                if (it.id == mac.id) it.copy(routes = sortRoutes(routes)) else it
            }, activeId(context))
            generation += 1
        }
    }

    /** 把 discovery 里的 daemon-gateway.routes 记成一台设备。 */
    fun rememberDiscoveryRoutes(context: Context, discovery: JSONObject) {
        val base = discovery.optJSONObject("services")
            ?.optJSONObject("daemon-gateway")
            ?.optJSONArray("routes")
            ?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.optString("baseUrl")?.trim()?.trimEnd('/')
                }.firstOrNull { it.startsWith("http") }
            }
            ?: return
        rememberDiscovery(context, discovery, base)
    }

    private data class DiscoveredRoute(val route: Route, val priority: Int, val healthy: Boolean)

    private fun rememberDiscovery(context: Context, discovery: JSONObject, base: String): Device? {
        val arr = discovery.optJSONObject("services")
            ?.optJSONObject("daemon-gateway")
            ?.optJSONArray("routes") ?: return null
        val parsed = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("baseUrl").trim().trimEnd('/')
            if (!url.startsWith("http")) return@mapNotNull null
            DiscoveredRoute(
                Route(url, o.optString("transport").ifBlank { if (isLan(url)) "lan" else "frp" }),
                o.optInt("priority", 100),
                if (o.has("healthy")) o.optBoolean("healthy", true) else true,
            )
        }
        if (parsed.isEmpty() && !base.startsWith("http")) return null
        val id = discovery.optString("instanceId").ifBlank { base }
        val name = discovery.optString("host").ifBlank { runCatching { URL(base).host }.getOrNull().orEmpty() }
        val edition = discovery.optString("edition")
        val platform = discovery.optString("platform")
        return synchronized(this) {
            val all = devices(context).filterNot { isBuiltin(it.id) }.toMutableList()
            val byId = all.indexOfFirst { it.id == id }
            val index = if (byId >= 0) byId else if (platform == "darwin" || platform == "windows") {
                all.indexOfFirst { it.platform == platform }
            } else -1
            val existing = if (index >= 0) all[index].routes else emptyList()
            // 不健康的路由不能冲掉已知可用的同类路由（例如后端刚启动、隧道还没起来时报的旧端口）。
            val byTransport = parsed.groupBy { it.route.transport }
            val routes = mutableListOf<Route>()
            for (transport in listOf("lan", "frp")) {
                val healthy = byTransport[transport]
                    ?.filter { it.healthy }
                    ?.sortedBy { it.priority }
                    ?.firstOrNull()?.route
                if (healthy != null) {
                    routes.add(healthy)
                } else if (byTransport.containsKey(transport)) {
                    existing.firstOrNull { it.transport == transport }?.let { routes.add(it) }
                }
            }
            parsed.filter { it.route.transport != "lan" && it.route.transport != "frp" && it.healthy }
                .sortedBy { it.priority }
                .forEach { routes.add(it.route) }
            if (routes.isEmpty()) {
                routes.add(Route(base, if (isLan(base)) "lan" else "frp"))
            }
            val device = Device(
                id = id,
                name = name,
                platform = platform,
                edition = edition,
                routes = sortRoutes(routes),
            )
            val replacedId = if (index >= 0) all[index].id else null
            if (index >= 0) all[index] = device else all.add(device)
            // 这台机器刚自报的路由只属于它：别的设备若还挂着同一条地址（旧版把 Mac 清单
            // 写进过 Windows 记录），立即摘掉，否则切过去还会读回这台机器。
            val owned = routes.map { it.base }.toSet()
            for (i in all.indices) {
                if (all[i].id == device.id) continue
                val left = all[i].routes.filterNot { it.base in owned }
                if (left.size != all[i].routes.size) {
                    all[i] = all[i].copy(
                        routes = left.ifEmpty { defaultRoutesFor(all[i].platform) },
                    )
                }
            }
            val activeNow = activeId(context)
            val nextActive = if (replacedId != null && replacedId != id && activeNow == replacedId) {
                generation += 1
                id
            } else {
                activeNow.ifBlank { id }
            }
            save(context, all, nextActive)
            device
        }
    }

    private fun sortRoutes(routes: List<Route>): List<Route> =
        routes.sortedWith(compareBy({ if (it.transport == "lan") 0 else 1 }))

    private fun defaultRoutesFor(platform: String): List<Route> =
        if (platform == "windows") {
            BUILTIN.firstOrNull { it.id == BUILTIN_WINDOWS }?.routes ?: emptyList()
        } else {
            BOOTSTRAP
        }

    /**
     * 旧版更新清单会把 Mac 的路由写到当前选中的 Windows 记录上，升级后这份脏数据还在
     * 本地偏好里，切 Windows 就会直接打 Mac。加载时按「同一地址只归一台设备」清一遍：
     * 重复地址归先登记的（Mac 在前），清空的设备退回自己的内置入口。
     */
    private fun sanitize(list: List<Device>): List<Device> {
        val macBases = BOOTSTRAP.map { it.base }.toSet()
        val winBases = defaultRoutesFor("windows").map { it.base }.toSet()
        // 先把混进异平台记录的地址摘掉：旧版会把 Mac 清单路由写进当前设备，Windows 记录里
        // 可能只剩 Mac 的局域网/隧道地址，此时即便表里只有这一台也必须清掉。
        val pre = list.map { d ->
            val routes = when (d.platform) {
                "windows" -> d.routes.filterNot { it.base in macBases }
                "darwin" -> d.routes.filterNot { it.base in winBases }
                else -> d.routes
            }
            if (routes.size == d.routes.size) d
            else d.copy(routes = sortRoutes(routes.ifEmpty { defaultRoutesFor(d.platform) }))
        }
        if (pre.size <= 1) return pre
        val claimed = HashSet<String>()
        val cleaned = arrayOfNulls<Device>(pre.size)
        val order = pre.withIndex().sortedWith(
            compareBy({ if (it.value.platform == "darwin") 0 else if (it.value.platform == "windows") 1 else 2 }, { it.index }),
        )
        for ((index, d) in order) {
            val kept = d.routes.filter { claimed.add(it.base) }
            cleaned[index] = if (kept.size == d.routes.size) d
            else d.copy(routes = sortRoutes(kept.ifEmpty { defaultRoutesFor(d.platform) }))
        }
        return cleaned.map { it!! }
    }

    /**
     * 后台拉一次 discovery 并更新地址表；失败静默，绝不阻塞调用方。
     *
     * 必须限频：业务请求成功后都会调，不限就是每个接口各拉一次（2026-11-30 实测 16~18 次/分钟）。
     */
    @Volatile
    private var lastFetchAt = 0L

    fun refreshAsync(context: Context, base: String) {
        val now = System.currentTimeMillis()
        if (now - lastFetchAt < REFRESH_INTERVAL_MS) return
        synchronized(this) {
            if (now - lastFetchAt < REFRESH_INTERVAL_MS) return
            lastFetchAt = now
        }
        val app = context.applicationContext
        val t = Thread {
            val json = getJson("$base/api/v1/discovery", app, 1500, 3000)
            if (json != null) {
                rememberDiscoveryRoutes(app, json)
            } else {
                // 没读到时 1 分钟后再试：不留 10 分钟空窗（离线、白名单拒绝都会走到这里）。
                lastFetchAt = System.currentTimeMillis() - REFRESH_INTERVAL_MS + RETRY_INTERVAL_MS
            }
        }
        t.isDaemon = true
        t.start()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun save(context: Context, devices: List<Device>, active: String?) {
        // 内置的两台不落盘：它们来自代码里的地址表，落盘只会让「删了又回来」更费解。
        // 同平台只留一台（旧 instanceId 迁移后会短暂出现两台 Mac），避免真实设备被内置项挡住。
        val seenPlatforms = HashSet<String>()
        val persist = devices.filterNot { isBuiltin(it.id) }.filter { d ->
            d.platform != "darwin" && d.platform != "windows" || seenPlatforms.add(d.platform)
        }
        // 认出来的真实机器会顶掉同平台的内置/旧记录：当前正指在旧 id 上时要迁过去，
        // 否则这个 id 一消失，activeDevice 就退回第一台，用户刚从 Windows 切过去又被弹回 Mac。
        var nextActive = active
        if (nextActive != null && persist.none { it.id == nextActive }) {
            val platform = devices.firstOrNull { it.id == nextActive }?.platform
                ?: BUILTIN.firstOrNull { it.id == nextActive }?.platform
            val real = persist.firstOrNull { it.platform == platform && platform.isNotBlank() }
            if (real != null) {
                nextActive = real.id
                generation += 1
            }
        }
        val editor = prefs(context).edit()
        if (persist.isEmpty()) {
            editor.remove(KEY_DEVICES)
        } else {
            val arr = JSONArray()
            for (device in persist) {
                val routes = JSONArray()
                for (route in device.routes) {
                    routes.put(JSONObject().put("baseUrl", route.base).put("transport", route.transport))
                }
                arr.put(JSONObject()
                    .put("id", device.id)
                    .put("name", device.name)
                    .put("platform", device.platform)
                    .put("edition", device.edition)
                    .put("routes", routes))
            }
            editor.putString(KEY_DEVICES, arr.toString())
        }
        if (!nextActive.isNullOrBlank()) editor.putString(KEY_ACTIVE, nextActive)
        editor.apply()
        devicesCache = persist
        activeCache = nextActive
        revision += 1
    }

    private fun load(context: Context): List<Device> {
        val raw = prefs(context).getString(KEY_DEVICES, null)
        if (raw != null) {
            runCatching {
                val arr = JSONArray(raw)
                val out = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val routes = mutableListOf<Route>()
                    val list = o.optJSONArray("routes") ?: JSONArray()
                    for (j in 0 until list.length()) {
                        val r = list.optJSONObject(j) ?: continue
                        val base = r.optString("baseUrl").trim().trimEnd('/')
                        if (!base.startsWith("http")) continue
                        routes.add(Route(base, r.optString("transport").ifBlank {
                            if (isLan(base)) "lan" else "frp"
                        }))
                    }
                    if (routes.isEmpty()) return@mapNotNull null
                    Device(
                        id = o.optString("id").ifBlank { routes.first().base },
                        name = o.optString("name"),
                        platform = o.optString("platform"),
                        edition = o.optString("edition"),
                        routes = sortRoutes(routes),
                    )
                }
                if (out.isNotEmpty()) return sanitize(out)
            }
        }
        // 旧版只有一张地址表：迁移成一台设备，用户切到别的设备后自然消失。
        val legacy = prefs(context).getString(KEY_ROUTES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(legacy)
            val routes = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val base = o.optString("baseUrl").trim().trimEnd('/')
                if (!base.startsWith("http")) return@mapNotNull null
                Route(base, o.optString("transport").ifBlank {
                    if (isLan(base)) "lan" else "frp"
                })
            }
            if (routes.isEmpty()) return emptyList()
            sanitize(listOf(Device(id = routes.first().base, name = "守护（旧地址表）", routes = sortRoutes(routes))))
        }.getOrDefault(emptyList())
    }

    private fun getJson(url: String, context: Context, connectMs: Int, readMs: Int): JSONObject? {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            return null
        }
        return try {
            conn.connectTimeout = connectMs
            conn.readTimeout = readMs
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("X-Device-ID", deviceId(context))
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(text)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun deviceId(context: Context): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
}
