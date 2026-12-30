package com.lbzz.guard.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.guard.components.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors

/**
 * 守护地址表：一台设备一条记录，所有 App 共用这一份。
 *
 * 设备身份取 discovery 的 instanceId（装机的稳定标识），名字取 host（机器名）；
 * 一台机器可能同时有局域网与公网隧道两条路由，所以设备下面再挂路由，局域网在前。
 *
 * 设备列表由主机提供：主机 /api/v1/discovery 的 devices 数组包含主机自己和已与主机建链的子机，
 * App 只缓存主机下发的表，不再写死 Mac/Windows 设备或子机地址。
 *
 * 两个来源，任一拿到就刷新：
 * - /api/v1/discovery：主机下发整张设备表，子机 discovery 只刷新它自己的路由；
 * - /dl/versions.json 顶层 routes：公开清单，更新检查靠它。
 *
 * 切换设备只是换「当前设备」的指针，后续请求都走它的路由表；
 * [generation] 变化表示地址表整体换了，调用方据此丢掉已固化的地址。
 *
 * 地址只从已配对设备下发的 discovery 与 88FRP 面板取，不在代码里写死节点 IP；
 * 设备表落盘由手机端缓存，连不上时再登录面板拉当前节点与端口并更新缓存。
 */
object GuardChannel {

    private const val PREFS = "guard_channel"
    private const val HOST_APP = "com.lbzz.servicemanager"
    private const val KEY_DEVICES = "devices"
    private const val KEY_ACTIVE = "active"
    private const val KEY_ROUTES = "routes"
    private const val KEY_NAMES = "names"
    private const val KEY_AUTH_TOKEN = "auth_token"
    private const val KEY_PANEL_ACCOUNT = "panel_account"
    private const val PANEL_API = "https://api.88frp.com/api"
    private const val MAX_CUSTOM_NAME = 16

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
        val online: Boolean = true,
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

    @Volatile
    private var authTokenCache: String? = null
    private var adoptingShared = false
    private val tokenLock = Any()
    private const val TOKEN_KEY_ALIAS = "fangcun_auth_token_v1"

