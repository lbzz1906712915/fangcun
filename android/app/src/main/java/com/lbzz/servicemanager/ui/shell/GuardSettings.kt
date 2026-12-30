package com.lbzz.servicemanager.ui.shell

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.guard.components.FathomThemeState

/**
 * 全 App 用户设置（字体倍率 + 主题三档）。
 *
 * 关键口径（2026-11-14 第二次修）：字号必须在 **Activity 的资源层**生效，
 * 也就是 [GuardComposeActivity.attachBaseContext] 里改写 `Configuration.fontScale`，
 * 不能用 Compose 的 `LocalDensity` 只盖一层——聊天页的「工作过程」是原生 View
 * （[com.lbzz.servicemanager.ui.components.ProcessPanelView]）、阅读页还有 WebView，
 * 它们读的是窗口 Context 的 scaledDensity，只盖 Compose 会造成"Compose 字变大、
 * 原生块不变"的错位。资源层改完，Compose 的 LocalDensity 也跟着一起变，天然一致。
 *
 * 最终倍率 = 系统字号档位 × App 倍率：系统调大，App 自动跟随；App 再在它之上微调。
 * 改倍率要重建 Activity（资源级配置不能热替换），调用方负责 `recreate()`。
 */
object GuardSettings {
    private const val PREFS = "guard_settings"
    private const val KEY_FONT_SCALE = "font_scale"
    private const val KEY_THEME = "theme_mode"
    /** 旧版「深色模式」开关，只用于迁移，不再写入。 */
    private const val KEY_DARK_LEGACY = "dark_theme"
    private const val KEY_AUTO_COMPACT = "auto_compact"
    private const val KEY_AUTO_UPDATE = "auto_update"
    private const val KEY_AGENT = "chat_agent"

    /** 可选档位下限/上限：再小看不清，再大会把卡片挤烂。 */
    const val MIN_FONT_SCALE = 0.9f
    const val MAX_FONT_SCALE = 1.3f

    /** 自动压缩阀值（上下文占用百分比）：到线就请守护压缩，无需手动点。 */
    const val MIN_AUTO_COMPACT = 30
    const val MAX_AUTO_COMPACT = 90
    const val DEFAULT_AUTO_COMPACT = 55

    private var prefs: SharedPreferences? = null

    /** 系统当前深浅（跟随档用）；每次重建 Activity 都按新配置刷新。 */
    private var systemDark = true

    /** App 倍率（1f = 完全跟随系统字号）。 */
    var fontScale by mutableFloatStateOf(1f)
        private set

    /** 主题三档，默认深色（与改造前一致）。改档要重建 Activity。 */
    var themeMode by mutableStateOf(ThemeMode.Dark)
        private set

    /** 实际生效的深浅：跟随档看系统，其余按用户选择。 */
    val dark: Boolean
        get() = when (themeMode) {
            ThemeMode.Follow -> systemDark
            ThemeMode.Light -> false
            ThemeMode.Dark -> true
        }

    /** 自动压缩阀值（百分比，默认 55）。改完立即生效，不用重建。 */
    var autoCompact by mutableIntStateOf(DEFAULT_AUTO_COMPACT)
        private set

    /** 打开 App 时是否展示非强制更新（默认开）；强制更新不受这个开关影响。 */
    var autoUpdate by mutableStateOf(true)
        private set

    /**
     * 聊天模式：OpenCode 的 build / plan 两档，端上叫「执行 / 规划」。
     * 模式是**会话级**的（存在 OpenCode 会话的 agent 字段里）：切会话按会话自己的值刷，
     * 改档立即生效不用重建；逐条消息随请求带给守护（`agent` 字段）落盘。
     * 默认规划（2026-12-07 用户定：先给方案再动手）。
     */
    var agentMode by mutableStateOf(AgentMode.Plan)
        private set

    /** 会话级草稿：sessionId → 在该会话里选过的模式。点了还没发送就切走，回来仍按这档显示。 */
    private val agentDrafts = mutableMapOf<String, AgentMode>()

    /** 重建后是否要自动回到设置页（由设置页在 recreate 前登记）。 */
    private var reopenSettings = false

