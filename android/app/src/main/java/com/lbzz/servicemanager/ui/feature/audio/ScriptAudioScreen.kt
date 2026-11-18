package com.lbzz.servicemanager.ui.feature.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomMenu
import com.lbzz.guard.components.FathomMenuAlign
import com.lbzz.guard.components.FathomMenuItem
import com.lbzz.guard.components.LoadingBlock
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.SubPageHint
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 脚本音频页（原 page_script_audio / MainActivity 的 sa* 系列），整页换 Compose。
 *
 * 口径照旧（2026-11 用户定）：
 * - 总体基调与音色只在顶部这张卡里设，整篇一个声音；句子级只调语气指令与语速。
 * - 每句一条音频；点正文=从这句往后连续播，再点正在播的这句=停；未合成的句子点了就直接合成。
 * - 批量任务进度只认守护回包（job.running 时每 3 秒再拉一次），不自己数。
 * - 文案/音频一改时间轴就停播放器，回包即最新整包状态，直接重画。
 *
 * 播放实现照任务口径用 MediaPlayer（旧页是单 ExoPlayer 播放列表）；离开页面 DisposableEffect 释放，
 * 与旧 stopSaPlayer 同口径。
 */
@Composable
fun ScriptAudioScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val context = LocalContext.current
    var data by remember { mutableStateOf<SaSnapshot?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeError by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var queue by remember { mutableStateOf<List<Int>>(emptyList()) }
    var trackIndex by remember { mutableStateOf(-1) }
    var playing by remember { mutableStateOf(false) }
    var highlight by remember { mutableStateOf(-1) }
    var toneDialog by remember { mutableStateOf(false) }
    var tuning by remember { mutableStateOf<SaSentence?>(null) }
    var editing by remember { mutableStateOf<SaSentence?>(null) }
    var inserting by remember { mutableStateOf<Int?>(null) }
    var deleting by remember { mutableStateOf<SaSentence?>(null) }
    val scope = rememberCoroutineScope()

    fun say(text: String, error: Boolean = false) {
        notice = text
        noticeError = error
    }

    val playback = remember {
        SaPlayback(
            context = context.applicationContext,
            readyIds = {
                data?.sentences.orEmpty().filter { it.status == "ready" }.map { it.id }
            },
            urlOf = { id ->
                val sentence = data?.sentences.orEmpty().firstOrNull { it.id == id }
                val rel = sentence?.url.orEmpty()
                if (rel.isEmpty()) {
                    null
                } else {
                    val version = data?.updatedAt ?: 0L
                    val separator = if (rel.contains('?')) "&" else "?"
                    GuardApi.absoluteUrl("$rel$separator" + "v=$version")
                }
            },
            onQueue = { queue = it },
            onTrack = { index, id ->
                trackIndex = index
                highlight = id
            },
            onPlaying = { playing = it },
            onFailed = { say(it, true) },
            onIdle = {
                highlight = -1
                trackIndex = -1
            },
        )
    }

    // 离开页面即释放播放器（旧 openPage 的 onLeave = stopSaPlayer）
    DisposableEffect(Unit) {
        onDispose { playback.dispose() }
    }

    suspend fun load() {
        runCatching { GuardApi.json("/api/v1/script-audio") }
            .onSuccess {
                data = parseSa(it)
                loadError = null
            }
            .onFailure { e ->
                // 有旧数据就留着看，不把整页打成错误；只有一次都没读到时才如实报错
                if (data == null) loadError = "TTS 加载失败：${e.message ?: "无法连接守护"}"
            }
        refreshing = false
    }

    LaunchedEffect(Unit) { load() }

    // 批量任务在跑才轮询，跑完自动停（进度只认守护回包）
    LaunchedEffect(data?.job?.running) {
        while (data?.job?.running == true) {
            delay(3000)
            load()
        }
    }

    /** 单句合成/重生成：可带 text/instruct/speed 覆盖；完成即重画整页（回包就是最新整包状态）。 */
    fun synth(id: Int, overrides: JSONObject?) {
        if (id in busy) return
        busy = busy + id
        // 这句音频马上要换：先停播放器，避免继续播上一版
        playback.release()
        scope.launch {
            val body = JSONObject().put("id", id)
            overrides?.keys()?.forEach { key -> body.put(key, overrides.get(key)) }
            runCatching {
                GuardApi.json("/api/v1/script-audio/sentence", "POST", body.toString(), 160_000)
            }
                .onSuccess {
                    data = parseSa(it)
                    loadError = null
                }
                .onFailure { e ->
                    say("第 $id 句合成失败：${e.message ?: "未知错误"}", true)
                    load()   // 失败详情以守护状态为准，重拉一次把 error 落到行上
                }
            busy = busy - id
        }
    }

    val current = data
    GuardSubPage(
        title = "脚本音频",
        onBack = {
            playback.release()
            onBack()
        },
        modifier = modifier,
        insetTop = insetTop,
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch { load() }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(horizontal = FathomSpace.pageEdge)) {
                ToneCard(
                    tone = current?.tone.orEmpty(),
                    enabled = current != null,
                    onOpen = { toneDialog = true },
                )

                loadError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
                        color = FathomColors.Red,
                        modifier = Modifier.padding(top = FathomSpace.xs),
                    )
                }

                if (current != null && current.readyCount > 0) {
                    PlayerBar(
                        playing = playing,
                        time = if (queue.isEmpty()) {
                            "${current.ready} 句已就绪 · 共 ${fmtSec(current.duration)}"
                        } else {
                            "第 ${(trackIndex + 1).coerceAtLeast(1)}/${queue.size} 句 · 共 ${fmtSec(current.duration)}"
                        },
                        showFill = current.readyCount < current.sentences.size,
                        onPlayPause = { playback.toggle() },
                        onFill = {
                            scope.launch {
                                runCatching {
                                    GuardApi.json("/api/v1/script-audio/generate-all", "POST", "{}", 15_000)
                                }.onFailure { say("批量生成启动失败：${it.message ?: "未知错误"}", true) }
                                load()
                            }
                        },
                        onExport = {
                            scope.launch {
                                runCatching {
                                    GuardApi.json("/api/v1/script-audio/export", "POST", "{}", 30_000)
                                }
                                    .onSuccess { result ->
                                        if (result.optBoolean("ok")) {
                                            say("已导出：${result.text("path")}")
                                        } else {
                                            say("导出失败：${result.text("message").ifBlank { "回包异常" }}", true)
                                        }
                                    }
                                    .onFailure { say("导出失败：${it.message ?: "未知错误"}", true) }
                            }
                        },
                    )
                }

                current?.job?.takeIf { it.running }?.let { job ->
                    Text(
                        text = if (job.stop) {
                            "正在取消：当前句跑完即停…"
                        } else {
                            "批量合成中：第 ${job.current} 句（已完成 ${job.done}/${job.total}）· 点击取消"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Amber,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !job.stop) {
                                scope.launch {
                                    runCatching {
                                        GuardApi.json("/api/v1/script-audio/stop", "POST", "{}", 10_000)
                                    }
                                        .onSuccess { say("已请求取消，当前句跑完即停") }
                                        .onFailure { say("取消失败：${it.message ?: "未知错误"}", true) }
                                    load()
                                }
                            }
                            .padding(top = FathomSpace.sm, bottom = FathomSpace.xxs),
                    )
                }

                when {
                    current == null && loadError == null -> LoadingBlock("正在读取 TTS…")
                    current == null -> SubPageHint(loadError ?: "读取失败")
                    else -> LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = FathomSpace.sm, bottom = FathomSpace.xxl),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.xxs),
                    ) {
                        if (current.sentences.isEmpty()) {
                            item {
                                Text(
                                    text = "还没有文案：在守护侧导入朗读稿后即可逐句合成",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = FathomColors.Muted,
                                    modifier = Modifier.padding(top = FathomSpace.md),
                                )
                            }
                        }
                        items(current.sentences, key = { it.id }) { sentence ->
                            SentenceRow(
                                sentence = sentence,
                                highlighted = highlight == sentence.id,
                                synthesizing = sentence.id in busy,
                                onPlay = {
                                    if (sentence.status != "ready") {
                                        synth(sentence.id, null)
                                    } else {
                                        playback.startFrom(sentence.id)
                                    }
                                },
                                onGenerate = { synth(sentence.id, null) },
                                onTune = { tuning = sentence },
                                onEdit = { editing = sentence },
                                onInsert = { inserting = sentence.id },
                                onDelete = { deleting = sentence },
                            )
                        }
                        if (current.sentences.isNotEmpty()) {
                            item {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(top = FathomSpace.sm)
                                        .clip(RoundedCornerShape(FathomRadius.row))
                                        .background(FathomColors.PanelDark)
                                        .clickable(role = Role.Button) {
                                            inserting = current.sentences.last().id
                                        }
                                        .padding(vertical = FathomSpace.lg),
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        text = "＋ 在末尾插入文案",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = FathomColors.Accent,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // 提示走组件库唯一出口：底部居中，不挤列表、不压播放条
            FathomNoticeHost(
                text = notice,
                onDismiss = { notice = null },
                modifier = Modifier.align(Alignment.BottomCenter),
                isError = noticeError,
            )
        }
    }

    if (toneDialog && current != null) {
        ToneDialog(
            tone = current.tone,
            voices = current.voices,
            voice = current.voice,
            onDismiss = { toneDialog = false },
            onSave = { text, picked, regenerate ->
                toneDialog = false
                scope.launch {
                    val body = JSONObject()
                        .put("tone", text)
                        .put("voice", picked)
                        .put("regenerate", regenerate)
                    runCatching {
                        GuardApi.json("/api/v1/script-audio/tone", "POST", body.toString(), 30_000)
                    }
                        .onSuccess {
                            data = parseSa(it)
                            loadError = null
                            say(
                                if (regenerate) "基调已保存，正在按新基调重生成全部句子"
                                else "基调已保存（重生成后生效）",
                            )
                        }
                        .onFailure { say("基调保存失败：${it.message ?: "未知错误"}", true) }
                }
            },
        )
    }

    val tuneTarget = tuning
    if (tuneTarget != null && current != null) {
        TuneDialog(
            sentence = tuneTarget,
            defaultInstruct = current.instruct,
            defaultSpeed = current.speed,
            synthesizing = tuneTarget.id in busy,
            onDismiss = { tuning = null },
            onSynth = { instruct, speed ->
                tuning = null
                synth(tuneTarget.id, JSONObject().put("instruct", instruct).put("speed", speed))
            },
        )
    }

    val editTarget = editing
    if (editTarget != null) {
        EditTextDialog(
            sentence = editTarget,
            synthesizing = editTarget.id in busy,
            onDismiss = { editing = null },
            onSave = { text ->
                editing = null
                synth(editTarget.id, JSONObject().put("text", text))
            },
        )
    }

    val insertAfter = inserting
    if (insertAfter != null) {
        InsertDialog(
            afterId = insertAfter,
            onDismiss = { inserting = null },
            onInsert = { text ->
                inserting = null
                playback.release()
                scope.launch {
                    val body = JSONObject().put("afterId", insertAfter).put("text", text)
                    runCatching {
                        GuardApi.json("/api/v1/script-audio/insert", "POST", body.toString(), 60_000)
                    }
                        .onSuccess {
                            data = parseSa(it)
                            loadError = null
                        }
                        .onFailure { e ->
                            say("插入失败：${e.message ?: "未知错误"}", true)
                            load()
                        }
                }
            },
        )
    }

    val deleteTarget = deleting
    if (deleteTarget != null) {
        DeleteDialog(
            sentence = deleteTarget,
            onDismiss = { deleting = null },
            onDelete = {
                deleting = null
                playback.release()
                scope.launch {
                    val body = JSONObject().put("id", deleteTarget.id)
                    runCatching {
                        GuardApi.json("/api/v1/script-audio/delete", "POST", body.toString(), 60_000)
                    }
                        .onSuccess {
                            data = parseSa(it)
                            loadError = null
                        }
                        .onFailure { e ->
                            say("删除失败：${e.message ?: "未知错误"}", true)
                            load()
                        }
                }
            },
        )
    }
}

