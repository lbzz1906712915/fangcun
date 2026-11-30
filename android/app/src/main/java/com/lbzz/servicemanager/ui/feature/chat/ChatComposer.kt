package com.lbzz.servicemanager.ui.feature.chat

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Motion
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.shell.LinkDownload
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 输入区组件：顶部「下载到电脑」条、输入框左侧工具托盘、发送／停止圆钮。
 *
 * 2026-11-26 审计从 ChatScreen.kt 拆出。
 */
/**
 * 「下载到电脑」条：别的 App 点链接、在「打开方式」里选了「方寸·下载到电脑」时挂在输入区上方。
 *
 * 方寸不渲染网页，也不当浏览器：链接进来只是一件待办——点一下让守护去抓，
 * 落电脑 ~/AI/.tmp/，回执与「浏览器」App 里点下载完全同一套（同一接口、同一句提示）。
 * 抓完自动收条；失败只把原因留在页面上，条不动，方便再点一次。
 */
@Composable
internal fun LinkDownloadBar(onNotice: (String) -> Unit) {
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
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.xxs)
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
                if (busy) "正在交给电脑下载…" else "下载到电脑",
                style = MaterialTheme.typography.labelLarge,
                color = FathomColors.White,
            )
            Text(
                host,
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

/**
 * 输入框左侧的展开工具区：拍照、图片、文件三枚圆钮，浮在输入框上方。
 *
 * 画在页面级的 Box 里、不进 Column 的布局流——展开／收起只动这几枚按钮，
 * 消息区、输入行的高度都不跟着变（2026-11-18 用户定）。
 * 位置钉在加号上沿（见调用处的 offset）：输入框长高只动框自己，这列圆钮原地不动
 * （2026-11-19 用户定）。底边钉住往上长，收起时缩回加号那一侧。
 * 模式切换 2026-11-25 已挪到顶栏最右（原「新建会话」的位置）。
 *
 * 单独拆成函数还带着一个目的：这里不能再落到 Column 的 ColumnScope 重载上，
 * 否则浮层会被当成 Column 的一项，位置和命中区都会跟着列走。
 */
@Composable
internal fun ComposerToolTray(
    open: Boolean,
    modifier: Modifier = Modifier,
    onCamera: () -> Unit,
    onImage: () -> Unit,
    onFile: () -> Unit,
) {
    AnimatedVisibility(
        visible = open,
        modifier = modifier,
        enter = expandVertically(
            expandFrom = Alignment.Bottom,
            animationSpec = Motion.spatialSizeStrict,
        ) + fadeIn(animationSpec = Motion.fade),
        exit = shrinkVertically(
            shrinkTowards = Alignment.Bottom,
            animationSpec = Motion.spatialSizeStrict,
        ) + fadeOut(animationSpec = Motion.fade),
    ) {
        Column(
            Modifier.padding(start = FathomSpace.pageEdge),
            verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            // 拍照在最上面（2026-11-18 用户定）：随手拍一张就是最常用的那一档
            ComposerToolButton(icon = R.drawable.ic_camera, label = "拍照", onClick = onCamera)
            ComposerToolButton(icon = R.drawable.ic_file_image, label = "图片", onClick = onImage)
            ComposerToolButton(icon = R.drawable.ic_file_doc, label = "文件", onClick = onFile)
        }
    }
}

/**
 * 输入框左侧工具区里的一个圆钮：与加号同尺寸（32dp）、图标 18dp。
 *
 * 只承接「图片／文件」这类一次性动作，点完就把工具区收起；模式切换有自己的状态，不走这里。
 */
@Composable
internal fun ComposerToolButton(icon: Int, label: String, onClick: () -> Unit) {
    FathomIconButtonSlot(
        contentDescription = label,
        onClick = onClick,
        edge = FathomSpace.huge,
        tint = FathomColors.Accent,
        // 浮在正文上的一列小圆钮：跟抽屉里一样走玻璃（2026-11-22 用户定）
    ) { tint, _ ->
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}


/** 发送/停止圆钮：照「暂停」那类播放钮的主题——安静圆底 + 一个着色图标，没有实底填充。
 *
 * 2026-11-14 用户二次点名：强调色实底那块亮片太扎眼，也不够简单。现在只剩一圆一图标，
 * 底色跟左侧附件钮同一档（Panel），颜色只落在图标上；忙碌时底色换成红色微底、图标换成实心方块。
 * 直径 44dp 与阅读器/朗读页的播放暂停钮同档，正好和胶囊输入框齐高。
 *
 * 2026-11-23 用户定：停止会打断整轮回复，按住 500ms（系统长按阈值）才生效，
 * 手指擦过输入行不再误停；发送是主操作，仍然单击即发。
 *
 * 2026-11-28 用户定：停止的触觉跟着「生效」那一刻走——按下/松手都不震，
 * 500ms 判定成长按、打断真的发出时震一下，才对得上手里的动作。
 *
 * 2026-11-30 用户定：轮次在跑、输入框又有内容时，这颗钮回到「发送」——
 * 单击把这条排进收件箱（当前轮跑完再投递），按住照旧是停止。
 * 只有「在跑且没写东西」才是纯停止钮：那时单击无事可做，不震。 */
@Composable
internal fun ChatSendButton(
    busy: Boolean,
    queuing: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    // 在跑但没写东西＝纯停止钮；写了东西＝发送（排进收件箱）
    val stopOnly = busy && !queuing
    val send = !busy || queuing
    FathomIconButtonSlot(
        contentDescription = when {
            queuing -> "排队发送"
            stopOnly -> "按住停止"
            else -> "发送"
        },
        onClick = { if (send) onSend() },
        onLongClick = if (busy) ({ onStop() }) else null,
        // 纯停止钮要等 0.5 秒才生效，单击那一下不震；能发送时单击立即生效，照常震
        tapHaptic = send,
        edge = 44.dp,
        background = if (stopOnly) FathomColors.RedSoft else FathomColors.Panel,
        tint = if (stopOnly) FathomColors.Red else FathomColors.Accent,
    ) { tint, _ ->
        Icon(
            painter = painterResource(
                if (stopOnly) R.drawable.ic_stop_plain else R.drawable.ic_send_arrow,
            ),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(if (stopOnly) FathomSpace.xl else FathomSpace.xxl),
        )
    }
}
