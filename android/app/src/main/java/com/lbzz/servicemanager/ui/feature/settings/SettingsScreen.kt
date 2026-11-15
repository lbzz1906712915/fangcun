package com.lbzz.servicemanager.ui.feature.settings

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lbzz.guard.components.GuardCard
import com.lbzz.guard.components.GuardNoticeHost
import com.lbzz.guard.components.GuardNoticeState
import com.lbzz.guard.components.GuardColors
import com.lbzz.guard.components.GuardSlider
import com.lbzz.guard.components.GuardSpace
import com.lbzz.guard.components.GuardSwitchRow
import com.lbzz.guard.components.PillButton
import com.lbzz.guard.components.PillTone
import com.lbzz.guard.components.rememberGuardNotice
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.components.findActivity
import com.lbzz.servicemanager.ui.shell.GuardSettings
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
 * 设置页（工具页右上角齿轮进入）。
 *
 * 「显示」里两项：深色模式开关、字体大小滑条，都改完立即生效并持久化。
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
    val dark = GuardSettings.dark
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
    fun setDark(value: Boolean) {
        if (value == dark) return
        GuardSettings.updateDark(value)
        GuardSettings.requestReopenSettings()
        context.findActivity()?.recreate()
    }
    // 检查更新的结果走屏幕下侧的提示条，不弹系统 Toast、也不占页面版面
    val notice = rememberGuardNotice()
    GuardSubPage(title = "设置", onBack = onBack, modifier = modifier, insetTop = insetTop) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = GuardSpace.pageEdge),
            ) {
                Spacer(Modifier.height(GuardSpace.md))
                GuardCard {
                    GuardSwitchRow(
                        title = "深色模式",
                        checked = dark,
                        onCheckedChange = { setDark(it) },
                        titleStyle = MaterialTheme.typography.bodyMedium,
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GuardSpace.lg)
                            .height(1.dp)
                            .background(GuardColors.Border),
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.md),
                    ) {
                        val shown = preview ?: scale
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "字体大小",
                                style = MaterialTheme.typography.bodyMedium,
                                color = GuardColors.White,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${(shown * 100).roundToInt()}%",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = GuardColors.AccentHi,
                            )
                        }
                        GuardSlider(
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
                }
                Spacer(Modifier.height(GuardSpace.md))
                DefaultBrowserCard()
                Spacer(Modifier.height(GuardSpace.md))
                UpdateCard(notice)
                Spacer(Modifier.height(GuardSpace.xxxl))
            }
            GuardNoticeHost(
                state = notice,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** 浏览器角色：能不能判、判成什么，就这三种答案，不猜。 */
private enum class BrowserRoleState { Default, NotDefault, Unknown }

/** 当前这台机器上方寸是不是系统默认浏览器。 */
private fun browserRoleState(context: Context): BrowserRoleState {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val roles = context.getSystemService(RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
            return if (roles.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                BrowserRoleState.Default
            } else {
                BrowserRoleState.NotDefault
            }
        }
    }
    // 老系统与不走 RoleManager 的定制 ROM：只能问系统「https 链接默认交给谁」。
    // Android 11+ 有包可见性过滤，问不出来就如实说"不确定"，不假报未设置。
    val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
    val resolved = runCatching {
        context.packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
    }.getOrNull() ?: return BrowserRoleState.Unknown
    return if (resolved.activityInfo?.packageName == context.packageName) {
        BrowserRoleState.Default
    } else {
        BrowserRoleState.NotDefault
    }
}

/**
 * 「默认浏览器」卡片。
 *
 * 系统只在 App 声明了 http/https + BROWSABLE（见 AndroidManifest 的 VIEW 过滤器）之后，
 * 才把方寸列进「默认应用 · 浏览器」；这里给一个直达入口：能走 RoleManager 就弹系统的
 * 「设为默认浏览器」，走不通就退回系统「默认应用」设置页，让用户在那里选。
 * 设定之后任何 App 里点链接都直接进内置浏览页，返回就退回原来那个 App。
 */
@Composable
private fun DefaultBrowserCard() {
    val context = LocalContext.current
    var state by remember { mutableStateOf(browserRoleState(context)) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { state = browserRoleState(context) }

    fun openSettings() {
        val role = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(RoleManager::class.java)
        } else {
            null
        }
        // 已经是默认了就别再弹「设为默认」，直接去默认应用页看当前选择
        val intent = if (state == BrowserRoleState.NotDefault && role != null &&
            role.isRoleAvailable(RoleManager.ROLE_BROWSER)
        ) {
            role.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
        } else {
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        }
        val ok = runCatching { launcher.launch(intent) }.isSuccess ||
            runCatching { launcher.launch(Intent(Settings.ACTION_SETTINGS)) }.isSuccess
        if (!ok) state = browserRoleState(context)
    }

    val hint = when (state) {
        BrowserRoleState.Default -> "已是系统默认浏览器：任何 App 里点链接都进这里"
        BrowserRoleState.NotDefault -> "还不是默认：设完之后点链接不再问「用什么打开」"
        BrowserRoleState.Unknown -> "去系统的「默认应用 · 浏览器」里选方寸"
    }

    GuardCard {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.md),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "默认浏览器",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GuardColors.White,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = GuardColors.Muted)
                }
                Spacer(Modifier.size(GuardSpace.md))
                PillButton(
                    text = if (state == BrowserRoleState.Default) "去查看" else "去设置",
                    onClick = { openSettings() },
                    tone = PillTone.Primary,
                    textStyle = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/**
 * 「版本 + 检查更新」卡片：只有一行，左边「版本」、右边版本号，整张卡点一下就检查。
 *
 * 口径（用户 2026-11-15 定）：卡片上不写状态、不摆按钮；检查结果用屏幕下侧的提示条弹一句
 * （已是最新 / 失败原因 / 已下载），下载进度看通知栏。进入页面时的旧状态不重复弹。
 * 已下载好再点卡片就交给系统安装器（后台时只能点通知，Android 10 起后台不许启动 Activity）。
 */
@Composable
private fun UpdateCard(notice: GuardNoticeState) {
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

    GuardCard(onClick = ::activate) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = GuardSpace.lg, vertical = GuardSpace.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "版本",
                style = MaterialTheme.typography.bodyMedium,
                color = GuardColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(
                versionName,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = GuardColors.AccentHi,
            )
        }
    }
}
