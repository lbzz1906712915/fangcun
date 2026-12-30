package com.lbzz.servicemanager.ui.shell

import android.content.Context
import android.os.Build
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.lbzz.servicemanager.ui.data.GuardApi
import org.json.JSONObject
import java.net.URL

internal data class PairRequest(val base: String, val code: String, val name: String)

/** 配对弹窗状态：扫码深链与设置页手动输入共用同一个入口。 */
internal object PairingState {
    var pending by mutableStateOf<PairRequest?>(null)
    var manualOpen by mutableStateOf(false)

    fun offer(base: String, code: String, name: String) {
        val clean = GuardCodes.normalize(code)
        if (clean.isBlank()) return
        manualOpen = false
        pending = PairRequest(base.trim().trimEnd('/'), clean, name.trim())
    }

    fun openManual() {
        pending = null
        manualOpen = true
    }

    fun close() {
        pending = null
        manualOpen = false
    }
}

internal object GuardCodes {
    fun normalize(raw: String): String =
        raw.trim().uppercase().replace(" ", "").replace("-", "")
}

internal object Pairing {
    /** 用配对码换设备令牌；成功返回保存的令牌，失败返回可直接展示的原因。 */
    suspend fun pair(context: Context, code: String, preferredBase: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = GuardCodes.normalize(code)
        if (clean.isBlank()) return@withContext Result.failure(IllegalStateException("请输入配对码"))
        runCatching { GuardChannel.refreshRoutesOnFailure(context, "配对") }
        // 地址只认扫码/手输参数与手机缓存，不写死主机 IP；缓存全失效时由面板刷新补回。
        val bases = LinkedHashSet<String>()
        if (preferredBase.isNotBlank()) bases.add(preferredBase.trim().trimEnd('/'))
        GuardChannel.candidates(context).forEach { bases.add(it.trim().trimEnd('/')) }
        GuardChannel.devices(context).flatMap { d -> d.routes.map { it.base } }
            .forEach { bases.add(it.trim().trimEnd('/')) }
        if (bases.isEmpty()) return@withContext Result.failure(
            IllegalStateException("没有可用的主机地址，请填写主机地址或重新扫码"),
        )
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        val payload = JSONObject()
            .put("code", clean)
            .put("id", androidId)
            .put("name", Build.MODEL ?: "Android")
            .put("platform", "android")
            .toString()
        var lastError: String? = null
        for (base in bases) {
            try {
                val reply = GuardApi.requestAt(
                    base = base,
                    path = "/api/v1/auth/pair/claim",
                    method = "POST",
                    body = payload,
                    connectTimeoutMs = 4000,
                    readTimeoutMs = 10000,
                )
                val json = runCatching { JSONObject(reply.text) }.getOrNull()
                if (reply.code in 200..299 && json != null && json.optBoolean("ok", true)) {
                    val token = json.optString("token").ifBlank { json.optJSONObject("data")?.optString("token").orEmpty() }
                    if (token.isBlank()) {
                        lastError = "守护没有返回令牌"
                        continue
                    }
                    if (!GuardChannel.setAuthToken(context, token)) {
                        return@withContext Result.failure(IllegalStateException("无法用系统密钥库安全保存令牌，配对取消"))
                    }
                    val matched = GuardChannel.refreshBlocking(context, base)
                    if (!matched.isNullOrBlank()) GuardChannel.selectDevice(context, matched)
                    GuardChannel.refreshNow(context, base)
                    GuardChannel.onPaired(context, base)
                    val name = json.optJSONObject("client")?.optString("name").orEmpty()
                    return@withContext Result.success(name.ifBlank { "已配对" })
                }
                val msg = json?.optString("message").orEmpty().ifBlank { "HTTP ${reply.code}" }
                return@withContext Result.failure(IllegalStateException(msg))
            } catch (e: Exception) {
                lastError = e.message ?: "网络错误"
            }
        }
        Result.failure(IllegalStateException(lastError ?: "连接的设备都连不上，配对失败"))
    }
}

