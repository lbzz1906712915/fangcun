package com.lbzz.servicemanager.ui.feature.chat

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.text.input.TextFieldState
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.Motion
import com.lbzz.guard.components.fathomResize
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.shell.LinkDownload
import kotlin.math.PI
import kotlin.math.sin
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
 * 输入卡片：一张圆角卡装住「文字 + 底部操作条」（2026-12-02 用户定，照手机端聊天 App 的做法）。
 *
 * 之前是加号、输入框、麦克风、发送四颗东西在页面底边平铺一行，窄屏上挤成一串；
 * 改成一次只露一块面：卡片自己就是输入框，加号/麦克风/发送收进卡内底栏，
 * 触控区够大，卡片宽度也就是整页宽度，不再靠左右挪动去抢位置。
 *
 * 在听时的变化（不新增布局层，只换卡内元素）：
 * - 左边那颗加号换成跳动的音量条，告诉你「声音正被吃进去」；
 * - 卡框由常态细边渐变到红色描边，同一时刻麦克风转红，两处是同一个信号；
 * - 中间露一行小字「在听 · 3 秒」，省得盯着按钮猜。
 *
 * [onTopPositioned] 把卡片顶边交给调用方：工具托盘按这条边往上弹，
 * 卡片长高时托盘不会跟着往下滑。
 */
