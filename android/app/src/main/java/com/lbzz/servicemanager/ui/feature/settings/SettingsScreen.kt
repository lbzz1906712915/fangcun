package com.lbzz.servicemanager.ui.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomNoticeState
import com.lbzz.guard.components.FathomFontSizeRow
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSegmented
import com.lbzz.guard.components.FathomSlider
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.findActivity
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.shell.GuardSettings
import com.lbzz.servicemanager.ui.shell.ThemeMode
import com.lbzz.guard.update.FathomUpdateCard
import com.lbzz.guard.update.GuardChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 语音热词条数上限，与守护侧 `guard/services/dictation.py` 的 MAX_HOTWORDS 对齐。 */
private const val HOTWORDS_MAX = 100

/** 字体档位走组件库的 FathomFontSizeRow（四档刻度），这里只管提交与重建。 */

/**
 * 设置页（抽屉底部的「设置」进入）。
 *
 * 「显示」里两项：主题三档（跟随 / 浅色 / 深色）、字体大小滑条，都改完立即生效并持久化。
 * 两者都要重建 Activity 才真正落地（主题影响原生 View/WebView 的取色，
 * 字号是资源级配置），重建后外壳会把用户送回这一页。滑条拖动时只更新预览数字，
 * 松手才提交并重建——边拖边重建会打断手势。
 * 不做「跟系统字号联动」的开关——界面本来就是独立刻度，多一个开关只会多一种看不懂的状态。
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    val scale = GuardSettings.fontScale
    val theme = GuardSettings.themeMode
    val context = LocalContext.current
    // 设备切换后刷新一次：lite 子机不显示语音热词入口。
    var deviceRevision by remember { mutableStateOf(0) }
    val isLite = remember(deviceRevision) { GuardChannel.isLite(context) }
    // 字号是资源级配置，只能重建 Activity 才生效；重建后外壳会把用户送回这一页。
    fun pick(value: Float) {
        if (value == scale) return
        GuardSettings.updateFontScale(value)
        GuardSettings.requestReopenSettings()
        context.findActivity()?.recreate()
    }
    fun pickTheme(value: ThemeMode) {
        if (value == theme) return
        GuardSettings.updateThemeMode(value)
        GuardSettings.requestReopenSettings()
        context.findActivity()?.recreate()
    }
    // 检查更新的结果走屏幕下侧的提示条，不弹系统 Toast、也不占页面版面
    val notice = rememberFathomNotice()
    GuardSubPage(title = "设置", onBack = onBack, modifier = modifier, insetTop = insetTop) { topInset ->
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = FathomSpace.pageEdge),
            ) {
                Spacer(Modifier.height(topInset + FathomSpace.md))
                FathomCard {
                    ThemeRow(selected = theme, onSelect = ::pickTheme)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = FathomSpace.lg)
                            .height(1.dp)
                            .background(FathomColors.Border),
                    )
                    // 字号四档（小/标准/大/特大）走组件库那一行：刻度全 App 一份，
                    // 拖动只改预览，松手才提交并重建（2026-11-17 用户要求几个 App 对齐）
                    FathomFontSizeRow(value = scale, onCommit = ::pick)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = FathomSpace.lg)
                            .height(1.dp)
                            .background(FathomColors.Border),
                    )
                    AutoCompactRow()
                }
                Spacer(Modifier.height(FathomSpace.md))
                DevicesCard(notice) { deviceRevision++ }
                if (!isLite) {
                    Spacer(Modifier.height(FathomSpace.md))
                    HotwordsCard(notice)
                }
                Spacer(Modifier.height(FathomSpace.md))
                FathomUpdateCard(onNotice = { notice.show(it) })
                Spacer(Modifier.height(FathomSpace.xxxl))
            }
            FathomNoticeHost(
                state = notice,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** 主题三档：跟随系统 / 浅色 / 深色，一排等宽；选中项用强调浅底。 */
@Composable
private fun ThemeRow(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
    ) {
        Text(
            "主题",
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
        )
        Spacer(Modifier.height(FathomSpace.sm))
        FathomSegmented(
            items = ThemeMode.entries,
            selected = selected,
            onSelect = onSelect,
            label = { it.label },
        )
    }
}