/** 总体基调卡：值直接显示，右侧图标进设置（整篇一个音色，只在顶部选）。 */
@Composable
private fun ToneCard(tone: String, enabled: Boolean, onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = FathomSpace.sm)
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(FathomSpace.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "总体基调 · 每一句都生效",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
            Text(
                text = tone.ifBlank { "未设置 · 点右侧设置" },
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.White,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = FathomSpace.xxs),
            )
        }
        Spacer(Modifier.width(FathomSpace.md))
        QuietIcon(
            painter = painterResource(R.drawable.ic_sa_tune),
            tint = FathomColors.FgSoft,
            description = "设置总体基调",
            onClick = onOpen,
            enabled = enabled,
        )
    }
}

/** 播放条：整轨 播/停 + 句序时间 + 补齐缺句 + 导出整轨。 */
@Composable
private fun PlayerBar(
    playing: Boolean,
    time: String,
    showFill: Boolean,
    onPlayPause: () -> Unit,
    onFill: () -> Unit,
    onExport: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = FathomSpace.sm)
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.CardInner)
            .padding(FathomSpace.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FathomIconButtonSlot(
            contentDescription = if (playing) "暂停" else "播放",
            onClick = onPlayPause,
            edge = 44.dp,
            background = FathomColors.Accent,
            tint = FathomColors.AccentInk,
        ) { tint, _ ->
            Icon(
                painter = painterResource(if (playing) R.drawable.ic_sa_pause else R.drawable.ic_sa_play),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = time,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.Muted,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (showFill) {
            QuietIcon(
                painter = painterResource(R.drawable.ic_sa_regen),
                tint = FathomColors.FgSoft,
                description = "补齐缺句",
                onClick = onFill,
                boxSize = 40.dp,
                leadingGap = FathomSpace.sm,
            )
        }
        QuietIcon(
            painter = painterResource(R.drawable.ic_sa_export),
            tint = FathomColors.FgSoft,
            description = "导出整轨",
            onClick = onExport,
            boxSize = 40.dp,
            leadingGap = FathomSpace.sm,
        )
    }
}

/** 一句一行：正文点击=从这句往后播（再点正在播的=停）；状态行如实给时长/缺句/失败原因。 */
@Composable
private fun SentenceRow(
    sentence: SaSentence,
    highlighted: Boolean,
    synthesizing: Boolean,
    onPlay: () -> Unit,
    onGenerate: () -> Unit,
    onTune: () -> Unit,
    onEdit: () -> Unit,
    onInsert: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (highlighted) FathomColors.AccentSoft else Color.Transparent)
            .clickable(role = Role.Button, onClick = onPlay)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.md),
    ) {
        Text(
            text = sentence.text,
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
        )
        Row(
            Modifier.padding(top = FathomSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when {
                    synthesizing -> "合成中…（约 10-30 秒）"
                    sentence.status == "ready" -> "${fmtSec(sentence.seconds)} · 第 ${sentence.id} 句"
                    sentence.status == "failed" -> "失败：${sentence.error.take(40)}"
                    else -> "未合成 · 第 ${sentence.id} 句"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (sentence.status == "failed" && !synthesizing) FathomColors.Amber else FathomColors.MutedDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            QuietIcon(
                painter = painterResource(R.drawable.ic_sa_regen),
                tint = if (sentence.status == "ready") FathomColors.Accent else FathomColors.Muted,
                description = "合成这一句",
                onClick = onGenerate,
                enabled = !synthesizing,
            )
            QuietIcon(
                painter = painterResource(R.drawable.ic_sa_tune),
                tint = FathomColors.Muted,
                description = "语气调试",
                onClick = onTune,
            )
            QuietIcon(
                painter = painterResource(R.drawable.ic_sa_edit),
                tint = FathomColors.Muted,
                description = "编辑文案",
                onClick = onEdit,
            )
            QuietIcon(
                painter = painterResource(R.drawable.ic_sa_add),
                tint = FathomColors.Muted,
                description = "插入文案",
                onClick = onInsert,
            )
            QuietIcon(
                painter = painterResource(R.drawable.ic_sa_delete),
                tint = FathomColors.Red,
                description = "删除这一句",
                onClick = onDelete,
            )
        }
    }
}

/** 安静图标按钮：深底 + 语义色图标，按压反馈走 ripple（与共享按钮同一套口径）。 */
@Composable
private fun QuietIcon(
    painter: Painter,
    tint: Color,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    boxSize: Dp = 30.dp,
    leadingGap: Dp = FathomSpace.xs,
) {
    FathomIconButtonSlot(
        contentDescription = description,
        onClick = onClick,
        modifier = Modifier.padding(start = leadingGap),
        enabled = enabled,
        edge = boxSize,
        shape = FathomButtonShape.Square,
        background = FathomColors.PanelDark,
        tint = tint,
    ) { fg, _ ->
        Icon(
            painter = painter,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(boxSize * 0.6f),
        )
    }
}

@Composable
private fun ToneDialog(
    tone: String,
    voices: List<Pair<String, String>>,
    voice: String,
    onDismiss: () -> Unit,
    onSave: (text: String, voice: String, regenerate: Boolean) -> Unit,
) {
    var text by remember { mutableStateOf(tone) }
    var picked by remember { mutableStateOf(voice.ifBlank { "eric" }) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit(regenerate: Boolean) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            error = "基调不能为空"
            return
        }
        onSave(trimmed, picked, regenerate)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FathomColors.Card,
        title = { Text("总体基调", style = MaterialTheme.typography.titleMedium, color = FathomColors.White) },
        text = {
            Column {
                Text(
                    text = "音色（整篇统一，只在顶部选这一处；下面的句子不再单独改音色）",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                )
                VoicePicker(voices = voices, selected = picked, onSelect = { picked = it })
                Text(
                    text = "总体基调：只保留你输入并保存的这一句（存在守护侧），合成时拼在每句语气前面，对每一句都生效",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(top = FathomSpace.md),
                )
                SaTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.padding(top = FathomSpace.xs),
                    placeholder = "例如：平稳、克制，像在播早间新闻",
                )
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Red,
                        modifier = Modifier.padding(top = FathomSpace.xs),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { submit(true) }) {
                Text("保存并重生成全部", color = FathomColors.Accent)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { submit(false) }) {
                    Text("仅保存", color = FathomColors.Muted)
                }
                TextButton(onClick = onDismiss) {
                    Text("取消", color = FathomColors.Muted)
                }
            }
        },
    )
}

