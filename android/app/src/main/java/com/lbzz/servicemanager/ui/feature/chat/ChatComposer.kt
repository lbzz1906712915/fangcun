package com.lbzz.servicemanager.ui.feature.chat

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
 * 落电脑 ~/Project/.tmp/，回执与「浏览器」App 里点下载完全同一套（同一接口、同一句提示）。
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
 * 输入卡片：一条圆角卡，里面就是「加号 · 输入 · 发送」一行（2026-12-02 用户定）。
 *
 * 曾经试过上下两层（文字一层、按钮一层），单行时整块高出一截，中间空一块；
 * 现在收回一行：三颗钮同高、输入框占中间，整条就是聊天 App 那种输入栏。
 *
 * 2026-12-02 用户再定（取代「键盘/语音」切换钮）：
 * - 轻点中间这块 → 进输入法打字；
 * - 按住不动 → 转为按住说话，松手直接发。
 * 所以中间永远是同一块地方，不再有模式开关，也不会有「切了模式整条变样」的跳变；
 * 在听时卡框转红、左边换声波、框内显示已识别的字，都是同一块区域原地换内容。
 * 识别出来的字只显示在这条语音条里，不写回输入框（2026-12-02 用户定：
 * 说完松手直接发，不要再「先落进框里、再点一次发送」）。
 *
 * 手势只在 Initial 阶段「观察」：没跨过长按时限就松手（或一开始就在滑）一个字节都不吃，
 * 输入框照常收下这一下——弹输入法、移光标、滚字都还是它自己的事。
 * 只有真的按下不动、跨过系统长按时限，才吃掉这一局并原地转成录音。
 *
 * [onTopPositioned] 把卡片顶边交给调用方：工具托盘按这条边往上弹，
 * 卡片长高时托盘不会跟着往下滑。
 */
