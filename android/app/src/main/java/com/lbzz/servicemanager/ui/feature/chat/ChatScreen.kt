package com.lbzz.servicemanager.ui.feature.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lbzz.guard.components.FathomBackToBottom
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawerHandleWidth
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomGlassSurface
import com.lbzz.guard.components.FathomRim
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.FathomTopBar
import com.lbzz.guard.components.LocalFathomBackdrop
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomOverflowFade
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Motion
import com.lbzz.guard.components.ScrollPause
import com.lbzz.guard.components.FoldLightField
import com.lbzz.guard.components.fathomBackdropSource
import com.lbzz.guard.components.prewarmMarkdown
import com.lbzz.guard.components.rememberFathomBackdrop
import com.lbzz.guard.components.springIn
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.data.ChatApi
import com.lbzz.servicemanager.ui.data.ChatEvent
import com.lbzz.servicemanager.ui.data.ChatSnapshot
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.TaskNotifyService
import com.lbzz.servicemanager.ui.data.body
import com.lbzz.servicemanager.ui.data.parseModels
import com.lbzz.servicemanager.ui.components.LinkDownloadBar
import com.lbzz.servicemanager.ui.feature.quota.ModelsCache
import com.lbzz.servicemanager.ui.feature.quota.TopQuota
import com.lbzz.servicemanager.ui.feature.quota.refreshModelsCache
import com.lbzz.servicemanager.ui.shell.AgentMode
import com.lbzz.servicemanager.ui.shell.ChatAgenda
import com.lbzz.servicemanager.ui.shell.GuardSettings
import com.lbzz.servicemanager.ui.shell.LocalGuardNav
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.sin

/** 压缩完成后用量会大幅回落：按当前用量估一个偏低的目标水位，等清单刷新后再校正。 */
private fun estimatedCompactPct(current: Int, threshold: Int): Int {
    if (current <= 1) return current.coerceAtLeast(0)
    val cap = (threshold / 2).coerceAtLeast(1)
    return (current / 4).coerceIn(1, cap).coerceAtMost(current)
}

/** 顶栏水位以设置里的自动压缩阈值为满格：原始占用到线就是 100%。 */
private fun gaugePctOf(contextPct: Int?, threshold: Int): Float? {
    if (contextPct == null) return null
    if (threshold <= 0) return 0f
    return (contextPct * 100f / threshold).coerceIn(0f, 100f)
}

/** 重连退避：首轮 300ms 逐次翻倍封顶 4 秒，带 0~150ms 抖动避免多端同时撞车。 */
private fun reconnectDelayMs(retry: Int): Long {
    val base = (300L shl retry.coerceAtMost(4)).coerceAtMost(4_000L)
    return base + kotlin.random.Random.nextLong(0L, 150L)
}

/**
 * 聊天页骨架：顶栏、消息流、提问卡、附件条、输入行的装配，以及发送/停止/答题这些用户动作。
 *
 * 2026-11-26 审计按功能点拆开（同一包内，行为不变）：
 * - ChatStream.kt 行模型与会话状态、SSE 事件归并
 * - ChatMessage.kt 消息流渲染
 * - ChatCards.kt 权限卡与提问卡
 * - ChatComposer.kt 输入区与工具托盘
 * - ChatPickers.kt 模型选择浮层
 * - ChatContextTray.kt 顶栏上下文用量与主动压缩按钮抽屉
 */
