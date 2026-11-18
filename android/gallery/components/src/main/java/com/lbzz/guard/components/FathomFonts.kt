package com.lbzz.guard.components

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.res.ResourcesCompat
import com.lbzz.guard.components.R

/**
 * 全 App 字体唯一入口（2026-11-13）。
 *
 * OpenCode 安卓版内置两套字体，我们从它的安装包里取了原文件：
 * - 正文/界面：Inter（res/font/inter_400/500/600/700.ttf，用 fontTools 从可变字体切成静态实例）
 * - 等宽（代码、端口、路径、计数）：IBM Plex Mono（plex_mono_regular / medium）
 *
 * 字重（用户报"还是比 OpenCode 细"后按 OpenCode 的排法重定）：
 * - 界面默认正文 500（Medium）——OpenCode 那边正文就是偏粗的 Medium，不是 400；
 * - 标题 / 强调 600，只有极少数次要信息用 400。
 */
object FathomFonts {
    private var appContext: Context? = null

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    /** 等宽：旧 View 层用（缓存一次，避免每次取字体都读资源）。 */
    val mono: Typeface by lazy {
        appContext?.let { ResourcesCompat.getFont(it, R.font.plex_mono_regular) } ?: Typeface.MONOSPACE
    }

    /** 等宽 Medium：需要比正文更重的等宽（如端口计数）。 */
    val monoMedium: Typeface by lazy {
        appContext?.let { ResourcesCompat.getFont(it, R.font.plex_mono_medium) } ?: Typeface.MONOSPACE
    }

    /** 界面正文：Inter Medium（500），与 OpenCode 的正文同档。 */
    val sans: Typeface by lazy {
        appContext?.let { ResourcesCompat.getFont(it, R.font.inter_500) } ?: Typeface.SANS_SERIF
    }

    /** 界面次要：Inter Regular（400）。 */
    val sansRegular: Typeface by lazy {
        appContext?.let { ResourcesCompat.getFont(it, R.font.inter_400) } ?: Typeface.SANS_SERIF
    }

    /** 界面标题/强调：Inter SemiBold（600）。 */
    val sansSemiBold: Typeface by lazy {
        appContext?.let { ResourcesCompat.getFont(it, R.font.inter_600) } ?: Typeface.SANS_SERIF
    }

    /** Compose 侧界面字体族：四档真实字重都注册，Medium/SemiBold 不再靠系统合成。 */
    val Sans: FontFamily = FontFamily(
        Font(R.font.inter_400, FontWeight.Normal),
        Font(R.font.inter_500, FontWeight.Medium),
        Font(R.font.inter_600, FontWeight.SemiBold),
        Font(R.font.inter_700, FontWeight.Bold),
    )

    /** Compose 侧等宽族：regular + medium 两档。 */
    val Mono: FontFamily = FontFamily(
        Font(R.font.plex_mono_regular, FontWeight.Normal),
        Font(R.font.plex_mono_medium, FontWeight.Medium),
    )
}
