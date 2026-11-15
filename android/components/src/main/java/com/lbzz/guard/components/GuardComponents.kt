package com.lbzz.guard.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable

/**
 * 共享组件唯一入口。
 *
 * 契约（guard-app-interaction-contract）：新页面复用既有壳层与共享组件，
 * 不重复造按钮、弹窗、间距、图标或返回逻辑。Compose 侧从此文件出去，
 * 页面里不要再手写 Surface + 圆角 + 边框。
 */

private val CardShape = RoundedCornerShape(GuardRadius.card)
private val PillShape = RoundedCornerShape(GuardRadius.pill)

/** 卡片：黑底上的 1px 描边 + 18dp 圆角，和旧 View 布局里的卡片同观感。 */
@Composable
fun GuardCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val base = modifier
        .clip(CardShape)
        .background(GuardColors.Card)
        .then(if (onClick != null) Modifier.pressFeedback(interaction) else Modifier)
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = interaction,
                    indication = ripple(color = GuardColors.Accent),
                    role = Role.Button,
                ) {
                    Haptics.tap(view)
                    onClick()
                }
            } else Modifier,
        )
    Column(base) { content() }
}

/** 区块小标题：卡片上方那行灰字。 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = GuardColors.MutedDim,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 6.dp),
    )
}

enum class PillTone { Primary, Secondary, Danger, Ghost }

/** 胶囊按钮：主/次/危险三态共用一套尺寸与按压反馈。 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: PillTone = PillTone.Primary,
    enabled: Boolean = true,
    leading: ImageVector? = null,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val (bg, fg) = when (tone) {
        PillTone.Primary -> GuardColors.Accent to GuardColors.AccentInk
        PillTone.Secondary -> GuardColors.AccentSoft to GuardColors.AccentHi
        PillTone.Danger -> GuardColors.RedSoft to GuardColors.Red
        PillTone.Ghost -> GuardColors.Panel to GuardColors.FgSoft
    }
    val alpha by animateFloatAsState(if (enabled) 1f else 0.45f, label = "pillAlpha")
    Row(
        modifier = modifier
            .pressFeedback(interaction)
            .clip(PillShape)
            .background(bg)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = fg),
                enabled = enabled,
                role = Role.Button,
            ) {
                if (tone == PillTone.Danger) Haptics.reject(view) else Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (leading != null) {
            Icon(leading, contentDescription = null, tint = fg.copy(alpha = alpha), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = textStyle, color = fg.copy(alpha = alpha))
    }
}

/** 列表行：只放身份/时间/状态 + 短动作，明细进详情弹窗（契约口径）。 */
@Composable
fun GuardRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    status: String? = null,
    statusColor: Color = GuardColors.Muted,
    onClick: (() -> Unit)? = null,
) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(GuardRadius.row))
            .then(if (onClick != null) Modifier.pressFeedback(interaction, 0.985f) else Modifier)
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = interaction, indication = ripple(color = GuardColors.Accent)) {
                        Haptics.tap(view)
                        onClick()
                    }
                } else Modifier,
            )
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = GuardColors.White)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = GuardColors.Muted,
                    maxLines = 1,
                )
            }
        }
        if (status != null) {
            Spacer(Modifier.width(10.dp))
            Text(status, style = MaterialTheme.typography.labelMedium, color = statusColor, maxLines = 1)
        }
    }
}

/** 开关行：整行点按切态，触觉 + 弹簧滑块。 */
@Composable
fun GuardSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    titleStyle: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val view = LocalView.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(GuardRadius.row))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = {
                    Haptics.tap(view)
                    onCheckedChange(it)
                },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = titleStyle, color = GuardColors.White)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = GuardColors.Muted)
            }
        }
        GuardToggleSwitch(checked = checked, onCheckedChange = null)
    }
}

/**
 * 紧凑开关（轨 38×22dp 基准）。
 *
 * 不用 Material3 [androidx.compose.material3.Switch]：它对轨道 `requiredSize(52×32dp)`，
 * 字号档位调大调小都纹丝不动，在设置页/服务行里比正文还壮一圈（2026-11-14 用户指出）。
 * 这里自绘一条轨道 + 滑块，尺寸按当前字号倍率同比缩放（0.9–1.3 钳位），
 * 与文字大小同步；点按语义仍是 Switch，触觉反馈同 GuardSwitchRow。
 * [onCheckedChange] 为 null 时只显示状态、不接收点按（整行已有点按入口的场景）。
 */
@Composable
fun GuardToggleSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val fontScale = LocalDensity.current.fontScale.coerceIn(0.9f, 1.3f)
    val trackW = 38.dp * fontScale
    val trackH = 22.dp * fontScale
    val thumbSize = trackH - 4.dp
    val gap = 2.dp
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) trackW - thumbSize - gap else gap,
        animationSpec = Motion.spatialDp,
        label = "switchThumb",
    )
    val view = LocalView.current
    val toggle = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = {
                Haptics.tap(view)
                onCheckedChange.invoke(it)
            },
        )
    } else {
        Modifier
    }
    Box(
        modifier
            .size(trackW, trackH)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(CircleShape)
            .background(if (checked) GuardColors.Accent else GuardColors.Track)
            .border(1.dp, if (checked) GuardColors.Accent else GuardColors.Border, CircleShape)
            .then(toggle),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = thumbOffset)
                .size(thumbSize)
                .clip(CircleShape)
                .background(if (checked) GuardColors.AccentInk else GuardColors.Muted),
        )
    }
}

/** 可展开卡片：高度走动画弹簧，展开区不重排外部布局之外的东西。 */
@Composable
fun ExpandableCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    body: @Composable () -> Unit,
) {
    GuardCard(
        modifier = modifier.animateContentSize(animationSpec = Motion.spatialSize),
        onClick = onToggle,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = GuardColors.White,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (expanded) "收起" else "展开",
                style = MaterialTheme.typography.labelMedium,
                color = GuardColors.Accent,
            )
        }
        if (expanded) {
            Surface(color = GuardColors.CardInner, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) { body() }
            }
        }
    }
}

/** 细进度条（服务占用、额度这类）：高度固定 6dp，别用 Material 大号。 */
@Composable
fun GuardBar(progress: Float, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = size.height / 2
        drawRoundRect(color = GuardColors.Track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
        drawRoundRect(
            color = GuardColors.Accent,
            size = androidx.compose.ui.geometry.Size(size.width * progress.coerceIn(0f, 1f), size.height),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
        )
    }
}

/**
 * 连续滑条：字号这类没有整档边界、要随手拖的数值用它，不再摆一排档位按钮。
 *
 * 拖动过程只回报值、不提交；需要"松手才生效"的页面在 [onValueChangeFinished] 里提交
 * （字号要重建 Activity，边拖边重建会中断手势）。轨道与滑块颜色统一取自 GuardColors。
 */
@Composable
fun GuardSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished,
        colors = SliderDefaults.colors(
            thumbColor = GuardColors.AccentHi,
            activeTrackColor = GuardColors.Accent,
            inactiveTrackColor = GuardColors.Track,
        ),
    )
}
