package com.lbzz.servicemanager.ui.feature.extensions

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.servicemanager.ControlLink
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * 「扩展」列表页（原 openH5ToolsPage + paintH5ToolList + h5ToolRow）。
 *
 * 数据源 GET /api/v1/h5/tools：一行一个插件，名称 + 装载到本机要占的体积（含依赖的共用库），
 * 状态由按钮表达——本机有 index.html 就是「移除」，服务端 version 与本机指纹对不上时多一个「更新」，
 * 没有就是「下载」。点行进工具本体：按 h5 目录名回 /api/v1/tools 的清单条目，走同一条 onOpenTool，
 * 不在这里重写路由。
 *
 * 落盘口径照旧：插件本体进 filesDir/h5/<插件>/，共享算法库进 filesDir/h5/_shared/<库>/；
 * 下载先解到 .pull-<时间戳> 临时目录，全部解完才整目录归位，断网不留半份包；
 * 移除先删插件本体，再按引用计数删没人用的共享库。
 */
@Composable
fun ExtensionsScreen(
    onOpenTool: (id: String, name: String, h5: String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var assets by remember { mutableStateOf<List<H5Asset>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // h5 目录名 → 工具清单条目（id + name）：点行进工具沿用旧分派，不按插件名硬猜
    var routes by remember { mutableStateOf<Map<String, Pair<String, String>>>(emptyMap()) }
    // plugin → 本机内容指纹；null 表示本机没有副本；key 不在表里＝还没算过
    var localVersions by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
    var busy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeError by remember { mutableStateOf(false) }

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(4000)
            notice = null
        }
    }

    suspend fun refreshVersions() {
        val list = assets ?: return
        val versions = withContext(Dispatchers.IO) {
            list.associate {
                it.plugin to if (h5PluginDownloaded(context, it.plugin)) h5LocalVersion(context, it.plugin) else null
            }
        }
        localVersions = versions
    }

    /** 清单到手才算本机指纹，「更新」按钮靠它；失败保住旧数据，只有从没拉到才显示失败行。 */
    suspend fun load() {
        var next: List<H5Asset>? = null
        var loadError: String? = null
        runCatching { GuardApi.json("/api/v1/h5/tools") }
            .onSuccess { root ->
                if (root.optBoolean("ok")) next = parseH5Assets(root)
                else loadError = "清点数据格式不对"
            }
            .onFailure { loadError = it.message ?: "无响应" }
        // 工具清单只用来把 h5 目录名映射回 id/name，拉不到不影响体积与下载
        runCatching { GuardApi.json("/api/v1/tools") }
            .onSuccess { routes = parseH5Routes(it) }
        val parsed = next
        if (parsed != null) {
            assets = parsed
            error = null
        } else if (assets == null) {
            error = loadError
        }
        refreshVersions()
    }

    LaunchedEffect(Unit) { load() }

    fun download(asset: H5Asset) {
        if (asset.plugin in busy) return
        val base = ControlLink.base(context)
        if (base == null) {
            notice = "未连接守护程序"
            noticeError = true
            return
        }
        busy = busy + asset.plugin
        notice = "正在下载「${asset.name}」的算法资源…"
        noticeError = false
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { h5PullBundle(context, base, asset.plugin) } }
                .onSuccess {
                    notice = "已下载「${asset.name}」的算法资源到本机"
                    noticeError = false
                }
                .onFailure {
                    notice = "下载失败：${it.message ?: "网络错误"}"
                    noticeError = true
                }
            busy = busy - asset.plugin
            refreshVersions()
        }
    }

    fun remove(asset: H5Asset) {
        if (asset.plugin in busy) return
        busy = busy + asset.plugin
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { h5RemoveBundle(context, asset, assets.orEmpty()) }
            }
                .onSuccess {
                    notice = "已移除「${asset.name}」的本机副本，在线照常用"
                    noticeError = false
                }
                .onFailure {
                    notice = "移除失败：${it.message ?: "本机目录删不掉"}"
                    noticeError = true
                }
            busy = busy - asset.plugin
            refreshVersions()
        }
    }

    GuardSubPage(title = "扩展", onBack = onBack, modifier = modifier, insetTop = insetTop) {
        val list = assets
        if (list == null) {
            if (error == null) {
                LoadingBlock("正在读取扩展资源…")
            } else {
                Text(
                    text = "资源清点读取失败：$error",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.md),
                )
            }
            return@GuardSubPage
        }
        Column(Modifier.fillMaxSize()) {
            if (notice != null) {
                Text(
                    text = notice.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (noticeError) FathomColors.Red else FathomColors.Muted,
                    modifier = Modifier.padding(
                        start = FathomSpace.pageEdge,
                        top = FathomSpace.xs,
                        end = FathomSpace.pageEdge,
                    ),
                )
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = FathomSpace.pageEdge,
                    top = FathomSpace.xs,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.xxxl,
                ),
                verticalArrangement = Arrangement.spacedBy(FathomSpace.lg),
            ) {
                items(list, key = { it.plugin }) { asset ->
                    val downloaded = h5PluginDownloaded(context, asset.plugin)
                    val version = asset.version
                    // 有新版本＝本机已装载、服务端给了 version、本机指纹算出来且对不上；
                    // 清单没给 version 或还没算完本机指纹时都不亮更新，宁不误报
                    val updateAvailable = downloaded && version.isNotEmpty() &&
                        localVersions.containsKey(asset.plugin) &&
                        localVersions[asset.plugin] != version
                    H5AssetRow(
                        asset = asset,
                        downloaded = downloaded,
                        updateAvailable = updateAvailable,
                        busy = asset.plugin in busy,
                        onOpen = {
                            val route = routes[asset.plugin]
                            if (route == null) {
                                notice = "工具清单里找不到这个入口，暂时打不开"
                                noticeError = true
                            } else {
                                onOpenTool(route.first, route.second, asset.plugin)
                            }
                        },
                        onDownload = { download(asset) },
                        onRemove = { remove(asset) },
                    )
                }
            }
        }
    }
}

