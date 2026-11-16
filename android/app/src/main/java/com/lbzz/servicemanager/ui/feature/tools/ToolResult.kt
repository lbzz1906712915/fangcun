package com.lbzz.servicemanager.ui.feature.tools

import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.servicemanager.ui.data.GuardApi

/**
 * 工具执行结果的三态（原 `ToolResultView` 的状态机）。
 *
 * 口径照旧：状态一律以真实回包为准——没回包不写"完成"，
 * [Done] 里的秒数与音频地址都只放守护真实给到的字段，App 不猜。
 */
sealed interface ToolResultState {
    /** 还没执行：不占版面（旧外壳同样只留一个空状态行）。 */
    data object Idle : ToolResultState

    data object Busy : ToolResultState

    /** [seconds] 是回包 `seconds` 的原样值；[audioUrl] 是回包 `url`（相对路径，空表示无音频）。 */
    data class Done(val seconds: String?, val audioUrl: String) : ToolResultState

    data class Failed(val message: String) : ToolResultState
}

/**
 * 结果区：执行中 / 完成（回包带 url 就出播放器）/ 失败。
 *
 * 播放口径照抄旧外壳：url 是相对路径，按当前守护基址拼绝对地址；
 * 请求必须带 X-Android-ID（管理面对非回环来源按设备白名单校验，裸 URL 会 401）；
 * 离开这一页（等价旧弹窗 dismiss）就停掉播放器。
 */
@Composable
fun ToolResultList(
    result: ToolResultState,
    modifier: Modifier = Modifier,
) {
    if (result is ToolResultState.Idle) return

    val context = LocalContext.current
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    // 与新结果一起重置：旧结果是"播放中"时，新一次执行不该顶着上一轮的按钮文案
    var playLabel by remember(result) { mutableStateOf("▶ 播放") }

    fun stopAudio() {
        player?.let {
            runCatching { it.stop() }
            it.release()
        }
        player = null
        playLabel = "▶ 播放"
    }

    fun playAudio(url: String) {
        if (url.isEmpty()) return
        stopAudio()
        val p = MediaPlayer()
        player = p
        playLabel = "缓冲…"
        p.setOnPreparedListener {
            it.start()
            playLabel = "播放中"
        }
        p.setOnCompletionListener { playLabel = "▶ 播放" }
        p.setOnErrorListener { _, _, _ ->
            playLabel = "播放失败"
            true
        }
        try {
            p.setDataSource(
                context,
                Uri.parse(GuardApi.absoluteUrl(url)),
                mapOf("X-Android-ID" to GuardApi.deviceId),
            )
        } catch (e: Exception) {
            playLabel = "播放失败"
            stopAudio()
            return
        }
        p.prepareAsync()
    }

    DisposableEffect(Unit) {
        onDispose { stopAudio() }
    }

    Column(modifier.fillMaxWidth()) {
        val (text, color) = when (result) {
            is ToolResultState.Busy -> "执行中…（可能要等一会儿）" to FathomColors.White
            is ToolResultState.Failed -> "✗ 失败：${result.message}" to FathomColors.Red
            is ToolResultState.Done -> {
                val seconds = result.seconds?.let { " · ${it}s" }.orEmpty()
                "✓ 完成$seconds" to FathomColors.Green
            }
            ToolResultState.Idle -> "" to FathomColors.White
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            modifier = Modifier.padding(top = FathomSpace.lg),
        )
        if (result is ToolResultState.Done && result.audioUrl.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(top = FathomSpace.md),
                horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            ) {
                FathomButton(
                    text = playLabel,
                    onClick = { playAudio(result.audioUrl) },
                    modifier = Modifier.weight(1f),
                    tone = FathomButtonTone.Primary,
                )
                FathomButton(
                    text = "⏹ 停止",
                    onClick = { stopAudio() },
                    modifier = Modifier.weight(1f),
                    tone = FathomButtonTone.Ghost,
                )
            }
        }
    }
}
