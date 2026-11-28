package com.lbzz.guard.components

import androidx.compose.ui.unit.dp

/**
 * 设计 token（唯一真相）。页面里不许再写 `16.dp`、`13.5f`、`260` 这类字面量：
 * 间距取 [FathomSpace]，圆角取 [FathomRadius]，字号取 [FathomText]，动效时长取 [FathomDuration]。
 *
 * 机械闸门 `tools/check-design-rules.py` 会在构建前扫页面对裸字面量的使用，
 * 所以"约定"在这里是有执行力的，不靠自觉。
 */
object FathomSpace {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 6.dp
    val md = 8.dp
    val lg = 12.dp
    val xl = 16.dp
    val xxl = 20.dp
    val xxxl = 24.dp
    val huge = 32.dp

    /** 页面左右边距：所有一级页面统一这一档（20dp），不再各页各写。 */
    val pageEdge = 20.dp

    /**
     * 同组元素之间的距离：卡片与卡片、折叠栏标题与它展开的内容。
     *
     * 只要"是一组的"就取这一档，别再各写 6dp/8dp/10dp——那正是两张卡贴在一起、
     * 折叠栏压住列表这两种毛病的来源。组与组之间用 [sectionGap]，比这更宽一档。
     */
    val groupGap = 10.dp

    /** 组与组之间的距离：两个不同分区之间，必须比 [groupGap] 明显宽，才看得出是两块。 */
    val sectionGap = 16.dp
}

/**
 * 宽度断点（唯一真相）：平板档从 [tablet] 起，彼此独立的并列单元在宽屏并排；
 * 手机一律单列。页面不许各写各的 600/750 字面量。
 */
object FathomBreakpoint {
    /** 平板档起点：竖屏平板也够，按实际可用宽度判，不按设备型号。 */
    val tablet = 600.dp

    /** 三列并排的起点：首页三栏、需要更宽的单列内容都用这一档。 */
    val threeColumn = 750.dp
}

object FathomRadius {
    val row = 12.dp
    val pill = 14.dp
    val card = 18.dp
    val sheet = 24.dp
    val full = 999.dp
}

object FathomText {
    /** 一级页面标题（15sp，粗）。 */
    const val page = 15f

    /** 卡片主标题 / 弹层标题（17sp）。 */
    const val section = 17f

    /** 正文（13.5sp，Inter Medium）。 */
    const val body = 13.5f

    /** 次要信息：时间、端口、路径（12sp）。 */
    const val caption = 12f

    /** 极小号：角标、计数（11sp）。 */
    const val micro = 11f

    /** 单行文字的字距：轻微负值让中文和数字排得紧。 */
    const val trackingTight = -0.01f

    /** 说明类长文本用 0，避免小字号下粘字。 */
    const val trackingNormal = 0f

    /** 行高系数：OpenCode 的行距偏松，多行说明不挤。 */
    const val lineHeight = 1.45f
}

object FathomDuration {
    /** 按下 / 抬起的弹簧稳定时间（毫秒），只用于非弹簧场景。 */
    const val press = 120

    /** 透明度、颜色这类无路径变化。 */
    const val fade = 160

    /** 页面进退场。 */
    const val page = 260

    /** 呼吸点半个来回（毫秒）：状态点在明暗/缩放之间往返一次。 */
    const val breath = 1_200

    /**
     * 灯丝闪烁一轮（毫秒）：任务运行时思考图标里的灯丝走完一整轮关键帧。
     * 定在 1.8 秒——看得见在闪，顶栏长期挂着又不抢注意力；再快会被余光抓住（2026-11-28 用户定标准档）。
     */
    const val flicker = 1_800
}
