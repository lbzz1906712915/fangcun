package com.lbzz.guard.components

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lbzz.guard.update.UpdateCenter
import com.lbzz.guard.update.UpdateState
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
 * 启动页更新闸门：强制更新必须装完才能用，非强制更新可以点取消退出页面继续用 App。
 *
 * 连不上守护一律放行（断网把 App 锁死更糟）；已经在用的版本不会被拦。
 * 强制页只留一句「需要下载更新才能直接使用」和下载进度（用户 2026-12-18 定：
 * 不显示版本细节，下载本来就是自动的；失败时点整块重试）。
 */
@Composable
fun FathomUpdateGate(
    autoUpdate: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // 只在本次打开 App 时按设置决定要不要展示非强制更新；强制更新不受它影响
    val allowOptional = remember { autoUpdate }
    var target by remember { mutableStateOf<UpdateCenter.UpdateOffer?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    val state = UpdateCenter.state

    // 前后台统一由组件的生命周期判定，所有 App 不再各自在 Activity 里改前台标记
    val lifecycleOwner = LocalLifecycleOwner.current
    var foreground by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    foreground = true
                    UpdateCenter.foreground = true
                }
                Lifecycle.Event.ON_STOP -> {
                    foreground = false
                    UpdateCenter.foreground = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        val started = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        foreground = started
        UpdateCenter.foreground = started
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            UpdateCenter.foreground = false
        }
    }

    // 打开 App 立即在 IO 线程查一次：先清掉已装上的旧完成通知，再看有没有新版本
    LaunchedEffect(Unit) {
        target = withContext(Dispatchers.IO) {
            UpdateCenter.clearObsoleteReady(context)
            runCatching { UpdateCenter.startupUpdate(context) }.getOrNull()
        }
    }

    // 清单始终在启动时查（强制更新要无视自动更新开关）；检查到新版本且页面要展示时
    // 才直接开始下载，不重复请求第二次清单。
    val offer = target
    LaunchedEffect(offer?.item?.versionCode) {
        if (offer != null && (offer.forced || allowOptional) && UpdateCenter.state is UpdateState.Idle) {
            UpdateCenter.check(context, offer.item)
        }
    }

    // 下载完成且 App 在前台：自动拉一次安装器；同一次下载只自动拉一次，
    // 被返回后留着「下载完成」通知让用户再点。
    LaunchedEffect(state is UpdateState.Ready, foreground) {
        if (state is UpdateState.Ready && foreground) {
            UpdateCenter.autoInstallIfPending(context)
        }
    }

    if (offer == null || (!offer.forced && (!allowOptional || dismissed))) {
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
                text = if (offer.forced) "需要下载更新才能直接使用" else "有新版本可以更新",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            when (state) {
                is UpdateState.Downloading -> {
                    val total = state.total
                    if (total > 0) {
                        FathomBar(progress = state.received.toFloat() / total)
                    } else {
                        FathomBarIndeterminate()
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
            if (!offer.forced) {
                FathomButton(
                    text = "取消",
                    onClick = {
                        UpdateCenter.cancel(context)
                        dismissed = true
                    },
                    tone = FathomButtonTone.Ghost,
                )
            }
        }
    }
}