/**
 * 聊天页。
 *
 * [showDrawerButton] 是页面顶栏自己的抽屉按钮（老做法，默认还留着）；
 * 方寸改成侧栏外沿的把手后传 false。手机上把手浮在页面最左侧，[handleInset] 为 true 时
 * 顶栏给它让出宽度，标题正好落在把手右边（2026-11-17 用户定）。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    modifier: Modifier = Modifier,
    onOpenDrawer: () -> Unit = {},
    showDrawerButton: Boolean = true,
    handleInset: Boolean = false,
) {
    val context = LocalContext.current
    // lite（Windows 子机）没有语音识别：不显示语音入口，长按输入框只当普通文本操作。
    val voiceEnabled = !GuardChannel.isLite(context)
    val nav = LocalGuardNav.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val chatResumed = remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { chatResumed.value = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { chatResumed.value = false }
    val scope = rememberCoroutineScope()
    val chat = remember { ChatSession() }
    val listState = rememberLazyListState()
    // 玻璃采样源：消息区录一次，「回到最新」那枚玻璃取正下方的一段来透出（见 FathomGlass）
    // 页面录区优先用外壳提供的根录区，抽屉/浮层和聊天页的玻璃共用同一份 source
    val inheritedBackdrop = LocalFathomBackdrop.current
    val ownBackdrop = rememberFathomBackdrop()
    val glassBackdrop = inheritedBackdrop ?: ownBackdrop
    // 跟随=锁存开关：滑到真底就打开，用户把内容滑离底部就关。程序化落底期间不按位置改开关。
    var follow by remember { mutableStateOf(true) }
    val autoScrollDepth = remember { java.util.concurrent.atomic.AtomicInteger(0) }
    // 底部玻璃输入区的实测高度（含底部小条与导航栏留白）：列表下内边距按它走
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }

    /**
     * 滚到真底（旧版 force 路径同口径）：大额滚动让列表自己钳到该帧滚动范围的真底，
     * 隔一帧再补一次，接住这期间又长出来的内容。
     * 不用 scrollToItem：一是 LazyColumn 的索引空间是 chatItems、拿 chat.lines 的序号会越界，
     * 二是末行比视口高时顶对齐只能跟到这一行的开头，永远差一截（旧版踩过的根因）。
     */
    suspend fun scrollToBottom() {
        autoScrollDepth.incrementAndGet()
        follow = true
        try {
            repeat(2) {
                runCatching { listState.scrollBy(1_000_000f) }
                withFrameNanos { }
            }
        } finally {
            autoScrollDepth.decrementAndGet()
        }
    }
    // 滚动让位：拖动/惯性中不落流式正文、点阵球与呼吸行停帧，帧预算整块给列表
    val scrollGate = remember { ScrollGate() }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            ScrollPause.chat(scrolling)
            scrollGate.set(scrolling)
        }
    }
    // 分组只在行增删（结构变化）时重算：读的是 role 与行数，不读正文，
    // 流式 delta 落盘不会带着整张列表重建。
    val chatItems by remember { derivedStateOf { groupChatItems(chat.lines) } }

    // 逐字流式时正文每帧都在变长：只靠 90ms 一次的整段位移，末尾会一直挂在视口外，
    // 逐字就白做了。跟随状态下每帧补一点，只补超出视口的那一截（不打断手势）。
    // 只在「最后一条是助手正文」时起帧循环：跑工具/思考时不空转，省掉整轮无谓唤醒。
    val streamTail by remember {
        derivedStateOf { chat.busy && chat.lines.lastOrNull()?.role == "assistant" }
    }
    LaunchedEffect(streamTail) {
        if (!streamTail) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            if (!follow || listState.isScrollInProgress) continue
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: continue
            // 悬浮输入卡盖住的那截不算可见区：真实底是视口下沿再扣掉底部内容内边距
            val visibleBottom = info.viewportEndOffset - info.afterContentPadding
            val overflow = last.offset + last.size - visibleBottom
            if (overflow > 0) {
                autoScrollDepth.incrementAndGet()
                try {
                    listState.scrollBy(overflow.toFloat() + 1f)
                } finally {
                    autoScrollDepth.decrementAndGet()
                }
            }
        }
    }

    val input = rememberTextFieldState("")
    val drafts = remember { mutableStateMapOf<String, String>() }

    var sessions by remember { mutableStateOf<List<ChatSessionMeta>>(emptyList()) }
    var sessionsLoaded by remember { mutableStateOf(false) }
    var sessionsError by remember { mutableStateOf<String?>(null) }
    var histPages by remember { mutableStateOf(0) }
    var loadingOlder by remember { mutableStateOf(false) }
    var userSelected by remember { mutableStateOf(false) }
    var missingSid by remember { mutableStateOf<String?>(null) }
    var missingCount by remember { mutableStateOf(0) }
    var sessionGonePending by remember { mutableStateOf(false) }
    // 点了别的设备的会话：先切设备，等设备切换 effect 换完运行态再打开
    var pendingOpen by remember { mutableStateOf<ChatSessionMeta?>(null) }

    var running by remember { mutableStateOf<Set<String>>(emptySet()) }
    var waiting by remember { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var compacting by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 发送前等额度状态查清：避免刚进页就点发送，过期模型漏过拦截直接发出去
    var quotaChecking by remember { mutableStateOf(false) }
    var forking by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleting by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 正在上锁/解锁的会话：连点不重复发请求
    var locking by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 正在归档/取消归档的会话：连滑不重复发请求
    var archiving by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 从归档里临时拉回普通列表的会话（旧会话靠日期归进归档，取消归档接口动不了它的时间）
    var restored by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 用户锁住的会话：来自会话清单回包的 lockedSessions（深夜提炼保留原文）
    var locks by remember { mutableStateOf<Set<String>>(emptySet()) }

    var notice by remember { mutableStateOf<String?>(null) }
    // 排队收件箱（2026-11-30）：任务在跑时再发的一条消息排在 serve 侧，轮次跑完才投递。
    // 这是引擎侧真相的镜像：箱里有就列出来、允许撤销，投出去就没了，所以每次事件落定后重读一次。
    var queued by remember { mutableStateOf<List<QueuedMessage>>(emptyList()) }
    // 正在撤销的排队 id：箱里那条消失可能是我自己撤的，不能当成「已投递」补气泡
    var cancellingQueued by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 有过排队消息被投递：轮次收尾时要拿历史对齐一次（本地补的气泡换成引擎原文）
    var queuedDelivered by remember { mutableStateOf(false) }
    // 上一轮收尾那一刻的行数：投递的排队气泡要插在这里（之后长出来的行属于下一轮）
    var queuedAt by remember { mutableStateOf(0) }
    // 已经补过用户气泡的排队 id：busy/idle 各触发一次重读，别补两遍
    var queuedShown by remember { mutableStateOf<Set<String>>(emptySet()) }
    var reconnecting by remember { mutableStateOf(false) }
    // 首屏加载：快照 + 会话清单 + 最近一页正文取齐之前不画消息区。
    // 这样打开时不会先空一帧、再随着回包逐块跳出来，加载中由消息区的整屏折光顶着。
    var booting by remember { mutableStateOf(true) }
    // 换会话落底遮罩：历史是按「最旧→最新」装进列表的，第一帧必然停在顶部，
    // 再补一次滚到底，就成了「先看到最旧的消息、一闪又跳到最新」。
    // 落底完成前先把列表藏着，装好并落到底再露出来（2026-12-02 用户报）。
    var landing by remember { mutableStateOf(false) }
    // 换会话加载遮罩：折光翻浪，外观跟空态同一套折面；落底完成才整屏淡掉。
    // orbShown 一直留到淡出播完，不然折光会在半路被撤掉。
    var orbShown by remember { mutableStateOf(false) }
    var orbLoading by remember { mutableStateOf(false) }
    // 开始淡掉了：内容可以在这时露脸，不必等折光完全消失
    var orbCollapsed by remember { mutableStateOf(false) }
    // 事件流的重建键：值一变，LaunchedEffect(streamGen) 整条重连（回前台补数时用）
    var streamGen by remember { mutableStateOf(0) }
    // 回前台补数正在跑：避免 resume 连发两次拉两份历史
    var resuming by remember { mutableStateOf(false) }
    // 输入框左侧工具区展开态：拍照/图片/文件三个圆钮从加号上方长出（2026-11-18 用户定）
    var toolsOpen by remember { mutableStateOf(false) }

    // ---- 语音输入（2026-12-01 用户定）----
    // 手机上只录音，松手整段上传给电脑上的 whisper 转写（2026-12-02 用户定）。
    var voiceOn by remember { mutableStateOf(false) }
    // 松手之后到出字之前（上传 + 电脑转写 + 校对，通常 4~8 秒）：麦克风已经停了，
    // 但还在这条链路上跑，提示语要说「正在转写」，别让人以为还在听（2026-12-02）
    var voiceBusy by remember { mutableStateOf(false) }
    var voiceMs by remember { mutableIntStateOf(0) }
    // 实时音量 0~1：左边那颗钮上的声波照它起伏，静音就落回去（2026-12-02）
    var voiceLevel by remember { mutableFloatStateOf(0f) }
    var mic by remember { mutableStateOf<VoiceInput.Mic?>(null) }
    // 点了麦克风就 +1：整段录音放在下面的 LaunchedEffect 里，权限刚给完也算一次触发
    var voiceArm by remember { mutableIntStateOf(0) }
    // 当前录音轮次：上一轮取消后的收尾是异步的，只有最新一轮才允许清界面状态，
    // 否则迟到的 finally 会把用户紧接着开的下一轮一起关掉（2026-12-02 用户报）
    var voiceRun by remember { mutableIntStateOf(0) }
    // 开录那一刻输入框里的原文：发送时与识别结果拼成一条
    var voiceBase by remember { mutableStateOf("") }
    // 这一次说出来的字只放这里给语音条显示，不写进输入框（2026-12-02 用户定：
    // 说完直接发，别先落到框里再发）；松手发送走的是这份文本
    var voiceText by remember { mutableStateOf("") }
    // 输入不再分「打字/说话」两档（2026-12-02 用户定，取代键盘↔语音切换钮）：
    // 中间那块轻点就弹输入法，按住不动就转成按住说话、松手即发。
    // 这一次录音是按住说话触发的：松手后要自动发出去，而不是把字留在框里
    var sendAfterVoice by remember { mutableStateOf(false) }
    // 手指是否还按在那条上：按下置真、抬起置假。
    // 录音真正开起来之前（等权限、开麦克风）就抬手的话，靠它把这次录音直接作废。
    var holding by remember { mutableStateOf(false) }
    // 这一轮是不是「按住说话」起的：抬手时要作废（按太短、权限还没给就松手），
    // 不再有「点话筒开始/点话筒结束」那条路径，所以恒为真。
    var holdRequested by remember { mutableStateOf(false) }
    // 按下的时刻：按得太短（误触）就整轮作废，把输入框恢复成按住前的样子
    var holdStartAt by remember { mutableLongStateOf(0L) }
    var discardVoice by remember { mutableStateOf(false) }
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    // 权限：没给过就申请，给了就在同一轮里直接开录，不用让用户再点一次
    val micPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        micGranted = granted
        if (!granted) notice = "没给麦克风权限，没法语音输入"
    }

    fun stopVoice() {
        mic?.stopped = true
    }

    // 按住说话松手后要立刻发出去，但 send() 定义在下面：
    // 本地函数必须先声明后使用，这里留一个引用，等 send 定义处回填。
    // LaunchedEffect/事件回调都在组合结束后才跑，那时引用已经填好了。
    // 参数：这次要发的文本 + 开录时那条会话的 id（转写期间切走也发回原来那条）。
    var sendNow: (String, String?) -> Unit = { _, _ -> }
    // 停止后残留的排队消息要自动塞回输入框再发出去，引用在 send() 定义处回填
    var resumeStuckQueued: () -> Unit = {}
    // 点了麦克风就走一遍：权限 → 边录边识别 → 逐字回填。整段在 LaunchedEffect 里，
    // 离开页面它被取消，listen 的 finally 会 stop + release，不会留着 AudioRecord 占住麦克风。
    LaunchedEffect(voiceArm, micGranted) {
        if (voiceArm == 0) return@LaunchedEffect
        val run = ++voiceRun
        if (!VoiceInput.available(context)) {
            notice = "语音输入要连上电脑才能用：先确认手机和守护在同一网络"
            return@LaunchedEffect
        }
        if (!micGranted) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return@LaunchedEffect
        }
        val opened = VoiceInput.open()
        if (opened == null) {
            notice = "麦克风被占用，稍后再试"
            return@LaunchedEffect
        }
        mic = opened
        // 开麦前就已经上滑取消了：这一轮从一开始就作废，别再录也别再传
        opened.discard = discardVoice
        // 等权限期间手指已经抬起来了（点一下就走）：这一轮直接作废，别白占麦克风。
        // 第一次用会走权限弹窗，回来时手指早松了，必须提示再按一次，否则看着就是「没反应」。
        if (holdRequested && !holding) {
            opened.stopped = true
            sendAfterVoice = false
            notice = "按住说话，说完再松手"
        }
        voiceMs = 0
        voiceLevel = 0f
        voiceText = ""
        // 这一段话认开录时停着的那条会话：转写要一两秒，期间切走了也不能改口
        val voiceSessionId = chat.sessionId
        voiceBase = input.text.toString()
        voiceOn = true
        val prefix = if (voiceBase.isBlank() || voiceBase.last().isWhitespace()) {
            voiceBase
        } else "$voiceBase "
        try {
            val ticker = launch {
                while (voiceOn) {
                    voiceMs = opened.elapsedMs
                    voiceLevel = opened.level
                    delay(60)
                }
            }
            // 识别不出来时要说出原因（麦克风被占、模型坏了），不能只是「按了没反应」
            var voiceProblem: String? = null
            VoiceInput.listen(
                context,
                opened,
                onProblem = { voiceProblem = it },
            )
            ticker.cancel()
            // 按住说话松手了，看抬手那一刻是哪一种：
            // - 上滑取消：这一次说的字整段丢掉，输入框里原有的草稿原样留着，不发送；
            // - 正常松手：识别结果直接发出去，不再「先落进输入框再点发送」（2026-12-02 用户定）。
            if (discardVoice) {
                notice = null
            } else if (sendAfterVoice) {
                sendAfterVoice = false
                val finalText = (prefix + voiceText).trim()
                if (finalText.isNotBlank()) {
                    // 直接把这段识别结果交给 send()，不经过输入框
                    sendNow(finalText, voiceSessionId)
                } else {
                    // 一个字都没识别出来：给一句准话，别让人对着空框猜
                    notice = voiceProblem ?: "没听清，再说一遍"
                }
            } else if (voiceProblem != null) {
                notice = voiceProblem
            }
        } finally {
            // 只让最新一轮清界面状态：上一轮取消后的收尾是异步的，可能晚于下一轮开始；
            // 那时若照样清空，就会把刚开的新一轮一起关掉（2026-12-02 用户报的强制取消）
            if (voiceRun == run) {
                voiceOn = false
                voiceBusy = false
                voiceText = ""
                sendAfterVoice = false
                holdRequested = false
                discardVoice = false
            }
            if (mic === opened) mic = null
        }
    }
    // 顶栏模型浮层（2026-11-25 用户定）：点顶栏模型名就地弹面板，不进「模型」页；
    // 面板要贴在模型名正下方，所以把那一格的根坐标量下来，按页面级 Box 的坐标系摆。
    var modelPickerOpen by remember { mutableStateOf(false) }
    var pickerLeftPx by remember { mutableIntStateOf(0) }
    var pickerBottomPx by remember { mutableIntStateOf(0) }
    // 顶栏上下文水位：正常跟随 contextPct；压缩中先缓慢落到预估位置，结束后等清单刷新再校正
    var gaugeTarget by remember { mutableStateOf<Float?>(0f) }
    var compactStartPct by remember { mutableIntStateOf(-1) }
    var gaugeSession by remember { mutableStateOf<String?>(null) }
    val gaugeLevel = remember { Animatable(0f) }
    var pageLeftPx by remember { mutableIntStateOf(0) }
    var pageTopPx by remember { mutableIntStateOf(0) }
    var pageWidthPx by remember { mutableIntStateOf(0) }
    // 气泡长按弹出的玻璃操作面板：记住被长按的那一行与它在根坐标系里的矩形
    var bubbleMenuOpen by remember { mutableStateOf(false) }
    var bubbleMenuLine by remember { mutableStateOf<Line?>(null) }
    var bubbleMenuAnchor by remember { mutableStateOf<BubbleAnchor?>(null) }
    val density = LocalDensity.current
    val lastEventAt = remember { mutableLongStateOf(System.currentTimeMillis()) }

    // 订阅设备版本：切 Mac/Windows 后会话清单、模型清单都要重新按新设备读。
    val deviceRevision = GuardChannel.revision
    var modelCatalog by remember { mutableStateOf<com.lbzz.servicemanager.ui.data.ModelCatalog?>(null) }
    var catalogDevice by remember { mutableStateOf(GuardChannel.activeId(context)) }
    // 落盘那份（chat_model prefs）= 新对话的默认；同步灌进进程内状态（不能等 LaunchedEffect，
    // 否则首帧顶栏会空一下），之后每次在新对话里选模型再同步更新
    remember {
        ChatModelSelection.loadFallback(readDefaultSelection(context), readVariant(context))
    }
    // 本进程里每个会话最近一次手选的模型（还没发消息时也记住，切走再回来不丢）
    val sessionPicks = remember { mutableStateMapOf<String, Pair<Pair<String, String>, String?>>() }
    // 打开会话时拿到的引擎口径模型（provider, model, variant）——等模型库到了再翻成分组 id
    var sessionModelRaw by remember { mutableStateOf<Triple<String, String, String?>?>(null) }

    /**
     * 本会话发送时该带哪个模型（2026-12-02 用户定：各会话各用各的）。
     *
     * 优先本进程手选/已翻好的分组 id；其次守护回的会话模型原文（引擎口径，守护认）；
     * 都没有（新对话、或守护老版本）才用落盘默认。
     */
    fun sendSelection(): Pair<String, String>? {
        if (chat.sessionId != null) {
            ChatModelSelection.current?.let { return it }
            sessionModelRaw?.let { (p, m, _) -> return p to m }
        }
        val saved = ChatModelSelection.effective
        return modelCatalog?.effectiveSelection(saved?.first, saved?.second) ?: saved
    }

    /** 本会话发送时的思考档位；会话原文那段档位也照带（守护按模型自己认档）。 */
    fun sendVariant(selected: Pair<String, String>?): String? {
        val picked = ChatModelSelection.effectiveVariant
        val raw = if (ChatModelSelection.current == null) sessionModelRaw?.third else null
        val v = picked ?: raw ?: return null
        val supported = modelCatalog?.variantsOf(selected?.first ?: "", selected?.second ?: "")
        return if (supported.isNullOrEmpty() || v in supported) v else null
    }

    val bufferedEvents = remember { mutableListOf<ChatEvent>() }

    fun saveDraft() {
        drafts[chat.sessionId ?: ""] = input.text.toString()
    }

    fun restoreDraft() {
        input.setTextAndPlaceCursorAtEnd(drafts[chat.sessionId ?: ""].orEmpty())
    }

    fun resetToNew() {
        saveDraft()
        chat.clear(null)
        landing = false
        histPages = 0
        loadingOlder = false
        queued = emptyList()
        queuedAt = 0
        queuedShown = emptySet()
        // 新对话没有自己的模型：顶栏与发送回落到落盘偏好（上次的选择）
        sessionModelRaw = null
        ChatModelSelection.clear()
        input.setTextAndPlaceCursorAtEnd(drafts[""].orEmpty())
    }

    /**
     * 读一次排队收件箱（引擎侧真相，本地那份只是镜像）。
     * 不看本地忙闲：箱里有东西就该列出来让人能撤；投出去 serve 就把它删了，这里自然空。
     * 读失败不动已有列表（多半是抖动，别让待发条忽然消失）。
     */
    suspend fun refreshQueued() {
        val sid = chat.sessionId
        if (sid == null) {
            queued = emptyList()
            return
        }
        val rows = runCatching { ChatExtras.inbox(sid) }.getOrNull() ?: return
        if (chat.sessionId != sid) return
        // 上一条排队的从箱里没了：要么被投递（轮次跑完自动取走），要么是我刚撤销。
        // 投递要在正文里补一行用户气泡，否则下一轮回复前面空着、看不出是谁在说话。
        // 两次刷新可能同时看到同一批消失（busy 与 idle 各触发一次），补过的 id 记下来去重。
        val gone = queued.filter { old ->
            old.id.isNotBlank() && rows.none { it.id == old.id } &&
                old.id !in cancellingQueued && old.id !in queuedShown
        }
        if (gone.isNotEmpty()) {
            // 投递的行按原顺序补进正文：同一轮可能排了好几条，顺序不能乱。
            // 插位：投递发生在上一轮收尾那一刻，之后新长出来的行属于下一轮，
            // 气泡得插在新一轮回复前面，顺序才是「问 → 答」。
            // 基准是上一轮收尾时的行数（[queuedAt]），不按 key 猜；没记过（中途打开会话）就落底
            val at0 = if (queuedAt <= 0) chat.lines.size else queuedAt.coerceAtMost(chat.lines.size)
            // 分界处那条「—— 已结束 ——」属于刚结束的那一轮：新消息来了它就退场，
            // 否则「已结束」会压在提问上面（与手动发消息同一条规矩）
            val at = if (at0 > 0) {
                val prev = chat.lines[at0 - 1]
                if (prev.role == "note" && prev.text == "—— 已结束 ——") {
                    chat.lines.removeAt(at0 - 1)
                    at0 - 1
                } else {
                    at0
                }
            } else {
                at0
            }
            val added = ArrayList<Line>()
            gone.forEach { item ->
                val tags = item.files.joinToString("\n") { (name, path) ->
                    ChatExtras.attachTag(name, image = ChatAttachments.isImageName(name), path = path)
                }
                val body = when {
                    item.files.isEmpty() -> item.text
                    item.text.isBlank() -> tags
                    else -> "${item.text}\n$tags"
                }
                if (body.isBlank()) return@forEach
                added.add(Line("queued:${item.id}", "user", body, msgId = item.id))
            }
            if (added.isNotEmpty()) {
                chat.lines.addAll(at, added)
                chat.freshKeys += added.map { it.key }
                queuedShown = queuedShown + added.map { it.key.removePrefix("queued:") }.toSet()
            }
            // 投递后引擎用的是它自己的原文（可能带附件标记），收尾时按历史对齐一次
            queuedDelivered = true
            scope.launch { scrollToBottom() }
        }
        queued = rows
    }

    /**
     * 任务在跑时再发一条：排进 serve 的收件箱（delivery=queue），当前轮跑完自动投递。
     *
     * 为什么不在本地攒着：收件箱是引擎侧真相，轮次一结束就按序投递，
     * 端上杀掉重开也还在；本地列表只是它的镜像（[refreshQueued]）。
     * 这条不进正文气泡——它还没说出去，先挂在输入框上方「待发」那一行；
     * 投递后正文由事件流与收尾时的历史回填接上。
     */
    fun queueSend(text: String, ready: List<ChatAttachment>) {
        val sid = chat.sessionId
        if (sid == null) {
            // 新会话还在等 id：那条走的是正常发送链，这里不会发生
            notice = "会话还没建好，稍后再发"
            return
        }
        input.clearText()
        drafts.remove(sid)
        toolsOpen = false
        scope.launch {
            runCatching {
                ChatExtras.prompt(
                    text = text,
                    sessionId = sid,
                    files = ready,
                    provider = null,
                    model = null,
                    delivery = "queue",
                )
            }.onSuccess {
                if (ready.isNotEmpty()) ChatAttachments.removeAll(ready)
                refreshQueued()
            }.onFailure { error ->
                // 排不进去就把话还回输入框，别让人以为已经发出去了
                val tags = ready.joinToString("\n") {
                    ChatExtras.attachTag(it.name, image = it.image, path = it.macPath, url = it.refUrl)
                }
                val back = when {
                    ready.isEmpty() -> text
                    text.isEmpty() -> tags
                    else -> "$text\n$tags"
                }
                input.setTextAndPlaceCursorAtEnd(back)
                notice = "排队失败：${error.message ?: "守护没回应"}"
            }
        }
    }

    /** 撤销一条还没投递的排队消息。 */
    fun cancelQueued(item: QueuedMessage) {
        val sid = chat.sessionId ?: return
        // 先记下「这是我撤的」：否则下一次刷新看到它不见了，会当成已投递补一行气泡
        cancellingQueued = cancellingQueued + item.id
        scope.launch {
            runCatching { ChatExtras.cancelQueued(sid, item.id) }
                .onSuccess { refreshQueued() }
                .onFailure { notice = "撤销失败：${it.message ?: "守护没回应"}" }
            cancellingQueued = cancellingQueued - item.id
        }
    }

    /** 顶栏右上角「新对话」：与抽屉里点新建同一条路，先存草稿再清当前会话。 */
    fun newChat() {
        userSelected = true
        resetToNew()
    }

    // 删除会话后要让清单重拉：openSession 定义在前，用 holder 前向接住（局部函数不能前向引用）
    var refreshSessions: (Boolean) -> Unit = {}

    /** 把快照里的待答提问按会话落到端上：事件流只推增量，进程被杀/回前台/切会话都会漏。 */
    fun applyPending(sid: String, snap: ChatSnapshot) {
        chat.pending = snap.pending.filter { it.sessionId == sid }
        if (chat.pending.isNotEmpty()) {
            waiting = waiting + (sid to chat.pending.map { it.requestId }.toSet())
        }
    }

    fun openSession(meta: ChatSessionMeta, byUser: Boolean = true) {
        val owner = meta.deviceId
        val currentDevice = GuardChannel.activeId(context)
            .ifBlank { GuardChannel.activeDevice(context).id }
        if (owner.isNotBlank() && owner != currentDevice) {
            pendingOpen = meta
            GuardChannel.selectDevice(context, owner)
            return
        }
        if (nav.stack.isEmpty()) TaskNotifyService.markSessionViewed(context, meta.id)
        if (byUser) userSelected = true
        if (chat.sessionId == meta.id && chat.lines.isNotEmpty()) return
        saveDraft()
        chat.clear(meta.id)
        // 换会话先把上一条会话的待发条清掉：否则它"从箱里消失"会被当成已投递，
        // 把别人会话的话补进当前正文
        queued = emptyList()
        queuedAt = 0
        queuedShown = emptySet()
        chat.title = meta.title
        // 模型跟着会话走（2026-12-02 用户定：每个会话各用各的模型）：
        // 本进程里手选过就用手选的那份，否则用守护回的会话模型；都没有才回落到落盘默认。
        val picked = sessionPicks[meta.id]
        if (picked != null) {
            ChatModelSelection.bind(meta.id, picked.first, picked.second)
        } else {
            ChatModelSelection.bind(meta.id, null)
            sessionModelRaw = meta.model?.let { (p, m) -> Triple(p, m, meta.variant) }
            // 模型库已经到了就当场翻成分组 id（还没到就等 LaunchedEffect 再兜一次）
            meta.model?.let { (p, m) ->
                modelCatalog?.sessionSelection(p, m)?.let { sel ->
                    ChatModelSelection.update(sel, meta.variant)
                }
            }
        }
        // 模式按钮跟着会话走：每个会话的 agent 是它自己的（守护 sessions 回包带 agent）
        GuardSettings.syncAgentMode(meta.id, meta.agent)
        chat.loading = true
        landing = true
        restoreDraft()
        scope.launch {
            val result = runCatching {
                // 整段全取（2026-11-20 用户定：不再限制三轮，全部展示）
                ChatExtras.historyPage(meta.id, 0, keepRunning = running.contains(meta.id))
            }
            result.onSuccess { page ->
                if (chat.sessionId != meta.id) return@onSuccess
                chat.resetLines()
                histPages = 1
                if (page.older > 0) {
                    chat.lines.add(
                        Line(
                            "loadmore:${System.nanoTime()}",
                            "loadmore",
                            "加载更早（还有 ${page.older} 条）",
                        ),
                    )
                }
                page.lines.forEach { line -> chat.addHistoryLine(line.role, line.text, line.id) }
                chat.pending = page.pending
                // 历史回包不带 v2 表单的待答项：打开会话（含冷启动/被杀后重开）再按快照补一次
                runCatching { ChatApi.snapshot() }.getOrNull()?.let { snap ->
                    if (chat.sessionId == meta.id) applyPending(meta.id, snap)
                }
                if (page.title.isNotBlank()) chat.title = page.title
                // 历史回包也带会话模型：清单还没刷新时先点进来，按它把顶栏对齐
                if (sessionPicks[meta.id] == null && page.model != null) {
                    sessionModelRaw = Triple(page.model.first, page.model.second, page.variant)
                    modelCatalog?.sessionSelection(page.model.first, page.model.second)?.let { sel ->
                        if (ChatModelSelection.sessionId == meta.id) {
                            ChatModelSelection.update(sel, page.variant)
                        }
                    }
                }
                chat.busy = running.contains(meta.id)
                chat.inTurn = chat.busy
                scope.launch { refreshQueued() }
                waiting = if (page.pending.isEmpty()) {
                    waiting - meta.id
                } else {
                    waiting + (meta.id to page.pending.map { it.requestId }.toSet())
                }
                // 打开会话直接落到底（旧版 force 口径）：前一个会话滚到哪不带过来。
                // 露脸不在这一处做：等整页装完、列表真落到底，由 landing 那条 effect 撤遮罩
                scrollToBottom()
            }.onFailure { error ->
                if (chat.sessionId != meta.id) return@onFailure
                landing = false
                val message = error.message ?: "读取失败"
                if (message.contains("会话不存在")) {
                    resetToNew()
                    notice = "该会话已被删除，已切到新对话"
                    refreshSessions(false)
                } else {
                    chat.addError("会话记录读取失败：$message")
                }
            }
            if (chat.sessionId == meta.id) chat.loading = false
        }
    }

    /** 往前翻一页更早的轮次：整块前插，顶部「加载更早」按剩余条数重建。 */
    fun loadOlder() {
        val sid = chat.sessionId ?: return
        if (loadingOlder || histPages == 0) return
        loadingOlder = true
        val next = histPages
        scope.launch {
            runCatching { ChatExtras.historyPage(sid, next) }
                .onSuccess { page ->
                    if (chat.sessionId != sid) return@onSuccess
                    // 更早的轮次都已经收尾，翻页切片末尾的「已结束」不该插进对话中间
                    val sliced = page.lines.dropLastWhile {
                        it.role == "note" && it.text == "—— 已结束 ——"
                    }
                    chat.lines.removeAll { it.role == "loadmore" }
                    // 页边界可能与已装内容重叠（守护按轮切片，边界那一轮两边都带）：
                    // 尾部这几行已经在列表里就不再前插，否则整段历史会第二次出现在对话里。
                    var cut = sliced.size
                    while (cut > 0) {
                        val row = sliced[cut - 1]
                        val loaded = chat.lines.any {
                            it.role == row.role && it.text.trim() == row.text.trim()
                        }
                        if (!loaded) break
                        cut--
                    }
                    val head = ArrayList<Line>()
                    if (page.hasMore && page.older > 0) {
                        head.add(
                            Line(
                                "loadmore:${System.nanoTime()}",
                                "loadmore",
                                "加载更早（还有 ${page.older} 条）",
                            ),
                        )
                    }
                    sliced.take(cut).forEach {
                        head.add(Line("hist:${chat.nextHistKey()}", it.role, it.text, msgId = it.id))
                    }
                    if (head.isNotEmpty()) chat.lines.addAll(0, head)
                    histPages = next + 1
                }
                .onFailure { error ->
                    notice = "更早记录加载失败：${error.message ?: "守护没回应"}"
                }
            loadingOlder = false
        }
    }

    /**
     * resync 后静默回填：守护快照不含正文（契约是纯增量），
     * 断线期间丢掉的文本只能按已装页数重拉历史。内容没变就不动列表，避免白闪；
     * 轮次在跑时不动（与旧版一致，正文继续由事件流补）。
     */
    suspend fun refreshHistoryQuiet() {
        val sid = chat.sessionId ?: return
        if (chat.busy || chat.loading) return
        // 先把攒着的正文落定，否则「内容变没变」会拿半截文本去比，白白重拉一次
        chat.flushDeltas()
        val pages = histPages.coerceAtLeast(1)
        val fetched = ArrayList<ChatHistoryPage>()
        for (page in pages - 1 downTo 0) {
            val one = runCatching { ChatExtras.historyPage(sid, page) }.getOrNull() ?: return
            fetched.add(one)
        }
        if (chat.sessionId != sid || chat.busy) return
        val merged = ArrayList<Line>()
        if (fetched.first().older > 0) {
            merged.add(
                Line(
                    "loadmore:${System.nanoTime()}",
                    "loadmore",
                    "加载更早（还有 ${fetched.first().older} 条）",
                ),
            )
        }
        fetched.forEachIndexed { index, page ->
            // 更早的页都以「已结束」收尾，只有最新一页该保留这条终态标记
            val rows = if (index < fetched.lastIndex) {
                page.lines.dropLastWhile { it.role == "note" && it.text == "—— 已结束 ——" }
            } else {
                page.lines
            }
            rows.forEach { merged.add(Line("hist:${chat.nextHistKey()}", it.role, it.text, msgId = it.id)) }
        }
        val signature: (List<Line>) -> String = { list ->
            list.joinToString("\u0001") { "${it.role}\u0002${it.text}\u0002${it.msgId}" }
        }
        if (signature(chat.lines) == signature(merged)) return
        // 整段换成守护原文：key 索引与半截缓冲一并丢掉，别让增量写到已不在列表里的旧行上
        chat.replaceHistory(chat.dropDuplicateAssistantRows(merged))
        fetched.lastOrNull()?.let { last ->
            // 历史回包不带 v2 表单的待答项；空表不能盖掉快照/事件流刚恢复的提问卡
            if (last.pending.isNotEmpty()) chat.pending = last.pending
            if (last.title.isNotBlank()) chat.title = last.title
        }
    }

    suspend fun loadSessions(openDefault: Boolean = false) {
        // 冷启动时清单还是空的：先把上次那份摆上（同一份解析格式），网络回来再覆盖。
        // 切设备由上面那个 LaunchedEffect 负责，这里只管「进程刚起来」这一种。
        if (sessions.isEmpty()) {
            ChatExtras.cachedSessions(context)?.let { data ->
                sessions = data.list
                locks = data.list.filter { it.locked }.map { it.id }.toSet()
            }
        }
        runCatching { ChatExtras.sessions(context) }
            .onSuccess { data ->
                sessions = data.list
                locks = data.list.filter { it.locked }.map { it.id }.toSet()
                sessionsError = null
                sessionsLoaded = true
                val current = chat.sessionId
                if (current != null && data.list.none { it.id == current }) {
                    if (missingSid != current) {
                        missingSid = current
                        missingCount = 0
                    }
                    missingCount++
                    // 连续两次清单里都找不到才认定外部删除（定时提炼会删自己那条），误判一次会白丢上下文
                    if (missingCount >= 2) {
                        if (chat.busy) {
                            sessionGonePending = true
                        } else {
                            resetToNew()
                            missingSid = null
                            missingCount = 0
                        }
                    }
                } else {
                    missingSid = null
                    missingCount = 0
                }
                if (openDefault && chat.sessionId == null && !userSelected) {
                    val activeId = GuardChannel.activeDevice(context).id
                    data.list.firstOrNull { it.deviceId == activeId || it.deviceId.isBlank() }
                        ?.let { openSession(it, byUser = false) }
                }
                // 当前会话还没手选过模型：清单刷新时按会话自己的模型对齐（别的端换过模型也能跟上）。
                // 已手选过（sessionPicks 有）就不动，正在跑的一轮也不会被切走。
                val sid = chat.sessionId
                if (sid != null && sessionPicks[sid] == null) {
                    data.list.firstOrNull { it.id == sid }?.let { meta ->
                        // 原样记住会话自己的模型（模型库认不出也能按引擎口径发、按它显示）
                        sessionModelRaw = meta.model?.let { (p, m) -> Triple(p, m, meta.variant) }
                        meta.model?.let { (p, m) ->
                            val sel = modelCatalog?.sessionSelection(p, m)
                            if (sel != null && sel != ChatModelSelection.current) {
                                ChatModelSelection.update(sel, meta.variant)
                            }
                        }
                    }
                }
            }
            .onFailure { error ->
                // 刷新失败：已有清单就保留（数据是真的，只是可能过时）；从没读到才如实报错
                if (sessions.isEmpty()) sessionsError = error.message ?: "未连接守护"
                sessionsLoaded = true
            }
    }

    refreshSessions = { openDefault -> scope.launch { loadSessions(openDefault) } }

    suspend fun rebuild() {
        runCatching { ChatApi.snapshot() }.onSuccess { snap ->
            // 序号以守护当前进程为准：守护重启后从 1 重新起数，端上留着上一进程的大序号，
            // 续传条件（seq > since）就永远不成立——连接握手成功、心跳照跳，却一条业务事件
            // 都不来（2026-11-18 用户报"会话完成后呼吸灯还在闪、暂停不切发送"的成因之一）。
            chat.lastSeq = snap.seq
            running = snap.sessions.filter { it.status == "busy" }.map { it.sessionId }.toSet()
            compacting = snap.sessions.filter { it.compacting }.map { it.sessionId }.toSet()
            val mine = chat.sessionId ?: return@onSuccess
            // 快照的 pending 是**所有会话**混在一起的一张表：不按会话过滤就会把别的会话
            // 正在等答的题画到当前会话里（2026-11-22 用户报"题跑到另一个会话里去了"）。
            applyPending(mine, snap)
            snap.sessions.firstOrNull { it.sessionId == mine }?.let { live ->
                // 快照是权威，但"不忙"只能补漏错过的终态：发送后 20 秒内引擎可能尚未登记忙碌，
                // 这段窗口以本地运行态为准（2026-11-07 反证）
                val quiet = System.currentTimeMillis() - lastEventAt.longValue > 20_000
                if (chat.busy && live.status != "busy" && quiet) {
                    chat.finishTurn()
                } else {
                    chat.busy = live.status == "busy"
                    chat.inTurn = chat.busy
                }
                live.tools.forEach { chat.seedTool(it) }
            }
        }
    }

    /** 归档/取消归档一个会话：按会话所属设备下发，归档后始终留在折叠栏里。 */
    fun archiveSession(meta: ChatSessionMeta, archived: Boolean = true) {
        val id = meta.id
        if (id in archiving) return
        val beforeArchived = meta.archived
        val beforeRestored = id in restored
        if (archived) {
            if (beforeArchived) return
        } else if (!beforeArchived && beforeRestored) {
            return
        }
        archiving = archiving + id
        restored = if (archived) restored - id else restored + id
        sessions = sessions.map { if (it.id == id) it.copy(archived = archived) else it }
        scope.launch {
            if (beforeArchived != archived) {
                runCatching { ChatExtras.archiveSession(context, meta, archived) }
                    .onSuccess { loadSessions() }
                    .onFailure { error ->
                        restored = if (beforeRestored) restored + id else restored - id
                        sessions = sessions.map {
                            if (it.id == id) it.copy(archived = beforeArchived) else it
                        }
                        notice = (if (archived) "归档失败：" else "取消归档失败：") +
                            (error.message ?: "守护没回应")
                    }
            }
            archiving = archiving - id
        }
    }

    /** 会话进入执行态就退出归档列表，回到普通列表。 */
    fun unarchiveIfRunning(sid: String) {
        val meta = sessions.firstOrNull { it.id == sid } ?: return
        if (meta.archived) {
            archiveSession(meta, false)
        } else if (sid !in restored) {
            restored = restored + sid
        }
    }

    fun handleEvent(event: ChatEvent) {
        val sid = event.sessionId
        if (event.type == "compact" && sid.isNotBlank()) {
            compacting = if (event.state == "started") compacting + sid else compacting - sid
        }
        if (event.type == "status" && sid.isNotBlank()) {
            if (event.status == "busy" || event.status == "retry") {
                running = running + sid
                unarchiveIfRunning(sid)
            } else {
                running = running - sid
                waiting = waiting - sid
                compacting = compacting - sid
                if (sid == chat.sessionId && nav.stack.isEmpty() && chatResumed.value &&
                    (event.status == "idle" || event.status == "error")
                ) {
                    // 正看着的会话完成后记成已看：常驻通知不再挂任务提醒（子页面盖着不算看过）
                    TaskNotifyService.markSessionViewed(context, sid)
                }
            }
        }
        if (event.type == "question" && sid.isNotBlank()) {
            val current = waiting[sid].orEmpty()
            val next = if (event.state == "asked") current + event.requestId else current - event.requestId
            waiting = waiting + (sid to next)
        }
        // 权限框同样算「等用户」：别的会话也标黄点，当前会话才弹卡
        if (event.type == "permission" && sid.isNotBlank()) {
            val current = waiting[sid].orEmpty()
            val next = if (event.state == "asked") current + event.requestId else current - event.requestId
            waiting = waiting + (sid to next)
        }
        if (event.type == "session" && event.action == "deleted" && sid == chat.sessionId) {
            // 删掉当前会话就静默切到新对话：删除是我们自己做的，不用再弹一条说一遍
            // （2026-11-30 用户定：删除成功后不触发提示）
            resetToNew()
            scope.launch { loadSessions() }
            return
        }
        // 新会话发出后、prompt 回包还没拿到 id 的那几拍事件先压着，拿到 id 再按序补放
        if (chat.sessionId == null && chat.busy) {
            bufferedEvents.add(event)
            return
        }
        chat.apply(event)
        // 排队消息是引擎侧状态：只在轮次起止这两个点上重读（每来一条正文就去读一次太费）。
        // 收尾这一刻记下插位点：之后长出来的行属于下一轮。
        if (event.type == "status" && sid == chat.sessionId) {
            if (event.status == "idle" && queued.isNotEmpty()) {
                // 收尾那道「已结束」不算正文（新消息一来它就退场），基准要把它排除
                val last = chat.lines.lastOrNull()
                val tailNote = last != null && last.role == "note" &&
                    last.text == "—— 已结束 ——"
                queuedAt = chat.lines.size - if (tailNote) 1 else 0
            }
            scope.launch { refreshQueued() }
        }
        if (event.type == "status" && event.status == "idle" && sid == chat.sessionId) {
            if (sessionGonePending) {
                sessionGonePending = false
                resetToNew()
                missingSid = null
                missingCount = 0
            }
            scope.launch { loadSessions() }
            // 排队消息投递过：本地补的那几行用户气泡换成引擎原文（顺序、附件标记都以 serve 为准）
            if (queuedDelivered && !chat.busy) {
                scope.launch {
                    refreshHistoryQuiet()
                    if (!chat.busy) queuedDelivered = false
                }
            }
            // 收件箱也再对一次：轮次一停 serve 就开始投递，箱里那条这时才真的少掉
            scope.launch {
                delay(1200)
                refreshQueued()
                // 停止/失败后 OpenCode 不会自己开下一轮，排队消息会一直卡在收件箱；
                // 这时把它撤回并注入输入框，走正常发送链自动发出去（其余排队消息随下一轮投递）
                if (!chat.busy) resumeStuckQueued()
            }
            // 标题由 serve 的标题代理在首轮结束后才写（实测 2–6 秒），紧跟着的这一次
            // 清单里还是「首句兜底」。隔几秒再拉一次，抽屉里的名字才会换成生成的短标题
            //（扛不住就等下一次 idle / 回前台刷新，不会丢）。
            scope.launch {
                delay(6000)
                loadSessions()
            }
        }
    }

    fun send(textOverride: String? = null) {
        if (ChatAttachments.busyUploading) {
            notice = "附件还在上传，稍候"
            return
        }
        val text = (textOverride ?: input.text.toString()).trim()
        val ready = ChatAttachments.readyItems
        if (text.isEmpty() && ready.isEmpty()) {
            android.util.Log.i("ChatSend", "空文本且无附件，不发送")
            return
        }
        // 发送前先看模型额度：已过期就直接摆额度警告，不发、也不进入压缩判断
        val selected = sendSelection()
        val provider = selected?.first
        TopQuota.expiredMessage(provider)?.let { warning ->
            notice = warning
            return
        }
        if (TopQuota.isManaged(provider) && !TopQuota.loaded) {
            if (!quotaChecking) {
                quotaChecking = true
                notice = "正在确认模型额度…"
                scope.launch {
                    TopQuota.load(context)
                    quotaChecking = false
                    val warning = TopQuota.expiredMessage(sendSelection()?.first)
                    if (warning != null) notice = warning else send(textOverride)
                }
            }
            return
        }
        if (chat.busy) {
            queueSend(text, ready)
            return
        }
        chat.dropTrailingEndNote()
        val tags = ready.joinToString("\n") {
            ChatExtras.attachTag(it.name, image = it.image, path = it.macPath, url = it.refUrl)
        }
        val bubble = when {
            ready.isEmpty() -> text
            text.isEmpty() -> tags
            else -> "$text\n$tags"
        }
        val mine = Line("user:${System.nanoTime()}", "user", bubble)
        chat.addLive(mine)
        // 发出去就把工具区收起：展开态是给「选附件／切模式」用的，不是常驻状态
        toolsOpen = false
        // 发出去就落底：用户刚发的这条必须看得见，哪怕此前停在历史里
        scope.launch { scrollToBottom() }
        chat.busy = true
        chat.inTurn = true
        lastEventAt.longValue = System.currentTimeMillis()
        input.clearText()
        drafts.remove(chat.sessionId ?: "")
        val sid = chat.sessionId
        val wasNew = sid == null
        // 本会话自己的模型优先（2026-12-02 用户定：各会话各用各的）；发送前已按它查过额度
        // 思考强度只在当前模型支持这个档位时才带，避免把 A 的档位塞给 B
        val selectedVariant = sendVariant(selected)
        scope.launch {
            runCatching {
                ChatExtras.prompt(
                    text = text,
                    sessionId = sid,
                    files = ready,
                    provider = selected?.first,
                    model = selected?.second,
                    agent = GuardSettings.agentMode.key,
                    variant = selectedVariant,
                )
            }.onSuccess { receipt ->
                val newId = receipt.sessionId
                // 受理回包就带这条用户消息的 id：长按撤回不用等历史回填（被打断的轮次
                // 以前永远等不到，最近几条气泡因此没有撤回）。
                if (receipt.messageId.isNotBlank()) mine.msgId = receipt.messageId
                if (ready.isNotEmpty()) ChatAttachments.removeAll(ready)
                if (wasNew && newId.isNotBlank()) {
                    chat.sessionId = newId
                    // 新会话认领刚发的模型：之后刷新清单别把它回填成落盘默认
                    ChatModelSelection.attach(newId)
                    if (selected != null) {
                        ChatModelSelection.update(selected, selectedVariant)
                        sessionPicks[newId] = selected to selectedVariant
                    }
                    // 新会话落到的 agent 记进本机草稿：清单还没刷新时切走再回来，按钮也按这档显示
                    GuardSettings.updateAgentMode(GuardSettings.agentMode, sessionId = newId)
                    if (chat.title == "新会话") {
                        chat.title = bubble.lineSequence().firstOrNull()?.trim()?.take(24)
                            ?.ifBlank { null } ?: "新会话"
                    }
                    running = running + newId
                    val replay = bufferedEvents.filter {
                        it.sessionId.isBlank() || it.sessionId == newId
                    }
                    bufferedEvents.clear()
                    replay.forEach { chat.apply(it) }
                }
                if (newId.isNotBlank()) unarchiveIfRunning(newId)
                scope.launch { loadSessions() }
            }.onFailure { error ->
                bufferedEvents.clear()
                chat.busy = false
                chat.inTurn = false
                chat.addError(error.message ?: "连接失败，请稍后再试")
                scope.launch { loadSessions() }
            }
        }
    }
    /**
     * 语音结果发回开录时那条会话（2026-12-09 用户报：转写期间切了会话，字落进了新切到的那条）。
     *
     * 还停在那条会话上就走正常发送（气泡、忙闲、清草稿都在当前页）；
     * 已经切走就只往原来那条补一条，不碰现在这页的正文、输入框和草稿。
     */
    fun sendVoice(text: String, sid: String?) {
        if (sid == chat.sessionId) {
            send(text)
            return
        }
        val target = sid
        scope.launch {
            runCatching {
                ChatExtras.prompt(
                    text = text,
                    sessionId = target,
                    files = emptyList(),
                    provider = null,
                    model = null,
                    // 原来那条还在跑就排到这一轮后面，别把它正在跑的轮次打断
                    delivery = if (target != null && target in running) "queue" else null,
                )
            }.onSuccess { receipt ->
                if (receipt.sessionId.isNotBlank()) {
                    running = running + receipt.sessionId
                    unarchiveIfRunning(receipt.sessionId)
                }
                notice = if (target == null) "语音已发到新对话" else "语音已发到刚才那个对话"
                loadSessions()
            }.onFailure { error ->
                notice = "语音没发出去：${error.message ?: "守护没回应"}"
            }
        }
    }
    // send 定义完了，把引用接上：按住说话的松手自动发送走这里
    sendNow = { textOverride, sid -> sendVoice(textOverride, sid) }
    resumeStuckQueued = {
        val sid = chat.sessionId
        val item = queued.firstOrNull()
        if (!chat.busy && sid != null && item != null && (item.text.isNotBlank() || item.files.isNotEmpty())) {
            cancellingQueued = cancellingQueued + item.id
            scope.launch {
                val ok = runCatching { ChatExtras.cancelQueued(sid, item.id) }.isSuccess
                if (!ok || chat.sessionId != sid || chat.busy) {
                    cancellingQueued = cancellingQueued - item.id
                    return@launch
                }
                queued = queued.filterNot { it.id == item.id }
                item.files.forEach { (name, path) -> ChatAttachments.add(path, name) }
                input.setTextAndPlaceCursorAtEnd(item.text)
                send()
                cancellingQueued = cancellingQueued - item.id
            }
        }
    }

    /**
     * 兜底收尾：事件流没把终态送到时（守护重启后序号错位、连接静默但心跳还在），
     * 用权威快照把本会话的忙闲和抽屉呼吸灯一起收干净，再静默补一次正文与清单。
     * 只清本会话——别的会话的呼吸灯由事件流或下一跳快照各自校正。
     */
    fun settleStaleTurn() {
        chat.sessionId?.let { done ->
            running = running - done
            waiting = waiting - done
        }
        chat.finishTurn()
        scope.launch {
            refreshHistoryQuiet()
            loadSessions()
        }
    }

    fun abortTurn() {
        val sid = chat.sessionId
        if (sid.isNullOrBlank()) {
            notice = "这一轮还没拿到会话 id，稍后再按停止"
            return
        }
        // 停止只打断当前这一轮：排队的消息留在收件箱，轮次一停 serve 就会把它们接着投递出去
        val pendingQueue = queued
        if (pendingQueue.isNotEmpty()) {
            val last = chat.lines.lastOrNull()
            val tailNote = last != null && last.role == "note" &&
                last.text == "—— 已结束 ——"
            queuedAt = chat.lines.size - if (tailNote) 1 else 0
        }
        scope.launch {
            // 先打打断标记：服务端 idle 常比 abort 回包先到，先落「已结束」就会两条并排
            chat.markAborted()
            runCatching { ChatApi.abort(sid) }
                .onSuccess {
                    // 有排队消息时不在这里收尾：serve 马上开下一轮，由事件流接上忙闲
                    if (pendingQueue.isEmpty()) {
                        running = running - sid
                        waiting = waiting - sid
                        // 事件流的「已打断」常比 abort 回包先到，落过就不叠第二条
                        chat.dropTrailingEndNote()
                        val shown = chat.lines.lastOrNull()?.let {
                            it.role == "abort" || (it.role == "note" && it.text == "—— 已打断 ——")
                        } == true
                        if (!shown) {
                            chat.addLive(Line("abort:${System.nanoTime()}", "abort", "—— 已打断 ——"))
                        }
                        chat.finishTurn(errored = true)
                    }
                    scope.launch { loadSessions() }
                }
                .onFailure { error ->
                    notice = "打断失败：${error.message ?: "守护没回应"}"
                }
        }
    }

    /**
     * 撤回一条自己发的消息：从这条起（含）整段对话从引擎上下文里一起清掉。
     *
     * 引擎做不到"只抽走中间一条"：对话是链条，后面每条都在它的上下文里长出来，
     * 所以从这条往后整段撤（2026-12-06 用户定）。会话还在跑时守护回 409，
     * 端上先拦一次，别让用户按了才发现撤不掉。
     */
    fun revertFrom(line: Line) {
        val sid = chat.sessionId ?: return
        val mid = line.msgId
        if (mid.isBlank()) {
            notice = "这条消息没有消息 id，撤不了"
            return
        }
        if (chat.busy) {
            notice = "这一轮还在跑，等它收尾再撤回"
            return
        }
        val recalled = ChatExtras.splitAttachTags(line.text).first.trim()
        scope.launch {
            runCatching { ChatExtras.revert(sid, mid) }
                .onSuccess {
                    // 本地立刻截断：这条及其之后的行先退场，再拿守护原文对齐一次
                    if (chat.sessionId == sid) {
                        chat.truncateFrom(line.key)
                        chat.dropTrailingEndNote()
                        if (recalled.isNotEmpty()) {
                            input.setTextAndPlaceCursorAtEnd(recalled)
                            drafts[chat.sessionId ?: ""] = recalled
                        }
                    }
                    notice = null
                    refreshHistoryQuiet()
                    scrollToBottom()
                }
                .onFailure { error ->
                    // 守护把 busy 翻成了人话再回，端上不再拿状态码猜
                    val why = error.message.orEmpty()
                    val busy = why.contains("还在跑")
                    notice = if (busy) "这一轮还在跑，等它收尾再撤回" else "撤回失败：${why.ifBlank { "守护没回应" }}"
                }
        }
    }

    /** 把一条自己发的消息挂成附件引用：下一句话说出去时一起带上，模型能看到原文。 */
    fun quoteToInput(line: Line) {
        val body = ChatExtras.splitAttachTags(line.text).first
        scope.launch {
            runCatching { ChatExtras.quoteMessage(context, body) }
                .onSuccess { problem ->
                    if (problem == null) notice = null else notice = problem
                }
                .onFailure { notice = "引用失败：${it.message ?: "守护没回应"}" }
        }
    }

    fun deleteSession(meta: ChatSessionMeta) {
        if (meta.id in deleting) return
        // 锁住的会话不允许删（2026-12-03 用户定）：左滑到底只跳过删除、行弹回，
        // 长按菜单也不会真删。要删先解锁，免得手滑把攒了很久的会话删掉。
        if (meta.id in locks) {
            notice = "会话已锁定，先解锁再删"
            return
        }
        deleting = deleting + meta.id
        scope.launch {
            runCatching { ChatExtras.deleteSession(context, meta.deviceId, meta.id) }
                .onSuccess {
                    sessions = sessions.filterNot { it.id == meta.id }
                    if (chat.sessionId == meta.id) resetToNew()
                    scope.launch { loadSessions() }
                }
                .onFailure { error -> notice = "删除失败：${error.message ?: "守护没回应"}" }
            deleting = deleting - meta.id
        }
    }

    /** 锁上/解锁一个会话：锁住的会话深夜记忆提炼后原文保留，行首挂锁标。 */
    fun lockSession(meta: ChatSessionMeta, locked: Boolean) {
        if (meta.id in locking) return
        val before = meta.locked
        locking = locking + meta.id
        // 先在端上落锁标：隧道慢时也别让人以为没锁上，回包再按服务端最终值校正
        locks = if (locked) locks + meta.id else locks - meta.id
        sessions = sessions.map { if (it.id == meta.id) it.copy(locked = locked) else it }
        scope.launch {
            runCatching { ChatExtras.lockSession(context, meta.deviceId, meta.id, locked) }
                .onSuccess { confirmed ->
                    locks = if (confirmed) locks + meta.id else locks - meta.id
                    sessions = sessions.map { if (it.id == meta.id) it.copy(locked = confirmed) else it }
                    // 不弹提示（2026-11-30 用户定）：行首锁标就是结果，不用再说一遍
                }
                .onFailure { error ->
                    locks = if (before) locks + meta.id else locks - meta.id
                    sessions = sessions.map { if (it.id == meta.id) it.copy(locked = before) else it }
                    notice = "锁定失败：${error.message ?: "守护没回应"}"
                }
            locking = locking - meta.id
        }
    }

    fun forkSession(meta: ChatSessionMeta) {
        if (meta.id in forking) return
        forking = forking + meta.id
        scope.launch {
            runCatching { ChatExtras.forkSession(context, meta.deviceId, meta.id) }
                .onSuccess { newId ->
                    if (newId.isBlank()) {
                        notice = "创建分支失败：没拿到新会话"
                        scope.launch { loadSessions() }
                    } else {
                        scope.launch { loadSessions() }
                        // 分支沿用源会话的模式与模型，别在切过去时把按钮和顶栏刷回默认
                        openSession(
                            ChatSessionMeta(newId, "分支会话", meta.agent, "", 0, null, false,
                                model = meta.model, variant = meta.variant,
                                deviceId = meta.deviceId, deviceTag = meta.deviceTag),
                        )
                    }
                }
                .onFailure { error -> notice = "创建分支失败：${error.message ?: "守护没回应"}" }
            forking = forking - meta.id
        }
    }

    fun compactSession(meta: ChatSessionMeta) {
        if (meta.id in compacting) return
        compacting = compacting + meta.id
        scope.launch {
            runCatching { ChatExtras.compactSession(context, meta.deviceId, meta.id) }
                .onSuccess { ok ->
                    if (!ok) {
                        notice = "压缩请求失败"
                        compacting = compacting - meta.id
                    }
                }
                .onFailure { error ->
                    notice = "压缩请求失败：${error.message ?: "守护没回应"}"
                    compacting = compacting - meta.id
                }
            scope.launch { loadSessions() }
        }
    }

    /** 选完附件：交给 [ChatAttachments.enqueue] 挂占位 → 备料 → 流式上传；失败原因留在 chip 上。
     *
     * 这里只把失败原因转成页面提示，上传链本身在单例里（分享面板「引用到聊天」走同一条）。
     */
    fun enqueueAttachment(uri: Uri, image: Boolean, cleanup: File? = null) {
        scope.launch {
            ChatAttachments.enqueue(context, uri, image, cleanup)?.let { notice = it }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(ChatAttachments.MAX),
    ) { uris -> uris.forEach { enqueueAttachment(it, image = true) } }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris -> uris.forEach { enqueueAttachment(it, image = false) } }

    // ---- 拍照：系统相机拍到缓存，再照选图那条链挂进附件条 ----
    // 源文件归我们自己管（FileProvider 授权给相机 App 写），备料复制完立刻删，不留第二份。
    var cameraOutput by remember { mutableStateOf<File?>(null) }
    val cameraCapture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok ->
        val file = cameraOutput
        cameraOutput = null
        if (!ok || file == null || !file.isFile || file.length() == 0L) {
            file?.delete()
            return@rememberLauncherForActivityResult
        }
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            file.delete()
            notice = "照片存不进来：FileProvider 没配好"
            return@rememberLauncherForActivityResult
        }
        enqueueAttachment(uri, image = true, cleanup = file)
    }

    fun takePhoto() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmssSSS", Locale.US).format(Date())
        val file = File(dir, "IMG-$stamp.jpg")
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            notice = "照片存不进来：FileProvider 没配好"
            return
        }
        cameraOutput = file
        runCatching { cameraCapture.launch(uri) }.onFailure {
            cameraOutput = null
            file.delete()
            notice = "打不开相机：${it.message ?: "没有可用的相机 App"}"
        }
    }

    // 声明了 CAMERA 权限的 App 调系统相机拍照，必须先拿到这一项授权，否则相机直接拒绝
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) takePhoto() else notice = "没给相机权限，没法拍照"
    }

    // 换网/网络恢复时立刻重建事件流：不等读超时，也不等上一轮的退避计时走完。
    DisposableEffect(Unit) {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val main = Handler(Looper.getMainLooper())
        // 注册时系统会为当前网络补一次 onAvailable，那一次不算换网。
        var current: Network? = cm?.activeNetwork
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                main.post {
                    if (current == network) return@post
                    current = network
                    streamGen++
                }
            }
        }
        if (cm != null) runCatching { cm.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { cm?.unregisterNetworkCallback(callback) } }
    }

    // 进页先取快照，再拉会话清单（默认打开最近一段），最后挂常驻事件流。
    // 键是 streamGen：回前台补数或换网时改一次，这条流连同重连循环一起重建；
    // 首屏那趟取数只在 booting 还立着时跑一次，重建流不重跑。
    LaunchedEffect(streamGen) {
        if (booting) {
            // 两趟取数串起来等完再撤「加载中…」：中途失败也让页面露面，错误由各自的空态/重连文案说
            runCatching { rebuild() }
            runCatching { loadSessions(openDefault = true) }
            // 历史正文的 Markdown 解析挪到后台预热：首帧只做文字排版，
            // 否则"加载中"一撤掉，那一帧要同时解析整页历史。
            val warm = chat.lines.filter { it.role == "assistant" }.map { it.text }
            withContext(Dispatchers.Default) { warm.forEach { prewarmMarkdown(it) } }
            booting = false
        }
        val host = this
        var retries = 0
        while (true) {
            var openedAt = 0L
            try {
                ChatApi.events(
                    chat.lastSeq.takeIf { it > 0 },
                    // 连接建立只代表 SSE 握手成功，不算恢复：真等到守护回一份快照
                    // （闲置会话不会有新事件）或首条事件，才撤掉「正在重连」。
                    onConnected = {
                        openedAt = System.currentTimeMillis()
                        if (reconnecting) {
                            host.launch {
                                runCatching { ChatApi.snapshot() }.onSuccess {
                                    reconnecting = false
                                    retries = 0
                                }
                            }
                        }
                    },
                    // 心跳也是真数据：守护每 15 秒发一条 `: ping`，闲置会话可能几小时没有业务
                    // 事件，只认事件就会把「正在重连」挂到天荒地老（2026-11-16 用户报"一直在
                    // 重连，其实没断"）。撤条后补一次快照扳回断线期间错过的终态；快照失败也不
                    // 再挂死，等下一跳心跳重试。
                    onAlive = {
                        retries = 0
                        if (reconnecting) {
                            reconnecting = false
                            lastEventAt.longValue = System.currentTimeMillis()
                            host.launch { runCatching { rebuild() } }
                        }
                    },
                ).collect { event ->
                    reconnecting = false
                    retries = 0
                    lastEventAt.longValue = System.currentTimeMillis()
                    if (event.type == "resync") {
                        rebuild()
                        refreshHistoryQuiet()
                    } else {
                        handleEvent(event)
                    }
                }
            } catch (cancel: CancellationException) {
                // 回前台重建流、换网、离开页面都会取消这条流：那不是断线，别把重连条挂上去。
                throw cancel
            } catch (error: Exception) {
                ensureActive()
                // 留一行给 logcat：断线原因（读超时/HTTP 码/对端关闭）只有端上知道，
                // 下次再报"一直重连"时不用靠猜（排查：adb logcat -s ChatSSE）。
                android.util.Log.i("ChatSSE", "事件流断开，准备重连：$error")
                reconnecting = true
                if (openedAt > 0 && System.currentTimeMillis() - openedAt > 5_000) retries = 0
            }
            // 首几次快速重试（闪断/切网很快恢复），持续连不上再翻倍退避封顶 4 秒，避免空转耗电。
            delay(reconnectDelayMs(retries))
            retries++
        }
    }

    // 回前台补数（旧 View 版 onResume 的 chat 分支）：后台冻结期间事件流与
    // 合批一起停摆，轮次常在后台就跑完了，本地却还停在「运行中」，最后一段正文一条事件都没送到。
    //
    // 2026-12-01 用户定：回前台一律重取会话清单与当前会话正文，不再把它们塞进「快照拿到了、
    // 且当前会话不忙」这个条件里——守护一时连不上时，原写法清单和消息一条都不动，
    // 人从后台回来还是半天前的样子（新会话、改过的标题、别处删掉的会话都看不到）。
    // 收尾口径不变：只认引擎终止事件，快照的「不忙」只用来补漏，不在跑才收尾。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        chatResumed.value = true
        if (booting || resuming) return@LifecycleEventEffect
        resuming = true
        scope.launch {
            try {
                chat.flushDeltas()
                val snap = runCatching { ChatApi.snapshot() }.getOrNull()
                val live = snap?.sessions?.firstOrNull { it.sessionId == chat.sessionId }
                if (snap != null && (live == null || live.status != "busy")) {
                    if (chat.busy) chat.finishTurn()
                }
                // 后台期间事件流常被系统掐断，回来后用快照补回待答提问，否则卡片永远不出现
                val sidNow = chat.sessionId
                if (snap != null && sidNow != null) applyPending(sidNow, snap)
                // 清单每趟必取；首屏没选出会话（启动取数失败、会话被外部删光后重置）就补开最近一条
                loadSessions(openDefault = true)
                // 正文按已装页数重拉；busy/loading 时它自己跳过，在跑的那轮继续由事件流补。
                // 后台那条 SSE 早被系统掐断且没收到终止事件时，真忙的会话靠下面重建流续上。
                refreshHistoryQuiet()
                refreshQueued()
                val idle = snap != null && (live == null || live.status != "busy")
                if (idle && !chat.busy) resumeStuckQueued()
            } finally {
                // 续传从 lastSeq 起；超出守护环形缓冲会先回一条 resync，正文由回填兜底
                streamGen++
                resuming = false
            }
        }
    }

    // 流式正文按 90ms 合批落盘：token 级写状态会让整页每帧重组，是滚动发涩的主因。
    // 2026-11-26 审计：改成「来一条增量才醒一次」，不再死循环空转——
    // 上一版 while(true) + delay(90) 在没有流式正文时也每 90ms 醒一次并空跑 flushDeltas，
    // 常驻白占一个协程、每 90ms 唤醒一次主线程。合并信道保证既不漏也不会越攒越多。
    LaunchedEffect(Unit) {
        for (signal in chat.deltaSignal) {
            delay(90)
            // 滚动让位（旧版同口径实测定案）：拖动或惯性中落正文，等于在滚动的帧上再塞一次
            // 重排，越滑越涩。让开整段滚动，抬手 250ms 后合并刷一次，一个字都不丢。
            while (scrollGate.busy()) delay(60)
            chat.flushDeltas()
        }
    }

    // 会话清单读取失败时自己重试（旧版文案就是"自动重试中"，不能只是说说）。
    // 2026-11-26 审计：原来是无条件 while(true) + delay(8s)，成功之后也照跳一辈子；
    // 改成跟着 sessionsError 起停——错着才等下一次，读到就收工。
    LaunchedEffect(sessionsError) {
        while (sessionsError != null) {
            delay(8000)
            loadSessions()
        }
    }

    // 模型库：发送时按本地选择算出实际生效的 provider/model，顶栏模型选择器也读它取显示名。
    // 2026-11-26 审计：原来挂在 nav.stack.size 上，进出任何子页面都把整包模型 JSON 重新拉一遍、
    // 重新解析一遍（这是启动期最大的一包 JSON）。改成起壳取一次，要选模型时再取一次新鲜的。
    suspend fun refreshCatalog() {
        val root = refreshModelsCache(context) ?: return
        runCatching { withContext(Dispatchers.Default) { parseModels(root) } }
            .onSuccess { catalog -> modelCatalog = catalog }
    }
    LaunchedEffect(Unit) { refreshCatalog() }
    // 切了设备：上一台的模型库不属于这一台，清掉并按新设备重新拉取
    LaunchedEffect(deviceRevision) {
        val device = GuardChannel.activeId(context)
        if (device == catalogDevice) return@LaunchedEffect
        catalogDevice = device
        modelCatalog = null
        ModelsCache.invalidate()
        TopQuota.clearForDevice()
        refreshCatalog()
        TopQuota.load(context)
    }
    // 模型库到得比会话晚：打开会话时没能翻成分组 id 的，等清单回来再补一次
    LaunchedEffect(modelCatalog, sessionModelRaw, chat.sessionId) {
        val raw = sessionModelRaw ?: return@LaunchedEffect
        val sid = chat.sessionId ?: return@LaunchedEffect
        if (ChatModelSelection.sessionId != sid) return@LaunchedEffect
        if (ChatModelSelection.current != null) return@LaunchedEffect
        modelCatalog?.sessionSelection(raw.first, raw.second)?.let { sel ->
            ChatModelSelection.update(sel, raw.third)
        }
    }
    // 打开任一浮层就是「要看清单了」：更新一下，别拿半天前的清单让人选
    LaunchedEffect(modelPickerOpen) {
        if (modelPickerOpen) refreshCatalog()
    }

    // 顶栏额度：进聊天页取一次，从余额页退回来再取一次（额度是即时量，不轮询）
    LaunchedEffect(nav.stack.isEmpty()) {
        if (nav.stack.isEmpty()) TopQuota.load(context)
    }
    // 在聊天页露脸（含从子页面退出、回前台）当前会话即算看过：撤掉常驻通知里的该任务提醒
    LaunchedEffect(nav.stack.isEmpty(), chatResumed.value, chat.sessionId) {
        if (nav.stack.isEmpty() && chatResumed.value) {
            chat.sessionId?.let { TaskNotifyService.markSessionViewed(context, it) }
        }
    }

    // 静默不等于卡住（长工具、长思考本来就没有增量）。隔 5 秒看一次，超 90 秒没有事件
    // 就去要守护的权威快照，按会话真忙闲收尾；拉不到快照就继续等，重连会补 resync。
    LaunchedEffect(chat.busy) {
        var absentChecks = 0
        while (chat.busy) {
            delay(5000)
            if (!chat.busy) break
            if (System.currentTimeMillis() - lastEventAt.longValue <= 90_000) {
                absentChecks = 0
                continue
            }
            val snap = runCatching { ChatApi.snapshot() }.getOrNull() ?: continue
            val live = snap.sessions.firstOrNull { it.sessionId == chat.sessionId }
            if (live != null) {
                lastEventAt.longValue = System.currentTimeMillis()
                absentChecks = 0
                if (live.status != "busy") {
                    settleStaleTurn()
                    break
                }
                continue
            }
            // 快照里认不到这个会话：桥重启后状态归零是常见现场。连续两次都认不到才收尾，
            // 免得新会话第一条事件还没到就被误判成已结束。
            if (++absentChecks >= 2) {
                settleStaleTurn()
                break
            }
        }
    }

    // 跟随开关的位置口径：滚动中滑离底部就关，滑回底部就开（程序化落底不算，见 scrollToBottom）
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (scrolling, canForward) ->
                if (!scrolling || autoScrollDepth.get() > 0) return@collect
                follow = !canForward
            }
    }

    // 自动跟随底部：开关打开时，内容一变化就落到真底；用户把列表滑上去后不再拽。
    // 落底统一走 scrollToBottom 的大额自钳，不按行号顶对齐——长回复顶对齐只跟到开头。
    LaunchedEffect(Unit) {
        snapshotFlow {
            Triple(chat.lines.size, chat.lines.lastOrNull()?.text?.length ?: 0, bottomBarHeightPx)
        }
            .collect {
                if (chat.lines.isEmpty() || !follow) return@collect
                scrollToBottom()
            }
    }

    // 换会话露脸：列表真落到底那一帧再撤遮罩。一直等不到（空会话/落底失败）
    // 也要有个兜底，不能把消息区永远藏着；但历史还在路上时不能撤——遮罩一撤，
    // 还没装上正文的空屏会先露出「新会话」空态（2026-12-09 用户报）。
    LaunchedEffect(landing) {
        if (!landing) return@LaunchedEffect
        withTimeoutOrNull(500) {
            snapshotFlow { listState.layoutInfo }
                .collect { info ->
                    // 空会话没有项可等，别为它空遮 500ms
                    if (info.totalItemsCount == 0) {
                        if (!chat.loading) landing = false
                        return@collect
                    }
                    val last = info.visibleItemsInfo.lastOrNull() ?: return@collect
                    // 最后一项真的露出来了（没被视口下沿或底部玻璃切掉）才算落到底
                    val visibleBottom = info.viewportEndOffset - info.afterContentPadding
                    if (last.offset + last.size <= visibleBottom + 1) landing = false
                }
        }
        // 兜底只管落底失败；正文没回来就接着等它回来（读失败那条路自己会撤遮罩）
        if (chat.loading) snapshotFlow { chat.loading }.first { !it }
        landing = false
    }

    // 整屏折光：冷启动（booting）与换会话（landing）走同一条路——先等一小会儿，真需要等才铺开
    // （几十毫秒就装完的，不闪这一下）；装完落底才触发整屏淡掉
    val orbWant = booting || landing
    LaunchedEffect(orbWant) {
        if (orbWant) {
            delay(ORB_DELAY_MS)
            if (orbWant) {
                orbCollapsed = false
                orbShown = true
                orbLoading = true
            }
        } else if (orbShown) {
            orbLoading = false
        }
    }

    // 键盘抬起时视口高度是逐帧变的：列表还停在原偏移上，末尾会被顶到输入区下面。
    // 所以盯视口高度，停稳后落一次底（跟随中才落），接住键盘动画的最终高度。
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.viewportSize.height }
            .distinctUntilChanged()
            .collectLatest {
                if (chat.lines.isEmpty() || !follow) return@collectLatest
                delay(60)
                scrollToBottom()
            }
    }

    // 侧栏开合会改列表宽度：文字重新换行，每一行的高度都变了，旧的像素偏移放进新高度里就对不上，
    // 表现就是收起／展开时整段聊天往上跳一截。这里同时管两件事：
    // 1) 宽度动画期间文字逐帧重排，硬跳很难看——让列表在这段时间轻微淡下去，停稳再亮回来，
    //    重排就藏在这次过渡里（2026-11-18 用户要「给个动画过渡」）；
    // 2) 宽度停稳后按当前模式重排位置：跟随中就重新落底，翻着历史就把贴顶那一项放回视口顶。
    // 动画期间宽度逐帧变，所以等它停稳再动，不按中间宽度反复重排。
    var reflowing by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        var lastWidth = 0
        snapshotFlow { listState.layoutInfo.viewportSize.width }
            .distinctUntilChanged()
            .collectLatest { width ->
                val resized = lastWidth != 0 && width != lastWidth
                lastWidth = width
                if (!resized) return@collectLatest
                reflowing = true
                delay(80)
                reflowing = false
                if (chat.lines.isEmpty()) return@collectLatest
                if (follow) scrollToBottom() else listState.scrollToItem(listState.firstVisibleItemIndex, 0)
            }
    }
    val reflowAlpha by animateFloatAsState(
        targetValue = if (reflowing) 0.55f else 1f,
        animationSpec = tween(if (reflowing) 120 else 200),
        label = "chatReflow",
    )
    // 折光在场上时消息区整块空着；开始淡掉时直接露出内容，只让遮罩自己渐隐，
    // 不再叠一层内容淡入（两层 alpha 重叠时每帧重录 Haze 录区，内容露脸就掉帧）
    val blank = orbWant || (orbShown && !orbCollapsed)

    // 切了设备：运行态属于上一台机器，先重置再按新设备重连；会话清单仍是全设备汇总。
    // 用上面订阅的 deviceRevision——activeId 是普通变量，不订阅就永远是第一次读到的那个。
    var shownDevice by remember {
        mutableStateOf(GuardChannel.activeId(context).ifBlank { GuardChannel.activeDevice(context).id })
    }
    LaunchedEffect(deviceRevision) {
        val device = GuardChannel.activeId(context)
            .ifBlank { GuardChannel.activeDevice(context).id }
        if (device == shownDevice) return@LaunchedEffect
        shownDevice = device
        val target = pendingOpen
        pendingOpen = null
        bufferedEvents.clear()
        running = emptySet()
        waiting = emptyMap()
        restored = emptySet()
        chat.lastSeq = 0L
        // 会话清单是全设备汇总的，切设备不用重读；只换当前设备的运行态与事件流
        // 切设备点的是别的设备的会话就直接打开它；普通切设备回新会话
        if (target != null) openSession(target) else newChat()
        runCatching { rebuild() }
        streamGen++
    }

    // 抽屉读会话清单：聊天页每帧同步一份，菜单动作再回到这里执行
    LaunchedEffect(running) { running.forEach { unarchiveIfRunning(it) } }
    SideEffect {
        ChatAgenda.sessions = sessions
        ChatAgenda.currentId = chat.sessionId
        ChatAgenda.activeDeviceId = GuardChannel.activeId(context)
            .ifBlank { GuardChannel.activeDevice(context).id }
        ChatAgenda.running = running
        ChatAgenda.waiting = waiting
        ChatAgenda.compacting = compacting
        ChatAgenda.locks = locks
        ChatAgenda.restored = restored
        ChatAgenda.error = sessionsError
        ChatAgenda.fork = ::forkSession
        ChatAgenda.remove = ::deleteSession
        ChatAgenda.lock = ::lockSession
        ChatAgenda.archive = ::archiveSession
        ChatAgenda.reload = { scope.launch { loadSessions() } }
    }

    // 抽屉点条目："" 是新建会话，其余按 id 打开
    LaunchedEffect(ChatAgenda.openRequest) {
        val request = ChatAgenda.openRequest ?: return@LaunchedEffect
        ChatAgenda.openRequest = null
        if (request.isEmpty()) {
            newChat()
            return@LaunchedEffect
        }
        val meta = sessions.firstOrNull { it.id == request }
        openSession(meta ?: ChatSessionMeta(request, request, "", "", 0, null, false))
    }

    // 自动压缩：只有当前会话到线才压，每个会话过线只触发一次，掉回线下重新计。
    // 切到高水位会话、本轮收尾、额度状态回来都要重新判一次，不能等下一次清单刷新（常是发完一条消息）才补触发；
    // 模型额度已确认过期或还在查时先不压，免得把额度错误表现成「压缩中」。
    val currentSessionMeta = chat.sessionId?.let { sid -> sessions.firstOrNull { it.id == sid } }
    val currentContextPct = currentSessionMeta?.contextPct
    val autoPct = GuardSettings.autoCompact
    val autoProvider = currentSessionMeta?.model?.first ?: ChatModelSelection.effective?.first
    val autoQuotaPending = TopQuota.isManaged(autoProvider) && !TopQuota.loaded
    val autoProviderExpired = TopQuota.isExpired(autoProvider)
    var autoCompacted by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(sessions, autoPct, chat.sessionId, chat.busy, autoQuotaPending, autoProviderExpired) {
        val next = autoCompacted.toMutableSet()
        sessions.forEach { meta ->
            val pct = meta.contextPct
            if (pct == null || pct < autoPct) {
                next.remove(meta.id)
                return@forEach
            }
            if (meta.id != chat.sessionId) return@forEach
            if (autoQuotaPending || autoProviderExpired) return@forEach
            if (chat.busy || meta.id in running || meta.id in compacting || meta.id in deleting) return@forEach
            if (!next.add(meta.id)) return@forEach
            compactSession(meta)
        }
        if (next != autoCompacted) autoCompacted = next
    }

    // 顶栏上下文水位与主动压缩：用量取当前会话清单里的 contextPct，
    // 显示以设置里的自动压缩阈值为 100%，到满格才允许按住压缩
    val currentCompacting = chat.sessionId != null && chat.sessionId in compacting
    val canCompact = currentContextPct != null && currentContextPct >= autoPct &&
        !currentCompacting
    LaunchedEffect(chat.sessionId, currentContextPct, currentCompacting, autoPct) {
        if (gaugeSession != chat.sessionId) {
            gaugeSession = chat.sessionId
            compactStartPct = -1
        }
        if (chat.sessionId == null) {
            compactStartPct = -1
            gaugeTarget = 0f
            return@LaunchedEffect
        }
        if (currentCompacting) {
            if (compactStartPct < 0) {
                compactStartPct = currentContextPct ?: 0
                gaugeTarget = gaugePctOf(estimatedCompactPct(compactStartPct, autoPct), autoPct)
            }
            return@LaunchedEffect
        }
        if (compactStartPct >= 0) {
            // 压缩刚结束：等会话清单把新用量带回来，再让水位慢慢校正到实际位置
            delay(1500)
            compactStartPct = -1
        }
        gaugeTarget = gaugePctOf(currentContextPct, autoPct)
    }
    LaunchedEffect(gaugeTarget, currentCompacting) {
        val target = gaugeTarget ?: return@LaunchedEffect
        gaugeLevel.animateTo(
            targetValue = target.coerceIn(0f, 100f),
            animationSpec = tween(durationMillis = if (currentCompacting) 2400 else 900),
        )
    }
    LaunchedEffect(currentCompacting) { if (currentCompacting) scrollToBottom() }

    // 工具区浮层的位置口径（2026-11-19 用户定）：浮层钉在加号上方，输入框长高只动框自己，
    // 圆钮停在原地。外层套一个页面级的 Box 当坐标系：量加号顶边与页面底边，浮层按这两点摆，
    // 不再跟着被输入框挤小的消息区底边走。
    var plusTopPx by remember { mutableIntStateOf(0) }
    var pageBottomPx by remember { mutableIntStateOf(0) }
    // 顶栏玻璃的实际高度（含状态栏与「正在重连」那一行）：消息列表的上内边距按它走
    var topBarHeight by remember { mutableStateOf(0.dp) }
    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                pageBottomPx = (coords.positionInRoot().y + coords.size.height).toInt()
                // 模型浮层也吃这一套坐标：页面左上角与整页宽度都从这里量
                pageLeftPx = coords.positionInRoot().x.toInt()
                pageTopPx = coords.positionInRoot().y.toInt()
                pageWidthPx = coords.size.width
            },
    ) {
        // 空态整屏折光：铺在页面最底层，顶栏和输入卡都压在它上面（behind 走 TextureView 才落得到它们后面）；
        // 载入遮罩淡完再上，避免两张折光同时跑
        if (chat.lines.isEmpty() && !booting && !orbShown) {
            FoldLightField(
                loading = true,
                behind = true,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            // ---- 消息区 ----
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // 上下边缘渐隐走组件库同一套：内容贴着顶栏 / 输入区时先淡出，不让文字硬切在边界上。
                // 判据不用 canScrollForward：它把内容内边距、键盘动画留下的几像素也算成"还有"，
                // 内容明明都露着底边却一直挂一道糊影。改成量首/末一项真的越出视口多少。
                val density = LocalDensity.current
                // 状态栏内不画内容：顶栏玻璃贴着窗口上沿，backdrop 无法往上外扩取样（窗口外没有像素），
                // 上边缘会被钳住跟着滚动内容跳；列表视口从状态栏下沿开始，那里只剩纯背景，钳边采到恒定色。
                val statusBarInset = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
                // 底部玻璃伸到屏幕底（导航栏留白画在玻璃里面），列表视口已让出导航栏，这里扣掉不重复计
                val navBarInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
                val fadeSlackPx = with(density) { CHAT_FADE_SLACK.toPx() }
                val topBarInset = topBarHeight
                val bottomBarInset = (with(density) { bottomBarHeightPx.toDp() } - navBarInset).coerceAtLeast(0.dp)
                val chatHasContent = chat.lines.isNotEmpty()
                val chatHiddenBelow by remember(fadeSlackPx) {
                    derivedStateOf {
                        val info = listState.layoutInfo
                        val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
                        last.offset + last.size > info.viewportEndOffset - info.afterContentPadding + fadeSlackPx
                    }
                }
                FathomOverflowFade(
                    // 上下边缘渐隐都撤掉：两条边现在都压在玻璃后面，渐隐只会把玻璃底压黑
                    moreAbove = false,
                    moreBelow = false,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyColumn(
                        state = listState,
                        // 宽度变化期间轻微淡出：文字重排的那几帧藏在这层过渡里，不硬跳
                        // 录区挂在列表本体上（不含上下边缘渐隐）：玻璃取到的就是真实亮度，
                        // 渐隐是黑底上的一层遮罩，录进去会把玻璃压成一片黑
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = statusBarInset)
                            // 换会话装历史期间先藏着：等落到底再露，不去闪最旧那几条；
                            // 遮罩开始淡掉就整块露出，渐隐只由遮罩一层负责
                            .graphicsLayer { alpha = if (blank) 0f else reflowAlpha }
                            .fathomBackdropSource(glassBackdrop),
                        contentPadding = PaddingValues(
                            start = FathomSpace.pageEdge,
                            end = FathomSpace.pageEdge,
                            // 顶栏玻璃实测高度：进会话第一条消息落在玻璃下面，往上滑才钻到底下。
                            // 视口本身已让出状态栏，这里扣掉，第一条消息仍落在玻璃下沿下面。
                            top = (topBarInset - statusBarInset).coerceAtLeast(0.dp) + FathomSpace.md,
                            // 底部玻璃实测高度：停在底部时最后一条消息落在卡片上方，继续滚才钻下去
                            bottom = bottomBarInset + FathomSpace.md,
                        ),
                        verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
                    ) {
                        items(chatItems, key = {
                            when (it) {
                                is ChatItem.One -> it.line.key
                                is ChatItem.Proc -> it.key
                            }
                        }, contentType = { item ->
                            // 同类型的项共享组合槽位，滚动时直接复用已有节点，不重建视图树
                            when (item) {
                                is ChatItem.One -> item.line.role
                                is ChatItem.Proc -> "proc"
                            }
                        }) { item ->
                            when (item) {
                                is ChatItem.One -> if (item.line.role == "loadmore") {
                                    LoadMoreRow(item.line.text) { loadOlder() }
                                } else {
                                    // 只有最后一条助手正文且本轮在跑时才逐字：其余整段直接给
                                    ChatLine(
                                        line = item.line,
                                        live = chat.busy &&
                                            item === chatItems.lastOrNull() &&
                                            item.line.role == "assistant",
                                        // 现场长出来的那条弹进来；历史回填照旧直接摆
                                        enter = item.line.key in chat.freshKeys,
                                        // 长按自己发的用户消息：气泡报位置，页面层弹玻璃面板（撤回 / 引用）
                                        onLongPress = if (item.line.role == "user" &&
                                            (item.line.msgId.isNotBlank() ||
                                                ChatExtras.splitAttachTags(item.line.text).first.isNotBlank())
                                        ) {
                                            { at ->
                                                bubbleMenuLine = item.line
                                                bubbleMenuAnchor = at
                                                bubbleMenuOpen = true
                                            }
                                        } else {
                                            null
                                        },
                                    )
                                }
                                is ChatItem.Proc -> {
                                    // 展开动画 260ms，高度是逐帧长的：把「底边进可视区」分几次跟着做，
                                    // 只滚最小距离，不打断用户已经滚到的位置
                                    val requester = remember(item.key) { BringIntoViewRequester() }
                                    ProcessPanel(
                                        lines = item.lines,
                                        running = chat.busy && item === chatItems.lastOrNull(),
                                        modifier = Modifier
                                            .bringIntoViewRequester(requester)
                                            // 过程容器现场长出来时弹一下；历史里的照旧直接摆
                                            .springIn(
                                                enabled = item.key in chat.freshKeys,
                                                key = item.key,
                                                origin = TransformOrigin(0f, 1f),
                                            ),
                                        onExpand = {
                                            scope.launch {
                                                repeat(6) { index ->
                                                    delay(60L * (index + 1))
                                                    runCatching { requester.bringIntoView() }
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        if (currentCompacting) {
                            item(key = "compacting") { CompactionRow() }
                        }
                    }
                }
                // 空态不进 LazyColumn：撑满视口的占位会被内容内边距顶成"可滚动"，
                // 收起/展开输入法时视口逐帧变化，canScrollForward 跟着抖、「↓」按钮闪成一片。
                // 空态的折光铺在页面最底层（见本函数开头），这里不再铺第二张
                // 换会话加载遮罩：与空态同一套折面，加载档翻浪并铺底，淡出播完自己撤掉
                if (orbShown) {
                    FoldLightField(
                        loading = orbLoading,
                        modifier = Modifier.fillMaxSize(),
                        onFading = { orbCollapsed = true },
                        onGone = { orbShown = false },
                    )
                }
                if (chatHasContent && chatHiddenBelow && !blank) {
                    FathomBackToBottom(
                        state = listState,
                        onClick = { scope.launch { scrollToBottom() } },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(start = FathomSpace.lg, end = FathomSpace.lg, top = FathomSpace.lg, bottom = FathomSpace.lg + bottomBarInset),
                        backdrop = glassBackdrop,
                    )
                }
                // 工具区浮层画在页面级（见函数收尾）：消息区只管消息与提示
                // 提示浮在底部玻璃上方居中：不占行、不顶消息，也不压输入框
                FathomNoticeHost(
                    text = notice,
                    onDismiss = { notice = null },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomBarInset),
                )
            }

        }

        // ---- 底部输入区：玻璃只包输入卡这一张圆角卡，四周透明（2026-12-18 用户定）----
        // 像顶栏一样让正文从卡片底下滚过去，列表下内边距按底部实测高度走，
        // 停在底部时最后一条消息落在卡片上方，继续滚才钻到卡片下面。
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .imePadding(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords -> bottomBarHeightPx = coords.size.height },
            ) {
                // 一次请求可能带好几题：按请求分组，卡里一题一题过，答完整组按题序一起交回。
                // 只认当前会话的题：快照里混着别的会话的待答项，串过来就会答错窗口。
                val questionGroup = chat.pending
                    .filter { it.sessionId.isBlank() || it.sessionId == chat.sessionId }
                    .groupBy { it.requestId }.entries.firstOrNull()
                if (questionGroup != null) {
                    QuestionCard(
                        requestId = questionGroup.key,
                        questions = questionGroup.value,
                        onSubmit = { answers -> ChatApi.replyQuestion(questionGroup.key, answers) },
                        onReject = { ChatApi.rejectQuestion(questionGroup.key) },
                        onError = { message -> chat.addError(message) },
                    )
                }

                chat.permissions.forEach { permission ->
                    PermissionCard(permission = permission, onError = { message -> notice = message })
                }

                // ---- 别的 App 点链接选方寸进来：底部给一条「下载到电脑」 ----
                LinkDownloadBar(
                    onNotice = { notice = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.xxs),
                )
                Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                        // ---- 待发附件条 ----
                        if (ChatAttachments.items.isNotEmpty()) {
                            LazyRow(
                                Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = FathomSpace.pageEdge),
                                horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
                            ) {
                                items(ChatAttachments.items, key = { it.id }) { item ->
                                    AttachmentChip(item = item, onRemove = { ChatAttachments.remove(item) })
                                }
                            }
                        }

                        // ---- 待发排队条（2026-11-30）：任务在跑时发的话排在引擎收件箱里，
                        // 这里逐条列出、可单条撤销；轮次跑完自动投递，投出去这条自己就消失了 ----
                        if (queued.isNotEmpty()) {
                            LazyRow(
                                Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = FathomSpace.pageEdge),
                                horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
                            ) {
                                items(queued, key = { it.id }) { item ->
                                    QueuedChip(item = item, onCancel = { cancelQueued(item) })
                                }
                            }
                        }

                        // ---- 输入区：左侧展开钮独立在玻璃框外，玻璃只包消息框本身 ----
                        // 发送钮留在消息框内；中间那块不分模式——轻点弹输入法、按住说话。
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.md),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.onGloballyPositioned { plusTopPx = it.positionInRoot().y.toInt() }) {
                                ComposerLeftButton(
                                    voiceOn = voiceOn,
                                    transcribing = voiceBusy,
                                    toolsOpen = toolsOpen,
                                    onClick = { toolsOpen = !toolsOpen },
                                )
                            }
                            Spacer(Modifier.width(FathomSpace.md))
                            FathomGlassSurface(
                                modifier = Modifier.weight(1f),
                                backdrop = glassBackdrop,
                                shape = RoundedCornerShape(FathomRadius.sheet),
                                rim = FathomRim.None,
                                fallback = FathomColors.Panel,
                            ) {
                        ChatComposerCard(
                            state = input,
                            placeholder = when {
                                // 转写中不摆字：整卡交给扫描点阵（2026-12-02 用户定）
                                voiceBusy -> ""
                                voiceOn -> "正在听…"
                                voiceEnabled -> "点按打字，按住说话"
                                else -> "点按打字"
                            },
                            voiceOn = voiceOn,
                            voiceLevel = voiceLevel,
                            voiceText = voiceText,
                            transcribing = voiceBusy,
                            busy = chat.busy,
                            queuing = chat.busy && (
                                input.text.isNotBlank() || ChatAttachments.readyItems.isNotEmpty()
                                ),
                            toolsOpen = toolsOpen,
                            onHoldStart = {
                                if (!voiceEnabled) return@ChatComposerCard
                                // 按住就开始录：松手后由 onHoldEnd 收尾并直接发出去
                                holding = true
                                holdRequested = true
                                if (!voiceOn) {
                                    // 新的一轮从干净状态开始：上一轮的取消标记不能带进来
                                    discardVoice = false
                                    sendAfterVoice = true
                                    voiceArm++
                                }
                            },
                            onHoldEnd = { cancelled ->
                                android.util.Log.i("VoiceGesture", "hold end cancelled=$cancelled voiceOn=$voiceOn")
                                holding = false
                                // 上滑取消：这一次说的话整段丢掉，既不发送，也把框里的字撤回。
                                // 同时让录音循环立刻收尾、跳过上传，界面马上能接下一次按压。
                                if (cancelled) {
                                    discardVoice = true
                                    mic?.discard = true
                                } else if (voiceOn) {
                                    voiceBusy = true
                                }
                                // 抬手就收：voiceOn 还没起来也照样设 stopped，
                                // listen 一开始就会看到 stopped 立刻收尾，不会白占一次麦克风。
                                stopVoice()
                            },
                            onSend = { send() },
                            onStop = { abortTurn() },
                            voiceEnabled = voiceEnabled,
                            modifier = Modifier.fillMaxWidth(),
                        )
                            }
                        }
                }
            }
        }

        // ---- 顶栏：组件库标准模板（通栏玻璃，浮在消息区之上）----
        // 正文从它底下滚过去，玻璃糊到认不出字；消息列表的上内边距按实测高度走，
        // 所以进会话第一条消息落在玻璃下面，只有往上滑才钻到底下。
        FathomTopBar(
            modifier = Modifier.align(Alignment.TopCenter),
            backdrop = glassBackdrop,
            onHeightChanged = { topBarHeight = it },
        ) {
                    // ---- 顶栏：左边抽屉入口（手机才给，平板会话栏常驻），中间模型选择器，右端上下文用量与执行/规划切换 ----
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(
                                start = FathomSpace.md,
                                top = FathomSpace.sm,
                                end = FathomSpace.pageEdge,
                                bottom = FathomSpace.md,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showDrawerButton) {
                            DrawerButton(onClick = onOpenDrawer)
                            Spacer(Modifier.width(FathomSpace.sm))
                        } else if (handleInset) {
                            // 侧栏把手浮在这一带上，标题从把手右边开始，不压在把手上
                            Spacer(Modifier.width(FathomDrawerHandleWidth + FathomSpace.sm))
                        }
                        // 会话标题换成模型选择器（2026-11-25 用户定）：点开不再跳「模型」页，
                        // 就地在这行正下方弹悬浮面板挑（2026-11-25 用户定），挑完写 chat_model 偏好
                        // 并推守护，下一发聊天即生效。顶栏摆模型名，厂商看分组（2026-12-14 用户定：
                        // 名称补成 DeepSeek Flash 这类短名后，顶栏跟着显示模型名，不再显示分组名）。
                        // 2026-12-02 用户定：模型是会话自己的——有会话按会话的（ChatModelSelection
                        // 在 openSession 里已绑定），新对话才用落盘默认。
                        val shownModel = sendSelection()
                        // 会话模型可能是引擎口径（cmd/opencode-go），先翻回分组 id 才能查到显示名
                        val shownSelection = shownModel?.let { (provider, model) ->
                            modelCatalog?.sessionSelection(provider, model) ?: (provider to model)
                        }
                        val modelLabel = shownSelection?.let { (provider, model) ->
                            modelCatalog?.modelName(provider, model) ?: model.substringAfterLast('/')
                        }?.let(::modelSuffix) ?: "选择模型"
                        Row(
                            Modifier
                                // 触发区只占模型名本身的宽度，不占满整排（2026-11-30 用户定）：
                                // 去掉 weight，右边留 spacer 把这行推开；长模型名限个上限，防撑破顶栏。
                                .widthIn(max = ModelLabelMaxWidth)
                                .clip(RoundedCornerShape(FathomRadius.row))
                                .clickable {
                                    // 展开面板那一下的触觉由 FathomGlassPopover 自己出，这里不再手写
                                    modelPickerOpen = true
                                    // 打开时顺手刷新一次各家用量（有缓存密钥，不回包也不挡面板）
                                    scope.launch { TopQuota.load(context) }
                                }
                                // 只报位置：面板贴着这一格的下沿弹出
                                .onGloballyPositioned { coords ->
                                    pickerLeftPx = coords.positionInRoot().x.toInt()
                                    pickerBottomPx =
                                        (coords.positionInRoot().y + coords.size.height).toInt()
                                }
                                .padding(vertical = FathomSpace.xxs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = modelLabel,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = FathomColors.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(FathomSpace.lg))
                        // 模型名靠左自然排，空出来的地方由这条 spacer 吃掉，
                        // 右侧依次是上下文水位球与执行/规划按钮（2026-12-24 用户定）。
                        Spacer(Modifier.weight(1f))
                        Spacer(Modifier.width(FathomSpace.xs))
                        // 上下文水位球：数字和水量都在圆里，到压缩阈值后按住 0.3 秒触发压缩
                        ContextUsageGauge(
                            percent = {
                                when {
                                    chat.sessionId == null -> 0f
                                    gaugeTarget == null -> null
                                    else -> gaugeLevel.value
                                }
                            },
                            active = canCompact,
                            compacting = currentCompacting,
                            onCompact = { currentSessionMeta?.let { compactSession(it) } },
                            backdrop = glassBackdrop,
                        )
                        Spacer(Modifier.width(FathomSpace.xs))
                        // 「思考构建」切换（执行／规划）：原在输入框左侧工具区，2026-11-25 用户定挪到
                        // 原「新建会话」的位置（顶栏最右）；新建会话改到侧栏独占一整排。
                        AgentModeButton(sessionId = chat.sessionId, running = chat.busy)
                    }

                    // 顶栏状态行：只在「正在重连」时占位，回到常态就把这一行的高度收掉。
                    // 加载中不再摆这一行：整屏折光已经在消息区说清楚了（2026-12-07 用户定）。
                    // 2026-11-15 用户报「重连成功后占位没撤，上方留一条空白」——常驻留白不合格。
                    // 收起走弹簧而不是硬消失：列表已经在底部时视口从上方长出来、正在看的消息不动，
                    // 只有短会话/空态会跟着上移一点，弹簧收比硬跳干净。
                    val statusText = if (reconnecting) "连接断开，正在重连…" else null
                    // 退出动画期间 statusText 已经是 null，留住最后一次非空的那句，别在淡出时闪成空行。
                    val lastStatus = remember { mutableStateOf("") }
                    SideEffect { if (statusText != null) lastStatus.value = statusText }
                    AnimatedVisibility(
                        visible = statusText != null,
                        enter = expandVertically(animationSpec = Motion.spatialSizeStrict) +
                            fadeIn(animationSpec = Motion.fade),
                        exit = shrinkVertically(animationSpec = Motion.spatialSizeStrict) +
                            fadeOut(animationSpec = Motion.fade),
                    ) {
                        Text(
                            text = lastStatus.value,
                            style = MaterialTheme.typography.bodySmall,
                            color = FathomColors.Amber,
                            maxLines = 1,
                            modifier = Modifier.padding(
                                horizontal = FathomSpace.pageEdge,
                                vertical = FathomSpace.xxs,
                            ),
                        )
                    }
        }

        // 工具区展开时，页面其它地方先接一次点击：点哪儿都把这列圆钮收起来（2026-11-24 用户定）。
        // 只收点击、不着色；排在浮层前面，浮层自己的按钮不受影响。
        // 点加号时这一层先吃掉那次点击、直接收起——结果与再点一次加号相同。
        if (toolsOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { toolsOpen = false },
                    ),
            )
        }

        // 输入框左侧工具区的浮层：底边钉在加号上方，输入框此刻多高都不改变它的位置
        ComposerToolTray(
            open = toolsOpen,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset {
                    // 加号上沿再抬一档，与单行输入时的间距保持一致
                    val gapPx = (FathomSpace.md + FathomSpace.sm).roundToPx()
                    val lift = pageBottomPx - plusTopPx + gapPx
                    IntOffset(0, if (plusTopPx == 0) 0 else -lift)
                },
            onCamera = {
                toolsOpen = false
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                if (granted) takePhoto() else cameraPermission.launch(Manifest.permission.CAMERA)
            },
            onImage = {
                toolsOpen = false
                imagePicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            onFile = {
                toolsOpen = false
                filePicker.launch("*/*")
            },
        )

        // 气泡长按的玻璃操作面板：画在页面层才能采到页面画面（列表里那一行只有行高那么一小块）
        BubbleActionOverlay(
            open = bubbleMenuOpen,
            line = bubbleMenuLine,
            anchor = bubbleMenuAnchor,
            pageLeftPx = pageLeftPx,
            pageTopPx = pageTopPx,
            pageWidthPx = pageWidthPx,
            onDismiss = {
                bubbleMenuOpen = false
                bubbleMenuLine = null
                bubbleMenuAnchor = null
            },
            // 收起动画还要用到内容：先只关，行与坐标留着，下次长按直接覆盖
            onRevert = {
                bubbleMenuOpen = false
                revertFrom(it)
            },
            onQuote = {
                bubbleMenuOpen = false
                quoteToInput(it)
            },
        )

        // 模型选择浮层的定位与装配在 ChatPickers.kt：
        // 坐标由顶栏量好传进去，选完这里负责落盘＋推守护，下一发聊天生效。
        ChatPickerOverlays(
            modelOpen = modelPickerOpen,
            onModelOpenChange = { modelPickerOpen = it },
            catalog = modelCatalog,
            pickerLeftPx = pickerLeftPx,
            pickerBottomPx = pickerBottomPx,
            pageLeftPx = pageLeftPx,
            pageTopPx = pageTopPx,
            pageWidthPx = pageWidthPx,
            onPickModel = { provider, model, variant ->
                val sid = chat.sessionId
                if (sid != null) {
                    // 已有会话：只改这个会话自己的模型（2026-12-02 用户定），
                    // 不落盘、不推守护——否则换个会话发消息就把默认模型带跑
                    ChatModelSelection.bind(sid, provider to model, variant)
                    sessionPicks[sid] = (provider to model) to variant?.takeIf { it.isNotBlank() }
                } else {
                    // 新对话里点选只改本次对话，不改默认模型（默认靠长按单独设置）
                    ChatModelSelection.update(provider to model, variant)
                }
            },
            onSetDefaultModel = { provider, model, variant ->
                writeDefaultSelection(context, provider, model, variant)
                // 还没建号的新对话直接沿用新默认；已有会话的模型不受影响
                if (chat.sessionId == null) ChatModelSelection.clear()
                scope.launch { pushSelection(provider, model, variant) }
            },
        )
    }
}

