package com.lbzz.servicemanager.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.shell.LinkDownload
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 「下载到电脑」条：别的 App 点链接、在「打开方式」里选了方寸时挂在页面上的待办。
 *
 * 聊天页与文件页共用这一份，避免两处各自维护同一段请求与文案。
 */
@Composable
internal fun LinkDownloadBar(
    onNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val url = LinkDownload.pending ?: return
    var busy by remember(url) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val host = remember(url) { Uri.parse(url).host.orEmpty().ifBlank { url } }

    fun grab() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                // 守护侧限公网 80/443、128MB/60s，同步等结果，读超时放到 75 秒
                GuardApi.json(
                    "/api/v1/browser/download",
                    "POST",
                    JSONObject().put("url", url).toString(),
                    readTimeoutMs = 75_000,
                )
            }.onSuccess { r ->
                val name = r.optString("name").ifBlank { "文件" }
                val days = r.optInt("expiresDays", 0)
                onNotice("已存到电脑 .tmp/$name" + if (days > 0) "（$days 天后自动清理）" else "")
                LinkDownload.dismiss()
            }.onFailure { e ->
                onNotice("下载失败：${e.message ?: "网络错误"}")
            }
            busy = false
        }
    }

    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.Panel.copy(alpha = 0.95f))
            .clickable(enabled = !busy) { grab() }
            .padding(start = FathomSpace.lg, end = FathomSpace.xs, top = FathomSpace.sm, bottom = FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_download),
            contentDescription = null,
            tint = FathomColors.Accent,
            modifier = Modifier.size(FathomSpace.xl),
        )
        Spacer(Modifier.width(FathomSpace.md))
        Column(Modifier.weight(1f)) {
            Text(
                text = if (busy) "正在交给电脑下载…" else "下载到电脑",
                style = MaterialTheme.typography.labelLarge,
                color = FathomColors.White,
            )
            Text(
                text = host,
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FathomIconButtonSlot(
            contentDescription = "不下载了",
            onClick = { LinkDownload.dismiss() },
            edge = FathomSpace.huge,
            background = Color.Transparent,
            tint = FathomColors.Muted,
        ) { tint, _ ->
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(FathomSpace.xl),
            )
        }
    }
}
