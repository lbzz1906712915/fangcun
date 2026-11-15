package com.lbzz.servicemanager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.max

/**
 * 番茄钟前台服务。
 *
 * 设计要点：
 * 1. 前台服务保活 + 通知栏常驻进度（即便退到后台，剩余时间也一直在通知里）。
 * 2. 计时走「结束时刻 - 当前时刻」：phaseEndAt 在 startTick 锚定，tick 用真实流逝计算剩余，
 *    漂移不会累积；handler.postDelayed 只是把任务唤到下一秒边界。
 * 3. 时间到：放系统默认闹铃 + 三段振动 + 发高优先级 heads-up 通知 + 自动切下个阶段。
 * 4. 阶段切换：work → short（除非这是本轮第 longEvery 个，那走 long）→ work；long 结束回 work 时 roundCount 归零。
 * 5. 阶段时长变更：运行中只对「下一阶段」生效；待机时立刻覆盖当前阶段。
 * 6. Activity 通过 bindService 订阅回调（CopyOnWriteArrayList 持有 listener，移除时无并发坑）。
 */
class PomodoroService : Service() {

    enum class Phase { WORK, SHORT, LONG }

    inner class LocalBinder : Binder() { fun getService(): PomodoroService = this@PomodoroService }

    private val binder = LocalBinder()

    /** 状态快照（Activity 通过 snapshot() 或 listener 拿）。 */
    class State(
        var phase: Phase = Phase.WORK,
        var remainingSec: Int = 25 * 60,
        var phaseTotalSec: Int = 25 * 60,
        var roundCount: Int = 0,           // 本轮已完成的工作番茄数（0..longEvery）
        var longEvery: Int = 4,
        var running: Boolean = false,
        var todayDone: Int = 0,            // 今日完成番茄
        var todayMinutes: Int = 0,         // 今日专注分钟
    ) {
        var workSec: Int = 25 * 60
        var shortSec: Int = 5 * 60
        var longSec: Int = 15 * 60
    }

