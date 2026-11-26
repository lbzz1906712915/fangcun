package com.lbzz.servicemanager.ui.feature.quota

import com.lbzz.servicemanager.ui.data.GuardApi
import org.json.JSONObject

/**
 * 模型清单缓存——只给额度那边取「分组显示名」用。
 *
 * 2026-11-26 审计：原 `ModelsScreen.kt`（整页模型管理）已无入口、随审计删除；
 * 但额度页仍要借模型清单里的 provider 名字，所以把这一小块单独留在这里，
 * 不再依赖那个已经不存在的页面。
 */

/** 模型清单的内存缓存：读一次就留着，刷新失败时沿用上一份。 */
internal object ModelsCache {
    @Volatile
    var root: JSONObject? = null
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

/** 额度页只借这份清单取名字：读一次进缓存，失败就沿用上次，不阻塞额度。 */
internal suspend fun refreshModelsCache() {
    val root = runCatching { GuardApi.json("/api/v1/models") }.getOrNull() ?: return
    if (root.optJSONArray("providers") != null) ModelsCache.root = root
}
