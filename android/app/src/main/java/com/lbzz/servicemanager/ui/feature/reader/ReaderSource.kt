package com.lbzz.servicemanager.ui.feature.reader

import android.content.Context
import com.lbzz.guard.components.files.FathomFileSource
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 方寸给文件预览页的连接层：全部走 [GuardApi] 的候选地址表与首选回退（与聊天消息、聊天图片同一条链路）。
 *
 * 预览页本身在组件库（`FathomFileScreen`），这里只把方寸的连接口径接过去；
 * 之前用 ControlLink 单独探活，出门走隧道时图片/文件预览可能卡在不可达地址上，统一回 GuardApi 后与聊天同口径。
 */
fun readerFileSource(context: Context): FathomFileSource = GuardApiFileSource()

private class GuardApiFileSource : FathomFileSource {
    override suspend fun json(path: String): JSONObject =
        withContext(Dispatchers.IO) { JSONObject(GuardApi.raw(path)) }

    override suspend fun post(path: String, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) { JSONObject(GuardApi.raw(path, "POST", body.toString())) }

    override suspend fun baseUrl(): String? =
        withContext(Dispatchers.IO) { runCatching { GuardApi.activeBase() }.getOrNull() }

    override val deviceId: String get() = GuardApi.deviceId
}
