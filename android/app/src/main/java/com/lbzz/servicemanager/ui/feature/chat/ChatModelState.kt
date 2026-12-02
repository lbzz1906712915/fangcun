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
 * 2026-12-02 用户定：**模型是会话自己的**。切会话要按那个会话的模型回填顶栏，
 * 不能把上一个会话的模型套过去（会悄悄改掉别的会话的模型）。所以：
 * - [ChatModelSelection.current] 只在「有会话且它有模型」时有值，并且记住属于哪个会话；
 * - 新会话（还没建号）不填 current，顶栏与发送按落盘偏好（= 上次的选择）；
 * - 会话里换了模型只改本会话（current），落盘只当"下次新会话的默认"。
 */
private const val CHAT_MODEL_PREFS = "chat_model"

/**
 * 当前会话自己的模型（进程内真源）。
 *
 * 顶栏标签、模型浮层、发送时的 provider/model 都读它；会话没有自己的模型时为 null，
 * 顶栏与发送回落到落盘偏好（见 [ChatExtras.readModel]）。
 */
internal object ChatModelSelection {
    /** 当前会话的模型（分组 id, 模型 id）；null = 这个会话没有自己的选择（或还没建号）。 */
    var current: Pair<String, String>? by mutableStateOf(null)
        private set

    /** 当前模型的思考强度档位（OpenCode model variant）；null=引擎默认。 */
    var variant: String? by mutableStateOf(null)
        private set

    /** current 属于哪个会话；null = 还没绑定会话（新对话）。 */
    var sessionId: String? by mutableStateOf(null)
        private set

    /**
     * 新对话的默认（来自 chat_model 偏好，启动时由 [loadFallback] 灌入，
     * 之后每次选模型同步更新）。界面当状态读，不能留一份静态快照——
     * 否则本次运行里换了模型，开新对话还会退回启动时的旧值。
     */
    var fallback: Pair<String, String>? by mutableStateOf(null)
        private set
    var fallbackVariant: String? by mutableStateOf(null)
        private set

    /** 实际生效的选择：会话自己的优先，新对话用落盘默认。 */
    val effective: Pair<String, String>?
        get() = current ?: fallback

    /** 实际生效的思考档位。 */
    val effectiveVariant: String?
        get() = if (current != null) variant else fallbackVariant

    fun loadFallback(value: Pair<String, String>?, v: String?) {
        fallback = value
        fallbackVariant = v?.takeIf { it.isNotBlank() }
    }

    /** 打开/回填某个会话的模型。 */
    fun bind(sid: String, value: Pair<String, String>?, nextVariant: String? = null) {
        sessionId = sid
        current = value
        variant = nextVariant?.takeIf { it.isNotBlank() }
    }

    /** 新对话（还没有会话 id）：顶栏与发送回落到落盘偏好。 */
    fun clear() {
        sessionId = null
        current = null
        variant = null
    }

    /** 第一条消息建出会话后认领它：之后刷新会话清单不要再把模型回填成旧值。 */
    fun attach(sid: String) {
        sessionId = sid
    }

    /** 在本会话里换模型（不改别的会话）。 */
    fun update(value: Pair<String, String>?, nextVariant: String? = null) {
        current = value
        variant = nextVariant?.takeIf { it.isNotBlank() }
    }
}

/** 当前生效的模型：本会话自己的优先，其次落盘偏好（新对话）。 */
internal fun effectiveSelection(context: Context): Pair<String, String>? =
    ChatModelSelection.effective ?: ChatExtras.readModel(context)

/** 当前模型的思考强度档位；null=引擎默认（进程内真源优先，其次偏好）。 */
internal fun readVariant(context: Context): String? {
    ChatModelSelection.effectiveVariant?.let { return it }
    return context.getSharedPreferences(CHAT_MODEL_PREFS, Context.MODE_PRIVATE)
        .getString("variant", null)?.takeIf { it.isNotBlank() }
}

/**
 * 选中一个模型：更新本会话的进程内真源（顶栏立即跟着换），并落盘作为新对话的默认。
 *
 * 2026-12-02 用户定：换模型只影响当前会话；落盘那份不驱动别的会话（它们各按自己的模型）。
 */
internal fun writeSelection(
    context: Context,
    provider: String,
    model: String,
    variant: String? = null,
) {
    ChatModelSelection.update(provider to model, variant?.takeIf { it.isNotBlank() })
    ChatModelSelection.loadFallback(provider to model, variant)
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