/** 列表行：左边名称 + 体积，右边更新 / 下载·移除；整行点按进工具本体（滑动隔离交给容器）。 */
@Composable
private fun H5AssetRow(
    asset: H5Asset,
    downloaded: Boolean,
    updateAvailable: Boolean,
    busy: Boolean,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    FathomCard(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(FathomSpace.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = FathomSpace.xxs, end = FathomSpace.md),
            ) {
                Text(
                    text = asset.name,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = fmtH5Bytes(asset.totalBytes),
                    style = MaterialTheme.typography.labelSmall,
                    // 只报一个数：装载到手机要占多大（含共用库）；状态由颜色和按钮表达
                    color = if (downloaded) FathomColors.Green else FathomColors.MutedDim,
                    modifier = Modifier.padding(top = FathomSpace.xxs),
                )
            }
            if (updateAvailable) {
                FathomButton(
                    text = "更新",
                    onClick = onDownload,
                    enabled = !busy,
                    tone = FathomButtonTone.Primary,
                    modifier = Modifier.padding(end = FathomSpace.sm),
                )
            }
            FathomButton(
                text = when {
                    busy -> "处理中…"
                    downloaded -> "移除"
                    else -> "下载"
                },
                onClick = { if (downloaded) onRemove() else onDownload() },
                enabled = !busy,
                tone = if (downloaded) FathomButtonTone.Danger else FathomButtonTone.Primary,
            )
        }
    }
}

// ---- 离线包：清点模型与本机文件口径 ----

private data class H5Asset(
    val plugin: String,
    val name: String,
    val totalBytes: Long,
    val version: String,
    val shared: List<String>,
)

private fun parseH5Assets(root: JSONObject): List<H5Asset> {
    val arr = root.optJSONArray("items") ?: return emptyList()
    val out = ArrayList<H5Asset>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val plugin = o.optString("plugin")
        if (plugin.isEmpty()) continue
        out.add(
            H5Asset(
                plugin = plugin,
                name = o.optString("name").ifBlank { plugin },
                totalBytes = o.optLong("totalBytes"),
                version = o.optString("version"),
                shared = o.optJSONArray("shared").toSharedNames(),
            ),
        )
    }
    return out
}

private fun JSONArray?.toSharedNames(): List<String> {
    if (this == null) return emptyList()
    val out = ArrayList<String>(length())
    for (i in 0 until length()) out.add(optString(i))
    return out
}

/** h5 目录名 → 清单条目的 id/name：点行进工具要靠它复用 openTool 的分流。 */
private fun parseH5Routes(root: JSONObject): Map<String, Pair<String, String>> {
    val arr = root.optJSONArray("tools") ?: return emptyMap()
    val out = HashMap<String, Pair<String, String>>()
    for (i in 0 until arr.length()) {
        val t = arr.optJSONObject(i) ?: continue
        val h5 = t.optString("h5")
        if (h5.isEmpty()) continue
        out[h5] = t.optString("id") to t.optString("name").ifBlank { t.optString("id") }
    }
    return out
}

internal fun h5Root(context: Context): File = File(context.filesDir, "h5")

