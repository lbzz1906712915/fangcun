package com.lbzz.guard.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 胶囊的观感档：底色取对应的 Soft、前景取实色，深浅两套主题自动跟着走。
 *
 * 传 [FathomChip] 的 `tone` 就够；要「绿底但字用强调色」这类不配对的组合，
 * 用 `color` / `background` 覆盖单项，另一项仍按 tone 走。
 */
enum class FathomChipTone { Neutral, Accent, Green, Amber, Red }

/** 胶囊圆角：Pill 胶囊（14dp）、Row 行圆角（12dp）、Square 小方（8dp）。 */
enum class FathomChipShape { Pill, Row, Square }

/** 胶囊内边距三档：Compact 状态角标（7/1dp）、Normal 一般状态（8/2dp）、Wide 带图标或长文案（8/6dp）。 */
enum class FathomChipPadding { Compact, Normal, Wide }

/**
 * 状态胶囊：一段短文字加软底，放在标题后面标「运行中 / 未连接 / 3 个」这类状态。
 *
 * 页面里不许再写「clip + background(Soft) + padding + labelSmall」这套四件套——全 App 有六份
 * 手写实现，行高与圆角各不相同（2026-11-18 盘出来的）。形状、内边距、字体都是参数，
 * 所以各页的既有观感能一对一迁过来，不会为了统一把某一处挤变形。
 */
@Composable
fun FathomChip(
    text: String,
    modifier: Modifier = Modifier,
    tone: FathomChipTone = FathomChipTone.Neutral,
    color: Color? = null,
    background: Color? = null,
    shape: FathomChipShape = FathomChipShape.Pill,
    padding: FathomChipPadding = FathomChipPadding.Compact,
    padH: Dp? = null,
    padV: Dp? = null,
    textStyle: TextStyle? = null,
    maxLines: Int = 1,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    role: Role? = null,
) {
    val (toneFg, toneBg) = when (tone) {
        FathomChipTone.Neutral -> FathomColors.Muted to FathomColors.Track
        FathomChipTone.Accent -> FathomColors.AccentHi to FathomColors.AccentSoft
        FathomChipTone.Green -> FathomColors.Green to FathomColors.GreenSoft
        FathomChipTone.Amber -> FathomColors.Amber to FathomColors.AmberSoft
        FathomChipTone.Red -> FathomColors.Red to FathomColors.RedSoft
    }
    val fg = color ?: toneFg
    val bg = background ?: toneBg
    val corner = when (shape) {
        FathomChipShape.Pill -> RoundedCornerShape(FathomRadius.pill)
        FathomChipShape.Row -> RoundedCornerShape(FathomRadius.row)
        FathomChipShape.Square -> RoundedCornerShape(FathomSpace.md)
    }
    val (padHx, padVx) = when (padding) {
        FathomChipPadding.Compact -> 7.dp to 1.dp
        FathomChipPadding.Normal -> FathomSpace.md to FathomSpace.xxs
        FathomChipPadding.Wide -> FathomSpace.md to FathomSpace.sm
    }
    Box(
        modifier
            .clip(corner)
            .background(bg)
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = role, onClickLabel = onClickLabel, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = padH ?: padHx, vertical = padV ?: padVx),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = textStyle ?: MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