/** 自动压缩阀值：5% 一格，拖动只改预览，松手落盘；不用重建 Activity。 */
@Composable
private fun AutoCompactRow() {
    val saved = GuardSettings.autoCompact
    var preview by remember { mutableStateOf<Int?>(null) }
    val shown = preview ?: saved
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "自动压缩阀值",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(
                "$shown%",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.AccentHi,
            )
        }
        Text(
            "上下文占用到线就自动压缩",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Muted,
        )
        FathomSlider(
            value = shown.toFloat(),
            onValueChange = {
                preview = ((it / 5f).roundToInt() * 5).coerceIn(
                    GuardSettings.MIN_AUTO_COMPACT,
                    GuardSettings.MAX_AUTO_COMPACT,
                )
            },
            valueRange = GuardSettings.MIN_AUTO_COMPACT.toFloat()..GuardSettings.MAX_AUTO_COMPACT.toFloat(),
            onValueChangeFinished = {
                val committed = preview
                preview = null
                if (committed != null) GuardSettings.updateAutoCompact(committed)
            },
        )
    }
}

/** 浏览器角色判断与「默认浏览器」卡片已移除（2026-11-16 用户定）：设置页不再摆这一项。 */

/**
 * 设备（2026-12-17 用户定）：一台机器一条记录，点一下就把全部请求切过去。
 *
 * 设备身份取守护 discovery 的 instanceId，名字取机器名——同一台机器换 IP、
 * 换隧道都不用重配，只要还在这张表里。第一次接 Windows 那台必须手填 IP:端口：
 * App 手上没有它的任何地址，mDNS 也不是每个路由器都放行。
 */
@Composable
private fun DevicesCard(notice: FathomNoticeState, onDeviceChanged: () -> Unit = {}) {
    val context = LocalContext.current
    var devices by remember { mutableStateOf(GuardChannel.devices(context)) }
    var active by remember { mutableStateOf(GuardChannel.activeId(context)) }
    var adding by remember { mutableStateOf(false) }
    val input = rememberTextFieldState("")
    val scope = rememberCoroutineScope()

    fun refresh() {
        devices = GuardChannel.devices(context)
        active = GuardChannel.activeId(context)
    }

    fun submit() {
        if (adding) return
        val value = input.text.toString().trim()
        if (value.isEmpty()) return
        adding = true
        scope.launch {
            try {
                val device = withContext(Dispatchers.IO) { GuardChannel.addDevice(context, value) }
                input.clearText()
                refresh()
                onDeviceChanged()
                notice.show("已添加 ${device.title}")
            } catch (t: Throwable) {
                notice.show(t.message?.takeIf { it.isNotBlank() } ?: "连不上这台设备", true)
            } finally {
                adding = false
            }
        }
    }

    FathomCard {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "设备",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.White,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${devices.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.MutedDim,
                )
            }
            devices.forEach { device ->
                val selected = device.id == active
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !selected) {
                            GuardChannel.selectDevice(context, device.id)
                            refresh()
                            onDeviceChanged()
                            notice.show("已切到 ${device.title}")
                        }
                        .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (selected) FathomColors.AccentHi else FathomColors.Track),
                    )
                    Spacer(Modifier.width(FathomSpace.sm))
                    Column(Modifier.weight(1f)) {
                        Text(
                            device.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (selected) FathomColors.White else FathomColors.Muted,
                            maxLines = 1,
                        )
                        if (device.subtitle.isNotBlank()) {
                            Text(
                                device.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = FathomColors.MutedDim,
                                maxLines = 1,
                            )
                        }
                    }
                    if (selected) {
                        Text(
                            "当前",
                            style = MaterialTheme.typography.labelMedium,
                            color = FathomColors.AccentHi,
                        )
                    } else if (GuardChannel.isBuiltin(device.id)) {
                        // 内置的两台守机删不掉：开关里永远有它，这里也给个能对齐的占位。
                        Spacer(Modifier.size(24.dp))
                    } else {
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable(onClickLabel = "删除 ${device.title}") {
                                    GuardChannel.removeDevice(context, device.id)
                                    refresh()
                                    onDeviceChanged()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("×", style = MaterialTheme.typography.labelMedium, color = FathomColors.MutedDim)
                        }
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FathomSpace.lg)
                    .padding(bottom = FathomSpace.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    FathomInput(
                        state = input,
                        placeholder = "192.168.1.20:8888",
                        maxLines = 1,
                        glass = false,
                        fill = FathomColors.Track,
                        verticalPadding = FathomSpace.sm,
                        onImeSend = { submit() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.width(FathomSpace.sm))
                FathomButton(
                    text = "添加",
                    onClick = { submit() },
                    size = FathomButtonSize.Small,
                    enabled = input.text.isNotBlank() && !adding,
                )
            }
        }
    }
}

