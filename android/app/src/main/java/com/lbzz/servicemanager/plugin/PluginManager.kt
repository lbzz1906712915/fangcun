package com.lbzz.servicemanager.plugin

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.servicemanager.BuildConfig
import com.lbzz.servicemanager.ui.data.GuardApi
import dalvik.system.InMemoryDexClassLoader
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * 底座功能模块宿主：从主机更新通道取模块清单，手机端缓存并校验 DEX 包，
 * 打开页面时用 InMemoryDexClassLoader 加载（API 26+，不写可执行文件，避开 Android 14 可写 DEX 限制）。
 * 模块版本必须满足 minBaseVersionCode，加载失败回退上一版文件，没有再报错。
 */
object PluginManager {
    private data class Installed(
        val version: String,
        val versionCode: Int,
        val minBaseVersionCode: Int,
        val entry: String,
        val sha256: String,
        val file: String,
        val prevFile: String = "",
    )

    private data class Loaded(val key: String, val module: FangcunModule)

    private val lock = Any()
    private val syncMutex = Mutex()
    private val loaded = HashMap<String, Loaded>()
    @Volatile private var lastSyncAt = 0L

    var revision by mutableStateOf(0)
        private set

    private fun pluginsDir(context: Context): File =
        File(context.applicationContext.filesDir, "plugins").apply { mkdirs() }

    private fun stateFile(context: Context): File = File(pluginsDir(context), "state.json")

    private fun loadState(context: Context): MutableMap<String, Installed> {
        val out = HashMap<String, Installed>()
        val raw = runCatching { stateFile(context).readText() }.getOrNull() ?: return out.toMutableMap()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return out.toMutableMap()
        val ids = root.keys()
        while (ids.hasNext()) {
            val id = ids.next()
            val o = root.optJSONObject(id) ?: continue
            val file = o.optString("file")
            val entry = o.optString("entry")
            if (file.isBlank() || entry.isBlank()) continue
            out[id] = Installed(
                version = o.optString("version"),
                versionCode = o.optInt("versionCode"),
                minBaseVersionCode = o.optInt("minBaseVersionCode"),
                entry = entry,
                sha256 = o.optString("sha256"),
                file = file,
                prevFile = o.optString("prevFile"),
            )
        }
        return out.toMutableMap()
    }

    private fun saveState(context: Context, state: Map<String, Installed>) {
        val root = JSONObject()
        for ((id, item) in state) {
            root.put(id, JSONObject()
                .put("version", item.version)
                .put("versionCode", item.versionCode)
                .put("minBaseVersionCode", item.minBaseVersionCode)
                .put("entry", item.entry)
                .put("sha256", item.sha256)
                .put("file", item.file)
                .put("prevFile", item.prevFile))
        }
        val tmp = File(stateFile(context).parentFile, "state.json.tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(stateFile(context))) {
            stateFile(context).writeText(root.toString())
            tmp.delete()
        }
    }

    fun isInstalled(context: Context, id: String): Boolean =
        loadState(context)[id]?.let { File(it.file).exists() } == true

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * 拉模块清单并缓存新版本：同版本且校验通过就跳过，不同版本下载、校验 SHA-256 后原子替换。
     * 返回是否有模块包更新落盘；主机不可达时抛异常给调用方决定是否沿用本地缓存。
     */
    suspend fun sync(context: Context, force: Boolean = false): Boolean = syncMutex.withLock {
        val now = System.currentTimeMillis()
        if (!force && now - lastSyncAt < 3000L) return@withLock false
        val raw = GuardApi.raw("/dl/plugins/index.json", readTimeoutMs = 5000)
        val root = JSONObject(raw)
        val arr = root.optJSONArray("plugins") ?: JSONArray()
        val state = loadState(context)
        var changed = false
        val validId = Regex("[a-z0-9_-]+")
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val entry = o.optString("entry").trim()
            val url = o.optString("url").trim()
            val sha = o.optString("sha256").trim().lowercase()
            val version = o.optString("version").trim()
            val versionCode = o.optInt("versionCode")
            val minBase = o.optInt("minBaseVersionCode")
            if (!validId.matches(id) || entry.isBlank() || versionCode <= 0 || sha.length != 64) continue
            if (!url.startsWith("/dl/plugins/")) continue
            if (minBase > BuildConfig.VERSION_CODE) continue
            val cur = state[id]
            if (cur != null && cur.versionCode == versionCode && cur.sha256 == sha &&
                cur.entry == entry && File(cur.file).exists()
            ) continue
            val bytes = GuardApi.bytes(url, readTimeoutMs = 20000)
            if (bytes.size > 16 * 1024 * 1024) throw IllegalStateException("模块包过大：$id")
            if (sha256Hex(bytes) != sha) throw IllegalStateException("模块校验失败：$id")
            val dir = File(pluginsDir(context), id).apply { mkdirs() }
            val target = File(dir, "$id-$versionCode.dex")
            val tmp = File(dir, "$id-$versionCode.dex.tmp")
            tmp.writeBytes(bytes)
            tmp.setReadOnly()
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw IllegalStateException("保存模块失败：$id")
            }
            target.setReadOnly()
            state[id] = Installed(
                version = version,
                versionCode = versionCode,
                minBaseVersionCode = minBase,
                entry = entry,
                sha256 = sha,
                file = target.absolutePath,
                prevFile = cur?.file.orEmpty(),
            )
            changed = true
        }
        if (changed) {
            saveState(context, state)
            revision += 1
        }
        lastSyncAt = System.currentTimeMillis()
        changed
    }

    /** 加载某模块当前版本；失败回退上一版并把它改为当前版本，避免坏包卡死页面。 */
    fun load(context: Context, id: String): FangcunModule = synchronized(lock) {
        val state = loadState(context)
        val item = state[id] ?: throw IllegalStateException("模块未安装，请连上主机后重新打开")
        if (item.minBaseVersionCode > BuildConfig.VERSION_CODE) {
            throw IllegalStateException("模块版本过新，需要先更新方寸底座")
        }
        val active = File(item.file)
        val firstError = runCatching { loadFile(item, active) }
        if (firstError.isSuccess) return firstError.getOrThrow()
        val prev = item.prevFile.takeIf { it.isNotBlank() }?.let { File(it) }
        if (prev != null && prev.exists()) {
            val fallback = runCatching { loadFile(item, prev) }
            if (fallback.isSuccess) {
                val next = state.toMutableMap()
                next[id] = item.copy(file = prev.absolutePath, prevFile = "")
                saveState(context, next)
                revision += 1
                return fallback.getOrThrow()
            }
        }
        throw IllegalStateException("模块加载失败：${firstError.exceptionOrNull()?.message ?: "未知错误"}")
    }

    private fun loadFile(item: Installed, file: File): FangcunModule {
        if (!file.exists()) throw IllegalStateException("模块文件不存在")
        val key = "${file.absolutePath}:${item.entry}"
        loaded[key]?.let { return it.module }
        val bytes = file.readBytes()
        if (item.sha256.isNotBlank() && sha256Hex(bytes) != item.sha256) {
            throw IllegalStateException("模块文件校验失败")
        }
        val loader = InMemoryDexClassLoader(ByteBuffer.wrap(bytes), FangcunModule::class.java.classLoader)
        val clazz = loader.loadClass(item.entry)
        val instance = clazz.getDeclaredConstructor().newInstance()
        val module = instance as? FangcunModule ?: throw IllegalStateException("模块入口类型不对")
        loaded[key] = Loaded(key, module)
        return module
    }
}
