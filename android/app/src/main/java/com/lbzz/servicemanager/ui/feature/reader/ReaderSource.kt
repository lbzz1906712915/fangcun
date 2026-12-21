package com.lbzz.servicemanager.ui.feature.reader

import android.content.Context
import com.lbzz.guard.components.files.FathomFileSource
import com.lbzz.servicemanager.ControlLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 方寸给文件预览页的连接层：基址要探活换档，请求走 [ControlLink]。
 *
 * 预览页本身在组件库（`FathomFileScreen`），这里只把方寸的连接口径接过去。
 */
fun readerFileSource(context: Context): FathomFileSource = ControlLinkFileSource(context)

private class ControlLinkFileSource(private val context: Context) : FathomFileSource {
    override suspend fun json(path: String): JSONObject =
        withContext(Dispatchers.IO) { ControlLink.get(context, path) }

    override suspend fun post(path: String, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) { ControlLink.post(context, path, body) }

    override suspend fun baseUrl(): String? =
        withContext(Dispatchers.IO) { ControlLink.base(context) }

    override val deviceId: String get() = ControlLink.deviceId(context)
}
