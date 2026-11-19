package com.lbzz.servicemanager.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomSpace
import com.lbzz.servicemanager.update.UpdateCenter
import com.lbzz.servicemanager.update.UpdateItem
import com.lbzz.servicemanager.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 启动页强更闸门（用户 2026-11-19 定：旧版 App 直接拦，必须更新）。
 *
 * 判定口径：只认守护 /dl/versions.json 里的 minVersionCode——本机 versionCode 低于它
 * 就整屏拦住，除了下载安装没有别的出口；连不上守护一律放行（断网把 App 锁死更糟）。
 * 已经在用的版本不会被拦：minVersionCode 由发布时的 APK 本体决定，装完即达标。
 */
@Composable
fun ForceUpdateGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var target by remember { mutableStateOf<UpdateItem?>(null) }
    var attempts by remember { mutableIntStateOf(0) }
    val installed = remember { UpdateCenter.installed(context) }
    val state = UpdateCenter.state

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
                text = "这台手机上的方寸是旧版（${installed.second}），" +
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