@Composable
internal fun ChatComposerCard(
    state: TextFieldState,
    placeholder: String,
    voiceOn: Boolean,
    voiceLevel: Float,
    voiceText: String,
    /** 松手后到出字之前：麦克风已停，正在转写。整卡改铺扫描点阵，不摆字（2026-12-02 用户定）。 */
    transcribing: Boolean,
    busy: Boolean,
    queuing: Boolean,
    toolsOpen: Boolean,
    onToggleTools: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: (cancelled: Boolean) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onTopPositioned: (Int) -> Unit,
    /** lite 设备没有语音识别：关掉长按说话，输入框只负责打字。 */
    voiceEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // 这一局已经是「按住说话」了：中间这块换成语音条（松手前不再走输入框）
    var holding by remember { mutableStateOf(false) }
    // 按住往上滑出了输入框：框内改成「松开 取消」
    var armed by remember { mutableStateOf(false) }
    // 整张输入卡的根坐标范围：取消的判据只有一条——手指离开这张卡
    //（2026-12-02 用户定：不再用"上滑 64dp"那条隐形线，太容易误取消）
    var cardBounds by remember { mutableStateOf(Rect.Zero) }
    // 手势区自己的根坐标原点：指针位置是相对手势区的，换算成根坐标才能跟卡的范围比。
    // 必须用根坐标：一开录音法盘收起，整张卡会往下挪，手指没动、相对坐标却像往上滑了一大截，
    // 之前就是这么被误判成取消的
    var gestureOrigin by remember { mutableStateOf(Offset.Zero) }
    val leaveSlack = with(LocalDensity.current) { 8.dp.toPx() }

    val plusAngle by animateFloatAsState(
        targetValue = if (toolsOpen) 45f else 0f,
        animationSpec = Motion.spatialFast,
        label = "attachPlus",
    )
    // 卡框：常态一档几乎看不见的细边（只负责让卡片从深底上分出来），
    // 开工具区偏强调色，在听偏红——颜色变化只做透明度过渡，不弹簧，免得边线抖。
    val edge by animateColorAsState(
        targetValue = when {
            // 卡框只在「上滑取消」时转红（2026-12-02 用户定）：
            // 一开录就红会提前给出「正在丢东西」的暗示，正常录音应当是安静的
            holding && voiceOn && armed -> FathomColors.Red.copy(alpha = 0.55f)
            voiceOn -> FathomColors.BorderSoft
            toolsOpen -> FathomColors.Accent.copy(alpha = 0.42f)
            else -> FathomColors.BorderSoft
        },
        animationSpec = tween(FathomDuration.fade),
        label = "composerEdge",
    )
    val shape = RoundedCornerShape(FathomRadius.sheet)
    Box(
        modifier
            .onGloballyPositioned {
                onTopPositioned(it.positionInRoot().y.toInt())
                cardBounds = it.boundsInRoot()
            }
            .fathomResize()
            .clip(shape)
            // 底气交给外层通栏玻璃（2026-12-18 用户定：输入区做成像顶栏一样的玻璃面板），
            // 这里只留一圈状态描边，不再铺实底把玻璃盖住
            .border(1.dp, edge, shape),
    ) {
        // 点阵波形铺满整张卡（含左边那颗钮的位置），2026-12-02 用户定：
        // 只铺中间那截的话左边永远空一块，看着像没画完
        // 常态用 FathomColors.White（语义是正文前景色：浅色主题里就是黑，深色里是白），
        // 上滑取消才整片转红（2026-12-02 用户定）。别写死 Color.White——
        // 浅色主题的卡片是米白底，白点会直接看不见。
        if (holding && voiceOn) {
            DotWave(
                level = voiceLevel,
                color = if (armed) FathomColors.Red else FathomColors.White,
                modifier = Modifier.matchParentSize(),
            )
        } else if (transcribing) {
            // 松手之后不再写「正在转写…」：同一块屏换成小火球点阵，
            // 一眼能看出还在跑，又不用一行字压住整块波形（2026-12-02 用户定；
            // 2026-12-07 用户定：小火球一颗接一颗从左划到右，尘埃闪完再落）
            DotMeteor(
                color = FathomColors.White,
                modifier = Modifier.matchParentSize(),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                // 卡在听时会加高，内容始终竖向居中，不会贴在顶上
                .align(Alignment.Center)
                // 内边距只留按钮那一圈：文字区自己的内边距由 FathomInput 负责
                .padding(horizontal = FathomSpace.xs, vertical = FathomSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 左槽固定一颗钮：平时是加号，在听时只留等宽占位——
            // 波形已经铺在整张卡底下了，左槽让出位置才不会被按钮挡住
            Box(Modifier.size(BUTTON_EDGE), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = voiceOn || transcribing,
                    transitionSpec = {
                        fadeIn(animationSpec = Motion.fade) togetherWith fadeOut(animationSpec = Motion.fade)
                    },
                    label = "leftSlot",
                ) { listening ->
                    if (listening) {
                        Spacer(Modifier.size(BUTTON_EDGE))
                    } else {
                        FathomIconButtonSlot(
                            contentDescription = if (toolsOpen) "收起工具" else "展开工具",
                            onClick = onToggleTools,
                            edge = BUTTON_EDGE,
                            tint = FathomColors.Accent,
                            // 卡本身已经是玻璃面板，这颗钮走玻璃就是双层叠加：
                            // 组件库按叠层加一档模糊（2026-12-21 用户定）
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
        // 中间就是同一块地方：轻点是输入框（弹输入法），按住不动转成语音条（松手发）。
        // 手势挂在这块的外层、只在 Initial 阶段观察——自己没认定成长按时一个事件都不吃，
        // 输入框照常收下这次点击/拖动；认定成长按才吃掉这一局、收起输入法并开录。
        // 转写中点阵铺满这一屏，这时这块**整块不接输入**（2026-12-02 用户报：
        // 点阵还在走的时候点一下照样弹键盘）。这里把这一局的事件全部吃掉，
        // 输入框收不到点击就不会拿焦点、键盘也就起不来；也不再认长按，免得又开一局录音。
        Box(
            Modifier
                .weight(1f)
                .onGloballyPositioned { gestureOrigin = it.positionInRoot() }
                .pointerInput(transcribing, voiceEnabled) {
                    if (transcribing) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    }
                    if (!voiceEnabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        // 先只等「有没有跨过长按时限」：这期间松手或开始滑动都不算长按，
                        // 一个事件都不消费，输入框那边该怎么响应就怎么响应。
                        val releasedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            var done = false
                            while (!done) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                done = change == null || !change.pressed ||
                                    (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                            }
                            true
                        }
                        if (releasedEarly != null) return@awaitEachGesture
                        // 到这里就是长按成立：收起输入法，原地转成按住说话
                        holding = true
                        armed = false
                        // 取消范围量在这一刻（还是带输入法的布局）就定死：一开录音法盘收起，
                        // 整张卡往下挪，如果每帧拿新位置去比，手指没动也会瞬间落到卡外被判取消
                        val cancelBox = cardBounds.inflate(leaveSlack)
                        android.util.Log.i(
                            "VoiceGesture",
                            "hold start origin=$gestureOrigin down=${down.position} " +
                                "finger=${gestureOrigin + down.position} box=$cancelBox",
                        )
                        Haptics.longPress(view)
                        keyboard?.hide()
                        focusManager.clearFocus()
                        onHoldStart()
                        var cancelled = false
                        var events = 0
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                android.util.Log.i("VoiceGesture", "pointer gone events=$events armed=$armed")
                                cancelled = armed
                                break
                            }
                            // 取消只看一件事：手指整体离开按下时那张输入卡（留 8dp 余量，贴着边不算）
                            val finger = gestureOrigin + change.position
                            val nowArmed = !cancelBox.contains(finger)
                            if (nowArmed != armed) {
                                android.util.Log.i(
                                    "VoiceGesture",
                                    "arm=$nowArmed events=$events finger=$finger " +
                                        "origin=$gestureOrigin local=${change.position} box=$cancelBox",
                                )
                                armed = nowArmed
                                if (nowArmed) Haptics.longPress(view) else Haptics.softTap(view)
                            }
                            if (!change.pressed) {
                                android.util.Log.i(
                                    "VoiceGesture",
                                    "up events=$events armed=$armed finger=$finger " +
                                        "origin=$gestureOrigin local=${change.position}",
                                )
                                cancelled = armed
                                change.consume()
                                break
                            }
                            change.consume()
                            events++
                        }
                        holding = false
                        armed = false
                        onHoldEnd(cancelled)
                    }
                },
        ) {
            if (holding && voiceEnabled) {
                // 已认定成语音：这块原位换成语音条，不再走输入框
                HoldToTalkBar(
                    listening = voiceOn,
                    armed = armed,
                    text = voiceText,
                )
            } else {
                FathomInput(
                    state = state,
                    // 点阵在走的时候整框不接输入：挡在前面的手势层在 Main 阶段才收到事件，
                    // 那时输入框已经把焦点拿走、键盘也弹起来了。禁用它才真的点不动
                    enabled = !transcribing,
                    // 转写中不摆任何字：这一屏交给点阵，占位提示也不留（2026-12-02 用户定）
                    placeholder = if (transcribing) "" else placeholder,
                    // 卡片已经是底色了，输入框自己再铺一层实底就成了「卡中卡」
                    glass = false,
                    fill = Color.Transparent,
                    // 卡片顶边到按钮条之间不再留 12dp：单行时整块高出一截，看着像空了一块
                    verticalPadding = FathomSpace.sm,
                    onImeSend = onSend,
                    // 语音回填的文字常常超过一屏：焦点被收掉了，光标不会自己把视图带下去，
                    // 只能在这里钉住末尾，否则用户看到的永远是最早那一行（2026-12-02 用户报）
                    pinToEnd = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        // 在听、转写中右侧都不挂发送按钮（2026-12-02 用户定）：这两段都还没到
        // 「可以发」的时候，摆一颗只会抢走点阵的宽度；空出来的地方正好让点阵铺到卡边。
        if (!voiceOn && !transcribing) {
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
}

/** 底栏三颗钮共用一档尺寸：一样大、一样高，看着才是排在一起的。 */
private val BUTTON_EDGE = 40.dp

private val BUTTON_ICON = 20.dp

/**
 * 按住说话条空着时给的提示：这里不是打字框，按住就能说。
 * 2026-12-02 用户点名——能长按说话时不要显示「发消息」，要显示能说话的提示。
 */
private const val HOLD_TO_TALK_HINT = "按住说话，松手发送"

/**
 * 按住说话条（2026-12-02 用户定）：
 * 它只是这一局的「显示面」——手势认在卡片那层（[ChatComposerCard]），
 * 长按成立后这块原地替换掉输入框，抬起手指就地换成发送。
 *
 * 形态与输入框完全一致：一行高、同一处内边距，替换时不改变整块高度。
 * 按住期间整条铺一层点阵波形（[DotWave]），字压在它上面照常滚动。
 *
 * 说的话超过一行时，这条永远停在**最新那句**上（2026-12-02 用户定）：
 * 横向滚动挂在这条上、每次文本变化就贴到最右，看到的是刚说出来的字，
 * 而不是最早那一行；想看前面还可以自己往回划。
 *
 * 撤回照微信那种做法：按住往上一滑 → 整片点阵由白转红，松手就整段丢掉，
 * 既不发送也把这一次识别出来的字撤掉（2026-12-02 用户定：不再显示「松开 取消」文字）。
 * 滑回原位再松手又恢复成发送——改主意不用先松手。
 * [armed] 由手势那一层传下来，这里不接任何指针事件：两层各认一套就会互相抢。
 */
@Composable
private fun HoldToTalkBar(
    listening: Boolean,
    armed: Boolean,
    text: String,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.xs)
            .clip(RoundedCornerShape(FathomRadius.pill))
            // 在听时自己不铺底：点阵波形画在整张卡底下，这里再盖一层就把点挡掉了
            .background(Color.Transparent)
            // 与 FathomInput 同档：单行时两块高度一模一样，替换不跳
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm),
    ) {
        // 字数超过一行时贴住最新：横向滚动条每次文本变化都滚到最右，
        // 看到的是刚说出来的那句；想回看前面可以自己往回划。
        val barScroll = rememberScrollState()
        // 上滑取消不再显示「松开 取消」文字（2026-12-02 用户定）：
        // 波形变红就是提示，再压一行字只会挡住点阵
        val line = when {
            armed -> " "
            listening -> text
            else -> HOLD_TO_TALK_HINT
        }
        val tint = FathomColors.Muted
        LaunchedEffect(line, barScroll.maxValue) {
            // maxValue 是布局之后才知道的，所以要把它也当键，直到真的溢出才滚得动
            if (barScroll.maxValue > 0) barScroll.scrollTo(barScroll.maxValue)
        }
        Row(
            Modifier.horizontalScroll(barScroll),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                // 空串会被当成 0 高，这一行跟着塌下去；留一个空格撑住与输入框同高
                text = line.ifEmpty { " " },
                style = MaterialTheme.typography.bodyMedium,
                color = tint,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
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
    // 整列一入一出（2026-12-02 用户定）：不做高度伸缩，整列共用一个弹簧进度，
    // 从加号那一侧顶上来、放大到位。注意进度**不能**乘到整列的 alpha 上——
    // 那会给整列套一层离屏图层，玻璃的 backdrop 糊底在离屏图层里会丢掉圆角裁剪，
    // 露出方角（用户原话「玻璃框展示出来的时候没有圆角」）。所以：
    // 整列只做位移＋缩放，淡入淡出交给每颗钮自己的玻璃（FathomGlassSurface.fade）。
    val enter by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = Motion.spatial,
        label = "toolTrayInOut",
    )
    // 收完就整列不参与布局与命中，收起时不会留一块透明区域吃掉点击
    if (enter <= 0f) return
    Column(
        // 这一列圆钮的中轴要与加号的中轴重合（2026-12-02 用户定）：
        // 加号中心 = 页边距 + 卡片内边距 + 半颗卡钮；圆钮比卡钮小一档，
        // 起点要再补上两者半径之差，否则整列会比加号偏左一截
        modifier
            .graphicsLayer {
                // 从底边（加号那一侧）长出来：位移 8dp + 纵向 0.88→1 的缩放
                translationY = (1f - enter) * 8.dp.toPx()
                val scale = 0.88f + 0.12f * enter
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, 1f)
            }
            .padding(
                start = FathomSpace.pageEdge + FathomSpace.xs + (BUTTON_EDGE - FathomSpace.huge) / 2,
            ),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
    ) {
        // 拍照在最上面（2026-11-18 用户定）：随手拍一张就是最常用的那一档
        ComposerToolButton(R.drawable.ic_camera, "拍照", onCamera, fade = { enter })
        ComposerToolButton(R.drawable.ic_file_image, "图片", onImage, fade = { enter })
        ComposerToolButton(R.drawable.ic_file_doc, "文件", onFile, fade = { enter })
    }
}

/**
 * 输入框左侧工具区里的一个圆钮：与加号同尺寸（32dp）、图标 18dp。
 *
 * 只承接「图片／文件」这类一次性动作，点完就把工具区收起；模式切换有自己的状态，不走这里。
 */
@Composable
internal fun ComposerToolButton(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    fade: () -> Float = { 1f },
) {
    FathomIconButtonSlot(
        contentDescription = label,
        onClick = onClick,
        edge = FathomSpace.huge,
        tint = FathomColors.Accent,
        // 浮在正文上的一列小圆钮：跟抽屉里一样走玻璃（2026-11-22 用户定，
        // 2026-12-02 再次确认保留玻璃面板）。进出场靠玻璃自己的强度推进，不套图层透明度
        fade = fade,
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
        // 不做玻璃（2026-12-02 用户定）：这块小面积里玻璃的雾只会把卡面糊成
        // 一块发白的实心圆，看着像贴了张纸
        glass = false,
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