    fun init(context: Context) {
        systemDark = (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (prefs == null) {
            val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = store
            fontScale = (store.getFloat(KEY_FONT_SCALE, 1f))
                .coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
            themeMode = store.getString(KEY_THEME, null)
                ?.let { key -> ThemeMode.entries.firstOrNull { it.key == key } }
                // 旧版只有布尔开关：true = 深色、false = 浅色，读一次后落成新键
                ?: if (store.getBoolean(KEY_DARK_LEGACY, true)) ThemeMode.Dark else ThemeMode.Light
            autoCompact = (store.getInt(KEY_AUTO_COMPACT, DEFAULT_AUTO_COMPACT))
                .coerceIn(MIN_AUTO_COMPACT, MAX_AUTO_COMPACT)
            autoUpdate = store.getBoolean(KEY_AUTO_UPDATE, true)
            // 没存过偏好（新装）才落默认；老用户存过的照旧，不强行切档
            agentMode = store.getString(KEY_AGENT, null)
                ?.let { key -> AgentMode.entries.firstOrNull { it.key == key } }
                ?: AgentMode.Plan
        }
        // 外壳与原生 View 都靠 FathomThemeState 取色，必须在 setContent 之前同步好。
        // 每次重建都要重新落一次：跟随档下系统换深浅，配置会变但 prefs 不动。
        FathomThemeState.applyDark(dark)
    }

    fun updateThemeMode(value: ThemeMode) {
        if (value == themeMode) return
        themeMode = value
        FathomThemeState.applyDark(dark)
        prefs?.edit()?.putString(KEY_THEME, value.key)?.apply()
    }

    /** Activity 资源层用：系统档位 × App 倍率，钳在 WebView/原生控件都能承受的区间。 */
    fun scaled(systemFontScale: Float): Float =
        (systemFontScale * fontScale).coerceIn(0.5f, 2.6f)

    fun updateFontScale(value: Float) {
        val next = value.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
        if (next == fontScale) return
        fontScale = next
        prefs?.edit()?.putFloat(KEY_FONT_SCALE, next)?.apply()
    }

    fun updateAutoCompact(value: Int) {
        val next = value.coerceIn(MIN_AUTO_COMPACT, MAX_AUTO_COMPACT)
        if (next == autoCompact) return
        autoCompact = next
        prefs?.edit()?.putInt(KEY_AUTO_COMPACT, next)?.apply()
    }

    fun updateAutoUpdate(value: Boolean) {
        if (value == autoUpdate) return
        autoUpdate = value
        prefs?.edit()?.putBoolean(KEY_AUTO_UPDATE, value)?.apply()
    }

    /** 改档：记到该会话的草稿里；同时落全局偏好，新会话就沿用这一次选择。 */
    fun updateAgentMode(value: AgentMode, sessionId: String? = null) {
        if (!sessionId.isNullOrBlank()) agentDrafts[sessionId] = value
        if (value == agentMode) return
        agentMode = value
        prefs?.edit()?.putString(KEY_AGENT, value.key)?.apply()
    }

    /**
     * 打开会话时刷按钮：本机草稿优先，其次用会话自己的 agent（守护 sessions 回包里的字段）。
     * 新会话（sessionId 空）不动，沿用上一次选择；认不出的 agent 也不动，别把按钮刷成错的。
     */
    fun syncAgentMode(sessionId: String?, serverAgent: String?) {
        if (sessionId.isNullOrBlank()) return
        val next = agentDrafts[sessionId]
            ?: AgentMode.entries.firstOrNull { it.key == serverAgent }
            ?: return
        if (next == agentMode) return
        agentMode = next
    }

    fun requestReopenSettings() {
        reopenSettings = true
    }

    /** 只读一次：外壳起来时据此直接压上设置页。 */
    fun consumeReopenSettings(): Boolean {
        val value = reopenSettings
        reopenSettings = false
        return value
    }
}

/** 主题三档：跟随系统 / 固定浅色 / 固定深色。[key] 是落盘值，改名不影响已存偏好。 */
enum class ThemeMode(val key: String, val label: String) {
    Follow("follow", "跟随"),
    Light("light", "浅色"),
    Dark("dark", "深色"),
}

/**
 * 聊天模式，对应 OpenCode 的 build / plan 两档 agent。
 *
 * [key] 是发给守护的原值，[label] 是端上中文名，[hint] 是一句话说明改档后的差别。
 */
enum class AgentMode(val key: String, val label: String, val hint: String) {
    Build("build", "执行", "直接改文件、跑命令"),
    Plan("plan", "规划", "只看不改，先给方案"),
}
