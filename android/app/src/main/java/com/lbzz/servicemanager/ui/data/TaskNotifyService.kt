package com.lbzz.servicemanager.ui.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.GuardComposeActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 任务完成通知的常驻前台服务。
 *
 * 聊天页 SSE 会随页面/App 退到后台被系统掐断，通知单独走这条连接：守护在整轮收尾时
 * 落一条通知（持久化、带自增 id），这里按游标 catch-up + SSE 长连接收，进程被杀后
 * 重开也能把断线期间漏掉的任务提醒补出来。
 */
class TaskNotifyService : Service() {
    companion object {
        private const val CHANNEL_SERVICE = "task_notify_service"
        private const val SERVICE_NOTIF_ID = 7820
        private const val ACTION_SYNC = "com.lbzz.servicemanager.action.TASK_NOTIFY_SYNC"
        private const val PREFS = "task_notify"
        private const val KEY_CURSOR = "cursor"
        private const val VIEWED_PREFIX = "viewed:"

        @Volatile
        private var instance: TaskNotifyService? = null

        fun start(context: Context, sync: Boolean = false) {
            val intent = Intent(context, TaskNotifyService::class.java).apply {
                if (sync) action = ACTION_SYNC
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        /** 用户进了某个会话：记下已看时间并撤掉该会话还挂在常驻通知上的提醒。 */
        fun markSessionViewed(context: Context, sessionId: String) {
            if (sessionId.isBlank()) return
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putLong(VIEWED_PREFIX + sessionId, System.currentTimeMillis())
                .apply()
            instance?.clearReminderFor(sessionId)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private var worker: Job? = null
    @Volatile
    private var currentNotification: Notification? = null
    @Volatile
    private var reminderSessionId: String? = null
    private var foregroundStarted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        GuardApi.init(applicationContext)
        ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundStarted) {
            val notification = currentNotification ?: idleNotification()
            currentNotification = notification
            startForegroundCompat(notification)
            foregroundStarted = true
        }
        worker?.cancel()
        worker = scope.launch { runLoop() }
        return START_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        worker?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun clearReminderFor(sessionId: String) {
        main.post {
            if (reminderSessionId != sessionId) return@post
            reminderSessionId = null
            quietIdle()
        }
    }

    private fun quietIdle() {
        val idle = idleNotification()
        currentNotification = idle
        (getSystemService(NotificationManager::class.java))?.notify(SERVICE_NOTIF_ID, idle)
    }

    private suspend fun runLoop() {
        var backoff = 1000L
        while (currentCoroutineContext().isActive) {
            try {
                val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
                var cursor = prefs.getLong(KEY_CURSOR, -1L)
                if (cursor < 0L) {
                    val latest = GuardApi.json("/api/v1/notifications").optLong("latest", 0L)
                    cursor = latest
                    prefs.edit().putLong(KEY_CURSOR, cursor).apply()
                } else {
                    val doc = GuardApi.json("/api/v1/notifications?since=$cursor")
                    val latest = doc.optLong("latest", cursor)
                    if (latest < cursor) {
                        cursor = latest
                        prefs.edit().putLong(KEY_CURSOR, cursor).apply()
                    }
                    val arr = doc.optJSONArray("notifications")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            cursor = deliver(item, cursor)
                        }
                    }
                }
                GuardApi.sseLines("/api/v1/notifications/events?since=$cursor").collect { line ->
                    val item = runCatching { JSONObject(line) }.getOrNull() ?: return@collect
                    cursor = deliver(item, cursor)
                }
                backoff = 1000L
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 守护离线/隧道断开：退避后重连，重连会先按游标补拉再续流。
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(4000L)
        }
    }

    private fun deliver(item: JSONObject, cursor: Long): Long {
        val id = item.optLong("id", 0L)
        if (id <= cursor) return cursor
        val sessionId = item.optString("sessionId")
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        // 用户已经进去看过这条任务（进入时间晚于通知产生时间）就不再挂提醒。
        val viewedAt = prefs.getLong(VIEWED_PREFIX + sessionId, 0L)
        val at = item.optLong("at", 0L)
        if (viewedAt > 0L && at > 0L && at <= viewedAt) {
            prefs.edit().putLong(KEY_CURSOR, id).apply()
            return id
        }
        val title = item.optString("title").ifBlank { "方寸" }
        val status = item.optString("status")
        val err = item.optString("error")
        val text = if (status == "failed") {
            if (err.isBlank()) "任务失败 · $title" else "任务失败 · $title · $err"
        } else {
            title
        }
        // 第一行是系统强制显示的应用名（已设为「方寸常驻」），第二行才放任务标题。
        val notification = NotificationCompat.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(
                if (status == "failed") android.R.drawable.stat_notify_error
                else android.R.drawable.stat_notify_chat,
            )
            .setContentTitle(text)
            .setContentIntent(sessionIntent(id, sessionId))
            .setOngoing(true)
            .setOnlyAlertOnce(false)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        currentNotification = notification
        reminderSessionId = sessionId
        // 复用常驻通知本体：不另发第二条，换文案时按渠道默认响铃/震动/弹横幅。
        (getSystemService(NotificationManager::class.java))?.notify(SERVICE_NOTIF_ID, notification)
        prefs.edit().putLong(KEY_CURSOR, id).apply()
        return id
    }

    private fun sessionIntent(id: Long, sessionId: String): PendingIntent {
        val intent = Intent(this, GuardComposeActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("openSession", sessionId)
        }
        return PendingIntent.getActivity(
            this,
            id.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun idleNotification(): Notification {
        val intent = sessionIntent(0, "")
        // 自绘正文，避开系统模板强制带的「应用名」头行，只留一行「方寸监听中」。
        val views = RemoteViews(packageName, R.layout.notify_idle)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        views.setTextColor(R.id.notify_idle_title, if (night) Color.WHITE else Color.BLACK)
        views.setOnClickPendingIntent(R.id.notify_idle_title, intent)
        return NotificationCompat.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("方寸监听中")
            .setCustomContentView(views)
            .setContentIntent(intent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        // 旧版本曾建过独立的「任务完成提醒」渠道（task_result）；现在复用常驻渠道，删掉避免设置里出现两个同名项。
        nm.deleteNotificationChannel("task_result")
        val existing = nm.getNotificationChannel(CHANNEL_SERVICE)
        if (existing != null && existing.importance != NotificationManager.IMPORTANCE_HIGH) {
            nm.deleteNotificationChannel(CHANNEL_SERVICE)
        }
        if (nm.getNotificationChannel(CHANNEL_SERVICE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_SERVICE,
                    "任务完成提醒",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "AI 任务完成或失败时在常驻通知里提醒"
                    enableVibration(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
            )
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(SERVICE_NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(SERVICE_NOTIF_ID, notification)
        }
    }
}
