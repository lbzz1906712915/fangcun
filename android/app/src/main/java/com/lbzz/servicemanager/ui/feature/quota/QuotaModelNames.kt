package com.lbzz.servicemanager.ui.feature.quota

import android.content.Context
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject

/**
 * 模型清单缓存：聊天页、余额页、模型浮层共用同一份 `/api/v1/models` 回包。
 *
 * 回包里同时带分组显示名与各家 quota 凭据，且分组 id/凭据按守机平台不同；
 * 缓存记住属于哪台设备，切设备后旧设备那份直接作废，避免把上一台的额度凭据套到当前设备。
 */

/** 模型清单的内存缓存：读一次就留着，刷新失败时沿用同设备上一份。 */
internal object ModelsCache {
    @Volatile
    var root: JSONObject? = null
        private set
    @Volatile
    private var deviceId: String? = null

    fun current(context: Context): JSONObject? {
        val active = activeDeviceId(context)
        if (deviceId != null && deviceId != active) {
            root = null
            deviceId = null
        }
        return root
    }

    fun storeFor(context: Context, device: String, value: JSONObject) {
        if (activeDeviceId(context) != device) return
        if (value.optJSONArray("providers") == null) return
        root = value
        deviceId = device
    }

    fun invalidate() {
        root = null
        deviceId = null
    }

    internal fun activeDeviceId(context: Context): String =
        GuardChannel.activeId(context).ifBlank { GuardChannel.activeDevice(context).id }
}

/** 模型配置列表里解析出的各家额度直连参数：providers 供 QuotaDirect 使用，groupQuotaId 把分组映射到额度卡。 */
internal class ModelsQuotaConfig(
    val credentials: JSONObject,
    val groupQuotaId: Map<String, String>,
)

/** 从 /api/v1/models 的 providers[].quota 段拼出额度直连凭据；没有 quota 段返回 null。 */
internal fun quotaConfigFromModels(root: JSONObject?): ModelsQuotaConfig? {
    val groups = root?.optJSONArray("providers") ?: return null
    val providers = JSONObject()
    val groupQuota = HashMap<String, String>()
    for (i in 0 until groups.length()) {
        val group = groups.optJSONObject(i) ?: continue
        val quota = group.optJSONObject("quota") ?: continue
        val quotaId = quota.optString("id").trim()
        if (quotaId.isEmpty()) continue
        val groupId = group.optString("id").trim()
        if (groupId.isNotEmpty()) groupQuota[groupId] = quotaId
        val apiKey = quota.optString("apiKey")
        providers.put(
            quotaId,
            JSONObject()
                .put("base", quota.optString("base"))
                .put("apiKey", apiKey)
                .put("configured", quota.optBoolean("configured", apiKey.isNotBlank())),
        )
    }
    if (providers.length() == 0) return null
    return ModelsQuotaConfig(
        credentials = JSONObject().put("ok", true).put("providers", providers),
        groupQuotaId = groupQuota,
    )
}

/** 额度页的供应商 id → 模型库分组 id（旧 modelProviderId，口径唯一）。 */
internal fun modelProviderId(quotaId: String): String = when (quotaId) {
    "deepseek" -> "deepseek-official"
    else -> quotaId
}

/** 分组/额度卡上的供应商名以模型库配置为准，配置里没有才退回回包里的名字。 */
internal fun configuredProviderName(quotaId: String, fallback: String): String {
    val groups = ModelsCache.root?.optJSONArray("providers") ?: return fallback
    val target = modelProviderId(quotaId)
    for (i in 0 until groups.length()) {
        val group = groups.optJSONObject(i) ?: continue
        if (group.optString("id") == target) return group.optString("name").ifBlank { fallback }
    }
    return fallback
}

private var refreshing: CompletableDeferred<JSONObject?>? = null
private var refreshingDevice: String? = null

/**
 * 读一次当前设备的模型配置列表：同设备并发调用合并成一条请求；
 * 失败沿用同设备旧缓存，切设备后旧缓存/旧请求都不能冒充新设备结果。
 */
internal suspend fun refreshModelsCache(context: Context): JSONObject? {
    val device = ModelsCache.activeDeviceId(context)
    ModelsCache.current(context)
    val existing = refreshing
    if (existing != null && refreshingDevice == device && !existing.isCompleted) return existing.await()
    val gate = CompletableDeferred<JSONObject?>()
    refreshing = gate
    refreshingDevice = device
    try {
        val fetched = runCatching { GuardApi.json("/api/v1/models") }.getOrNull()
        if (fetched != null) ModelsCache.storeFor(context, device, fetched)
        val result = ModelsCache.current(context)
        gate.complete(result)
        return result
    } finally {
        if (refreshing === gate) {
            refreshing = null
            refreshingDevice = null
        }
        if (!gate.isCompleted) gate.complete(null)
    }
}
