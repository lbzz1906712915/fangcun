package com.lbzz.guard.update

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import kotlin.concurrent.thread

/**
 * 全 App 唯一的更新入口（用户 2026-12-15 定：更新功能收进组件库统一维护）。
 *
 * 清单固定是守护的 /dl/versions.json，地址由 [GuardChannel] 解析——局域网和蜂窝都走同一套，
 * App 里不写任何节点地址。这里只做三件事：比 versionCode → 交 [UpdateService] 下载 →
 * 校验通过后拉起系统安装器。
 *
 * 装机自检：[startupUpdate] 列出比本机新的版本并标出是否强制，读不到就放行（断网不锁死 App）。
 */
object UpdateCenter {

    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set

    /** App 是否在前台（由 FathomUpdateGate 按宿主生命周期统一维护）。前台时下载完自动拉一次安装器；后台拉起会被系统丢弃，靠点通知。 */
    @Volatile
    var foreground: Boolean = false

    /** 当前安装版本的 (versionCode, versionName)。 */
    fun installed(context: Context): Pair<Long, String> {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        return code to (info.versionName ?: "")
    }

    /** 是否允许本 App 安装其他应用；没开就直接把用户送到系统开关页，别让他自己找。 */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openUnknownSources(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** 交给系统安装器的 Intent：FileProvider 给可读 URI，安装器自己弹确认框。
     *  共享 provider 的 authority 固定是 `<applicationId>.fileprovider`（由组件库清单合并进每个 App）。 */
    fun installIntent(context: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", apk)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * 点「检查更新」：查清单，有新版就直接开始下载（用户 2026-11-14 定：不弹二次确认）。
     * [known] 是启动闸门刚查到的那一条，给了就直接用，不再重复请求清单。
     */
    @Volatile
    private var session = 0L

    fun check(context: Context, known: UpdateItem? = null) {
        if (state is UpdateState.Checking || state is UpdateState.Downloading) return
        val app = context.applicationContext
        val token = ++session
        state = UpdateState.Checking
        thread(name = "update-check") {
            try {
                val (code, name) = installed(app)
                val item = known ?: fetchItem(app) ?: error("版本清单里没有${label(app)}这一项")
                if (session != token) return@thread
                if (item.versionCode <= code) {
                    state = UpdateState.Latest(name)
                    return@thread
                }
                if (!canInstall(app)) {
                    state = UpdateState.Failed("先在系统设置里允许${label(app)}安装应用，再点一次检查更新")
                    openUnknownSources(app)
                    return@thread
                }
                // 上一次下好的包还在且版本一致，直接回到待安装，不再重下一遍
                val cached = readyFor(app, item.versionCode)
                if (cached != null) {
                    markReady(app, cached, item.versionCode)
                    state = UpdateState.Ready(item.versionName)
                    return@thread
                }
                if (session != token) return@thread
                state = UpdateState.Downloading(0, item.size)
                UpdateService.start(app, item)
            } catch (e: java.io.IOException) {
                if (session == token) {
                    state = UpdateState.Failed("连不上电脑上的守护（局域网和隧道都不通），稍后再试")
                }
            } catch (e: Exception) {
                if (session == token) {
                    state = UpdateState.Failed(e.message ?: "检查更新失败，稍后再试")
                }
            }
        }
    }

    /** 启动闸门拿到的一条更新：该版本是否强制。 */
    data class UpdateOffer(val item: UpdateItem, val forced: Boolean)

    /**
     * 启动页更新判定：null = 已是最新或读不到；非空 = 有比本机新的版本。
     *
     * 连不上、清单读不到、没有本项目一律放行——断网时把 App 锁死在启动页是最糟的结果。
     * 会阻塞网络，调用方必须在 IO 线程执行。
     */
    fun startupUpdate(context: Context): UpdateOffer? {
        val app = context.applicationContext
        val item = runCatching { fetchItem(app) }.getOrNull() ?: return null
        val (code, _) = installed(app)
        if (item.versionCode <= code) return null
        return UpdateOffer(item, item.forcedFor(code))
    }

    /** 非强制更新点取消：停掉下载并回到未检查状态，页面退出继续用 App。 */
    fun cancel(context: Context) {
        session++
        UpdateService.cancel(context.applicationContext)
        state = UpdateState.Idle
    }

    private fun fetchItem(context: Context): UpdateItem? {
        val manifest = GuardChannel.readManifest(context)
            ?: error("连不上电脑上的守护（局域网和隧道都不通），稍后再试")
        val items = manifest.json.optJSONArray("items") ?: return null
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            if (o.optString("packageName") != context.packageName) continue
            val rawUrl = o.optString("url")
            val type = when (o.optString("updateType").lowercase()) {
                "optional" -> UpdateType.Optional
                "force" -> UpdateType.Force
                else -> null
            }
            return UpdateItem(
                versionCode = o.optLong("versionCode"),
                versionName = o.optString("versionName"),
                url = if (rawUrl.startsWith("http")) rawUrl else manifest.base + rawUrl,
                size = o.optLong("size"),
                sha256 = o.optString("sha256"),
                minVersionCode = o.optLong("minVersionCode", o.optLong("versionCode")),
                updateType = type,
            )
        }
        return null
    }

    /** 服务内部回写状态用（进度、完成、失败都从这里进）。 */
    internal fun publish(next: UpdateState) {
        state = next
    }

    /** 下完的包留个引用：后台完成时用户可能先点回 App，再点「安装」得能直接拉起。 */
    @Volatile
    private var readyApk: File? = null

    /** 这一次下载有没有自动拉起过安装器：同一次下载只自动拉一次，被返回后退全靠通知或设置页重试。 */
    @Volatile
    private var autoInstalled = false

    private const val READY_PREFS = "guard_update_ready"
    private const val KEY_READY_PATH = "path"
    private const val KEY_READY_CODE = "code"

    internal fun markReady(context: Context, apk: File, versionCode: Long) {
        readyApk = apk
        autoInstalled = false
        val prefs = context.applicationContext
            .getSharedPreferences(READY_PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_READY_PATH, apk.absolutePath)
            .putLong(KEY_READY_CODE, versionCode)
            .apply()
    }

    /** 刚下完包、App 在前台时自动拉一次安装器；同一次下载只自动拉一次。 */
    fun autoInstallIfPending(context: Context): Boolean {
        val apk = readyApk ?: return false
        if (autoInstalled) return false
        synchronized(this) {
            if (autoInstalled || !apk.isFile) return false
            val ok = runCatching { context.startActivity(installIntent(context, apk)) }.isSuccess
            if (ok) autoInstalled = true
            return ok
        }
    }

    fun installReady(context: Context): Boolean {
        val apk = readyApk?.takeIf { it.isFile } ?: run {
            val path = context.applicationContext
                .getSharedPreferences(READY_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_READY_PATH, null)
            val file = path?.let(::File)?.takeIf { it.isFile } ?: return false
            readyApk = file
            file
        }
        return runCatching { context.startActivity(installIntent(context, apk)) }.isSuccess
    }

    private fun readyFor(context: Context, versionCode: Long): File? {
        val prefs = context.applicationContext
            .getSharedPreferences(READY_PREFS, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_READY_CODE, 0L) != versionCode) return null
        val path = prefs.getString(KEY_READY_PATH, null) ?: return null
        return File(path).takeIf { it.isFile }
    }

    /** 已经装上不比待安装包旧的版本后，清掉旧的「下载完成」通知与待安装引用。 */
    fun clearObsoleteReady(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(READY_PREFS, Context.MODE_PRIVATE)
        val code = prefs.getLong(KEY_READY_CODE, 0L)
        if (code <= 0L) return
        val (installedCode, _) = runCatching { installed(app) }.getOrDefault(0L to "")
        if (installedCode < code) return
        readyApk = null
        autoInstalled = false
        prefs.edit().clear().apply()
        if (state !is UpdateState.Downloading) {
            (app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.cancel(UpdateService.NOTIFICATION_ID)
        }
    }

    private fun label(context: Context): String =
        context.packageManager.getApplicationLabel(context.applicationInfo).toString()
}
