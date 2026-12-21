package com.lbzz.servicemanager.ui.feature.quota

import com.lbzz.servicemanager.ui.data.GuardApi
import org.json.JSONObject

/**
 * 模型清单缓存：额度页取分组显示名，并把各分组自带的 quota 段（id/base/apiKey/configured）
 * 拼成直连各家供应商要的凭据；凭据随 /api/v1/models 一起下发，App 不再另查后端接口。
 */

/** 模型清单的内存缓存：读一次就留着，刷新失败时沿用上一份。 */
internal object ModelsCache {
    @Volatile
    var root: JSONObject? = null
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

/** 读一次模型配置列表进缓存，失败沿用上次；返回本次（或已有）的清单。 */
internal suspend fun refreshModelsCache(): JSONObject? {
    val root = runCatching { GuardApi.json("/api/v1/models") }.getOrNull() ?: return ModelsCache.root
    if (root.optJSONArray("providers") != null) ModelsCache.root = root
    return ModelsCache.root
}