/** 语气调试：这句的语气指令/语速预填；音色走全局，不在这里改。 */
@Composable
private fun TuneDialog(
    sentence: SaSentence,
    defaultInstruct: String,
    defaultSpeed: Double,
    synthesizing: Boolean,
    onDismiss: () -> Unit,
    onSynth: (instruct: String, speed: Double) -> Unit,
) {
    var instruct by remember { mutableStateOf(sentence.instruct.ifBlank { defaultInstruct }) }
    val startSpeed = (sentence.speed ?: defaultSpeed).coerceIn(0.5, 2.0)
    var step by remember { mutableStateOf(((startSpeed - 0.5) / 0.1).roundToInt().coerceIn(0, 15)) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FathomColors.Card,
        title = { Text("语气调试", style = MaterialTheme.typography.titleMedium, color = FathomColors.White) },
        text = {
            Column {
                Text(
                    text = "第 ${sentence.id} 句：${sentence.text}",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.White,
                )
                Text(
                    text = "语气指令",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(top = FathomSpace.md),
                )
                SaTextField(
                    value = instruct,
                    onValueChange = { instruct = it },
                    modifier = Modifier.padding(top = FathomSpace.xs),
                    placeholder = "例如：语速稍慢，语气笃定",
                )
                Text(
                    text = "语速 ${fmtSpeed(0.5 + step * 0.1)}",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FathomFonts.Mono),
                    color = FathomColors.White,
                    modifier = Modifier.padding(top = FathomSpace.md),
                )
                Slider(
                    value = step.toFloat(),
                    onValueChange = { step = it.roundToInt().coerceIn(0, 15) },
                    valueRange = 0f..15f,
                    steps = 14,
                    colors = SliderDefaults.colors(
                        thumbColor = FathomColors.Accent,
                        activeTrackColor = FathomColors.Accent,
                        inactiveTrackColor = FathomColors.Track,
                    ),
                )
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Red,
                        modifier = Modifier.padding(top = FathomSpace.xs),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (synthesizing) {
                    error = "这一句正在合成"
                } else {
                    onSynth(instruct.trim(), 0.5 + step * 0.1)
                }
            }) {
                Text("按此语气合成", color = FathomColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = FathomColors.Muted) }
        },
    )
}

