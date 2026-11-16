package com.lbzz.servicemanager.ui.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomNoticeState
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSlider
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.findActivity
import com.lbzz.servicemanager.ui.shell.GuardSettings
import com.lbzz.servicemanager.ui.shell.ThemeMode
import com.lbzz.servicemanager.update.UpdateCenter
import com.lbzz.servicemanager.update.UpdateState
import kotlin.math.abs
import kotlin.math.roundToInt

/** 字体档位为连续滑条，按 5% 取整：拖到哪算哪，但不留 113% 这种没意义的刻度。 */
private fun quantizeFontScale(value: Float): Float {
    val step = 0.05f
    val snapped = (value / step).roundToInt() * step
    return snapped.coerceIn(GuardSettings.MIN_FONT_SCALE, GuardSettings.MAX_FONT_SCALE)
}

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
    // 拖动中的预览值；null 表示没在拖，显示已落盘的字号
    var preview by remember { mutableStateOf<Float?>(null) }
    // 字号是资源级配置，只能重建 Activity 才生效；重建后外壳会把用户送回这一页。
    fun pick(value: Float) {
        if (abs(scale - value) < 0.01f) return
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
    GuardSubPage(title = "设置", onBack = onBack, modifier = modifier, insetTop = insetTop) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = FathomSpace.pageEdge),
            ) {
                Spacer(Modifier.height(FathomSpace.md))
                FathomCard {
                    ThemeRow(selected = theme, onSelect = ::pickTheme)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = FathomSpace.lg)
                            .height(1.dp)
                            .background(FathomColors.Border),
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
                    ) {
                        val shown = preview ?: scale
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "字体大小",
                                style = MaterialTheme.typography.bodyMedium,
                                color = FathomColors.White,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${(shown * 100).roundToInt()}%",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = FathomColors.AccentHi,
                            )
                        }
                        FathomSlider(
                            value = shown,
                            onValueChange = { preview = quantizeFontScale(it) },
                            valueRange = GuardSettings.MIN_FONT_SCALE..GuardSettings.MAX_FONT_SCALE,
                            onValueChangeFinished = {
                                val committed = preview
                                preview = null
                                if (committed != null) pick(committed)
                            },
                        )
                    }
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
                UpdateCard(notice)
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
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        ) {
            ThemeMode.entries.forEach { mode ->
                val active = mode == selected
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (active) FathomColors.AccentHi else FathomColors.FgSoft,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(FathomRadius.row))
                        .background(if (active) FathomColors.AccentSoft else FathomColors.CardInner)
                        .clickable { onSelect(mode) }
                        .padding(vertical = FathomSpace.sm),
                )
            }
        }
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
 * 「版本 + 检查更新」卡片：只有一行，左边「版本」、右边版本号，整张卡点一下就检查。
 *
 * 口径（用户 2026-11-15 定）：卡片上不写状态、不摆按钮；检查结果用屏幕下侧的提示条弹一句
 * （已是最新 / 失败原因 / 已下载），下载进度看通知栏。进入页面时的旧状态不重复弹。
 * 已下载好再点卡片就交给系统安装器（后台时只能点通知，Android 10 起后台不许启动 Activity）。
 */
@Composable
private fun UpdateCard(notice: FathomNoticeState) {
    val context = LocalContext.current
    val state = UpdateCenter.state
    // 装机版本只取一次：安装新包会整个进程重启，没必要每帧读 PackageManager
    val versionName = remember(context) { runCatching { UpdateCenter.installed(context).second }.getOrNull() ?: "-" }

    // 通知栏进度要 POST_NOTIFICATIONS（Android 13+）。第一次点检查时顺手要一次，
    // 拒了也照下——只是看不到进度，不该因此卡住更新。
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { UpdateCenter.check(context) }
    fun onCheck() {
        val needPermission = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needPermission) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        else UpdateCenter.check(context)
    }

    fun activate() {
        val message = when (state) {
            is UpdateState.Checking -> "正在检查更新…"
            is UpdateState.Downloading -> "正在下载，进度看通知栏"
            is UpdateState.Ready -> null
            else -> null
        }
        if (message != null) {
            notice.show(message)
            return
        }
        // 已下载好就直接交给系统安装器；拉不动（权限/机型限制）再重走检查
        if (state is UpdateState.Ready && UpdateCenter.installReady(context)) return
        onCheck()
    }

    // 检查结果统一走底部提示条；进页面时已经是这个状态就不再弹一遍
    var lastHandled by remember { mutableStateOf<UpdateState>(state) }
    LaunchedEffect(state) {
        if (state === lastHandled) return@LaunchedEffect
        lastHandled = state
        val message = when (state) {
            is UpdateState.Latest -> "已是最新版本 ${state.versionName}"
            is UpdateState.Failed -> state.message
            is UpdateState.Ready ->
                if (UpdateCenter.foreground) "已下载，正在安装" else "已下载，点通知栏安装"
            else -> null
        }
        if (message != null) notice.show(message)
    }

    FathomCard(onClick = ::activate) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "版本",
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(
                versionName,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.AccentHi,
            )
        }
    }
}
