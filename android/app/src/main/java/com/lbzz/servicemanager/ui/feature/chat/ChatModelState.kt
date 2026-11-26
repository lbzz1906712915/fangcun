package com.lbzz.servicemanager.ui.feature.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.servicemanager.ui.data.GuardApi
import org.json.JSONObject

/**
 * 聊天模型选择的进程内真源 + 落盘偏好。
 *
 * 2026-11-25 用户定：模型不再有独立「模型」页，选择就在聊天页顶栏的浮层里完成
 * （见 `ChatPickers.kt` 的 `ModelPickerOverlay`）。2026-11-26 审计时把原
 * `feature/quota/ModelsScreen.kt` 里仍然被聊天页用到的这几个符号搬到这里，
 * 整页连同 `quota` / `models` 两条路由一起删掉。
 *
 * 口径没变：
 * - 进程内真源 [ChatModelSelection] 优先，立刻影响顶栏与下一发请求；
 * - 落盘仍然在 `chat_model` 偏好里，App 重启用它兜底；
 * - 选完顺手推给守护（`POST /api/v1/bridge/model`），提炼等定时任务跟着它执行。
 */

private const val CHAT_MODEL_PREFS = "chat_model"

/**
 * 当前选择的进程内真源。
 *
 * 顶栏标签、模型浮层、发送时的 provider/model 都读它；
 * 落盘那份只在进程重启后兜底（见 [ChatExtras.readModel]）。
 */
internal object ChatModelSelection {
    var current: Pair<String, String>? by mutableStateOf(null)
        private set

    /** 当前模型的思考强度档位（OpenCode model variant）；null=引擎默认。 */
    var variant: String? by mutableStateOf(null)
        private set

    fun update(value: Pair<String, String>?, nextVariant: String? = null) {
        current = value
        variant = nextVariant
    }
}

/** 当前模型的思考强度档位；null=引擎默认（进程内真源优先，其次偏好）。 */
internal fun readVariant(context: Context): String? {
    if (ChatModelSelection.current != null) return ChatModelSelection.variant
    return context.getSharedPreferences(CHAT_MODEL_PREFS, Context.MODE_PRIVATE)
        .getString("variant", null)?.takeIf { it.isNotBlank() }
}

/** 选中一个模型：先更新进程内真源（顶栏立即跟着换），再落盘。 */
internal fun writeSelection(
    context: Context,
    provider: String,
    model: String,
    variant: String? = null,
) {
    ChatModelSelection.update(provider to model, variant?.takeIf { it.isNotBlank() })
    context.getSharedPreferences(CHAT_MODEL_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString("provider", provider)
        .putString("model", model)
        .apply {
            val v = variant?.takeIf { it.isNotBlank() }
            if (v != null) putString("variant", v) else remove("variant")
        }
        .apply()
}

/**
 * 把当前选择推给守护：提炼等定时任务跟着它执行；失败不提示，聊天请求会顺手补记。
 *
 * variant 一定要出现在请求体里（默认档传空串）：守护把"字段不出现"当沿用旧档，
 * 只有"给了空串"才算用户真的选了默认——否则点「默认」永远退不回默认档。
 */
internal suspend fun pushSelection(provider: String, model: String, variant: String? = null) {
    runCatching {
        val body = JSONObject()
            .put("provider", provider)
            .put("model", model)
            .put("variant", variant?.takeIf { it.isNotBlank() }.orEmpty())
        GuardApi.json("/api/v1/bridge/model", method = "POST", body = body.toString())
    }
}
