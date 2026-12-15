package com.lbzz.guard.update

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「版本 + 检查更新」卡片：一行「版本 / 版本号」，整张卡点一下就检查（用户 2026-11-15 定）。
 *
 * 卡片上不写状态、不摆按钮；检查结果用调用方的提示条弹一句（已是最新 / 失败原因 / 已下载），
 * 下载进度看通知栏。全 App 共用这一张，设置页不再各写一遍。
 */
@Composable
fun FathomUpdateCard(
    onNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val state = UpdateCenter.state
    // 装机版本只取一次：安装新包会整个进程重启，没必要每帧读 PackageManager
    val versionName = remember(context) {
        runCatching { UpdateCenter.installed(context).second }.getOrNull() ?: "-"
    }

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
            else -> null
        }
        if (message != null) {
            onNotice(message)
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
        if (message != null) onNotice(message)
    }

    FathomCard(modifier = modifier, onClick = ::activate) {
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

/**
 * 启动页强更闸门（用户 2026-11-19 定：旧版 App 直接拦，必须更新）。
 *
 * 判定口径只认清单里的 minVersionCode；连不上守护一律放行（断网把 App 锁死更糟）。
 * 已经在用的版本不会被拦：minVersionCode 由发布时的 APK 本体决定，装完即达标。
 */
@Composable
fun FathomUpdateGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var target by remember { mutableStateOf<UpdateItem?>(null) }
    var attempts by remember { mutableIntStateOf(0) }
    val installed = remember { UpdateCenter.installed(context) }
    val state = UpdateCenter.state
    val label = remember(context) {
        runCatching {
            context.packageManager.getApplicationLabel(context.applicationInfo).toString()
        }.getOrDefault("本应用")
    }

    // 每次回到前台（attempts 变化由按钮触发）重查一次：装完新包重启即放行。
    LaunchedEffect(attempts) {
        target = withContext(Dispatchers.IO) {
            runCatching { UpdateCenter.requiredUpdate(context) }.getOrNull()
        }
    }

    val blocked = target
    if (blocked == null) {
        content()
        return
    }

    Box(
        Modifier.fillMaxSize().background(FathomColors.Bg).padding(FathomSpace.xl),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FathomSpace.lg),
        ) {
            Text(
                text = "需要更新后才能使用",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "这台设备上的 $label 是旧版（${installed.second}），" +
                    "电脑上的守护已经要求 ${blocked.versionName}。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Text(
                text = progressText(state),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            FathomButton(
                text = actionLabel(state),
                onClick = {
                    when (state) {
                        is UpdateState.Ready -> UpdateCenter.installReady(context)
                        is UpdateState.Failed -> UpdateCenter.check(context)
                        else -> UpdateCenter.check(context)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                tone = FathomButtonTone.Primary,
            )
            if (state is UpdateState.Failed) {
                FathomButton(
                    text = "重新检查",
                    onClick = { attempts += 1 },
                    modifier = Modifier.fillMaxWidth(),
                    tone = FathomButtonTone.Ghost,
                )
            }
        }
    }
}

private fun progressText(state: UpdateState): String = when (state) {
    is UpdateState.Downloading ->
        if (state.total > 0) "正在下载：${state.received * 100 / state.total}%"
        else "正在下载…"
    is UpdateState.Ready -> "下载完成，点下面按钮安装"
    is UpdateState.Failed -> "更新失败：${state.message}"
    is UpdateState.Checking -> "正在连接电脑上的守护…"
    else -> "点下面按钮下载并安装新版本"
}

private fun actionLabel(state: UpdateState): String = when (state) {
    is UpdateState.Ready -> "安装新版"
    is UpdateState.Downloading -> "下载中…"
    is UpdateState.Failed -> "重试更新"
    else -> "下载并安装"
}
