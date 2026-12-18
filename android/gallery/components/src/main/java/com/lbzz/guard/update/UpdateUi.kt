package com.lbzz.guard.update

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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
 * 页面上只留一句「需要下载更新才能直接使用」和下载进度（用户 2026-12-18 定：
 * 不显示版本细节、不放按钮，下载本来就是自动的；失败时点整块重试）。
 */
@Composable
fun FathomUpdateGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var target by remember { mutableStateOf<UpdateItem?>(null) }
    val state = UpdateCenter.state

    // 每次回到前台重查一次：装完新包重启即放行。
    LaunchedEffect(Unit) {
        target = withContext(Dispatchers.IO) {
            runCatching { UpdateCenter.requiredUpdate(context) }.getOrNull()
        }
    }

    // 拦下来就是要更新：发现新版直接开始下载（用户 2026-12-18 定：打开就检测，
    // 进度看通知栏，不让人再点一次）。
    val required = target
    LaunchedEffect(required?.versionCode) {
        if (required != null && UpdateCenter.state is UpdateState.Idle) {
            UpdateCenter.check(context)
        }
    }

    // 下载完成且 App 在前台：直接拉起系统安装器。后台系统不让起 Activity，只能点通知。
    LaunchedEffect(state is UpdateState.Ready) {
        if (state is UpdateState.Ready && UpdateCenter.foreground) {
            UpdateCenter.installReady(context)
        }
    }

    if (target == null) {
        content()
        return
    }

    Box(
        Modifier.fillMaxSize().background(FathomColors.Bg).padding(FathomSpace.xl),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                // 失败时点一下重试：页面不放按钮，进度就是唯一的内容
                .then(
                    if (state is UpdateState.Failed) {
                        Modifier.clickable { UpdateCenter.check(context) }
                    } else {
                        Modifier
                    },
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FathomSpace.md),
        ) {
            Text(
                text = "需要下载更新才能直接使用",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            when (state) {
                is UpdateState.Downloading -> {
                    val total = state.total
                    if (total > 0) {
                        LinearProgressIndicator(
                            progress = { state.received.toFloat() / total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Text(
                        text = if (total > 0) "正在下载 ${state.received * 100 / total}%" else "正在下载…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is UpdateState.Ready -> Text(
                    text = "下载完成，正在安装…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                is UpdateState.Failed -> Text(
                    text = "更新失败，点一下重试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Text(
                    text = "正在检查更新…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