/**
 * 语音热词（2026-12-02 用户定）：识别前把这份词表喂给电脑上的模型做偏置，
 * 专名与技术词一次就认对，不用事后再跑一遍纠错模型（那一步要 1 秒，还会误改）。
 *
 * 词表存在**电脑上**（`state/hotwords.json`），识别时守护自己读；这一页只是编辑器，
 * 进页面读一次、每次增删把整份交回去——录音请求里不带任何热词数据。
 *
 * 折叠收纳（2026-12-02 用户定）：平时只占一行标题，展开才是输入框和词条；
 * 词条就是「词 ×」，叉紧挨着词，点叉即删，不写说明文字。
 */
@Composable
private fun HotwordsCard(notice: FathomNoticeState) {
    var expanded by remember { mutableStateOf(false) }
    // null = 还在读；空列表 = 电脑上确实一条都没有
    var words by remember { mutableStateOf<List<String>?>(null) }
    val input = rememberTextFieldState("")
    val scope = rememberCoroutineScope()

    fun push(next: List<String>, after: () -> Unit = {}) {
        scope.launch {
            try {
                words = GuardApi.saveHotwords(next)
                after()
            } catch (t: Throwable) {
                notice.show(t.message?.takeIf { it.isNotBlank() } ?: "连不上电脑，热词没存上", true)
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { GuardApi.hotwords() }
            .onSuccess { words = it }
            .onFailure { notice.show("连不上电脑，热词读不出来", true) }
    }

    fun submit() {
        val current = words ?: return
        val text = input.text.toString().trim()
        when {
            text.isEmpty() -> return
            current.size >= HOTWORDS_MAX -> notice.show("最多 $HOTWORDS_MAX 条，先删掉不用的")
            current.any { it.equals(text, ignoreCase = true) } -> notice.show("这条已经在列表里了")
            else -> push(current + text) { input.clearText() }
        }
    }

    FathomCard {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "语音热词",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.White,
                    modifier = Modifier.weight(1f),
                )
                words?.takeIf { it.isNotEmpty() }?.let { list ->
                    Text(
                        "${list.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.MutedDim,
                    )
                    Spacer(Modifier.width(FathomSpace.sm))
                }
                HotwordsChevron(expanded)
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FathomSpace.lg)
                        .padding(bottom = FathomSpace.md),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            FathomInput(
                                state = input,
                                placeholder = "例如 Dockerfile",
                                maxLines = 1,
                                glass = false,
                                fill = FathomColors.Track,
                                verticalPadding = FathomSpace.sm,
                                onImeSend = ::submit,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.width(FathomSpace.sm))
                        FathomButton(
                            text = "添加",
                            onClick = ::submit,
                            size = FathomButtonSize.Small,
                            enabled = input.text.isNotBlank(),
                        )
                    }
                    val list = words.orEmpty()
                    if (list.isNotEmpty()) {
                        Spacer(Modifier.height(FathomSpace.sm))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
                            verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
                        ) {
                            list.forEach { word ->
                                HotwordChip(word) { push(list - word) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 展开指示：一个细折角，展开时转 180°，不另占位置。 */
@Composable
private fun HotwordsChevron(expanded: Boolean) {
    val angle by animateFloatAsState(if (expanded) 180f else 0f, label = "hotwords-chevron")
    Canvas(Modifier.size(12.dp).rotate(angle)) {
        val path = Path().apply {
            moveTo(size.width * 0.15f, size.height * 0.35f)
            lineTo(size.width * 0.5f, size.height * 0.7f)
            lineTo(size.width * 0.85f, size.height * 0.35f)
        }
        drawPath(
            path,
            color = FathomColors.MutedDim,
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

/** 词条：词后面紧跟着一个叉，点叉即删（2026-12-02 用户定的紧凑写法）。 */
@Composable
private fun HotwordChip(word: String, onRemove: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.Track)
            .padding(start = FathomSpace.md, end = 1.dp, top = 1.dp, bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            word,
            style = MaterialTheme.typography.labelMedium,
            color = FathomColors.White,
            maxLines = 1,
        )
        Box(
            Modifier
                .size(20.dp)
                .clip(CircleShape)
                .clickable(onClickLabel = "删除 $word", onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "×",
                style = MaterialTheme.typography.labelMedium,
                color = FathomColors.MutedDim,
            )
        }
    }
}