    private fun tokenKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(TOKEN_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                TOKEN_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encryptToken(raw: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, tokenKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(raw.toByteArray(Charsets.UTF_8))
        val b64 = Base64.NO_WRAP
        return "enc:" + Base64.encodeToString(iv, b64) + "." + Base64.encodeToString(ct, b64)
    }

    private fun decryptToken(stored: String): String? = runCatching {
        val body = stored.removePrefix("enc:")
        val parts = body.split(".", limit = 2)
        if (parts.size != 2) return null
        val b64 = Base64.NO_WRAP
        val iv = Base64.decode(parts[0], b64)
        val ct = Base64.decode(parts[1], b64)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, tokenKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()

    /** 打开 H5 应用页前现取令牌：顺带同步主 App 的最新令牌，重新配对后不用重启浏览器。 */
    fun syncAuthToken(context: Context): String {
        adoptSharedCredentials(context)
        return authToken(context)
    }

    /** 已配对拿到的设备令牌；密文存 SharedPreferences，密钥在 Android Keystore。空串表示还没配对。 */
    fun authToken(context: Context): String {
        authTokenCache?.let { return it }
        synchronized(tokenLock) {
            authTokenCache?.let { return it }
            val stored = prefs(context).getString(KEY_AUTH_TOKEN, "").orEmpty()
            if (stored.isEmpty()) {
                authTokenCache = ""
                // 独立 App 本地没配对时向主 App 现取一次，不能只靠启动后台线程那一次同步
                if (!adoptingShared) {
                    adoptingShared = true
                    try {
                        adoptSharedCredentials(context)
                    } finally {
                        adoptingShared = false
                    }
                }
                return authTokenCache.orEmpty()
            }
            if (stored.startsWith("enc:")) {
                val plain = decryptToken(stored).orEmpty()
                authTokenCache = plain
                return plain
            }
            // 旧版明文令牌：读到即迁移成 Keystore 密文，不把已配对手机踢下线。
            runCatching { prefs(context).edit().putString(KEY_AUTH_TOKEN, encryptToken(stored)).apply() }
            authTokenCache = stored
            return stored
        }
    }

    fun setAuthToken(context: Context, token: String): Boolean {
        val clean = token.trim()
        return synchronized(tokenLock) {
            val stored = runCatching { encryptToken(clean) }.getOrNull() ?: return false
            prefs(context).edit().putString(KEY_AUTH_TOKEN, stored).apply()
            authTokenCache = clean
            true
        }
    }

    fun clearAuthToken(context: Context) {
        synchronized(tokenLock) {
            authTokenCache = ""
            prefs(context).edit().remove(KEY_AUTH_TOKEN).apply()
        }
    }

    fun applyAuth(conn: HttpURLConnection, context: Context) {
        val token = authToken(context)
        if (token.isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer $token")
    }

    /** 88FRP 面板账号优先用已落盘的那份，没有就用构建时注入的面板账号兜底。 */
    private fun panelCredentials(context: Context): Pair<String, String>? {
        val stored = prefs(context).getString(KEY_PANEL_ACCOUNT, null)?.takeIf { it.isNotBlank() }
        if (stored != null) {
            val raw = if (stored.startsWith("enc:")) decryptToken(stored) else stored
            val obj = raw?.let { runCatching { JSONObject(it) }.getOrNull() }
            val user = obj?.optString("username")?.trim().orEmpty()
            val pass = obj?.optString("password").orEmpty()
            if (user.isNotEmpty() && pass.isNotEmpty()) return user to pass
        }
        val builtUser = BuildConfig.FRP_USER.trim()
        val builtPass = BuildConfig.FRP_PASS
        if (builtUser.isNotEmpty() && builtPass.isNotEmpty()) return builtUser to builtPass
        return null
    }

    private fun setPanelCredentials(context: Context, user: String, pass: String): Boolean {
        val raw = JSONObject().put("username", user).put("password", pass).toString()
        val enc = runCatching { encryptToken(raw) }.getOrNull() ?: return false
        prefs(context).edit().putString(KEY_PANEL_ACCOUNT, enc).apply()
        return true
    }

    private fun isIPv4(value: String): Boolean =
        value.trim().split('.').let { parts ->
            parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
        }

    private fun panelHttp(url: String, method: String, body: String?, token: String?): JSONObject? {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            return null
        }
        return try {
            conn.requestMethod = method
            conn.connectTimeout = 3500
            conn.readTimeout = 6000
            conn.setRequestProperty("Accept", "application/json")
            if (!token.isNullOrBlank()) conn.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) return null
            runCatching { JSONObject(text) }.getOrNull()
        } catch (_: Exception) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /** 88FRP 面板当前生效节点与两条隧道的远端端口，端口以面板为准，不写死。 */
    private data class PanelTarget(val ip: String, val hostPort: Int, val peerPorts: List<Int>)

    private fun panelTunnels(token: String, subId: String): List<JSONObject> {
        if (subId.isBlank()) return emptyList()
        val payload = panelHttp("$PANEL_API/tunnels/subscription/$subId", "GET", null, token) ?: return emptyList()
        val out = ArrayList<JSONObject>()
        when (val data = payload.opt("data")) {
            is JSONArray -> for (i in 0 until data.length()) data.optJSONObject(i)?.let { out.add(it) }
            is JSONObject -> out.add(data)
        }
        return out
    }

    /** 主动登录 88FRP 面板读当前生效节点与代理端口，不依赖任何已有路由是否连得上。 */
    private fun fetchPanelTarget(context: Context): PanelTarget? {
        val creds = panelCredentials(context) ?: return null
        val loginBody = JSONObject().put("username", creds.first).put("password", creds.second).toString()
        val login = panelHttp("$PANEL_API/auth/login", "POST", loginBody, null) ?: return null
        val token = login.optJSONObject("data")?.optString("token").orEmpty()
            .ifBlank { login.optString("token") }
        if (token.isBlank()) return null
        val mine = panelHttp("$PANEL_API/subscriptions/mine", "GET", null, token) ?: return null
        val data = mine.opt("data")
        val sub = when (data) {
            is JSONObject -> data
            is JSONArray -> if (data.length() > 0) data.optJSONObject(0) else null
            else -> null
        } ?: return null
        var ip = ""
        sub.optJSONArray("subscription_nodes")?.let { nodes ->
            for (i in 0 until nodes.length()) {
                val node = nodes.optJSONObject(i) ?: continue
                if (!node.optString("status").equals("active", ignoreCase = true)) continue
                val addr = node.optString("node_address").trim()
                if (isIPv4(addr)) {
                    ip = addr
                    break
                }
            }
        }
        val subId = sub.opt("id")?.toString()?.trim().orEmpty()
        if (ip.isBlank() && subId.isNotEmpty()) {
            val avail = panelHttp("$PANEL_API/tunnels/subscription/$subId/available-nodes", "GET", null, token)
            val nodes = avail?.optJSONObject("data")?.optJSONArray("nodes")
            if (nodes != null) {
                for (i in 0 until nodes.length()) {
                    val node = nodes.optJSONObject(i) ?: continue
                    if (!node.optBoolean("is_active_for_subscription", false)) continue
                    val addr = node.optString("address").trim()
                    if (isIPv4(addr)) {
                        ip = addr
                        break
                    }
                }
            }
        }
        if (ip.isBlank()) return null
        val cached = devices(context)
        val hostCachedPort = cached.firstOrNull { it.platform == "darwin" }
            ?.routes?.firstOrNull { it.transport != "lan" }
            ?.base?.let { routePort(it) } ?: 0
        val peersCachedPorts = cached.filter { it.platform != "darwin" }
            .mapNotNull { d -> d.routes.firstOrNull { it.transport != "lan" }?.base?.let { routePort(it) } }
            .filter { it > 0 }
        var hostPort = 0
        val peerPorts = ArrayList<Int>()
        val unnamed = ArrayList<Int>()
        for (t in panelTunnels(token, subId)) {
            val port = t.optInt("remote_port", 0)
            if (port <= 0) continue
            when (t.optString("name").trim()) {
                "守护" -> if (hostPort == 0) hostPort = port else unnamed.add(port)
                "子机" -> peerPorts.add(port)
                else -> unnamed.add(port)
            }
        }
        if (hostPort == 0) {
            hostPort = when {
                hostCachedPort > 0 && hostCachedPort in unnamed -> hostCachedPort
                hostCachedPort > 0 -> hostCachedPort
                else -> unnamed.firstOrNull() ?: 0
            }
        }
        unnamed.remove(hostPort)
        for (p in unnamed) if (p !in peerPorts) peerPorts.add(p)
        if (peerPorts.isEmpty()) {
            for (p in peersCachedPorts) if (p != hostPort && p !in peerPorts) peerPorts.add(p)
        }
        if (hostPort <= 0 && peerPorts.isEmpty()) return null
        return PanelTarget(ip, hostPort, peerPorts.distinct())
    }

    /** 从任一当前连得上的守护领取 88FRP 面板账号（本地 Keystore 加密保存）。 */
    private fun fetchPanelAccessFromBase(context: Context, base: String): Boolean {
        val clean = base.trim().trimEnd('/')
        if (clean.isEmpty()) return false
        val json = getJson("$clean/api/v1/tunnel/panel-access", context, 1500, 2500) ?: return false
        if (!json.optBoolean("ok", false)) return false
        val user = json.optString("username").trim()
        val pass = json.optString("password")
        if (user.isEmpty() || pass.isEmpty()) return false
        return setPanelCredentials(context, user, pass)
    }

    private fun ensurePanelCredentialsFromDevices(context: Context): Boolean {
        val list = devices(context)
        val hostId = list.firstOrNull { it.platform == "darwin" }?.id
        val ordered = list.sortedBy { if (it.id == hostId) 0 else 1 }
        for (device in ordered) {
            for (base in candidates(device)) {
                if (fetchPanelAccessFromBase(context, base)) return true
            }
        }
        return false
    }

    private fun routePort(base: String): Int {
        val port = runCatching { URL(base).port }.getOrDefault(-1)
        return if (port > 0) port else 0
    }

    /** 用面板当前节点与代理端口重写各设备的公网路由，保留 LAN 路由；面板没给的沿用缓存端口。 */
    private fun applyPanelNode(context: Context, target: PanelTarget): Boolean {
        synchronized(this) {
            val stored = devices(context)
            // 新装的 App 或清过地址表时还没有设备记录：先用面板节点建一条主机隧道路由，后面 discovery 再补身份。
            val current = stored.ifEmpty {
                if (target.hostPort <= 0) return false
                listOf(Device(id = "host", name = "主机", platform = "darwin", edition = "full"))
            }
            val before = stored.joinToString("|") { d -> d.id + ":" + d.routes.joinToString(",") { it.base } }
            val used = HashSet<Int>()
            if (target.hostPort > 0) used.add(target.hostPort)
            val availablePeers = target.peerPorts.toMutableList()
            val next = current.map { device ->
                val lan = device.routes.filter { it.transport == "lan" || isLan(it.base) }
                val oldTunnel = device.routes.firstOrNull { it.transport != "lan" && !isLan(it.base) }
                val oldPort = oldTunnel?.let { routePort(it.base) } ?: 0
                val port = if (device.platform == "darwin") {
                    target.hostPort.takeIf { it > 0 } ?: oldPort
                } else {
                    val chosen = when {
                        oldPort > 0 && !used.contains(oldPort) && (oldPort in availablePeers || availablePeers.isEmpty()) -> oldPort
                        availablePeers.isNotEmpty() -> availablePeers.first()
                        else -> oldPort
                    }
                    if (chosen > 0) availablePeers.remove(chosen)
                    chosen
                }
                if (port <= 0) {
                    device.copy(routes = sortRoutes(device.routes))
                } else {
                    used.add(port)
                    device.copy(routes = sortRoutes((lan + Route("http://${target.ip}:$port", "frp")).distinctBy { it.base }))
                }
            }
            val after = next.joinToString("|") { d -> d.id + ":" + d.routes.joinToString(",") { it.base } }
            if (after == before) return false
            save(context, next, activeId(context))
            generation += 1
            return true
        }
    }

    private val panelRefreshLock = Any()

    /**
     * 组件库统一入口：所有 App 初始化守护客户端时调用。
     * 启动先查一次 88FRP 当前节点 IP，之后 Wi-Fi/蜂窝切换也自动重拉，不再各 App 各写一份。
     */
    fun bootstrap(context: Context) {
        val app = context.applicationContext
        synchronized(bootstrapLock) {
            if (bootstrapped) return
            bootstrapped = true
        }
        Thread({ refreshRoutesOnFailure(app, "启动") }, "guard-panel-warm").apply { isDaemon = true }.start()
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        var last = cm.activeNetwork
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (network == last) return
                last = network
                Thread({ refreshRoutesOnFailure(app, "网络切换") }, "guard-panel-net").apply { isDaemon = true }.start()
            }
        }
        Handler(Looper.getMainLooper()).post { runCatching { cm.registerDefaultNetworkCallback(callback) } }
    }