/** 编辑这句文案：改完自动按原语气重合成（文本变了音频必然要重跑）。 */
@Composable
private fun EditTextDialog(
    sentence: SaSentence,
    synthesizing: Boolean,
    onDismiss: () -> Unit,
    onSave: (text: String) -> Unit,
) {
    var text by remember { mutableStateOf(sentence.text) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FathomColors.Card,
        title = { Text("编辑文案", style = MaterialTheme.typography.titleMedium, color = FathomColors.White) },
        text = {
            Column {
                Text(
                    text = "编辑第 ${sentence.id} 句文案",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(bottom = FathomSpace.sm),
                )
                SaTextField(value = text, onValueChange = { text = it })
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Red,
                        modifier = Modifier.padding(top = FathomSpace.xs),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val trimmed = text.trim()
                when {
                    trimmed.isEmpty() -> error = "文案不能为空"
                    synthesizing -> error = "这一句正在合成"
                    else -> onSave(trimmed)
                }
            }) {
                Text("保存并重生成", color = FathomColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = FathomColors.Muted) }
        },
    )
}

/** 插入文案：在第 afterId 句之后插入（0=最前；最后一句 id=末尾追加）。 */
@Composable
private fun InsertDialog(
    afterId: Int,
    onDismiss: () -> Unit,
    onInsert: (text: String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val position = if (afterId == 0) "最前面" else "第 $afterId 句之后"

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FathomColors.Card,
        title = { Text("插入文案", style = MaterialTheme.typography.titleMedium, color = FathomColors.White) },
        text = {
            Column {
                Text(
                    text = "插入到$position",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(bottom = FathomSpace.sm),
                )
                SaTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = "要插入的文案（按句号自动分句）",
                )
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.Red,
                        modifier = Modifier.padding(top = FathomSpace.xs),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val trimmed = text.trim()
                if (trimmed.isEmpty()) error = "先写要插入的文案" else onInsert(trimmed)
            }) {
                Text("插入", color = FathomColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = FathomColors.Muted) }
        },
    )
}

