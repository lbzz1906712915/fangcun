package com.lbzz.guard.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.painter.Painter
import org.json.JSONObject

/** 设备表条目：模块页切换设备时只认这里下发的展示名与在线状态。 */
data class ModuleDevice(
    val id: String,
    val name: String,
    val platform: String,
    val online: Boolean,
)

/** 底座给功能模块的能力入口：模块只能走这里访问主机，不直接依赖底座内部实现。 */
interface ModuleHost {
    /** 走主机的统一接口地址与配对鉴权发请求；method 支持 GET/POST/PUT/DELETE。 */
    suspend fun json(
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8000,
    ): JSONObject

    suspend fun getJson(path: String): JSONObject = json(path)

    /** 设备列表与在线状态；读了底座的设备表快照，设备变化会触发重组。 */
    @Composable
    fun devices(): List<ModuleDevice>

    fun activeDeviceId(): String

    suspend fun selectDevice(id: String)

    /** 点名访问某台设备：不改当前设备指针。 */
    suspend fun jsonForDevice(
        deviceId: String,
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8000,
    ): JSONObject

    /** 点名订阅某台设备的 SSE。 */
    suspend fun collectLinesForDevice(
        deviceId: String,
        path: String,
        onLine: suspend (String) -> Unit,
    )

    /** 原始文本接口（隧道总览、日志分页这类直接解析 JSON 字符串的调用用）。 */
    suspend fun raw(
        path: String,
        method: String = "GET",
        body: String? = null,
        readTimeoutMs: Int = 8000,
    ): String

    /** 订阅主机一条 SSE 事件流，逐行回调 data 内容；连接断了由实现抛出异常交给调用方重连。 */
    suspend fun collectLines(path: String, onLine: suspend (String) -> Unit)

    /** 带握手/心跳回调的 SSE 订阅，日志页这类要显示在线徽标的页面用。 */
    suspend fun collectStream(
        path: String,
        onOpen: () -> Unit,
        onAlive: () -> Unit,
        onLine: suspend (String) -> Unit,
    )

    /** 当前首选服务器基址，用于接口文档里把 {{base}} 替换成调用地址。 */
    fun baseUrl(): String

    /** 下载主机上的原始字节（文件预览这类二进制内容用）。 */
    suspend fun bytes(path: String): ByteArray

    /** 打开当前模块时底座带进来的参数（如文件预览的绝对路径）。 */
    fun argument(): String

    /** 取底座内置图标（DEX 包没有资源表，只能从这里拿）；没有该图标返回 null。 */
    @Composable
    fun iconPainter(name: String): Painter?
}

/** 模块内部深层子页也能拿到底座能力；底座在渲染模块入口时提供。 */
val LocalModuleHost = staticCompositionLocalOf<ModuleHost> { error("ModuleHost 未提供") }