/**
 * 思考构建切换（执行／规划）：2026-11-25 用户定从输入框左侧工具区挪到顶栏最右，
 * 占的正是原「新建会话」那颗钮的位置（新建会话改到侧栏独占一整排）。
 * 单击即在两种模式间切——不收起任何东西，好让人看着图标变完。
 *
 * 图标从当前形态缩着淡出、从偏移角度拧回正位，看着像同一个图标在变形。
 *
 * 任务跑起来时图标自己动（2026-11-28 用户定）：
 * - 执行侧齿轮匀速慢转一圈 8 秒，停下**冻在当前角度**，不倒转回 0（回 0 像被复位，很假）；
 * - 思考侧灯泡里的折丝持续闪烁，玻璃轮廓始终不动，外面一层暖光跟着同一个节奏明灭。
 * 跑完立刻停，不留残余动作：齿轮停在原角度，灯丝落到暗色、外光归零。
 */
@Composable
internal fun AgentModeButton(sessionId: String?, running: Boolean) {
    val planning = GuardSettings.agentMode == AgentMode.Plan
    val label = if (planning) "规划模式，切换到执行模式" else "执行模式，切换到规划模式"
    val view = LocalView.current
    val tint = FathomColors.FgSoft
    // 只做图标切换，不再包按钮壳：无底色、无边框、无按压涟漪（2026-12-21 用户定）
    Box(
        modifier = Modifier
            .size(38.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = label,
            ) {
                Haptics.tap(view)
                // 先记在本会话的草稿里，发送时随 agent 带给守护落到会话上
                GuardSettings.updateAgentMode(
                    if (planning) AgentMode.Build else AgentMode.Plan,
                    sessionId = sessionId,
                )
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = planning,
            transitionSpec = {
                // 旧图标缩着淡出，新图标从偏移角度拧回正位：看着像同一个图标在变形
                (
                    scaleIn(initialScale = 0.45f, animationSpec = Motion.spatial) +
                        fadeIn(animationSpec = Motion.fade)
                    ).togetherWith(
                    scaleOut(targetScale = 0.45f, animationSpec = Motion.spatialFast) +
                        fadeOut(animationSpec = Motion.fade),
                )
            },
            label = "agentMode",
        ) { plan ->
            val spin = remember(plan) { Animatable(if (plan) -90f else 90f) }
            LaunchedEffect(spin) { spin.animateTo(0f, Motion.spatial) }
            Box(
                modifier = Modifier.graphicsLayer { rotationZ = spin.value },
                contentAlignment = Alignment.Center,
            ) {
                if (plan) {
                    ThinkScaleIcon(
                        tint = tint,
                        running = running,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    // 齿轮：角度由自己累计，停下的那一刻留在当前角度（animateTo 会跳回 0，像被复位）
                    val angle = remember { mutableFloatStateOf(0f) }
                    LaunchedEffect(running) {
                        if (!running) return@LaunchedEffect
                        var last = withFrameNanos { it }
                        while (true) {
                            withFrameNanos { now ->
                                val dt = (now - last) / 1_000_000_000f
                                last = now
                                angle.floatValue = (angle.floatValue + dt * 360f / GEAR_TURN_SECONDS) % 360f
                            }
                        }
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_mode_build),
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer { rotationZ = angle.floatValue },
                    )
                }
            }
        }
    }
}

