package com.lbzz.servicemanager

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/**
 * H5 工具保活前台服务（camera 类型）。
 *
 * H5 工具页打开且相机在跑时启动，退出工具页即停止：
 * 1. camera 类型前台服务解除 Android 9+「后台禁用摄像头」限制，CameraX 持续出帧。
 * 2. Partial WakeLock 保证灭屏后 CPU 继续跑页面 JS 推理。
 * 3. 常驻通知降低系统/MIUI 回收后台进程的强度。
 * 只在相机权限已授予后才以 camera 类型启动（Android 14 硬校验，未授权会抛异常）。
 */
class H5ToolService : Service() {

    private var wake: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val pm = getSystemService(PowerManager::class.java)
        wake = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "guard:h5tool")?.apply {
            setReferenceCounted(false)
            acquire(12 * 3600_000L)   // 12 小时安全超时，防止异常路径漏 release
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "H5 工具"
        startForegroundCompat(buildNotification(title))
        return START_NOT_STICKY   // 进程被杀后不自动复活：工具页此时已不在
    }

    override fun onDestroy() {
        try { wake?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(title: String): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("$title · 运行中")
            .setContentText("切到后台仍继续运行；退出工具页自动停止")
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(PendingIntent.getActivity(
                this, 0,
                Intent(this, com.lbzz.servicemanager.ui.GuardComposeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIF, n)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "H5 工具 · 运行中", NotificationManager.IMPORTANCE_LOW).apply {
                description = "H5 工具页面在后台继续运行的常驻提示"
                setSound(null, null)
                enableVibration(false)
            })
    }

    companion object {
        private const val CHANNEL = "h5tool_keepalive"
        private const val NOTIF = 21
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, title: String) {
            context.startForegroundService(
                Intent(context, H5ToolService::class.java).putExtra(EXTRA_TITLE, title))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, H5ToolService::class.java))
        }
    }
}
