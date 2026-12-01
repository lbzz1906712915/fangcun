package com.lbzz.servicemanager.ui.feature.chat

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 输入框麦克风：sherpa-onnx 全离线识别，边说边出字，松手再整句校准。
 *
 * 两遍（2026-12-01 用户定）：
 * 1. 流式 zipformer2 边录边出字——首字 0.2~0.5 秒，用户马上看到「它在听」；
 * 2. 松手后用 SenseVoice 把整段重跑一遍——它看得见整句上下文，能按句意断句、出标点、
 *    纠正流式阶段同音字猜错的词。第二遍比第一遍准，所以最终文本以第二遍为准。
 *
 * 模型不在 APK 里，存在 App 私有目录（见 [AsrModels]）；装了哪个用哪个：
 * 只有流式模型＝逐字出字+空格断句；两个都装＝出字+标点+校准。
 */
internal object VoiceInput {
    /** 一段最长 60 秒：输入框的语音条没那么长，再长基本是误触。 */
    const val MAX_MS = 60_000
    private const val SAMPLE_RATE = 16_000

    /** 一次送来校准的音频至少 1.5 秒：太短的碎片模型只能瞎猜，攒够再送。 */
    private const val MIN_SENTENCE_SAMPLES = 24_000L

    /** 清单里的模型 id。 */
    const val STREAM_ID = "stream-zh"
    const val POLISH_ID = "sensevoice"

    /** 一条录音会话的句柄：读秒与停止信号都由这里带出去。 */
    class Mic(val record: AudioRecord) {
        @Volatile
        var elapsedMs: Int = 0

        /** 由外部置位：界面点结束/离开页面时停，录音循环下一圈就收尾。 */
        @Volatile
        var stopped = false
    }

    /** 能不能录：流式模型必须在（没它连字都出不来）。 */
    fun available(context: Context): Boolean = AsrModels.installed(context, STREAM_ID)

    /** 整句校准装没装：装了终稿会带标点、并按句意纠正。 */
    fun polishAvailable(context: Context): Boolean = AsrModels.installed(context, POLISH_ID)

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
     * 热词表：一行一个词，可带权重（`方寸 :3.5`）。空/没配＝不做偏置。
     *
     * 只有 `modified_beam_search` 才支持热词，greedy 不支持；所以这里一起把解码方法定了：
     * 配了热词就用 beam（首字晚几十毫秒、准一些），没配就用 greedy（最快）。
     */
    private fun hotwords(context: Context): String = runCatching {
        context.assets.open("asr/hotwords.txt")
            .bufferedReader().use { it.readText() }
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .joinToString("\n")
    }.getOrDefault("")

    private fun path(context: Context, rel: String): String = File(AsrModels.root(context), rel).absolutePath

    /**
     * 识别器常驻：160MB 模型每次按麦克风都重新加载要一两秒。
     * 进程内只建一次，用完不释放（它就是这块内存的主要用途）。
     */
    private var streamer: OnlineRecognizer? = null
    private var streamerKey: String? = null