/** 解析设置页扫描到的配对二维码，认出来就交给现有配对弹窗走认领流程。 */
internal fun handlePairQr(text: String): Boolean {
    val clean = text.trim()
    val uri = runCatching { Uri.parse(clean) }.getOrNull() ?: return false
    if (!uri.scheme.equals("fangcun", ignoreCase = true) || !uri.host.equals("pair", ignoreCase = true)) return false
    val code = uri.getQueryParameter("code").orEmpty().trim()
    if (code.isEmpty()) return false
    val base = uri.getQueryParameter("base").orEmpty().trim()
    val name = uri.getQueryParameter("name").orEmpty().trim()
    PairingState.offer(base, code, name)
    return true
}

/** 设置页入口：手动输入配对码（与扫码走同一套认领接口）；设备列表长按改名。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PairingRow(
    onNotice: (String, Boolean) -> Unit = { _, _ -> },
    onScan: () -> Unit = {},
) {
    val context = LocalContext.current
    val paired = run { GuardChannel.revision; GuardChannel.authToken(context).isNotBlank() }
    if (!paired) {
        Column(
            Modifier.fillMaxWidth().clickable { PairingState.openManual() }.padding(FathomSpace.lg),
        ) {
            Text(
                "输入配对码",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
                modifier = Modifier.align(Alignment.End),
            )
        }
        return
    }
    val scope = rememberCoroutineScope()
    val input = rememberTextFieldState("")
    var busy by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<GuardChannel.Device?>(null) }
    val devices = GuardChannel.devices(context)
    val activeId = GuardChannel.activeDevice(context).id
    DeviceDock.online
    val hostDevice = devices.firstOrNull { it.platform == "darwin" } ?: devices.firstOrNull()
    val hostTunnel = hostDevice?.routes?.firstOrNull { it.transport != "lan" }
    val hostPort = hostTunnel?.base?.let { runCatching { URL(it).port }.getOrNull() }?.takeIf { it > 0 }
    val placeholderIp = (hostTunnel ?: hostDevice?.routes?.firstOrNull())
        ?.base?.let { runCatching { URL(it).host }.getOrNull() }.orEmpty()
    fun portOf(device: GuardChannel.Device): String =
        device.routes.firstOrNull { it.transport != "lan" }?.base
            ?.let { runCatching { URL(it).port }.getOrNull() }?.takeIf { it > 0 }?.toString().orEmpty()
    fun submit() {
        val raw = input.text.toString().trim()
        if (raw.isEmpty() || busy) return
        val value = if (!raw.contains(":") && hostPort != null) "$raw:$hostPort" else raw
        busy = true
        scope.launch {
            try {
                val device = withContext(Dispatchers.IO) { GuardChannel.connectServer(context, value) }
                onNotice("已连接 ${GuardChannel.displayName(context, device)}", false)
            } catch (t: Throwable) {
                onNotice(t.message?.takeIf { it.isNotBlank() } ?: "连接失败", true)
            } finally {
                busy = false
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(FathomSpace.lg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FathomInput(
                state = input,
                placeholder = placeholderIp,
                maxLines = 1,
                glass = false,
                fill = FathomColors.Track,
                verticalPadding = FathomSpace.sm,
                onImeSend = ::submit,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(FathomSpace.sm))
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(FathomColors.Track)
                    .clickable(onClick = onScan),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_scan),
                    contentDescription = "扫描二维码",
                    modifier = Modifier.size(18.dp),
                    colorFilter = ColorFilter.tint(FathomColors.FgSoft),
                )
            }
            Spacer(Modifier.width(FathomSpace.sm))
            FathomButton(
                text = if (busy) "连接中…" else "连接",
                onClick = ::submit,
                size = FathomButtonSize.Small,
                enabled = input.text.isNotBlank() && !busy,
            )
        }
        if (devices.isNotEmpty()) {
            Spacer(Modifier.height(FathomSpace.sm))
            devices.forEach { device ->
                val online = DeviceDock.isOnline(context, device)
                val selected = device.id == activeId
                val canRename = device.platform != "darwin"
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FathomSpace.xs, vertical = FathomSpace.xs)
                        .clip(RoundedCornerShape(FathomRadius.row))
                        .then(
                            if (canRename) {
                                Modifier.combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {},
                                    onLongClickLabel = "编辑设备名称",
                                    onLongClick = { renameTarget = device },
                                )
                            } else {
                                Modifier
                            },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (online) FathomColors.Green else FathomColors.MutedDim),
                    )
                    Spacer(Modifier.width(FathomSpace.xs))
                    Text(
                        GuardChannel.displayName(context, device) + if (selected) " · 当前" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (online) FathomColors.White else FathomColors.MutedDim,
                        modifier = Modifier.weight(1f),
                    )
                    val port = portOf(device)
                    if (port.isNotEmpty()) {
                        Text(
                            port,
                            style = MaterialTheme.typography.labelSmall,
                            color = FathomColors.MutedDim,
                        )
                        Spacer(Modifier.width(FathomSpace.sm))
                    }
                    Text(
                        if (online) "已连接" else "离线",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (online) FathomColors.Green else FathomColors.MutedDim,
                    )
                }
            }
        }
    }
    renameTarget?.let { device ->
        RenameDeviceDialog(
            device = device,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                GuardChannel.renameDevice(context, device.id, name)
                renameTarget = null
            },
        )
    }
}

@Composable
private fun RenameDeviceDialog(
    device: GuardChannel.Device,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val context = LocalContext.current
    val input = rememberTextFieldState(GuardChannel.customDeviceName(context, device.id))
    val keyboard = LocalSoftwareKeyboardController.current
    FathomDialog(
        onDismiss = onDismiss,
        title = "编辑设备名称",
        message = "留空保存可恢复默认名称",
        confirm = FathomDialogAction("保存") { onConfirm(input.text.toString()) },
        cancel = FathomDialogAction("取消", tone = FathomButtonTone.Transparent, onClick = onDismiss),
    ) {
        FathomInput(
            state = input,
            placeholder = GuardChannel.defaultDeviceName(context, device),
            maxLines = 1,
            glass = false,
            onImeSend = {
                keyboard?.hide()
                onConfirm(input.text.toString())
            },
        )
    }
}

@Composable
internal fun PairingDialogHost() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pending = PairingState.pending
    val manualOpen = PairingState.manualOpen
    if (pending == null && !manualOpen) return

    var busy by remember(pending, manualOpen) { mutableStateOf(false) }
    var error by remember(pending, manualOpen) { mutableStateOf<String?>(null) }
    val manualInput = rememberTextFieldState("")
    val manualAddress = rememberTextFieldState("")
    var started by remember(pending) { mutableStateOf(false) }

    fun runPair(code: String, base: String) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val result = Pairing.pair(context, code, base)
            busy = false
            result.onSuccess {
                PairingState.close()
            }.onFailure {
                error = it.message ?: "配对失败"
            }
        }
    }

    LaunchedEffect(pending) {
        val req = pending ?: return@LaunchedEffect
        if (!started) {
            started = true
            runPair(req.code, req.base)
        }
    }

    if (pending != null) {
        FathomDialog(
            onDismiss = { if (!busy) PairingState.close() },
            title = "配对到方寸",
            message = error ?: if (busy) "正在配对…" else "配对码 ${pending.code}",
            confirm = FathomDialogAction(
                label = if (error != null) "重试" else "配对",
                onClick = { if (!busy) runPair(pending.code, pending.base) },
            ),
            cancel = FathomDialogAction(
                label = "关闭",
                tone = FathomButtonTone.Transparent,
                onClick = { if (!busy) PairingState.close() },
            ),
        ) {
            Text(
                pending.name.ifBlank { pending.base },
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
        }
    } else {
        FathomDialog(
            onDismiss = { if (!busy) PairingState.close() },
            title = "输入配对码",
            message = error ?: "在电脑后端托盘右键「配对」，把显示出来的 8 位配对码填在这里",
            confirm = FathomDialogAction(
                label = if (busy) "配对中…" else "配对",
                onClick = {
                    val code = manualInput.text.toString()
                    if (GuardCodes.normalize(code).isBlank()) {
                        error = "请先输入配对码"
                    } else {
                        runPair(code, manualAddress.text.toString())
                    }
                },
            ),
            cancel = FathomDialogAction(
                label = "取消",
                tone = FathomButtonTone.Transparent,
                onClick = { if (!busy) PairingState.close() },
            ),
        ) {
            FathomInput(
                state = manualInput,
                placeholder = "8 位配对码",
                maxLines = 1,
                glass = false,
                fill = FathomColors.Track,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(FathomSpace.sm))
            FathomInput(
                state = manualAddress,
                placeholder = "主机地址（已配对过可留空）",
                maxLines = 1,
                glass = false,
                fill = FathomColors.Track,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