/** 认 index.html 在不在：缺它等于没下全，不能冒充"已离线"。 */
internal fun h5PluginDownloaded(context: Context, plugin: String): Boolean =
    plugin.isNotEmpty() && File(h5Root(context), "$plugin/index.html").isFile

/** 本机副本的内容指纹（与守护 _dir_version 同一条算法）：排序相对路径逐个喂 relpath + NUL + 内容。 */
internal fun h5LocalVersion(context: Context, plugin: String): String? {
    val dir = File(h5Root(context), plugin)
    if (!dir.isDirectory) return null
    return runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        val files = dir.walkTopDown()
            .filter { it.isFile && it.name != ".DS_Store" && !it.name.startsWith("._") }
            .sortedBy { it.relativeTo(dir).path }
        for (f in files) {
            digest.update(f.relativeTo(dir).path.toByteArray(Charsets.UTF_8))
            digest.update(byteArrayOf(0))
            f.inputStream().use { ins ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
}

/** /h5/<相对路径> → 本机离线包里的文件；没下载或路径可疑就回 null（照常走网络回源）。 */
internal fun h5LocalFileFor(context: Context, rel: String): File? {
    if (rel.isBlank() || rel.contains("..")) return null
    val head = rel.substringBefore('/')
    val f = if (head.startsWith("_")) File(h5Root(context), "_shared/$rel") else File(h5Root(context), rel)
    return if (f.isFile) f else null
}

internal fun h5MimeOf(path: String): String = when {
    path.endsWith(".wasm") -> "application/wasm"
    path.endsWith(".js") || path.endsWith(".mjs") -> "text/javascript"
    path.endsWith(".css") -> "text/css"
    path.endsWith(".html") || path.endsWith(".htm") -> "text/html"
    path.endsWith(".json") -> "application/json"
    else -> android.webkit.MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"
}

/**
 * 下载离线包：zip 先流式解进临时目录，全部解完才整目录归位。
 * 顶层以 `_` 开头的是共享算法库，进 _shared/<库>/；其余是插件本体，进 h5/<插件>/。
 */
private fun h5PullBundle(context: Context, base: String, plugin: String) {
    val root = h5Root(context)
    var tmp: File? = null
    var conn: HttpURLConnection? = null
    try {
        val c = (URL("$base/api/v1/h5/pull?plugin=" + URLEncoder.encode(plugin, "UTF-8")).openConnection()
            as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3000
            readTimeout = 180000
            setRequestProperty("X-Android-ID", ControlLink.deviceId(context))
        }
        conn = c
        val code = c.responseCode
        if (code !in 200..299) throw IllegalStateException("HTTP $code")
        val dir = File(root, ".pull-" + System.currentTimeMillis())
        tmp = dir
        if (!dir.mkdirs()) throw IllegalStateException("建不了临时目录")
        ZipInputStream(c.inputStream.buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val out = File(dir, entry.name)
                    out.parentFile?.mkdirs()
                    out.outputStream().use { f -> zin.copyTo(f, 8192) }
                }
                zin.closeEntry()
                entry = zin.nextEntry
            }
        }
        // 顶层归位：共享库（_ort/_mp 这类）进 _shared/，插件本体进 h5/<插件>/
        dir.listFiles()?.forEach { top ->
            val target = if (top.name.startsWith("_")) {
                File(root, "_shared/${top.name}")
            } else {
                File(root, top.name)
            }
            target.parentFile?.mkdirs()
            if (target.exists() && !target.deleteRecursively()) throw IllegalStateException("清旧副本失败：${top.name}")
            if (!top.renameTo(target)) throw IllegalStateException("落盘失败：${top.name}")
        }
    } finally {
        runCatching { tmp?.deleteRecursively() }
        runCatching { conn?.disconnect() }
    }
}

/** 移除：先删插件本体，再按引用计数删没人用的共享库（删完再数，才不会把本体自己算进去）。 */
private fun h5RemoveBundle(context: Context, asset: H5Asset, assets: List<H5Asset>) {
    val root = h5Root(context)
    File(root, asset.plugin).deleteRecursively()
    for (lib in asset.shared) {
        val users = assets.count { h5PluginDownloaded(context, it.plugin) && lib in it.shared }
        if (users == 0) File(root, "_shared/$lib").deleteRecursively()
    }
}

/** 体积按 KB/MB 说人话，不甩字节数（与旧 fmtBytes 同口径）。 */
internal fun fmtH5Bytes(b: Long): String = when {
    b >= 1024 * 1024 -> "%.1fMB".format(b / 1024.0 / 1024.0)
    b >= 1024 -> "%.0fKB".format(b / 1024.0)
    else -> "${b}B"
}