/** 删除一句：确认后删；靠后句子自动向上补位。 */
@Composable
private fun DeleteDialog(
    sentence: SaSentence,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FathomColors.Card,
        title = { Text("删除第 ${sentence.id} 句", style = MaterialTheme.typography.titleMedium, color = FathomColors.White) },
        text = {
            Text(
                text = sentence.text + "\n\n删除后靠后的句子会自动向上补位。",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.FgSoft,
            )
        },
        confirmButton = {
            TextButton(onClick = onDelete) { Text("删除", color = FathomColors.Red) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = FathomColors.Muted) }
        },
    )
}

/** 音色下拉：整篇只在这一处选，键值展示成「key · 名称」。 */
@Composable
private fun VoicePicker(
    voices: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = voices.firstOrNull { it.first == selected }
        ?.let { "${it.first} · ${it.second}" }
        ?: selected.ifBlank { "eric" }

    FathomMenu(
        open = open,
        onDismiss = { open = false },
        items = voices.map { (key, name) ->
            FathomMenuItem(
                label = "$key · $name",
                selected = key == selected,
                onClick = { onSelect(key) },
            )
        },
        align = FathomMenuAlign.Start,
        gap = FathomSpace.xs,
        anchor = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = FathomSpace.xs)
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(FathomColors.PanelDark)
                    .clickable(enabled = voices.isNotEmpty(), role = Role.Button) { open = true }
                    .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text("▾", style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
            }
        },
    )
}