    private fun streamRecognizer(context: Context): OnlineRecognizer {
        val hot = hotwords(context)
        streamer?.let { if (streamerKey == "$hot|$SAMPLE_RATE") return it }
        streamer?.let { runCatching { it.release() } }
        val dir = "$STREAM_ID/"
        val config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = path(context, "${dir}encoder.int8.onnx"),
                    decoder = path(context, "${dir}decoder.onnx"),
                    joiner = path(context, "${dir}joiner.int8.onnx"),
                ),
                tokens = path(context, "${dir}tokens.txt"),
                numThreads = 2,
                // 必须是 zipformer2：本模型元数据里是 query_head_dims/value_head_dims，
                // 写成 "zipformer" 会去读 attention_dims，读不到 sherpa 内部直接 _Exit(-1)，
                // 表现为「开 App 几秒后无声闪退」、没有 Java 崩溃栈（2026-12-01 实测）。
                modelType = "zipformer2",
            ),
            // 断句：静音 1.2 秒以上就算一句说完，回头字重算；短停顿（1.0 秒）也断开。
            // 第三个数是「本句至少多长才允许断」——这是抑制碎段的关键：
            // 不设它的话，一口气说完的话会被 0.6 秒的气口切成两三个字的碎片，
            // 碎片单独送去校准只能瞎猜（2026-12-02 实测：「校准」被猜成「嗯，做。」）。
            endpointConfig = EndpointConfig(
                rule1 = EndpointRule(false, 1.2f, 2.0f),
                rule2 = EndpointRule(true, 1.0f, 2.0f),
                rule3 = EndpointRule(false, 0.0f, 20.0f),
            ),
            enableEndpoint = true,
            decodingMethod = if (hot.isBlank()) "greedy_search" else "modified_beam_search",
            maxActivePaths = 4,
            hotwordsScore = 2.0f,
        )
        val rec = OnlineRecognizer(assetManager = null, config = config)
        streamer = rec
        streamerKey = "$hot|$SAMPLE_RATE"
        return rec
    }

    /**
     * 整句模型常驻：SenseVoice 237MB，按一次建一次要一两秒，且松手就要用。
     * 它只在终稿用一次，所以进页面预热时不建——真正装过、且用户开录过才加载。
     */
    private var polisher: OfflineRecognizer? = null
    private val polishLock = Any()

    /** 同一台识别器不能并发解码：多句同时断句时排队，一句一句来。 */
    private val polishMutex = Mutex()

    private fun polishRecognizer(context: Context): OfflineRecognizer {
        synchronized(polishLock) {
            polisher?.let { return it }
            val dir = "$POLISH_ID/"
            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = path(context, "${dir}model.int8.onnx"),
                        // 中文为主：明确指定语言比让它自己猜快一点，也少一次误判
                        language = "zh",
                        useInverseTextNormalization = true,
                    ),
                    tokens = path(context, "${dir}tokens.txt"),
                    numThreads = 2,
                    // modelType 留空：SenseVoice 是靠 senseVoice.model 非空认出来的，
                    // 填任何值都会走 model_type 分支并打一行 "Invalid model_type"。
                    modelType = "",
                ),
            )
            val rec = OfflineRecognizer(assetManager = null, config = config)
            polisher = rec
            return rec
        }
    }

    /**
     * 拼句：句与句之间补一个空格，空串不补、已有空白不重复补。
     * 只有流式模型时用它把断句露出来；有校准模型时终稿自带标点，用不上。
     */
    private fun joinSentences(before: String, after: String): String = when {
        after.isBlank() -> before
        before.isBlank() -> after
        before.last().isWhitespace() -> before + after
        else -> "$before $after"
    }

    /**
     * 预热：进聊天页就在后台把流式模型读进内存。不然第一次点麦克风要干等一两秒，
     * 用户会以为按钮没反应。
     */
    suspend fun warmUp(context: Context) = withContext(Dispatchers.IO) {
        if (!available(context)) return@withContext
        runCatching { streamRecognizer(context) }
        Unit
    }

    /**
     * 边录边识别：[onPartial] 每出一版文字就回调一次（全量文本，不是增量）。
     *
     * 主流两遍做法（2026-12-01 用户定，对齐 Whisper-Streaming / 各家输入法）：
     * - 一边说，流式模型一边出字，撑住「它在听」的手感；
     * - 一停顿断句（约 1 秒），立刻把这一句的录音交给 SenseVoice 重跑，
     *   校准完的那句就是定稿，后面继续说的话不再动它；
     * - 松手时只剩最后没说完的半句要校准，所以最终文本基本在说完时就已是准的。
     *
     * 只重跑「刚断的这一句」，不整段回改：句子边界一旦定了就不再翻案，
     * 屏幕上的字也就不会整段重排（这正是成熟输入法的表现）。
     *
     * 收尾必须在 finally：协程被取消（离开页面）时也要 stop + release，
     * 否则麦克风被这条 AudioRecord 一直占着，下次录就是「被占用」。
     */
    suspend fun listen(
        context: Context,
        mic: Mic,
        onPartial: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val rec = streamRecognizer(context)
        val stream = rec.createStream(hotwords(context))
        val canPolish = polishAvailable(context)

        val buf = ShortArray(SAMPLE_RATE / 10)
        var total = 0L

        // 一句一格：raw = 流式原样，final = 校准后的定稿（回来了就覆盖）。
        // 显示时从 0 起往后拼，遇到还没到的就停——保证上屏顺序永远是说话顺序。
        val raw = ConcurrentHashMap<Int, String>()
        val fixed = ConcurrentHashMap<Int, String>()
        val jobs = mutableListOf<Job>()
        var index = 0

        // 攒着的句子：断句了但太短就先不送校准。
        // 碎片单独送礼只能瞎猜（2026-12-02 实测把「校准」猜成「嗯，做。」），
        // 攒够了一起送，模型才看得到上下文。
        var pendingText = ""
        var pendingChunks = ArrayList<ShortArray>(32)
        var pendingSamples = 0L

        // 当前这句还没断开的音频，断句时并进 pending
        var sentence = ArrayList<ShortArray>(32)

        // 整段录音全留一份：松手后要拿它整体重跑一遍，
        // 逐句校准只是过程中的快照，最终稿必须看得到全局上下文才准（2026-12-02 用户定）。
        val whole = ArrayList<ShortArray>(256)

        /**
         * 拼出一版显示文本：[live] 是当前还没断开的半句。
         * 已校准的句子自带标点，直接接；尚未校准的用流式原文，句间补空格；
         * 攒着没送校准的那段也算在内，否则断句瞬间屏幕上会少一截。
         */
        fun snapshot(live: String): String {
            var out = ""
            var i = 0
            while (true) {
                val fixedText = fixed[i]
                val rawText = raw[i]
                if (fixedText == null && rawText == null) break
                out = when {
                    // 中途的定稿是不带标点的（标点留到松手统一定），句间得补个空格
                    fixedText != null -> joinSentences(out, fixedText)
                    else -> joinSentences(out, rawText!!)
                }
                i++
            }
            if (pendingText.isNotBlank()) out = joinSentences(out, pendingText)
            return if (live.isBlank()) out else joinSentences(out, live.trim())
        }

        /**
         * 断句：把这一段攒起来，够长才送去校准。
         * [force] 为真时（松手）不管多短都送——没有下一段可等了。
         */
        fun closeSentence(streamedText: String, force: Boolean) {
            val text = streamedText.trim()
            if (text.isNotBlank()) pendingText = joinSentences(pendingText, text)
            pendingChunks.addAll(sentence)
            pendingSamples += sentence.sumOf { it.size.toLong() }
            sentence = ArrayList(32)
            if (pendingText.isBlank()) {
                pendingChunks = ArrayList(32)
                pendingSamples = 0
                return
            }
            // 不足 1.5 秒（24000 采样）先攒着，等下一段凑够再一起校准
            if (!force && pendingSamples < MIN_SENTENCE_SAMPLES) return

            val at = index
            val chunks = pendingChunks
            val text0 = pendingText
            raw[at] = text0
            pendingText = ""
            pendingChunks = ArrayList(32)
            pendingSamples = 0
            if (canPolish) {
                val pcm = flatten(chunks)
                val draft = text0
                jobs += launch {
                    val polished = runCatching { polishPcm(context, pcm) }.getOrDefault("")
                    // 中途只做「词语微调」：改得面目全非的一律不要。
                    // 半句没有完整上下文时模型会整句重编（2026-12-02 实测把一句换成另一句），
                    // 那样屏幕上突然跳出一句莫名其妙的话，比留着草稿更糟。
                    if (polished.isNotBlank() && similar(draft, polished)) {
                        // 标点也留到松手再定：中途按半句猜出来的标点基本都是错的
                        val trimmed = stripPunctuation(tidy(polished))
                        if (trimmed.isNotBlank()) fixed[at] = trimmed
                    }
                }
            }
            index++
        }

        runCatching { mic.record.startRecording() }
        try {
            // SentenceVoice 239MB 读一次要一两秒：开录就在后台预备，别等第一句断句了才开始加载
            if (canPolish) {
                launch(Dispatchers.IO) { runCatching { polishRecognizer(context) } }
            }
            while (isActive && !mic.stopped && mic.elapsedMs < MAX_MS) {
                val read = mic.record.read(buf, 0, buf.size)
                if (read <= 0) continue
                total += read
                mic.elapsedMs = (total * 1000 / SAMPLE_RATE).toInt()
                val chunk = buf.copyOf(read)
                sentence.add(chunk)
                whole.add(chunk)
                val samples = FloatArray(read) { chunk[it] / 32768f }
                stream.acceptWaveform(samples, SAMPLE_RATE)
                while (rec.isReady(stream)) rec.decode(stream)
                val text = rec.getResult(stream).text
                withContext(Dispatchers.Main) { onPartial(snapshot(text)) }
                if (rec.isEndpoint(stream)) {
                    closeSentence(text, force = false)
                    rec.reset(stream)
                }
            }
            stream.inputFinished()
            while (rec.isReady(stream)) rec.decode(stream)
            // 松手：剩下的半句（含攒着没送的那几段）一并校准，这是唯一要等结果的地方
            closeSentence(rec.getResult(stream).text, force = true)

            jobs.joinAll()

            var out = ""
            for (i in 0 until index) {
                val fixedText = fixed[i]
                out = when {
                    fixedText != null -> joinSentences(out, fixedText)
                    else -> joinSentences(out, raw[i].orEmpty())
                }
            }
            val perSentence = out.trim()

            // 终稿：整段录音一次性重跑。
            // 逐句校准时每句只看得见自己那几秒，断句、标点都是局部的；
            // 整段重跑看得到前后文，标点和断句才对，这也是成熟输入法收尾必做的一步。
            val wholePcm = flatten(whole)
            val fullText = if (canPolish && wholePcm.isNotEmpty()) {
                withContext(Dispatchers.Main) { onPartial(perSentence) }
                val polished = runCatching { tidy(polishPcm(context, wholePcm)) }.getOrDefault("")
                // 整段结果是最终稿，但模型偶尔严重漏识（日志里出现过只回一个「。」）。
                // 保底：字数不到逐句版六成的，视为失败，退回逐句版。
                val a = polished.count { it.isLetterOrDigit() }
                val b = perSentence.count { it.isLetterOrDigit() }
                if (b > 0 && a * 10 < b * 6) {
                    android.util.Log.i("FcAsr", "整段疑似漏识，退回逐句：$polished")
                    ""
                } else {
                    polished
                }
            } else {
                ""
            }
            val finalText = fullText.ifBlank { perSentence }
            // 排查用：逐句版与整段版各记一行，对不上就知道是局部还是全局的问题
            android.util.Log.i(
                "FcAsr",
                "句数=$index | 整段=$finalText | 逐句=$perSentence | 明细=" +
                    (0 until index).joinToString("; ") { i ->
                        "「${raw[i].orEmpty()}」→「${fixed[i] ?: "未校准"}」"
                    },
            )
            withContext(Dispatchers.Main) { onPartial(finalText) }
            finalText
        } finally {
            runCatching { mic.record.stop() }
            runCatching { mic.record.release() }
            // 识别器常驻，只释放这一轮的流
            runCatching { stream.release() }
        }
    }

    /** 把一句的 ShortArray 片段摊平成模型要的 FloatArray（-1..1）。 */
    private fun flatten(chunks: List<ShortArray>): FloatArray {
        var n = 0
        for (c in chunks) n += c.size
        val pcm = FloatArray(n)
        var at = 0
        for (chunk in chunks) {
            for (v in chunk) pcm[at++] = v / 32768f
        }
        return pcm
    }

    /**
     * 中途校准的采纳标准：两版得**基本是同一句话**，才认为这是「词语修正」。
     *
     * 为什么加这道闸：一句只说了一半时，SenseVoice 没有完整上下文，
     * 会把整句重编成另一句话（2026-12-02 实测「校准」→「嗯，做。」）。
     * 那不是纠错，是重写——屏幕上突然换一句，比留着草稿糟得多。
     *
     * 判据：字符重合率 ≥ 0.6。字序不管（同音替换、词序微调都算同一句），
     * 只认「大体还是那些字」。长度差太多也直接否掉。
     */
    private fun similar(a: String, b: String): Boolean {
        val x = a.filter { it.isLetterOrDigit() }
        val y = b.filter { it.isLetterOrDigit() }
        if (x.isEmpty() || y.isEmpty()) return false
        val short = if (x.length <= y.length) x else y
        val long = if (x.length <= y.length) y else x
        if (short.length * 2 < long.length) return false
        // 按字符频次算交集：不要求字序一致，只要求「用的字大体相同」
        val pool = HashMap<Char, Int>()
        for (c in long) pool[c] = (pool[c] ?: 0) + 1
        var hit = 0
        for (c in short) {
            val n = pool[c] ?: continue
            if (n > 0) {
                hit++
                pool[c] = n - 1
            }
        }
        return hit.toDouble() / long.length >= 0.6
    }

    /** 去掉句中句末标点：中途不上标点，留到松手整段重跑时再由模型统一加。 */
    private fun stripPunctuation(text: String): String =
        text.filterNot { "。．.，,？?！!；;：:、…—～~".indexOf(it) >= 0 }.trim()

    /**
     * 收尾标点清理：模型在句末偶尔会连吐多个标点，日志里见过两种：
     * 「…语音图表，。」（逗号加句号）、「…吗？。」（问号加句号）。
     * 都不是拼接出来的，是它自己一次输出（2026-12-01/02 实机日志对过原文）。
     *
     * 规则：句末连续的一串标点整体收成一个——
     * 有问号留问号、有叹号留叹号，都没有才留句号。
     * 句中的「，」「、」一律不动。
     */
    private fun tidy(text: String): String {
        val t = text.trim()
        if (t.isEmpty()) return ""
        // 整句一个文字都没有：模型在噪声段瞎吐的标点（日志里出现过只回一个「。」），判空
        if (t.none { it.isLetterOrDigit() }) return ""
        if (t.length < 2) return t
        // 句末可能出现的全部标点（含逗号：模型会吐「，。」这种）
        val tailMarks = "。．.？?！!；;，,、…—～~：:"
        var cut = t.length
        while (cut > 0 && tailMarks.indexOf(t[cut - 1]) >= 0) cut--
        // 句末只有一个标点：原样，不用管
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
     * 校准一句：把这一句的 PCM 喂给 SenseVoice，返回带标点的定稿。
     *
     * 句间是串行的（识别器只有一个实例），调用方在后台 Job 里 await，
     * 不会阻塞录音主循环——录音线程只管灌音频，校准在旁边追。
     */
    private suspend fun polishPcm(context: Context, pcm: FloatArray): String {
        if (pcm.isEmpty()) return ""
        val rec = polishRecognizer(context)
        val stream = rec.createStream()
        return try {
            polishMutex.withLock {
                stream.acceptWaveform(pcm, SAMPLE_RATE)
                rec.decode(stream)
                rec.getResult(stream).text.trim()
            }
        } finally {
            runCatching { stream.release() }
        }
    }

    /** 模型被删/换掉时把常驻实例放掉，下次按新文件重建。 */
    fun releaseRecognizers() {
        synchronized(polishLock) {
            runCatching { streamer?.release() }
            runCatching { polisher?.release() }
            streamer = null
            streamerKey = null
            polisher = null
        }
    }
}
