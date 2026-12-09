package com.lbzz.servicemanager.ui.feature.chat

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 输入框麦克风：录音全在本机，识别全在电脑（2026-12-02 用户定）。
 *
 * 手机上跑 sherpa 只能挑两百兆的小模型，英语和专有名词都明显更差，还得单独再下一个
 * 标点模型；电脑上的离线模型（Fun-ASR / GLM-ASR，设置里挑一档）中英都更准、一句不到一秒，
 * 标点断句自带，静音也不瞎编。
 * 所以这里只做两件事：录一段 16k 单声道 PCM（[Mic.level] 给点阵波形），松手后整段上传给守护转写。
 *
 * 代价是得连着守护，和聊天本身的要求一致；断网时如实提示连不上，不静默失败。
 *
 * 只在录音期间持有「短暂可压低」的音频焦点（[listen] 开头申请、录完立刻归还）：
 * 别的播放被压低音量但不停、不跳进度；松手就恢复原声，上传转写那几秒不再压低（2026-12-09 用户定）。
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
         * 取消不该再上传转写——那一次网络会让界面继续占着「在听」一秒多，
         * 用户紧接着的第二次按压就被并进这一轮，最后一起被判成取消。
         */
        @Volatile
        var discard = false
    }

    /** 录音不需要本机模型，始终可录；连不上守护会在识别那一步如实报错。 */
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
     * 录音并识别：[onResult] 只在出终稿时回调一次。
     *
     * 录音循环只攒 PCM 与更新 [Mic.level]；停下后整段推给守护，拿到多少就是多少，
     * 调用方决定要不要发。
     *
     * 收尾必须在 finally：协程被取消（离开页面）时也要 stop + release，
     * 否则麦克风被这条 AudioRecord 一直占着，下次录就是「被占用」。
     */
    suspend fun listen(
        context: Context,
        mic: Mic,
        onProblem: (String) -> Unit = {},
        onResult: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val buf = ShortArray(SAMPLE_RATE / 10)
        val chunks = ArrayList<ShortArray>(256)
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

        // 只压住「还在录音」这一段，抬手立刻还焦点：上传与转写那几秒不该继续压低别人
        // （2026-12-09 用户定）。finally 里再还一次，覆盖开录失败、取消、异常这些出口。
        fun releaseFocus() {
            if (!focus) return
            focus = false
            runCatching { audio?.abandonAudioFocus(null) }
        }

        // 开录失败（被别的应用占着 / 设备没准备好）必须说出来：这时 read 会一直返错，
        // 循环空转到松手，最后只得到一句空文本，界面上就是「按了没反应」。
        val started = runCatching { mic.record.startRecording() }.isSuccess &&
            mic.record.recordingState == AudioRecord.RECORDSTATE_RECORDING
        if (!started) withContext(Dispatchers.Main) { onProblem("麦克风没打开，可能被别的应用占着") }
        try {
            if (started) {
                // 电脑第一次用要加载模型：开录就在后台预热，松手时已经准备好了
                GuardApi.warmDictation()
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
                    chunks.add(buf.copyOf(read))
                }
            }
            val pcm = pcmBytes(chunks)
            // 麦克风已经停了，声音不用再让路（2026-12-09 用户定）
            releaseFocus()
            // 上滑取消：整段丢掉，连上传都不做（用户已经反悔，没必要再花一秒转写）
            if (mic.discard) return@withContext ""
            // 不足 0.1 秒基本是误触，传上去也只会得到空文本
            val text = if (pcm.size < SAMPLE_RATE / 10) "" else try {
                trimTailPeriod(tidy(normalizeMarks(GuardApi.dictate(pcm).trim())))
            } catch (t: Throwable) {
                android.util.Log.w("VoiceInput", "识别失败：${t.message}", t)
                withContext(Dispatchers.Main) { onProblem(explain(t)) }
                ""
            }
            android.util.Log.i("VoiceInput", "识别结束 pcm=${pcm.size} 字数=${text.length}")
            if (text.isNotBlank()) withContext(Dispatchers.Main) { onResult(text) }
            text
        } finally {
            runCatching { mic.record.stop() }
            runCatching { mic.record.release() }
            // 兜底：异常、取消、开录失败这些没走到上面的出口，也把焦点还回去
            releaseFocus()
        }
    }

    /** 把错误翻成人话：网络类问题占多数，别把 Java 的英文异常直接甩到界面上。 */
    private fun explain(t: Throwable): String = when (t) {
        is java.net.SocketTimeoutException -> "转写超时了，再说一次"
        is java.net.ConnectException -> "连不上电脑，检查手机和守护是否在同一网络"
        else -> t.message?.takeIf { it.isNotBlank() } ?: "语音转写失败"
    }

    /**
     * 一段采样的音量：均方根（RMS）压到 0~1，给界面声波用。
     *
     * 直接线性用不出效果——正常说话 RMS 只有两三千（满量程 32768），
     * 点阵永远趴在底部。所以按「说话声常见的 500~8000」这一段做对数压缩：
     * 轻声也看得出起伏，喊一声就顶到满格。
     */
    private fun amplitude(buf: ShortArray, size: Int): Float {
        if (size <= 0) return 0f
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

    /** 把整段录音的 ShortArray 片段摊平成小端 PCM16（守护侧的 WAV 正文）。 */
    private fun pcmBytes(chunks: List<ShortArray>): ByteArray {
        var n = 0
        for (c in chunks) n += c.size
        val out = ByteArray(n * 2)
        var at = 0
        for (chunk in chunks) {
            for (v in chunk) {
                val s = v.toInt()
                out[at++] = (s and 0xFF).toByte()
                out[at++] = ((s shr 8) and 0xFF).toByte()
            }
        }
        return out
    }

    /**
     * whisper 对中文也常吐半角「,」「?」「!」：句子里有汉字就换回全角，
     * 免得一段中文里夹着英文标点。纯英文句子原样不动。
     */
    private fun normalizeMarks(text: String): String {
        if (text.none { it.code in 0x4E00..0x9FFF }) return text
        return buildString(text.length) {
            for (c in text) append(
                when (c) {
                    ',' -> '，'
                    '?' -> '？'
                    '!' -> '！'
                    ';' -> '；'
                    ':' -> '：'
                    else -> c
                }
            )
        }
    }

    /**
     * 收尾标点清理：whisper 在句末偶尔会连吐多个标点，日志里见过两种：
     * 「…语音图表，。」（逗号加句号）、「…吗？。」（问号加句号）。
     *
     * 规则：句末连续的一串标点整体收成一个——
     * 有问号留问号、有叹号留叹号，都没有才留句号。
     * 句中的「，」「、」一律不动。
     */
    private fun tidy(text: String): String {
        val t = text.trim()
        if (t.isEmpty()) return ""
        // 整句一个文字都没有：模型在噪声段瞎吐的标点，判空
        if (t.none { it.isLetterOrDigit() }) return ""
        if (t.length < 2) return t
        val tailMarks = "。．.？?！!；;，,、…—～~：:"
        var cut = t.length
        while (cut > 0 && tailMarks.indexOf(t[cut - 1]) >= 0) cut--
        if (t.length - cut <= 1) return t
        val tail = t.substring(cut)
        // 省略号、破折号、波浪号是「有意为之」的收尾，不合并、不替换
        if (tail.all { it == '…' || it == '—' || it == '～' || it == '~' }) return t
        val keep = tail.firstOrNull { it == '？' || it == '?' }
            ?: tail.firstOrNull { it == '！' || it == '!' }
            ?: '。'
        return t.substring(0, cut) + keep
    }

    /**
     * 句末句号不要（2026-12-02 用户定）：句中的「，」「、」「？」都不动，只把结尾那一个句号摘掉。
     *
     * 问号、叹号、省略号是说话人有意带的语气，保留；只处理「。」和半角「.」
     * （英文缩写除外——结尾是字母加句点的极少出现在中文输入里，不去猜）。
     */
    private fun trimTailPeriod(text: String): String {
        var t = text.trimEnd()
        while (t.isNotEmpty() && "。．，,".indexOf(t.last()) >= 0) t = t.dropLast(1).trimEnd()
        return t
    }
}
