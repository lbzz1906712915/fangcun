package com.lbzz.guard.components

import androidx.compose.ui.graphics.Color

/**
 * 额度三档：正常、警告（黄）、危险（红）。
 *
 * 组件只认档位、不认阈值：阈值是业务口径，调用方用 [fathomLevelOf] 或自己的规则判。
 * 颜色映射统一收在这里（[tone] 文字色、[barTone] 进度条色），
 * 页面只管传档位，不再各写一套黄/红。
 */
enum class FathomLevel { Normal, Warn, Danger }

/** 占用类指标的默认分档线（百分比）：到 80% 警告，到 90% 危险。 */
const val FathomWarnAt: Double = 80.0
const val FathomDangerAt: Double = 90.0

/**
 * 把额度（百分比）分档。
 *
 * [lowerIsWorse] 用于电量这类「越低越糟」的剩余量：此时 [warnAt] / [dangerAt] 是下限
 * （例如剩余 25% 警告、10% 危险），越高越安全。
 * 读不到（null）按正常——不拿红黄冒充「有数据且危险」。
 */
fun fathomLevelOf(
    percent: Double?,
    warnAt: Double = FathomWarnAt,
    dangerAt: Double = FathomDangerAt,
    lowerIsWorse: Boolean = false,
): FathomLevel {
    if (percent == null) return FathomLevel.Normal
    if (lowerIsWorse) {
        return when {
            percent <= dangerAt -> FathomLevel.Danger
            percent <= warnAt -> FathomLevel.Warn
            else -> FathomLevel.Normal
        }
    }
    return when {
        percent >= dangerAt -> FathomLevel.Danger
        percent >= warnAt -> FathomLevel.Warn
        else -> FathomLevel.Normal
    }
}

/** 数字/文字色：正常走正文白，警告黄，危险红。 */
val FathomLevel.tone: Color
    get() = when (this) {
        FathomLevel.Normal -> FathomColors.White
        FathomLevel.Warn -> FathomColors.Amber
        FathomLevel.Danger -> FathomColors.Red
    }

/** 进度条色：正常走强调色，警告黄，危险红。 */
val FathomLevel.barTone: Color
    get() = when (this) {
        FathomLevel.Normal -> FathomColors.Accent
        FathomLevel.Warn -> FathomColors.Amber
        FathomLevel.Danger -> FathomColors.Red
    }
