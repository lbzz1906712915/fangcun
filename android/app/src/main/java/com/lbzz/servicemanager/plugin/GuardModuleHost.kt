package com.lbzz.servicemanager.plugin

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import com.lbzz.guard.plugin.ModuleDevice
import com.lbzz.guard.plugin.ModuleHost
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.flow.collect
import org.json.JSONObject

/** 底座实现模块宿主能力：模块请求统一走 GuardApi，共用配对鉴权与地址回退。 */
object GuardModuleHost : ModuleHost {
    @Volatile private var currentArgument: String = ""

    fun setArgument(value: String) { currentArgument = value }

    override fun argument(): String = currentArgument

    @Composable
    override fun devices(): List<ModuleDevice> {
        GuardChannel.revision
        GuardChannel.onlineStates
        val ctx = GuardApi.contextOrNull() ?: return emptyList()
        val states = GuardChannel.onlineStates
        return GuardChannel.devices(ctx).map { device ->
            ModuleDevice(
                id = device.id,
                name = GuardChannel.displayName(ctx, device),
                platform = device.platform,
                online = device.platform == "darwin" || (states[device.id] ?: device.online),
            )
        }
    }

    override fun activeDeviceId(): String =
        GuardApi.contextOrNull()?.let { GuardChannel.activeDevice(it).id }.orEmpty()

    override suspend fun selectDevice(id: String) {
        GuardApi.contextOrNull()?.let { GuardChannel.selectDevice(it, id) }
    }

    override suspend fun jsonForDevice(
        deviceId: String,
        path: String,
        method: String,
        body: String?,
        readTimeoutMs: Int,
    ): JSONObject {
        val ctx = GuardApi.contextOrNull() ?: error("无法连接守护")
        val device = GuardChannel.devices(ctx).firstOrNull { it.id == deviceId }
            ?: return json(path, method, body, readTimeoutMs)
        return GuardApi.jsonForDevice(ctx, device, path, method, body, readTimeoutMs)
    }

    override suspend fun collectLinesForDevice(
        deviceId: String,
        path: String,
        onLine: suspend (String) -> Unit,
    ) {
        val ctx = GuardApi.contextOrNull() ?: error("无法连接守护")
        val device = GuardChannel.devices(ctx).firstOrNull { it.id == deviceId }
        if (device == null) {
            collectLines(path, onLine)
            return
        }
        GuardApi.sseLinesForDevice(device, path).collect { onLine(it) }
    }
    override suspend fun json(
        path: String,
        method: String,
        body: String?,
        readTimeoutMs: Int,
    ): JSONObject = GuardApi.json(path, method, body, readTimeoutMs)

    override suspend fun raw(
        path: String,
        method: String,
        body: String?,
        readTimeoutMs: Int,
    ): String = GuardApi.raw(path, method, body, readTimeoutMs)

    override suspend fun collectLines(path: String, onLine: suspend (String) -> Unit) {
        GuardApi.sseLines(path).collect { onLine(it) }
    }

    override suspend fun collectStream(
        path: String,
        onOpen: () -> Unit,
        onAlive: () -> Unit,
        onLine: suspend (String) -> Unit,
    ) {
        GuardApi.sseLines(path, onOpen, onAlive).collect { onLine(it) }
    }

    override fun baseUrl(): String = GuardApi.absoluteUrl("")

    override suspend fun bytes(path: String): ByteArray = GuardApi.bytes(path, readTimeoutMs = 30000)

    @Composable
    override fun iconPainter(name: String): Painter? {
        val res = when (name) {
            "cpu" -> R.drawable.ic_cpu
            "memory" -> R.drawable.ic_memory
            "disk" -> R.drawable.ic_disk
            "battery" -> R.drawable.ic_battery
            "volume" -> R.drawable.ic_volume
            "chevron_right" -> R.drawable.ic_chevron_right
            "list" -> R.drawable.ic_list
            "check" -> R.drawable.ic_check
            "copy" -> R.drawable.ic_copy
            "back" -> R.drawable.ic_back
            "tools_rules" -> R.drawable.ic_tools_rules
            "tools_skills" -> R.drawable.ic_tools_skills
            "tools_schedule" -> R.drawable.ic_tools_schedule
            "tools_manju" -> R.drawable.ic_tools_manju
            "tools_modules" -> R.drawable.ic_tools_modules
            "tool_package" -> R.drawable.ic_tool_package
            "file_dir" -> R.drawable.ic_file_dir
            "desktop" -> R.drawable.ic_desktop
            "server" -> R.drawable.ic_server
            "layout_grid" -> R.drawable.ic_layout_grid
            else -> return null
        }
        return painterResource(res)
    }
}
