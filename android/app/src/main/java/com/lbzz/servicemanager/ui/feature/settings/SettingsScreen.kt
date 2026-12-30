package com.lbzz.servicemanager.ui.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomPageLayer
import com.lbzz.guard.components.FathomNoticeHost
import com.lbzz.guard.components.FathomNoticeState
import com.lbzz.guard.components.FathomFontSizeRow
import com.lbzz.guard.components.FathomSegmented
import com.lbzz.guard.components.FathomSlider
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSwitchRow
import com.lbzz.guard.components.rememberFathomNotice
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.findActivity
import com.lbzz.servicemanager.ui.shell.GuardSettings
import com.lbzz.servicemanager.ui.shell.PairingRow
import com.lbzz.servicemanager.ui.shell.QrScanPage
import com.lbzz.servicemanager.ui.shell.handlePairQr
import com.lbzz.servicemanager.ui.shell.ThemeMode
import com.lbzz.guard.components.FathomUpdateCard
import kotlin.math.roundToInt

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
    var scanning by remember { mutableStateOf(false) }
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
                    PairingRow(
                        onNotice = { msg, isError -> notice.show(msg, isError) },
                        onScan = { scanning = true },
                    )
                }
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
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = FathomSpace.lg)
                            .height(1.dp)
                            .background(FathomColors.Border),
                    )
                    FathomSwitchRow(
                        title = "自动更新",
                        checked = GuardSettings.autoUpdate,
                        onCheckedChange = { GuardSettings.updateAutoUpdate(it) },
                        titleStyle = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.height(FathomSpace.md))
                FathomUpdateCard(onNotice = { notice.show(it) })
                Spacer(Modifier.height(FathomSpace.xxxl))
            }
            FathomNoticeHost(
                state = notice,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            FathomPageLayer(
                visible = scanning,
                predictiveBack = { scanning = false },
            ) {
                QrScanPage(
                    onCancel = { scanning = false },
                    onResult = { text ->
                        if (handlePairQr(text)) {
                            scanning = false
                        } else {
                            notice.show("不是方寸配对二维码", true)
                        }
                    },
                )
            }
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