/** 齿轮一圈的时长（秒）：慢到不抢注意力，又能看出在转。 */
private const val GEAR_TURN_SECONDS = 8f

/** 顶栏模型触发区的宽度上限：长模型名不把右端按钮挤走，到上限就省略。 */
private val ModelLabelMaxWidth = 200.dp

/** 顶栏只展示模型名后缀：DeepSeek Flash → Flash，DeepSeek Flash Free → Free。 */
private fun modelSuffix(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return trimmed
    return trimmed.substringAfterLast(' ', missingDelimiterValue = trimmed)
}

/** 天平一个来回的时长（秒）：一次"称重—倒向另一边"的完整往复。 */
private const val SCALE_CYCLE_SECONDS = 3.6f

/** 横梁端点升降幅度（24 画布单位）：1.0 时墨迹正好 51px 宽，与齿轮同宽且不出框。 */
private const val SCALE_TILT_UNIT = 1.0f

/**
 * 思考（规划）图标：天平（倒 T 支点 + 横梁 + 两个横杆托盘）。
 *
 * 支点是**竖立柱 + 底横线**（倒 T），不是三角形——这个写法抄自 Lucide 官方 `scale`
 * 的底座（`M12 3v18` + `M7 21h10`），也是真实天平的样子（2026-11-29 用户要求换掉三角）。
 *
 * 动效刻意与执行侧齿轮错开：齿轮是**匀速旋转**（持续位移），这里是**横梁往复摆动**
 * （正弦，两端自然停顿），并排看一个是机械在转，一个是拿不准该往哪边偏。
 * 偏低的一侧转暖—"较重的那头"就是此刻倾向的方案。
 *
 * **颜色与尺寸必须与齿轮完全一致**（2026-11-29 用户要求）。齿轮走 `Icon(tint = tint)`，
 * 用的就是按钮给的 `FgSoft` 全不透明色、笔画 2.0、墨迹 51×51 占满画框；
 * 所以这里不做任何减光或半透明，笔画同样 2.0，横梁半长 7.0 + 托盘半长 3.0
 * 让墨迹也正好 51px 宽。托盘半长 3.0 而不是 2.2，是因为 20dp 下 10px 的横杆
 * 与吊绳差不多粗、读不成"盘"；加宽到 14px 后才看得出这是托盘。
 * 早前那版用 55% 半透明再造暗态，等于把整个图标压暗一档，与齿轮并排明显偏灰；
 * 且各条线分别半透明时，交叉处 1-(1-0.55)² ≈ 0.80，会比别处深一档出现割裂感。
 * 现在所有笔画都是同一个不透明色，交叉处叠多少次颜色都一样。
 *
 * 高度上它天生比齿轮矮（44px 对 51px）：真实天平就是扁的，Lucide 官方 scale
 * 在 24 画布里也只占 22×18。所以不靠加细节去凑方形，那只会让 20dp 糊成一块。
 */