@Composable
internal fun ChatComposerCard(
    state: TextFieldState,
    placeholder: String,
    talkMode: Boolean,
    voiceOn: Boolean,
    voiceSeconds: Int,
    busy: Boolean,
    queuing: Boolean,
    toolsOpen: Boolean,
    onToggleTools: () -> Unit,
    onToggleMode: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    onMic: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onTopPositioned: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val plusAngle by animateFloatAsState(
        targetValue = if (toolsOpen) 45f else 0f,
        animationSpec = Motion.spatialFast,
        label = "attachPlus",
    )
    // 卡框：常态一档几乎看不见的细边（只负责让卡片从深底上分出来），
    // 开工具区偏强调色，在听偏红——颜色变化只做透明度过渡，不弹簧，免得边线抖。
    val edge by animateColorAsState(
        targetValue = when {
            voiceOn -> FathomColors.Red.copy(alpha = 0.55f)
            toolsOpen -> FathomColors.Accent.copy(alpha = 0.42f)
            else -> FathomColors.BorderSoft
        },
        animationSpec = tween(FathomDuration.fade),
        label = "composerEdge",
    )
    val shape = RoundedCornerShape(FathomRadius.sheet)
    Column(
        modifier
            .onGloballyPositioned { onTopPositioned(it.positionInRoot().y.toInt()) }
            .fathomResize()
            .clip(shape)
            .background(FathomColors.Panel, shape)
            .border(1.dp, edge, shape)
            // 内边距只留按钮那一圈：文字区自己的内边距由 FathomInput 负责
            .padding(start = FathomSpace.xs, end = FathomSpace.xs, bottom = FathomSpace.xs),
    ) {
        if (talkMode) {
            HoldToTalkBar(
                text = state.text.toString(),
                listening = voiceOn,
                onHoldStart = onHoldStart,
                onHoldEnd = onHoldEnd,
            )
        } else {
            FathomInput(
                state = state,
                placeholder = placeholder,
                // 卡片已经是底色了，输入框自己再铺一层实底就成了「卡中卡」
                glass = false,
                fill = Color.Transparent,
                // 卡片顶边到按钮条之间不再留 12dp：单行时整块高出一截，看着像空了一块
                verticalPadding = FathomSpace.sm,
                onImeSend = onSend,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 左槽固定一颗钮：平时是加号，在听时换成音量条，两种内容不改变布局宽度
            Box(Modifier.size(BUTTON_EDGE), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = voiceOn,
                    transitionSpec = {
                        fadeIn(animationSpec = Motion.fade) togetherWith fadeOut(animationSpec = Motion.fade)
                    },
                    label = "leftSlot",
                ) { listening ->
                    if (listening) {
                        VoiceBars(color = FathomColors.Red)
                    } else {
                        FathomIconButtonSlot(
                            contentDescription = if (toolsOpen) "收起工具" else "展开工具",
                            onClick = onToggleTools,
                            edge = BUTTON_EDGE,
                            tint = FathomColors.Accent,
                        ) { tint, _ ->
                            Icon(
                                painter = painterResource(R.drawable.ic_plus),
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier
                                    .size(BUTTON_ICON)
                                    .rotate(plusAngle),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(FathomSpace.xs))
            // 中间一行小字：只在在听时出现，平时是空的（按钮自然靠右）
            if (voiceOn) {
                Text(
                    text = if (talkMode) "松开即发送 · ${voiceSeconds} 秒" else "在听 · ${voiceSeconds} 秒",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.Red,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
            // 右侧第一颗钮是模式开关：说话模式显示键盘（点了去打字），打字模式显示话筒（点了回到按住说话）。
            // 正在听时这一颗只当「结束」用，不再切模式。
            FathomIconButtonSlot(
                contentDescription = when {
                    voiceOn -> "结束录音"
                    talkMode -> "切换到键盘输入"
                    else -> "切换到按住说话"
                },
                onClick = { if (voiceOn) onMic() else onToggleMode() },
                active = voiceOn,
                edge = BUTTON_EDGE,
                background = if (voiceOn) FathomColors.RedSoft else FathomColors.Panel,
                tint = if (voiceOn) FathomColors.Red else FathomColors.Accent,
            ) { tint, _ ->
                Icon(
                    painter = painterResource(if (talkMode) R.drawable.ic_keyboard else R.drawable.ic_mic),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(BUTTON_ICON),
                )
            }
            Spacer(Modifier.width(FathomSpace.xs))
            ChatSendButton(
                busy = busy,
                queuing = queuing,
                edge = BUTTON_EDGE,
                onSend = onSend,
                onStop = onStop,
            )
        }
    }
}

/** 底栏三颗钮共用一档尺寸：一样大、一样高，看着才是排在一起的。 */
private val BUTTON_EDGE = 40.dp

private val BUTTON_ICON = 20.dp

/**
 * 按住说话条（2026-12-02 用户定，默认就是这一档）：
 * 手指按住这条就开录，说完松手直接发出去——不用先录完再点发送。
 *
 * 按下即刻起录而不是等手势识别完：`onPress` 在手指落下的第一帧就来，
 * 用户感觉是「按下去就开始听」。抬起（或手指滑出）都走 `onRelease`，
 * 半路取消也算结束，不会把麦克风一直占着。
 *
 * 已识别到的字直接显示在这条上（[text]），所以他一边说一边能看到字在长；
 * 还没出字时是「按住 说话」的提示。
 */
@Composable
private fun HoldToTalkBar(
    text: String,
    listening: Boolean,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
) {
    val view = LocalView.current
    val shown = text.trim()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(FathomSpace.xs)
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(if (listening) FathomColors.RedSoft else Color.Transparent)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        Haptics.longPress(view)
                        onHoldStart()
                        tryAwaitRelease()
                        onHoldEnd()
                    },
                )
            }
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (shown.isNotEmpty()) {
            Text(
                text = shown,
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                text = if (listening) "正在听…" else "按住 说话",
                style = MaterialTheme.typography.bodyMedium,
                color = if (listening) FathomColors.Red else FathomColors.Muted,
            )
        }
    }
}

/** 在听时左槽里的音量条：四根小柱按相位错开起伏，代替加号。 */
@Composable
private fun VoiceBars(color: Color) {
    val transition = rememberInfiniteTransition(label = "voiceBars")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "voicePhase",
    )
    Canvas(Modifier.size(FathomSpace.xl)) {
        val count = 4
        val gap = size.width / (count * 2f)
        val bar = (size.width - gap * (count + 1)) / count
        for (i in 0 until count) {
            // 每根柱错开 1.1 弧度：看着像随声音起伏，而不是整齐地一起呼吸
            val wave = sin(phase * 2f * PI.toFloat() + i * 1.1f)
            val heightRatio = 0.26f + 0.74f * ((wave + 1f) / 2f)
            val h = size.height * heightRatio
            drawRoundRect(
                color = color,
                topLeft = Offset(gap + i * (bar + gap), (size.height - h) / 2f),
                size = Size(bar, h),
                cornerRadius = CornerRadius(bar / 2f),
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
    edge: Dp = 44.dp,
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
        edge = edge,
        background = if (stopOnly) FathomColors.RedSoft else FathomColors.Panel,
        tint = if (stopOnly) FathomColors.Red else FathomColors.Accent,
    ) { tint, _ ->
        Icon(
            painter = painterResource(
                if (stopOnly) R.drawable.ic_stop_plain else R.drawable.ic_send_arrow,
            ),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(FathomSpace.xxl),
        )
    }
}