    private var state = State()
    private val listeners = CopyOnWriteArrayList<(State) -> Unit>()
    private val handler = Handler(Looper.getMainLooper())
    private var tickRunnable: Runnable? = null
    private var phaseEndAt: Long = 0
    private var vibrator: Vibrator? = null
    private var ringtone: Ringtone? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
        vibrator = ContextCompat.getSystemService(this, Vibrator::class.java)
        rolloverIfNeeded()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val workSec = intent.getIntExtra(EXTRA_WORK_SEC, 25 * 60)
                val shortSec = intent.getIntExtra(EXTRA_SHORT_SEC, 5 * 60)
                val longSec = intent.getIntExtra(EXTRA_LONG_SEC, 15 * 60)
                val longEvery = intent.getIntExtra(EXTRA_LONG_EVERY, 4)
                configure(workSec, shortSec, longSec, longEvery)
                if (!state.running) {
                    // 重置回工作起点（start 命令一般代表「新一轮」）
                    state.phase = Phase.WORK
                    state.phaseTotalSec = state.workSec
                    state.remainingSec = state.workSec
                    state.roundCount = 0
                }
                resumeInternal()
            }
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resumeInternal()
            ACTION_RESET -> reset()
            ACTION_SKIP -> skip()
            ACTION_STOP -> { stopAll(); stopSelf(); return START_NOT_STICKY }
            else -> { /* 冷启动 / 进程被杀后由系统拉起，先把前台通知挂上避免被回收 */ }
        }
        startForegroundCompat(buildProgressNotification())
        return START_STICKY
    }

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }

    // ---- 阶段时长 / 启动 / 暂停 / 重置 / 跳过 ----

    private fun configure(workSec: Int, shortSec: Int, longSec: Int, longEvery: Int) {
        state.workSec = workSec.coerceIn(60, 180 * 60)
        state.shortSec = shortSec.coerceIn(60, 60 * 60)
        state.longSec = longSec.coerceIn(60, 180 * 60)
        state.longEvery = longEvery.coerceIn(1, 12)
        // 待机时把新长度同步到当前阶段；运行中不动（避免一边计时一边被改掉）
        if (!state.running) {
            val newTotal = when (state.phase) {
                Phase.WORK -> state.workSec
                Phase.SHORT -> state.shortSec
                Phase.LONG -> state.longSec
            }
            state.phaseTotalSec = newTotal
            state.remainingSec = newTotal
        }
        notifyState()
    }

    private fun resumeInternal() {
        if (state.remainingSec <= 0) return
        if (state.running) return
        state.running = true
        startTick()
        notifyState()
        updateNotification()
    }

    private fun pause() {
        if (!state.running) return
        state.running = false
        cancelTick()
        notifyState()
        updateNotification()
    }

    /** 回到工作起点（不计入完成数）；如果正在跑就停。 */
    private fun reset() {
        cancelTick()
        state.running = false
        state.phase = Phase.WORK
        state.phaseTotalSec = state.workSec
        state.remainingSec = state.workSec
        state.roundCount = 0
        notifyState()
        updateNotification()
    }

    /** 跳过当前阶段：不计完成数，直接进入下一阶段并开始。 */
    private fun skip() {
        cancelTick()
        val (nextPhase, newCount) = nextPhase(state.phase, state.roundCount, state.longEvery)
        state.roundCount = newCount
        startPhase(nextPhase)
    }

    /** 阶段结束：响铃 + 振动 + 完成通知 + 累计 + 自动进入下个阶段。 */
    private fun onPhaseEnd() {
        cancelTick()
        state.running = false
        val finished = state.phase
        playAlarm()
        vibrate()
        postCompletionNotification(finished)
        if (finished == Phase.WORK) {
            state.roundCount = (state.roundCount + 1).coerceAtMost(state.longEvery)
            state.todayDone += 1
            state.todayMinutes += state.phaseTotalSec / 60
            persistToday()
        }
        val (next, newCount) = nextPhase(finished, state.roundCount, state.longEvery)
        state.roundCount = newCount
        startPhase(next)
    }

    /** 决定下一阶段 + 新的 roundCount。 */
    private fun nextPhase(curr: Phase, rc: Int, longEvery: Int): Pair<Phase, Int> = when (curr) {
        Phase.WORK -> if (rc >= longEvery) Phase.LONG to 0 else Phase.SHORT to rc
        Phase.SHORT -> Phase.WORK to rc
        Phase.LONG -> Phase.WORK to 0
    }

    private fun startPhase(p: Phase) {
        state.phase = p
        state.phaseTotalSec = when (p) { Phase.WORK -> state.workSec; Phase.SHORT -> state.shortSec; Phase.LONG -> state.longSec }
        state.remainingSec = state.phaseTotalSec
        state.running = true
        startTick()
        notifyState()
        updateNotification()
    }

    // ---- 计时核心 ----

    private fun startTick() {
        cancelTick()
        phaseEndAt = SystemClock.elapsedRealtime() + state.remainingSec * 1000L
        val r = object : Runnable {
            override fun run() {
                if (!state.running) return
                val now = SystemClock.elapsedRealtime()
                val real = ((phaseEndAt - now) / 1000).toInt()
                if (real > 0) {
                    state.remainingSec = real.coerceAtMost(state.phaseTotalSec)
                    notifyState()
                    updateNotification()
                    scheduleNextTick()
                } else {
                    state.remainingSec = 0
                    onPhaseEnd()
                }
            }
        }
        tickRunnable = r
        scheduleNextTick()
    }

    private fun scheduleNextTick() {
        val r = tickRunnable ?: return
        handler.removeCallbacks(r)
        val now = SystemClock.elapsedRealtime()
        val nextDue = phaseEndAt - state.remainingSec * 1000L
        val delay = max(50L, nextDue - now)
        handler.postDelayed(r, delay)
    }

    private fun cancelTick() {
        tickRunnable?.let { handler.removeCallbacks(it) }
        tickRunnable = null
        phaseEndAt = 0
    }

    // ---- 通知 ----

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_PROGRESS) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_PROGRESS, "番茄钟 · 进行中", NotificationManager.IMPORTANCE_LOW).apply {
                description = "番茄钟剩余时间与阶段"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            })
        }
        if (nm.getNotificationChannel(CHANNEL_COMPLETE) == null) {
            val alarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val attrs = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(AudioAttributes.USAGE_ALARM)
                .build()
            nm.createNotificationChannel(NotificationChannel(CHANNEL_COMPLETE, "番茄钟 · 时间到", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "番茄钟阶段结束的响铃与振动提醒"
                setSound(alarm, attrs)
                vibrationPattern = longArrayOf(0, 600, 200, 600, 200, 600)
                enableVibration(true)
                setShowBadge(true)
            })
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_PROGRESS, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_PROGRESS, notification)
        }
    }

    private fun openAppPendingIntent(): PendingIntent {
        val open = Intent(this, com.lbzz.servicemanager.ui.GuardComposeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun buildProgressNotification(): Notification {
        val title = "${phaseLabel(state.phase)} ${fmt(state.remainingSec)}"
        val body = when (state.phase) {
            Phase.WORK -> "第 ${state.roundCount + 1}/${state.longEvery} 个工作中"
            Phase.SHORT -> "已完成 ${state.roundCount}/${state.longEvery} · 短休"
            Phase.LONG -> "已完成 ${state.longEvery}/${state.longEvery} · 长休"
        }
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_pomodoro_notif)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun postCompletionNotification(p: Phase) {
        val title = when (p) {
            Phase.WORK -> "工作完成 · 休息一下吧"
            Phase.SHORT -> "短休结束 · 回到工作"
            Phase.LONG -> "长休结束 · 回到工作"
        }
        val body = when (p) {
            Phase.WORK -> "下一个进入${if (state.roundCount >= state.longEvery) "长休" else "短休"}"
            else -> "下一个进入工作"
        }
        val n = NotificationCompat.Builder(this, CHANNEL_COMPLETE)
            .setSmallIcon(R.drawable.ic_pomodoro_notif)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppPendingIntent())
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .build()
        getSystemService(NotificationManager::class.java)?.notify(NOTIF_COMPLETE, n)
    }

    private fun updateNotification() {
        // 重新 build 一次再 notify，foreground service 的 id 不变、in-place 替换
        getSystemService(NotificationManager::class.java)?.notify(NOTIF_PROGRESS, buildProgressNotification())
    }

    // ---- 铃声 + 振动（屏幕内也响） ----

    private fun playAlarm() {
        try {
            releaseRingtone()
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: return
            val r = RingtoneManager.getRingtone(this, uri) ?: return
            if (Build.VERSION.SDK_INT >= 28) r.isLooping = false
            r.play()
            ringtone = r
        } catch (_: Exception) { }
    }

    private fun releaseRingtone() {
        try { ringtone?.stop() } catch (_: Exception) { }
        ringtone = null
    }

    private fun vibrate() {
        try {
            val v = vibrator ?: return
            if (!v.hasVibrator()) return
            val pattern = longArrayOf(0, 600, 200, 600, 200, 600)
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION") v.vibrate(pattern, -1)
            }
        } catch (_: Exception) { }
    }

    private fun stopAll() {
        cancelTick()
        releaseRingtone()
        try { if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true) } catch (_: Exception) { }
    }

    // ---- 订阅 ----

    fun addListener(l: (State) -> Unit) {
        listeners.add(l)
        l(state)
    }
    fun removeListener(l: (State) -> Unit) { listeners.remove(l) }
    fun snapshot(): State = state
    fun startFromActivity() = startService(Intent(this, PomodoroService::class.java).setAction(ACTION_START))
    fun pauseFromActivity() = startService(Intent(this, PomodoroService::class.java).setAction(ACTION_PAUSE))
    fun resumeFromActivity() = startService(Intent(this, PomodoroService::class.java).setAction(ACTION_RESUME))
    fun resetFromActivity() = startService(Intent(this, PomodoroService::class.java).setAction(ACTION_RESET))
    fun skipFromActivity() = startService(Intent(this, PomodoroService::class.java).setAction(ACTION_SKIP))
    fun stopFromActivity() = startService(Intent(this, PomodoroService::class.java).setAction(ACTION_STOP))
    fun configureFromActivity(workSec: Int, shortSec: Int, longSec: Int, longEvery: Int) {
        startService(Intent(this, PomodoroService::class.java).setAction(ACTION_START)
            .putExtra(EXTRA_WORK_SEC, workSec)
            .putExtra(EXTRA_SHORT_SEC, shortSec)
            .putExtra(EXTRA_LONG_SEC, longSec)
            .putExtra(EXTRA_LONG_EVERY, longEvery))
    }

    private fun notifyState() {
        listeners.forEach { runCatching { it(state) } }
    }

    // ---- 持久化（仅今日统计） ----

    private val prefs by lazy { getSharedPreferences("pomodoro", Context.MODE_PRIVATE) }

    private fun todayKey(suffix: String): String {
        val cal = java.util.Calendar.getInstance()
        return "today_${cal.get(java.util.Calendar.YEAR)}_${cal.get(java.util.Calendar.DAY_OF_YEAR)}_$suffix"
    }

    private fun persistToday() {
        prefs.edit().putInt(todayKey("done"), state.todayDone).putInt(todayKey("min"), state.todayMinutes).apply()
    }

    /** 跨日：今日键不存在视为换日，统计归零；存在则取回。 */
    private fun rolloverIfNeeded() {
        val k = todayKey("done")
        if (!prefs.contains(k)) { state.todayDone = 0; state.todayMinutes = 0 }
        else { state.todayDone = prefs.getInt(todayKey("done"), 0); state.todayMinutes = prefs.getInt(todayKey("min"), 0) }
    }

    // ---- 工具 ----

    private fun phaseLabel(p: Phase) = when (p) {
        Phase.WORK -> "工作"
        Phase.SHORT -> "短休"
        Phase.LONG -> "长休"
    }

    private fun fmt(sec: Int): String {
        val s = sec.coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    companion object {
        const val ACTION_START = "com.lbzz.servicemanager.pomodoro.START"
        const val ACTION_PAUSE = "com.lbzz.servicemanager.pomodoro.PAUSE"
        const val ACTION_RESUME = "com.lbzz.servicemanager.pomodoro.RESUME"
        const val ACTION_RESET = "com.lbzz.servicemanager.pomodoro.RESET"
        const val ACTION_SKIP = "com.lbzz.servicemanager.pomodoro.SKIP"
        const val ACTION_STOP = "com.lbzz.servicemanager.pomodoro.STOP"
        const val EXTRA_WORK_SEC = "workSec"
        const val EXTRA_SHORT_SEC = "shortSec"
        const val EXTRA_LONG_SEC = "longSec"
        const val EXTRA_LONG_EVERY = "longEvery"
        const val CHANNEL_PROGRESS = "pomodoro_progress"
        const val CHANNEL_COMPLETE = "pomodoro_complete"
        const val NOTIF_PROGRESS = 11
        const val NOTIF_COMPLETE = 12
    }
}