@Composable
private fun ThinkScaleIcon(tint: Color, running: Boolean, modifier: Modifier = Modifier) {
    val phase = rememberScalePhase(running)

    Canvas(modifier) {
        // 画布按 24×24 设计，与齿轮同一套口径；u = 每单位像素
        val u = size.minDimension / 24f

        val tilt = if (running) {
            SCALE_TILT_UNIT * sin(phase.value * 2f * PI.toFloat())
        } else {
            0f
        }
        // 偏低（较重）的那一侧更暖
        val swing = tilt / SCALE_TILT_UNIT
        val litLeft = if (running) (0.5f + swing * 0.85f).coerceIn(0f, 1f) else 0f
        val litRight = if (running) (0.5f - swing * 0.85f).coerceIn(0f, 1f) else 0f

        val leftY = SCALE_PIVOT_Y + tilt
        val rightY = SCALE_PIVOT_Y - tilt
        val strokeW = SCALE_STROKE * u

        // 所有笔画同一个不透明色：只有托盘会转暖，其余恒等于齿轮的前景色。
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, lit: Float = 0f) {
            drawLine(
                color = if (lit > 0f) tint.blend(FathomColors.Amber, lit) else tint,
                start = Offset(x1 * u, y1 * u),
                end = Offset(x2 * u, y2 * u),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
        }

        // 倒 T 支点：竖立柱 + 底横线（Lucide scale 的底座写法），不是三角
        line(SCALE_PIVOT_X, SCALE_PIVOT_Y, SCALE_PIVOT_X, SCALE_BASE_Y)
        line(SCALE_PIVOT_X - SCALE_FOOT, SCALE_BASE_Y, SCALE_PIVOT_X + SCALE_FOOT, SCALE_BASE_Y)

        // 横梁：与支点同色，靠形状而不是靠明暗区分层次
        line(SCALE_PIVOT_X - SCALE_HALF, leftY, SCALE_PIVOT_X + SCALE_HALF, rightY)

        // 吊绳 + 横杆托盘：偏低的一侧亮起。托盘比吊绳宽得多，否则 20dp 下会读成绳头。
        line(SCALE_PIVOT_X - SCALE_HALF, leftY, SCALE_PIVOT_X - SCALE_HALF, leftY + SCALE_ROPE)
        line(
            SCALE_PIVOT_X - SCALE_HALF - SCALE_PAN_HALF, leftY + SCALE_ROPE,
            SCALE_PIVOT_X - SCALE_HALF + SCALE_PAN_HALF, leftY + SCALE_ROPE, litLeft,
        )
        line(SCALE_PIVOT_X + SCALE_HALF, rightY, SCALE_PIVOT_X + SCALE_HALF, rightY + SCALE_ROPE)
        line(
            SCALE_PIVOT_X + SCALE_HALF - SCALE_PAN_HALF, rightY + SCALE_ROPE,
            SCALE_PIVOT_X + SCALE_HALF + SCALE_PAN_HALF, rightY + SCALE_ROPE, litRight,
        )
    }
}

