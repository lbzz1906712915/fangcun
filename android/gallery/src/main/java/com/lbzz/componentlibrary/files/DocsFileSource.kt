package com.lbzz.componentlibrary.files

import android.content.Context
import com.lbzz.componentlibrary.docs.DocsApi
import com.lbzz.guard.components.files.FathomFileSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * AI资产给文件预览页的连接层：基址走地址表与上次连通的那一档，请求走 [DocsApi]。
 *
 * 预览页本身在组件库（`FathomFileScreen`），这里只把 AI资产的连接口径接过去。
 */
fun docsFileSource(context: Context): FathomFileSource = DocsFileSource(context)

private class DocsFileSource(private val context: Context) : FathomFileSource {
    override suspend fun json(path: String): JSONObject = DocsApi.files(path)

    override suspend fun post(path: String, body: JSONObject): JSONObject =
        DocsApi.files(path, "POST", body.toString())

    override suspend fun baseUrl(): String? =
        withContext(Dispatchers.IO) { DocsApi.displayBase(context).ifBlank { null } }

    override val deviceId: String get() = DocsApi.deviceId
}
