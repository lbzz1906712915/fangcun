package com.lbzz.browser.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.webkit.URLUtil
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.lbzz.browser.MainActivity
import com.lbzz.browser.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 下载前台服务：文件照旧落手机「下载」目录，服务只负责三件事——
 * 切到后台也把这次下载跑完、在通知栏挂一条带进度条的常驻通知、
 * 听列表里的点按在「暂停 / 继续」之间切换。
 *
 * 进度同时写进 [PhoneDownloads.tasks]，主页「下载」列表照着画同一份进度。
 */
class DownloadService : Service() {

    companion object {
        private const val CHANNEL = "browser_download_progress"
        private const val NOTIF_ID = 4101
        private const val ACTION_TOGGLE = "com.lbzz.browser.TOGGLE_DOWNLOAD"
        private const val ACTION_CANCEL = "com.lbzz.browser.CANCEL_DOWNLOAD"
        private const val EXTRA_URL = "url"
        private const val EXTRA_UA = "ua"
        private const val EXTRA_DISPOSITION = "disposition"
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_COOKIE = "cookie"
        private const val EXTRA_ID = "id"
        private const val EXTRA_IDS = "ids"

        /** 从当前页发起一次下载；WebView 的 UA/Cookie 一并带过去，登录态才下得到真文件。 */
        fun start(
            context: Context,
            url: String,
            userAgent: String?,
            contentDisposition: String?,
            mimeType: String?,
            cookie: String?,
        ) {
            val intent = Intent(context, DownloadService::class.java).apply {
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_UA, userAgent)
                putExtra(EXTRA_DISPOSITION, contentDisposition)
                putExtra(EXTRA_MIME, mimeType)
                putExtra(EXTRA_COOKIE, cookie)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        /** 下载列表里点一下那一行：正在下就暂停，已暂停就接着下。 */
        fun toggle(context: Context, id: String) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_TOGGLE
                putExtra(EXTRA_ID, id)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        /** 取消选中的下载（进行中或已暂停）：断开连接、清掉半截文件，并把任务从列表移除。 */
        fun cancel(context: Context, ids: Collection<String>) {
            if (ids.isEmpty()) return
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putStringArrayListExtra(EXTRA_IDS, ArrayList(ids))
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }

    /** 一条下载的全部现场：暂停后要靠它原样续上。 */
    private class Entry(
        val id: String,
        val url: String,
        val ua: String?,
        val disposition: String?,
        val mime: String?,
        val cookie: String?,
        val name: String,
    ) {
        val handle = Handle()

        /** 用户这一条的意图：暂停还是继续。 */
        @Volatile var paused = false

        /** 用户把这条选中删掉了：断开后直接清半截文件，不再落台账。 */
        @Volatile var canceled = false

        @Volatile var job: Job? = null

        /** 上一轮还没收尾就点了继续：等它退出再起新一轮，避免两条连接写同一个文件。 */
        @Volatile var resumeWhenStopped = false

        /** 通知栏进度节流：120ms 一刷会把通知栏与系统服务刷爆，最多 500ms 一次。 */
        @Volatile var lastNotifyAt = 0L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = LinkedHashMap<String, Entry>()
    private var seq = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 先挂上前台通知，系统才肯让下载在后台接着跑
        startForeground(NOTIF_ID, buildNotification())

        if (intent?.action == ACTION_TOGGLE) {
            toggle(intent.getStringExtra(EXTRA_ID))
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_CANCEL) {
            intent.getStringArrayListExtra(EXTRA_IDS)?.forEach { cancel(it) }
            return START_NOT_STICKY
        }

        val url = intent?.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val userAgent = intent.getStringExtra(EXTRA_UA)
        val disposition = intent.getStringExtra(EXTRA_DISPOSITION)
        val mime = intent.getStringExtra(EXTRA_MIME)
        val cookie = intent.getStringExtra(EXTRA_COOKIE)
        val id = "${System.currentTimeMillis().toString(36)}-${seq++}"
        val name = URLUtil.guessFileName(url, disposition, mime)
            .takeIf { it.isNotBlank() } ?: "文件"
        val entry = Entry(id, url, userAgent, disposition, mime, cookie, name)

        synchronized(running) { running[id] = entry }
        PhoneDownloads.beginTask(id, name)
        run(entry)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    // ---- 暂停 / 继续 ---------------------------------------------------------

    private fun toggle(id: String?) {
        val entry = synchronized(running) { running[id] }
        if (entry == null || entry.canceled) {
            // 进程被杀过、任务早没了：别留一条空通知挂着
            if (synchronized(running) { running.isEmpty() }) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return
        }
        if (entry.paused) resume(entry) else pause(entry)
    }

    /** 取消一条：先从界面列表拿掉，再断开连接；任务还在跑就由它收尾时清半截文件。 */
    private fun cancel(id: String?) {
        val entry = synchronized(running) { running[id] } ?: return
        entry.canceled = true
        entry.paused = false
        entry.resumeWhenStopped = false
        entry.handle.pause()
        PhoneDownloads.endTask(entry.id)
        if (entry.job?.isActive != true) {
            synchronized(running) { running.remove(entry.id) }
            scope.launch {
                PhoneDownloads.discard(this@DownloadService, entry.handle.uri)
                afterTaskGone()
            }
        }
    }

    /** 取消收尾：清掉已有的半截文件与可能刚好落盘的台账条目，再按剩余任务决定停服务还是刷通知。 */
    private suspend fun finishCanceled(entry: Entry, item: PhoneDownload?) {
        synchronized(running) { running.remove(entry.id) }
        PhoneDownloads.endTask(entry.id)
        if (item != null) PhoneDownloads.delete(this, listOf(item))
        PhoneDownloads.discard(this, entry.handle.uri)
        afterTaskGone()
    }

    private fun afterTaskGone() {
        if (synchronized(running) { running.isEmpty() }) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            notify(buildNotification())
        }
    }

    private fun pause(entry: Entry) {
        entry.paused = true
        entry.handle.pause()
        PhoneDownloads.setPaused(entry.id, true)
        notify(buildNotification())
    }

    private fun resume(entry: Entry) {
        entry.paused = false
        PhoneDownloads.setPaused(entry.id, false)
        if (entry.job?.isActive == true) {
            entry.resumeWhenStopped = true
        } else {
            run(entry)
        }
        notify(buildNotification())
    }

    private fun run(entry: Entry) {
        entry.resumeWhenStopped = false
        entry.job = scope.launch {
            entry.handle.begin()
            if (entry.canceled) {
                finishCanceled(entry, null)
                return@launch
            }
            if (entry.paused) {
                // 暂停比这一轮起跑先到：直接不下了
                entry.handle.pause()
                PhoneDownloads.setPaused(entry.id, true)
                notify(buildNotification())
                return@launch
            }
            val result = runCatching {
                PhoneDownloads.download(
                    context = this@DownloadService,
                    url = entry.url,
                    userAgent = entry.ua,
                    contentDisposition = entry.disposition,
                    mimeType = entry.mime,
                    cookie = entry.cookie,
                    handle = entry.handle,
                ) { read, total ->
                    PhoneDownloads.updateTask(entry.id, read, total)
                    val now = SystemClock.elapsedRealtime()
                    if (!entry.canceled && (now - entry.lastNotifyAt >= 500 || (total > 0 && read >= total))) {
                        entry.lastNotifyAt = now
                        notify(buildNotification())
                    }
                }
            }

            if (entry.canceled) {
                finishCanceled(entry, result.getOrNull())
                return@launch
            }

            // 暂停打断的连接一律按暂停收场：条目留着，等列表里再点一下
            val paused = result.isFailure &&
                (entry.handle.torn || result.exceptionOrNull() is DownloadPaused)
            if (paused) {
                PhoneDownloads.setPaused(entry.id, true)
                notify(buildNotification())
                if (entry.resumeWhenStopped) run(entry)
                return@launch
            }

            synchronized(running) { running.remove(entry.id) }
            PhoneDownloads.endTask(entry.id)
            result.onSuccess { item ->
                PhoneDownloads.emitEvent(
                    if (InstallPackages.isApk(item)) "已下载安装包：${item.name}，点它即可安装"
                    else "已存到手机「下载」：${item.name}",
                )
            }.onFailure { e ->
                PhoneDownloads.emitEvent("下载失败：${e.message ?: "网络错误"}")
            }

            if (synchronized(running) { running.isEmpty() }) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                result.onSuccess { item -> notify(doneNotification(item)) }
                stopSelf()
            } else {
                notify(buildNotification())
            }
        }
    }

    // ---- 通知 ----------------------------------------------------------------

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL,
            "下载进度",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "浏览器下载文件的进度与结果"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notify(notification: Notification) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification)
    }

    /** 常驻通知：一条显示正在下（多条时显示整体进度），进度条跟着字节走。 */
    private fun buildNotification(): Notification {
        val entries = synchronized(running) { running.values.filterNot { it.canceled } }
        val count = entries.size
        val name = entries.lastOrNull()?.name ?: "文件"
        val read = entries.sumOf { it.handle.read }
        val total = entries.sumOf { it.handle.total }
        val allPaused = entries.isNotEmpty() && entries.all { it.paused }
        val title = if (count <= 1) name else "正在下载 $count 个文件"
        val percent = if (total > 0) ((read * 100) / total).toInt().coerceIn(0, 100) else 0
        val text = when {
            allPaused -> "已暂停 · 在下载列表里点一下继续"
            total > 0 -> "${fmtBytes(read)} / ${fmtBytes(total)} · $percent%"
            read > 0 -> "已下载 ${fmtBytes(read)}"
            else -> "正在连接…"
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openDownloadsIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, percent, total <= 0 && !allPaused)
            .build()
    }

    /** 下完的那条：直接点开文件本身就是动作（安装包进安装器），不再绕回浏览器。 */
    private fun doneNotification(item: PhoneDownload): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle("下载完成")
            .setContentText(if (InstallPackages.isApk(item)) "${item.name} · 点此安装" else "${item.name} · 点此打开")
            .setContentIntent(openFileIntent(item))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()

    /** 下载中的通知点一下：进 App 的「下载」子页面看整体进度与台账。 */
    private fun openDownloadsIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_DOWNLOADS
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** 完成通知的落点：安装包直接交给系统安装器，其它文件交给系统按类型打开。 */
    private fun openFileIntent(item: PhoneDownload): PendingIntent {
        val mime = when {
            InstallPackages.isApk(item) -> "application/vnd.android.package-archive"
            item.mime.isNotBlank() -> item.mime
            else -> "*/*"
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(PhoneDownloads.shareUri(this@DownloadService, item), mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return PendingIntent.getActivity(
            this,
            item.uri.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