// 天平设计坐标（24 画布单位）。托盘半长 + 横梁半长 = 10，外缘落在 x=2/x=22，
// 笔迹外缘正好 x=1/x=23，墨迹 51px 宽，与齿轮同宽
private const val SCALE_PIVOT_X = 12.0f
private const val SCALE_PIVOT_Y = 4.4f
private const val SCALE_BASE_Y = 21.2f

/** 倒 T 的底横线半长。Lucide scale 的底座是 10 宽（M7 21h10）。 */
private const val SCALE_FOOT = 4.8f

/** 横梁半长。与 [SCALE_PAN_HALF] 合计 10，才能让墨迹守住 51px。 */
private const val SCALE_HALF = 7.0f

/** 吊绳长度。必须大于笔画宽 2.0，否则静止态托盘会和横梁压在一起；
 *  3.0 时净间隙约 2.3px，55px 下能看出托盘是挂在横梁下面的一块。 */
private const val SCALE_ROPE = 3.0f

/** 横杆托盘半长：3.0 时托盘实际 14px 宽，是吊绳的 3 倍，20dp 下能读成"盘"。 */
private const val SCALE_PAN_HALF = 3.0f

/** 与齿轮同一个笔画粗细（ic_mode_build.xml 是 strokeWidth=2）。 */
private const val SCALE_STROKE = 2.0f

