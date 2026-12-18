package com.lbzz.guard.update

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
 * 装机自检：[requiredUpdate] 只认清单里的 minVersionCode，读不到就放行（断网不锁死 App）。
 */
object UpdateCenter {

    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set

    /** App 是否在前台。前台时下载完直接拉起安装器；后台拉起会被系统丢弃，只能靠点通知。 */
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

    /** 点「检查更新」：查清单，有新版就直接开始下载（用户 2026-11-14 定：不弹二次确认）。 */
    fun check(context: Context) {
        if (state is UpdateState.Checking || state is UpdateState.Downloading) return
        val app = context.applicationContext
        state = UpdateState.Checking
        thread(name = "update-check") {
            try {
                if (GuardChannel.isLite(app)) {
                    // 精简设备（Windows）不托管安装包，清单是空的：说清楚，别让用户以为断网。
                    state = UpdateState.Failed("这台电脑是精简版守护，不托管安装包；请从原来的设备更新")
                    return@thread
                }
                val (code, name) = installed(app)
                val item = fetchItem(app) ?: error("版本清单里没有${label(app)}这一项")
                if (item.versionCode <= code) {
                    state = UpdateState.Latest(name)
                    return@thread
                }
                if (!canInstall(app)) {
                    state = UpdateState.Failed("先在系统设置里允许${label(app)}安装应用，再点一次检查更新")
                    openUnknownSources(app)
                    return@thread
                }
                state = UpdateState.Downloading(0, item.size)
                UpdateService.start(app, item)
            } catch (e: java.io.IOException) {
                state = UpdateState.Failed("连不上电脑上的守护（局域网和隧道都不通），稍后再试")
            } catch (e: Exception) {
                state = UpdateState.Failed(e.message ?: "检查更新失败，稍后再试")
            }
        }
    }

    /**
     * 启动页强更判定：null = 可以继续用；非空 = 本机版本低于守护给出的最低可用版本。
     *
     * 只认清单明确写下的下限：连不上、清单读不到、没有本项目一律放行——断网时把 App
     * 锁死在启动页是最糟的结果。会阻塞网络，调用方必须在 IO 线程执行。
     */
    fun requiredUpdate(context: Context): UpdateItem? {
        val app = context.applicationContext
        val item = runCatching { fetchItem(app) }.getOrNull() ?: return null
        val (code, _) = installed(app)
        val floor = if (item.minVersionCode > 0) item.minVersionCode else item.versionCode
        return if (code < floor) item else null
    }

    private fun fetchItem(context: Context): UpdateItem? {
        val manifest = GuardChannel.readManifest(context)
            ?: error("连不上电脑上的守护（局域网和隧道都不通），稍后再试")
        val items = manifest.json.optJSONArray("items") ?: return null
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            if (o.optString("packageName") != context.packageName) continue
            val rawUrl = o.optString("url")
            return UpdateItem(
                versionCode = o.optLong("versionCode"),
                versionName = o.optString("versionName"),
                url = if (rawUrl.startsWith("http")) rawUrl else manifest.base + rawUrl,
                size = o.optLong("size"),
                sha256 = o.optString("sha256"),
                minVersionCode = o.optLong("minVersionCode", o.optLong("versionCode")),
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

    internal fun markReady(apk: File) {
        readyApk = apk
    }

    fun installReady(context: Context): Boolean {
        val apk = readyApk ?: return false
        if (!apk.isFile) return false
        return runCatching { context.startActivity(installIntent(context, apk)) }.isSuccess
    }

    private fun label(context: Context): String =
        context.packageManager.getApplicationLabel(context.applicationInfo).toString()
}