    @Volatile
    private var bootstrapped = false
    private val bootstrapLock = Any()

    /**
     * 独立 App 与主 App 同机且同签名时，从主 App 的 ContentProvider 领取令牌与 88FRP 面板账号。
     * 这样浏览器等 App 不用再单独配一次对，也能直接登录 88FRP 换当前节点 IP。
     */
    private fun adoptSharedCredentials(context: Context): Boolean {
        val app = context.applicationContext
        if (app.packageName == HOST_APP) return false
        var changed = false
        runCatching {
            val uri = Uri.parse("content://$HOST_APP.guardprovider/auth_token")
            app.contentResolver.query(uri, arrayOf("value"), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val token = c.getString(0).orEmpty()
                    if (token.isNotEmpty() && authToken(app) != token && setAuthToken(app, token)) changed = true
                }
            }
        }
        runCatching {
            val uri = Uri.parse("content://$HOST_APP.guardprovider/panel_account")
            app.contentResolver.query(uri, arrayOf("username", "password"), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val username = c.getString(0).orEmpty().trim()
                    val password = c.getString(1).orEmpty()
                    if (username.isNotEmpty() && password.isNotEmpty() &&
                        panelCredentials(app) != (username to password) && setPanelCredentials(app, username, password)
                    ) changed = true
                }
            }
        }
        return changed
    }

    internal fun sharedPanelAccount(context: Context): Pair<String, String>? = panelCredentials(context)

    /** APP 主动刷新路由：启动、换网、连接失败都可调用，不要求任何旧路由先连得上。 */
    fun refreshRoutesOnFailure(context: Context, reason: String): Boolean {
        // 串行化：启动刷新和首个请求可能同时撞上，后来的等前一个写完路由再返回，
        // 不能因为「正在刷新」直接返回 false 让这次请求丢掉重试机会。
        synchronized(panelRefreshLock) {
            val genBefore = generation
            adoptSharedCredentials(context)
            val before = panelCredentials(context)
            val changed = if (before != null) {
                applyPanelNodeFromPanel(context)
            } else {
                // 首次还没拿到面板账号：从任一当前能连上的守护领取，再刷新节点。
                ensurePanelCredentialsFromDevices(context) && applyPanelNodeFromPanel(context)
            }
            return changed || generation != genBefore
        }
    }

    private fun applyPanelNodeFromPanel(context: Context): Boolean {
        val target = fetchPanelTarget(context) ?: return false
        applyPanelNode(context, target)
        // 面板读到了当前节点就算刷新成功：即使路由文本没变，调用方也值得拿最新路由再试一次。
        return true
    }

    /** 地址统一成 http://主机[:端口]，不替换成写死的种子 IP；旧域名路由留给面板刷新换掉。 */
    private fun directBase(raw: String): String {
        val clean = raw.trim().trimEnd('/')
        val u = runCatching { URL(clean) }.getOrNull() ?: return clean
        val host = u.host
        if (host.isEmpty()) return clean
        return "http://$host${if (u.port > 0) ":${u.port}" else ""}"
    }

    @Volatile
    private var devicesCache: List<Device>? = null

    @Volatile
    private var activeCache: String? = null

    @Volatile
    private var namesCache: Map<String, String>? = null

    /** 设备在线状态：主机永远在线，子机由主机下发的 online 字段维护（和主机长连接是同一份状态）。 */
    var onlineStates by mutableStateOf<Map<String, Boolean>>(emptyMap())
        private set

    private fun onlineMap(list: List<Device>): Map<String, Boolean> =
        list.associate { it.id to (it.platform == "darwin" || it.online) }

    /** 设备展示名：Mac 主机固定叫「主机」，其余默认「设备+序号」，自定义名优先。 */
    fun displayName(context: Context, device: Device): String {
        if (device.platform == "darwin") return "主机"
        val custom = customNames(context)[device.id].orEmpty().trim()
        if (custom.isNotEmpty()) return custom
        return defaultDeviceName(context, device)
    }

    /** 当前自定义设备名；没改名返回空串（显示名仍走 displayName 的「设备+序号」）。 */
    fun customDeviceName(context: Context, id: String): String =
        customNames(context)[id].orEmpty()

    /** 恢复默认后的展示名：主机固定「主机」，其余按非主机设备顺序「设备+序号」。 */
    fun defaultDeviceName(context: Context, device: Device): String {
        if (device.platform == "darwin") return "主机"
        val peers = devices(context).filter { it.platform != "darwin" }
        val index = peers.indexOfFirst { it.id == device.id }
        return "设备${if (index >= 0) index + 1 else peers.size + 1}"
    }

    /** 自定义设备名：非主机设备可改名，空串恢复默认「设备+序号」；主机名固定不参与。 */
    fun renameDevice(context: Context, id: String, name: String) {
        val device = devices(context).firstOrNull { it.id == id } ?: return
        if (device.platform == "darwin") return
        val clean = name.trim().take(MAX_CUSTOM_NAME)
        synchronized(this) {
            val next = customNames(context).toMutableMap()
            if (clean.isEmpty()) next.remove(id) else next[id] = clean
            saveNames(context, next)
            revision += 1
        }
    }

    private fun customNames(context: Context): Map<String, String> {
        val cached = namesCache ?: synchronized(this) {
            namesCache ?: loadNames(context).also { namesCache = it }
        }
        return cached
    }

    private fun loadNames(context: Context): Map<String, String> {
        val raw = prefs(context).getString(KEY_NAMES, null) ?: return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            buildMap {
                for (key in json.keys()) {
                    val value = json.optString(key).trim()
                    if (value.isNotEmpty()) put(key, value)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveNames(context: Context, names: Map<String, String>) {
        val json = JSONObject()
        for ((key, value) in names) json.put(key, value)
        prefs(context).edit().putString(KEY_NAMES, json.toString()).apply()
        namesCache = names
    }

    private fun migrateCustomName(context: Context, from: String, to: String) {
        if (from == to || from.isEmpty()) return
        val current = customNames(context)
        val value = current[from] ?: return
        val next = current.toMutableMap()
        next.remove(from)
        if (next[to].isNullOrBlank()) next[to] = value
        saveNames(context, next)
    }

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
            devicesCache ?: load(context).also {
                devicesCache = it
                val states = onlineMap(it)
                if (onlineStates != states) onlineStates = states
            }
        }
        return cached
    }

    private fun fallbackDevice(): Device =
        Device(id = "", name = "主机", platform = "darwin", edition = "full", routes = emptyList())

    fun activeId(context: Context): String =
        activeCache ?: synchronized(this) {
            activeCache ?: prefs(context).getString(KEY_ACTIVE, null).also { activeCache = it }
        }.orEmpty()

    fun activeDevice(context: Context): Device {
        val all = devices(context)
        val id = activeId(context)
        return all.firstOrNull { it.id == id } ?: all.firstOrNull() ?: fallbackDevice()
    }

    /** 整张地址表，局域网在前；空表表示还没配对或还没缓存过地址。 */
    fun routes(context: Context): List<Route> =
        activeDevice(context).routes

    /**
     * 可连候选地址（按优先级）：只取当前设备的地址表。
     * 自举种子是 Mac 的地址，只有当前设备是 Mac 时才追加兜底；
     * 否则切到 Windows 后会把 Mac 局域网地址混进来，卡片和数据就偷偷读回 Mac 了。
     */
    fun candidates(context: Context): List<String> =
        candidates(activeDevice(context))

    /** 某台指定设备的可连候选地址：只认手机端缓存的该设备路由，不再混入写死的节点 IP。 */
    fun candidates(device: Device): List<String> =
        device.routes.map { it.base }.distinct()

    /**
     * 某台设备现在连不连得上：只打它的 discovery，按自己的路由表逐条试。
     * 开关用它把离线设备灰掉，避免切过去才发现连不上；顺带刷新主机下发的设备列表。
     */
    fun probe(context: Context, device: GuardChannel.Device, connectMs: Int = 1200, readMs: Int = 2000): Boolean {
        // 入口统一用主机下发的域名/局域网路由，不再登录 88FRP 面板按节点 IP 现拼地址。
        for (base in candidates(device)) {
            val json = getJson("$base/api/v1/discovery", context, connectMs, readMs) ?: continue
            rememberDiscoveryRoutes(context, json)
            fetchPanelAccessFromBase(context, base)
            return true
        }
        return false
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

    /**
     * 已配对手机直填服务器地址：用现有令牌连一次 discovery，把该地址记进设备路由并切过去。
     * 不重新配对、不丢令牌，连不上就报原因，不改原缓存。
     */
    fun connectServer(context: Context, input: String): Device {
        val base = normalize(input)
        val json = getJson("$base/api/v1/discovery", context, 2500, 4000)
            ?: throw IllegalArgumentException("连不上 $base，检查地址、端口和网络")
        val device = rememberDiscovery(context, json, base)
            ?: throw IllegalArgumentException("$base 没有回设备标识，不像是守护地址")
        synchronized(this) {
            val all = devices(context)
            val idx = all.indexOfFirst { it.id == device.id }
            if (idx >= 0) {
                val existing = all[idx]
                val typed = Route(base, if (isLan(base)) "lan" else "frp")
                val routes = sortRoutes((listOf(typed) + existing.routes).distinctBy { it.base })
                if (routes != existing.routes) {
                    val next = all.toMutableList()
                    next[idx] = existing.copy(routes = routes)
                    save(context, next, activeId(context))
                }
            }
        }
        selectDevice(context, device.id)
        generation += 1
        revision += 1
        return device
    }

    /** 去掉设备记录；删的是当前设备时退回第一台。 */
    fun removeDevice(context: Context, id: String) {
        if (id.isBlank()) return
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
        return mac?.routes.orEmpty().map { it.base }.distinct()
    }

    /**
     * 读更新清单：所有候选地址同时起跑，谁先读通就用谁（局域网通了通常最快，离蜂窝时
     * 不再先在连不上的局域网地址上干等 2 秒超时）；读通后顺手把清单里的路由表落盘。
     */
    fun readManifest(context: Context): Manifest? {
        val app = context.applicationContext
        var bases = updateCandidates(app)
        if (bases.isEmpty()) {
            // 新装的独立 App 还没跑过 discovery：当场按宿主共享的面板账号换一次当前隧道路由。
            // 调用方都在后台线程，这里同步等一下拿地址，避免首次检查更新误报连不上。
            refreshRoutesOnFailure(app, "更新检查")
            bases = updateCandidates(app)
        }
        if (bases.isEmpty()) return null
        val pool = Executors.newFixedThreadPool(bases.size) { r ->
            Thread(r, "manifest-route").apply { isDaemon = true }
        }
        val race = ExecutorCompletionService<Pair<String, JSONObject>?>(pool)
        try {
            for (base in bases) {
                race.submit(Callable {
                    getJson("$base/dl/versions.json", app, 2000, 6000)?.let { base to it }
                })
            }
            repeat(bases.size) {
                val hit = try {
                    race.take().get()
                } catch (_: Exception) {
                    null
                } ?: return@repeat
                rememberManifestRoutes(app, hit.second, hit.first)
                return Manifest(hit.first, hit.second)
            }
        } finally {
            pool.shutdownNow()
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
                val url = directBase(o.optString("baseUrl"))
                if (!url.startsWith("http")) continue
                routes.add(Route(url, o.optString("transport").ifBlank {
                    if (isLan(url)) "lan" else "frp"
                }))
            }
        }
        if (routes.isEmpty()) {
            val tunnel = directBase(manifest.optString("tunnel"))
            if (tunnel.startsWith("http")) routes.add(Route(tunnel, "frp"))
        }
        if (routes.isEmpty()) return
        synchronized(this) {
            // 清单里带的是主机更新通道的路由，只更新主机设备，不能写到子机上。
            val all = devices(context)
            val mac = all.firstOrNull { it.platform == "darwin" } ?: return
            save(context, all.map {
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
                    arr.optJSONObject(i)?.optString("baseUrl")?.let { directBase(it) }
                }.firstOrNull { it.startsWith("http") }
            }
            ?: return
        rememberDiscovery(context, discovery, base)
    }

    private data class DiscoveredRoute(val route: Route, val priority: Int, val healthy: Boolean)

    private fun parseRouteList(arr: JSONArray?): List<Route> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = directBase(o.optString("baseUrl"))
            if (!url.startsWith("http")) return@mapNotNull null
            Route(url, o.optString("transport").ifBlank { if (isLan(url)) "lan" else "frp" })
        }
    }

    private fun parseHostDevices(arr: JSONArray?): List<Device>? {
        if (arr == null) return null
        val out = mutableListOf<Device>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            if (id.isEmpty()) continue
            val routes = parseRouteList(o.optJSONArray("routes"))
            if (routes.isEmpty()) continue
            val platform = o.optString("platform")
            out.add(
                Device(
                    id = id,
                    name = o.optString("name"),
                    platform = platform,
                    edition = o.optString("edition"),
                    routes = sortRoutes(routes),
                    online = if (platform == "darwin") true else o.optBoolean("online", true),
                ),
            )
        }
        return out
    }

    /** 接收主机设备状态事件流推来的整张设备表；离线子机保留并置灰，当前设备离线自动退回主机。 */
    fun applyHostDevices(context: Context, arr: JSONArray) {
        val parsed = parseHostDevices(arr) ?: return
        if (parsed.isEmpty()) return
        val app = context.applicationContext
        synchronized(this) {
            val current = devices(app)
            val activeNow = activeId(app)
            val activeDev = parsed.firstOrNull { it.id == activeNow }
            val host = parsed.firstOrNull { it.platform == "darwin" }
            val nextActive = if (activeDev != null && (activeDev.platform == "darwin" || activeDev.online)) {
                activeNow
            } else {
                host?.id ?: activeNow
            }
            if (current == parsed && nextActive == activeNow) return
            save(app, parsed, nextActive)
        }
    }

    private fun mergedRoutes(parsed: List<DiscoveredRoute>, existing: List<Route>, base: String): List<Route> {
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
        if (routes.isEmpty() && base.startsWith("http")) {
            routes.add(Route(base, if (isLan(base)) "lan" else "frp"))
        }
        return sortRoutes(routes)
    }

    private fun rememberDiscovery(context: Context, discovery: JSONObject, base: String): Device? {
        val arr = discovery.optJSONObject("services")
            ?.optJSONObject("daemon-gateway")
            ?.optJSONArray("routes") ?: return null
        val parsed = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = directBase(o.optString("baseUrl"))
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
        val hostDevices = parseHostDevices(discovery.optJSONArray("devices"))
        return synchronized(this) {
            val all = mutableListOf<Device>()
            if (hostDevices != null && hostDevices.isNotEmpty()) {
                // 主机下发的设备列表是唯一真相，整表替换本地缓存。
                all.addAll(hostDevices)
                val idx = all.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    all[idx] = all[idx].copy(routes = mergedRoutes(parsed, all[idx].routes, base))
                } else {
                    all.add(Device(id, name, platform, edition, mergedRoutes(parsed, emptyList(), base)))
                }
            } else {
                all.addAll(devices(context))
                val byId = all.indexOfFirst { it.id == id }
                val index = if (byId >= 0) byId else if (platform == "darwin" || platform == "windows") {
                    all.indexOfFirst { it.platform == platform }
                } else {
                    -1
                }
                val replacedId = if (index >= 0) all[index].id else null
                val existing = if (index >= 0) all[index].routes else emptyList()
                val device = Device(
                    id = id,
                    name = name,
                    platform = platform,
                    edition = edition,
                    routes = mergedRoutes(parsed, existing, base),
                )
                if (replacedId != null) migrateCustomName(context, replacedId, id)
                if (index >= 0) all[index] = device else all.add(device)
            }
            val selfIndex = all.indexOfFirst { it.id == id }
            val device = if (selfIndex >= 0) all[selfIndex] else Device(
                id, name, platform, edition, mergedRoutes(parsed, emptyList(), base),
            )
            if (selfIndex < 0) all.add(device)
            // 同一条地址只归一台设备，防止切换后读回另一台机器。
            val owned = device.routes.map { it.base }.toSet()
            for (i in all.indices) {
                if (all[i].id == device.id) continue
                val left = all[i].routes.filterNot { it.base in owned }
                if (left.size != all[i].routes.size) {
                    all[i] = all[i].copy(routes = left)
                }
            }
            val activeNow = activeId(context)
            val activeDev = all.firstOrNull { it.id == activeNow }
            val offlineActive = activeDev != null && activeDev.platform != "darwin" && !activeDev.online
            val nextActive = when {
                activeDev == null || offlineActive ->
                    all.firstOrNull { it.platform == "darwin" }?.id ?: all.firstOrNull()?.id.orEmpty()
                else -> activeNow
            }
            val activeChanged = activeNow != nextActive
            save(context, all, nextActive)
            if (activeChanged && activeNow.isNotBlank()) generation += 1
            device
        }
    }

    private fun sortRoutes(routes: List<Route>): List<Route> =
        routes.sortedWith(compareBy({ if (it.transport == "lan") 0 else 1 }))

    /** 同一地址只归一台设备，重复的从后者摘掉；主机下发的顺序保持不动。 */
    private fun sanitize(list: List<Device>): List<Device> {
        val claimed = HashSet<String>()
        return list.map { d ->
            val kept = d.routes.filter { claimed.add(it.base) }
            if (kept.size == d.routes.size) d else d.copy(routes = sortRoutes(kept))
        }.filter { it.routes.isNotEmpty() || list.size == 1 }
    }

    /**
     * 后台拉一次 discovery 并更新地址表；失败静默，绝不阻塞调用方。
     *
     * 必须限频：业务请求成功后都会调，不限就是每个接口各拉一次（2026-11-30 实测 16~18 次/分钟）。
     */
    @Volatile
    private var lastFetchAt = 0L

    fun refreshNow(context: Context, base: String) {
        lastFetchAt = 0L
        refreshAsync(context, base)
    }

    /** 配对成功后同步读一次该守护的 discovery 并合并进设备表，返回命中的设备 id。 */
    fun refreshBlocking(context: Context, base: String): String? {
        val clean = base.trim().trimEnd('/')
        val json = getJson("$clean/api/v1/discovery", context, 2000, 4000) ?: return null
        val device = synchronized(this) { rememberDiscovery(context, json, clean) }
        return device?.id ?: devices(context).firstOrNull { d -> d.routes.any { it.base == clean } }?.id
    }

    /** 配对/连上后顺手领取面板账号并刷新一次节点路由，供后续离线换网使用。 */
    fun onPaired(context: Context, base: String) {
        fetchPanelAccessFromBase(context, base)
        applyPanelNodeFromPanel(context)
    }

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
                fetchPanelAccessFromBase(app, base)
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
        val persist = devices.distinctBy { it.id }
        var nextActive = active
        if (nextActive != null && persist.none { it.id == nextActive }) {
            nextActive = persist.firstOrNull()?.id
            if (nextActive != null) generation += 1
        }
        if (nextActive.isNullOrBlank()) nextActive = persist.firstOrNull()?.id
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
                    .put("online", device.online)
                    .put("routes", routes))
            }
            editor.putString(KEY_DEVICES, arr.toString())
        }
        if (!nextActive.isNullOrBlank()) editor.putString(KEY_ACTIVE, nextActive)
        editor.apply()
        devicesCache = persist
        activeCache = nextActive
        onlineStates = onlineMap(persist)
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
                        val base = directBase(r.optString("baseUrl"))
                        if (!base.startsWith("http")) continue
                        routes.add(Route(base, r.optString("transport").ifBlank {
                            if (isLan(base)) "lan" else "frp"
                        }))
                    }
                    if (routes.isEmpty()) return@mapNotNull null
                    val platform = o.optString("platform")
                    Device(
                        id = o.optString("id").ifBlank { routes.first().base },
                        name = o.optString("name"),
                        platform = platform,
                        edition = o.optString("edition"),
                        routes = sortRoutes(routes),
                        online = if (platform == "darwin") true else o.optBoolean("online", true),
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
                val base = directBase(o.optString("baseUrl"))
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
            applyAuth(conn, context)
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