/** 输入框：与旧 bg_input 同观感（深底 + 12dp 圆角），多行，光标取强调色。 */
@Composable
private fun SaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    minLines: Int = 2,
) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.PanelDark)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.md),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = FathomColors.White),
            cursorBrush = SolidColor(FathomColors.Accent),
            minLines = minLines,
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = FathomColors.MutedDim,
                        )
                    }
                    inner()
                }
            },
        )
    }
}

/**
 * 单句音频播放：一条 MediaPlayer 管线按句序往下走（旧页单 ExoPlayer 列表的同口径实现）。
 * 界面不直接碰播放器，只收队列/句号/播放态回调；换句时 reset 后重新拉流。
 */
private class SaPlayback(
    private val context: Context,
    private val readyIds: () -> List<Int>,
    private val urlOf: (Int) -> String?,
    private val onQueue: (List<Int>) -> Unit,
    private val onTrack: (Int, Int) -> Unit,
    private val onPlaying: (Boolean) -> Unit,
    private val onFailed: (String) -> Unit,
    private val onIdle: () -> Unit,
) {
    private var player: MediaPlayer? = null
    private var queue: List<Int> = emptyList()
    private var index = -1
    private var playing = false

    /** 播放条按钮：正在播=暂停；暂停中就续播；没起过就从第一句开始。 */
    fun toggle() {
        val current = player
        if (playing) {
            current?.pause()
            setPlaying(false)
            return
        }
        if (current != null) {
            try {
                current.start()
                setPlaying(true)
                return
            } catch (_: Exception) {
                // 掉到不可播状态就整条重来，别假装还在续播
            }
        }
        startFrom(null)
    }

    /** startId 非空=从该句开始往后播；正在播这句再点一次=停。 */
    fun startFrom(startId: Int?) {
        if (startId != null && playing && queue.getOrNull(index) == startId) {
            release()
            return
        }
        val ids = readyIds()
        if (ids.isEmpty()) {
            onFailed("还没有已合成的句子")
            return
        }
        val target = if (startId == null) 0 else ids.indexOf(startId).coerceAtLeast(0)
        dropPlayer()
        queue = ids
        onQueue(ids)
        playAt(target)
    }

    /** 停播并清空队列（换音频、改文案、用户点停都走这里）。 */
    fun release() {
        dropPlayer()
        queue = emptyList()
        index = -1
        onQueue(emptyList())
        onIdle()
    }

    /** 页面退出：只放资源，不再回调界面。 */
    fun dispose() {
        dropPlayer()
        queue = emptyList()
        index = -1
    }

    private fun playAt(target: Int) {
        if (target !in queue.indices) {
            release()
            return
        }
        val id = queue[target]
        val url = urlOf(id)
        if (url == null) {
            release()
            return
        }
        index = target
        onTrack(target, id)
        val media = player ?: MediaPlayer().also {
            it.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build(),
            )
            player = it
        }
        try {
            media.reset()
            media.setDataSource(context, Uri.parse(url), mapOf("X-Android-ID" to GuardApi.deviceId))
            media.setOnPreparedListener {
                it.start()
                setPlaying(true)
            }
            media.setOnCompletionListener { playAt(index + 1) }
            media.setOnErrorListener { _, what, extra ->
                onFailed("播放失败（$what/$extra）")
                release()
                true
            }
            media.prepareAsync()
        } catch (e: Exception) {
            onFailed("播放失败：${e.message ?: "未知错误"}")
            release()
        }
    }

    private fun setPlaying(value: Boolean) {
        playing = value
        onPlaying(value)
    }

    private fun dropPlayer() {
        playing = false
        player?.let {
            try {
                it.reset()
            } catch (_: Exception) {
            }
            try {
                it.release()
            } catch (_: Exception) {
            }
        }
        player = null
        onPlaying(false)
    }
}

