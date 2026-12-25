package com.lbzz.servicemanager.ui.feature.chat

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * 输入框麦克风：只录音，识别等云端模型接入后再接上（2026-12-25 用户定）。
 *
 * 电脑上的离线识别与热词已整套下线，这里只留录音与点阵声波：[Mic.level] 照说话音量起伏，
 * 松手后如实提示「识别还没接入」，不静默失败。
 *
 * 只在录音期间持有「短暂可压低」的音频焦点（[listen] 开头申请、录完立刻归还）：
 * 别的播放被压低音量但不停、不跳进度；松手就恢复原声（2026-12-09 用户定）。
 */
internal object VoiceInput {
    /** 一段最长 60 秒：输入框的语音条没那么长，再长基本是误触。 */
    const val MAX_MS = 60_000
    private const val SAMPLE_RATE = 16_000

    /** 一条录音会话的句柄：读秒与停止信号都由这里带出去。 */
    class Mic(val record: AudioRecord) {
        @Volatile
        var elapsedMs: Int = 0

        /**
         * 当前音量 0~1：界面上的点阵波形照这个数起伏，看得见「声音正被吃进去」。
         *
         * 取的是这一小段 PCM 的均方根，再按说话音量常见的区间压一下——
         * 直接线性显示时正常说话只有两三成高，点会永远趴在中间一行。
         */
        @Volatile
        var level: Float = 0f

        /** 由外部置位：界面点结束/离开页面时停，录音循环下一圈就收尾。 */
        @Volatile
        var stopped = false

        /**
         * 上滑取消（2026-12-02 用户报「取消后第二次必被取消」）：
         * 取消后界面不能继续占着「在听」一秒多，否则用户紧接着的第二次按压会被并进这一轮。
         */
        @Volatile
        var discard = false
    }

    /** 录音不需要本机模型，始终可录。 */
    @Suppress("UNUSED_PARAMETER")
    fun available(context: Context): Boolean = true

    fun open(): Mic? {
        val min = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (min <= 0) return null
        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                min * 4,
            )
        }.getOrNull() ?: return null
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            return null
        }
        return Mic(record)
    }

    /**
     * 录一段音，[onProblem] 说出这一轮为什么没出字。
     *
     * 收尾必须在 finally：协程被取消（离开页面）时也要 stop + release，
     * 否则麦克风被这条 AudioRecord 一直占着，下次录就是「被占用」。
     */
    suspend fun listen(
        context: Context,
        mic: Mic,
        onProblem: (String) -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        val buf = ShortArray(SAMPLE_RATE / 10)
        var total = 0L

        // 录音期间把别人的播放压下去（2026-12-03 用户定：不停止、不改变进度，只是压低音量）。
        // 走的是系统音频焦点里最轻的一档「短暂可压低」：音乐/视频/播客收到后自己把音量降到两三成，
        // 抬手放回焦点，它们照原进度、原状态自己恢复，不会被暂停，也不会从头上重播。
        // 只对遵守焦点的播放器有效（主流音乐、视频 App 都遵守）；外放扬声器漏进麦克风的声音
        // 也因此小了很多，本来就该这样——说话时别让背景把人声盖住。
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var focus = audio?.let {
            runCatching {
                it.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }.getOrDefault(false)
        } ?: false

        // 只压住「还在录音」这一段，抬手立刻还焦点（2026-12-09 用户定）。finally 里再还一次，
        // 覆盖开录失败、取消、异常这些出口。
        fun releaseFocus() {
            if (!focus) return
            focus = false
            runCatching { audio?.abandonAudioFocus(null) }
        }

        // 开录失败（被别的应用占着 / 设备没准备好）必须说出来：这时 read 会一直返错，
        // 循环空转到松手，界面上就是「按了没反应」。
        val started = runCatching { mic.record.startRecording() }.isSuccess &&
            mic.record.recordingState == AudioRecord.RECORDSTATE_RECORDING
        if (!started) withContext(Dispatchers.Main) { onProblem("麦克风没打开，可能被别的应用占着") }
        try {
            if (started) {
                var badReads = 0
                while (isActive && !mic.stopped && mic.elapsedMs < MAX_MS) {
                    val read = mic.record.read(buf, 0, buf.size)
                    if (read < 0) {
                        badReads++
                        if (badReads >= 3) {
                            android.util.Log.w("VoiceInput", "录音读失败：$read")
                            withContext(Dispatchers.Main) { onProblem("录音中断了，再说一次") }
                            break
                        }
                        continue
                    }
                    if (read == 0) continue
                    badReads = 0
                    total += read
                    mic.elapsedMs = (total * 1000 / SAMPLE_RATE).toInt()
                    mic.level = amplitude(buf, read)
                }
            }
            // 麦克风已经停了，声音不用再让路（2026-12-09 用户定）
            releaseFocus()
            // 上滑取消：这一轮作废，不提示
            if (mic.discard) return@withContext
            if (started) withContext(Dispatchers.Main) { onProblem("语音识别还没接入云端模型") }
        } finally {
            runCatching { mic.record.stop() }
            runCatching { mic.record.release() }
            // 兜底：异常、取消、开录失败这些没走到上面的出口，也把焦点还回去
            releaseFocus()
        }
    }

    /**
     * 一段采样的音量：均方根（RMS）压到 0~1，给界面声波用。
     *
     * 直接线性用不出效果——正常说话 RMS 只有两三千（满量程 32768），
     * 点阵永远趴在底部。所以按「说话声常见的 500~8000」这一段做对数压缩：
     * 轻声也看得出起伏，喊一声就顶到满格。
     */
    private fun amplitude(buf: ShortArray, size: Int): Float {
        var sum = 0.0
        for (i in 0 until size) {
            val v = buf[i] / 32768.0
            sum += v * v
        }
        val rms = kotlin.math.sqrt(sum / size)
        if (rms <= 1e-5) return 0f
        // 20*log10(rms)：-46dB（≈0.005）当 0，-6dB（≈0.5）当 1
        val db = 20f * kotlin.math.log10(rms).toFloat()
        return ((db + 46f) / 40f).coerceIn(0f, 1f)
    }
}
