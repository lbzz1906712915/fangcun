package com.lbzz.guard.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread

/**
 * 安装包下载前台服务（全 App 共用，组件库清单里统一声明注册）。
 *
 * 为什么要前台服务：20MB 走一分钟，用户点完就切走是常态；普通后台线程会被 Doze 掐掉，
 * 前台服务才能把通知栏进度一直挂着，也让「取消」有个能点的入口。
 *
 * 完成后一律发「下载完成」通知（点通知能再次拉起安装器）；App 在前台时再自动拉一次安装器，
 * 被安装拦截或误点返回后点通知还能继续装。Android 10 起后台不允许启动 Activity，后台完成只留通知。
 */
class UpdateService : Service() {

    companion object {
        private const val CHANNEL_ID = "app_update"
        internal const val NOTIFICATION_ID = 7717
        private const val ACTION_START = "com.lbzz.guard.update.START"
        private const val ACTION_CANCEL = "com.lbzz.guard.update.CANCEL"
        private const val EXTRA_URL = "url"
        private const val EXTRA_NAME = "versionName"
        private const val EXTRA_CODE = "versionCode"
        private const val EXTRA_SIZE = "size"
        private const val EXTRA_SHA = "sha256"

        fun start(context: Context, item: UpdateItem) {
            val intent = Intent(context, UpdateService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, item.url)
                putExtra(EXTRA_NAME, item.versionName)
                putExtra(EXTRA_CODE, item.versionCode)
                putExtra(EXTRA_SIZE, item.size)
                putExtra(EXTRA_SHA, item.sha256)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, UpdateService::class.java).setAction(ACTION_CANCEL)
            runCatching { context.startService(intent) }
        }
    }

    @Volatile
    private var cancelled = false
    @Volatile
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                cancelled = true
                UpdateCenter.publish(UpdateState.Idle)
                stopSelf()
            }
            ACTION_START -> begin(intent)
        }
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        if (worker?.isAlive == true) return
        cancelled = false
        val url = intent.getStringExtra(EXTRA_URL) ?: run { stopSelf(); return }
        val versionName = intent.getStringExtra(EXTRA_NAME) ?: ""
        val versionCode = intent.getLongExtra(EXTRA_CODE, 0L)
        val declaredSize = intent.getLongExtra(EXTRA_SIZE, 0L)
        val sha256 = intent.getStringExtra(EXTRA_SHA) ?: ""
        startForegroundCompat(progressNotification(0, declaredSize, preparing = true))
        worker = thread(name = "update-download") {
            runDownload(url, versionName, versionCode, declaredSize, sha256)
        }
    }

    private fun runDownload(
        url: String,
        versionName: String,
        versionCode: Long,
        declaredSize: Long,
        sha256: String,
    ) {
        var apk: File? = null
        try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 15000
            }
            if (conn.responseCode !in 200..299) {
                throw IOException("下载失败（HTTP ${conn.responseCode}）")
            }
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: declaredSize
            val dir = File(cacheDir, "update").apply { mkdirs() }
            // 上一趟留下的残包一律清掉：同目录只该有一个正在下的包。
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, url.substringAfterLast('/').ifBlank { "update.apk" })
            apk = target
            var received = 0L
            var lastNotified = 0L
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled) throw CancellationException()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        received += read
                        val now = SystemClock.uptimeMillis()
                        if (now - lastNotified > 200) {
                            lastNotified = now
                            UpdateCenter.publish(UpdateState.Downloading(received, total))
                            notify(progressNotification(received, total))
                        }
                    }
                }
            }
            conn.disconnect()
            if (cancelled) throw CancellationException()
            if (sha256.isNotBlank() && !sha256.equals(fileSha256(target), ignoreCase = true)) {
                target.delete()
                throw IOException("安装包校验没通过，已删除，请重试")
            }
            UpdateCenter.markReady(applicationContext, target, versionCode)
            UpdateCenter.publish(UpdateState.Ready(versionName))
            // 完成通知始终留着：安装拦截或误点返回后，点通知还能重新拉起安装器
            doneNotification(target, versionName)
            if (UpdateCenter.foreground) UpdateCenter.autoInstallIfPending(this)
        } catch (e: CancellationException) {
            apk?.delete()
            UpdateCenter.publish(UpdateState.Idle)
        } catch (e: Exception) {
            apk?.delete()
            UpdateCenter.publish(UpdateState.Failed(e.message ?: "下载失败，稍后再试"))
        } finally {
            stopSelf()
        }
    }

    private fun doneNotification(apk: File, versionName: String) {
        val install = PendingIntent.getActivity(
            this, 1, UpdateCenter.installIntent(this, apk),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("下载完成")
            .setContentText("新版本 $versionName，点此安装")
            .setContentIntent(install)
            // 不随点击消失：安装器里返回后还能再点通知重试
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        // 同一个通知 id 原地换成「下载完成」，不留两条更新通知。
        stopForegroundCompat(remove = true)
        (getSystemService(NotificationManager::class.java))?.notify(NOTIFICATION_ID, notification)
    }

    private fun progressNotification(received: Long, total: Long, preparing: Boolean = false): Notification {
        val percent = if (total > 0) ((received * 100) / total).toInt().coerceIn(0, 100) else 0
        val cancel = PendingIntent.getService(
            this, 2,
            Intent(this, UpdateService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = when {
            preparing -> "准备下载"
            total > 0 -> "$percent% · ${sizeText(received)} / ${sizeText(total)}"
            else -> sizeText(received)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("正在下载新版本")
            .setContentText(text)
            .setProgress(100, percent, preparing || total <= 0)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "取消", cancel)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "应用更新", NotificationManager.IMPORTANCE_LOW).apply {
                description = "安装包下载进度与完成提醒"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat(remove: Boolean) {
        ServiceCompat.stopForeground(
            this,
            if (remove) ServiceCompat.STOP_FOREGROUND_REMOVE else ServiceCompat.STOP_FOREGROUND_DETACH,
        )
    }

    private fun notify(notification: Notification) {
        (getSystemService(NotificationManager::class.java))?.notify(NOTIFICATION_ID, notification)
    }

    private fun fileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 1.2 GB / 860 MB / 12 KB，只用在通知栏文案上。 */
    private fun sizeText(bytes: Long): String {
        if (bytes <= 0) return "0 MB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) "%.1f GB".format(mb / 1024) else "%.1f MB".format(mb)
    }
}