private data class SaSentence(
    val id: Int,
    val text: String,
    val status: String,
    val seconds: Double,
    val url: String,
    val error: String,
    val instruct: String,
    val speed: Double?,
)

private data class SaJob(
    val running: Boolean,
    val stop: Boolean,
    val current: Int,
    val done: Int,
    val total: Int,
)

private data class SaSnapshot(
    val tone: String,
    val voices: List<Pair<String, String>>,
    val voice: String,
    val instruct: String,
    val speed: Double,
    val sentences: List<SaSentence>,
    val ready: Int,
    val duration: Double,
    val updatedAt: Long,
    val job: SaJob?,
) {
    val readyCount: Int get() = sentences.count { it.status == "ready" }
}

private fun parseSa(root: JSONObject): SaSnapshot {
    val defaults = root.optJSONObject("defaults") ?: JSONObject()
    val voicesObj = root.optJSONObject("voices") ?: JSONObject()
    val voices = ArrayList<Pair<String, String>>()
    voicesObj.keys().forEach { key -> voices.add(key to voicesObj.text(key)) }

    val arr = root.optJSONArray("sentences") ?: JSONArray()
    val sentences = ArrayList<SaSentence>(arr.length())
    for (i in 0 until arr.length()) {
        val s = arr.optJSONObject(i) ?: continue
        sentences.add(
            SaSentence(
                id = s.optInt("id"),
                text = s.text("text"),
                status = s.text("status"),
                seconds = s.optDouble("seconds", 0.0),
                url = s.text("url"),
                error = s.text("error"),
                instruct = s.text("instruct"),
                speed = if (s.has("speed") && !s.isNull("speed")) s.optDouble("speed") else null,
            ),
        )
    }

    val job = root.optJSONObject("job")?.let {
        SaJob(
            running = it.optBoolean("running"),
            stop = it.optBoolean("stop"),
            current = it.optInt("current"),
            done = it.optInt("done"),
            total = it.optInt("total"),
        )
    }

    return SaSnapshot(
        tone = root.text("tone"),
        voices = voices,
        voice = defaults.text("voice").ifBlank { "eric" },
        instruct = defaults.text("instruct"),
        speed = defaults.optDouble("speed", 1.0),
        sentences = sentences,
        ready = root.optInt("ready"),
        duration = root.optDouble("duration"),
        updatedAt = root.optLong("updatedAt"),
        job = job,
    )
}

/** org.json 的 null 会读成字符串 "null"，统一折成空串。 */
private fun JSONObject.text(key: String): String {
    val value = optString(key)
    return if (value == "null") "" else value
}

private fun fmtSec(value: Double): String {
    val total = value.toInt().coerceAtLeast(0)
    return "%d:%02d".format(Locale.US, total / 60, total % 60)
}

/** 滑条当前值展示：去掉浮点长尾（0.5 / 1 / 2）。 */
private fun fmtSpeed(value: Double): String =
    String.format(Locale.US, "%.1f", value).trimEnd('0').trimEnd('.').ifBlank { "0" }