/** 在齿轮那个前景色与 [to] 之间按 [k] 取色，结果恒为不透明。 */
private fun Color.blend(to: Color, k: Float): Color {
    val t = k.coerceIn(0f, 1f)
    return Color(
        red = red + (to.red - red) * t,
        green = green + (to.green - green) * t,
        blue = blue + (to.blue - blue) * t,
        alpha = 1f,
    )
}

/**
 * 天平进度（0~1 循环）：只在 [running] 时建动画，任务一结束就撤。
 *
 * 系统关掉动画时进度停在 0，横梁停在水平位、两侧都是暗色——退化成静态天平，
 * 不会卡在"歪着"。
 */
@Composable
private fun rememberScalePhase(running: Boolean): State<Float> {
    if (!running) return remember { mutableStateOf(0f) }
    val transition = rememberInfiniteTransition(label = "scaleSwing")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween((SCALE_CYCLE_SECONDS * 1000).toInt(), easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "scalePhase",
    )
}


// ---- 顶栏 ----

/** 抽屉开关（只在手机档出现）：全部会话都在抽屉里。 */
@Composable
internal fun DrawerButton(onClick: () -> Unit) {
    FathomIconButton(
        icon = painterResource(R.drawable.ic_menu),
        contentDescription = "会话",
        onClick = onClick,
        size = FathomButtonSize.Medium,
        shape = FathomButtonShape.Pill,
        // 不做玻璃（2026-12-02 用户定）：顶栏压在正文上，玻璃在这颗钮上只剩
        // 一块发白的实心圆，看着像贴上去的
        glass = false,
    )
}
