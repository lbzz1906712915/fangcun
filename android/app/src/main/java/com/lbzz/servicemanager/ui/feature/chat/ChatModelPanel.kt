package com.lbzz.servicemanager.ui.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomGlassSurface
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.servicemanager.ui.data.GuardModel
import com.lbzz.servicemanager.ui.data.GuardModelGroup
import com.lbzz.servicemanager.ui.data.ModelCatalog
import com.lbzz.servicemanager.ui.data.ModelPickHidden
import com.lbzz.servicemanager.ui.feature.quota.TopQuota

/**
 * 顶栏模型选择器的悬浮面板（2026-11-25 用户定）。
 *
 * 点顶栏模型名不再进「模型」页，直接在模型名正下方弹这块面板：
 * - 分组只占一行字：组名靠左，这家的用量（b.ai 余额 / 订阅制百分比 / 免费）
 *   压在同一行右端、靠右对齐；点这枚数字进余额页（顶栏那枚额度已撤，2026-11-25 用户定）；
 * - 组里的模型全部平铺列出，不再有折叠栏；点一行即选中并收起面板；
 * - 面板只摆组名与模型名，不显示单价（2026-11-25 用户定）；最宽 220dp、最高 300dp，
 *   行距收到 2dp，一行一行贴着排（用户两次要求再收窄，2026-11-25）。
 *
 * 垫层只接点击、不着色（2026-11-25 用户定：不要黑色背景），点面板外任一位置即关；
 * 用户还定：OpenCode Go 分组名后面不缀厂商名。
 */
@Composable
internal fun ModelPickerOverlay(
    offset: IntOffset,
    width: Dp,
    catalog: ModelCatalog?,
    selected: Pair<String, String>?,
    onPick: (GuardModelGroup, GuardModel) -> Unit,
    onOpenBalance: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        FathomGlassSurface(
            modifier = Modifier
                .offset { offset }
                // 紧凑：只占选择器到屏幕右边的一段，最长 220dp，超出自己滚
                .width(width.coerceAtMost(220.dp))
                .heightIn(max = 300.dp),
            shape = RoundedCornerShape(FathomRadius.card),
            // 雾面跟着主题走（组件库标准规范）：深色档黑雾、浅色档白雾，调用点不写死
            fallback = FathomColors.Panel,
        ) {
            if (catalog == null || catalog.groups.isEmpty()) {
                Text(
                    text = "正在读取模型清单…",
                    style = MaterialTheme.typography.bodySmall,
                    color = FathomColors.MutedDim,
                    modifier = Modifier.padding(
                        horizontal = FathomSpace.lg,
                        vertical = FathomSpace.lg,
                    ),
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = FathomSpace.xxs),
                ) {
                    catalog.groups.forEach { group ->
                        // 用户点名拿掉的模型不摆进列表（ModelPickHidden），库里仍留着
                        val enabled = group.models.filter {
                            it.enabled && !ModelPickHidden.contains(group.id, it.id)
                        }
                        item(key = "group:${group.id}") {
                            ModelGroupLine(
                                group = group,
                                usage = TopQuota.text(group.id),
                                onOpenBalance = onOpenBalance,
                            )
                        }
                        if (enabled.isEmpty()) {
                            item(key = "empty:${group.id}") {
                                Text(
                                    text = "这家没有可用模型",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = FathomColors.MutedDim,
                                    modifier = Modifier.padding(
                                        start = FathomSpace.sm,
                                        end = FathomSpace.sm,
                                        bottom = FathomSpace.xxs,
                                    ),
                                )
                            }
                        } else {
                            items(enabled, key = { "model:${group.id}:${it.id}" }) { model ->
                                ModelPanelRow(
                                    model = model,
                                    picked = selected?.first == group.id && selected.second == model.id,
                                    onClick = { onPick(group, model) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 分组那一行字：组名靠左，用量靠右对齐；不再是可折叠的卡片头。 */
@Composable
private fun ModelGroupLine(
    group: GuardModelGroup,
    usage: String?,
    onOpenBalance: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(
                start = FathomSpace.sm,
                top = FathomSpace.xxs,
                end = FathomSpace.sm,
                bottom = FathomSpace.xxs,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            // 用户 2026-11-25 定：OpenCode Go 后面不再缀厂商名（唯一可见厂商就是 DeepSeek）
            text = group.name.substringBefore(" · "),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FathomFonts.Mono),
            color = FathomColors.MutedDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!usage.isNullOrBlank()) {
            Spacer(Modifier.width(FathomSpace.sm))
            Text(
                text = usage,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FathomFonts.Mono,
                    fontWeight = FontWeight.Bold,
                ),
                color = FathomColors.Accent,
                maxLines = 1,
                textAlign = TextAlign.End,
                // 点这枚数字进余额页（三家明细）；顶栏那枚额度已撤，这是唯一入口
                modifier = Modifier
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .clickable(onClick = onOpenBalance)
                    .padding(horizontal = FathomSpace.xs),
            )
        }
    }
}

/** 一个模型一行：只摆名字，不再带单价；正在用的那行铺淡蓝底并挂勾。 */
@Composable
private fun ModelPanelRow(model: GuardModel, picked: Boolean, onClick: () -> Unit) {    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.xs)
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (picked) FathomColors.AccentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(
                start = FathomSpace.sm,
                top = FathomSpace.xxs,
                end = FathomSpace.sm,
                bottom = FathomSpace.xxs,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = model.name,
            style = MaterialTheme.typography.bodySmall,
            color = if (picked) FathomColors.AccentHi else FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (picked) {
            Spacer(Modifier.width(FathomSpace.sm))
            Text(
                text = "✓",
                style = MaterialTheme.typography.labelLarge,
                color = FathomColors.AccentHi,
            )
        }
    }
}

/** 思考强度档位的短标签：OpenCode variant id → 端上汉字，不认识的档位照原样显示。 */
internal fun thinkingLabel(variant: String?): String = when (variant?.trim()?.lowercase()) {
    null, "", "default" -> "默认"
    "minimal" -> "极低"
    "low" -> "低"
    "medium" -> "中"
    "high" -> "高"
    "xhigh" -> "极高"
    "max" -> "最高"
    "none" -> "关"
    else -> variant?.trim().orEmpty()
}

/**
 * 顶栏「思考」的悬浮弹窗（2026-11-25 用户定）：贴着思考档位那颗字的正下方弹出，
 * 只摆这枚模型支持的几档（来自 /api/v1/models 的 variants），加一档「默认」。
 *
 * 与模型浮层同一套交互：垫层只接点击、不着色，点面板外任一位置即收；
 * 面板固定窄宽（档位名都很短），行距与选中样式跟模型行一致。
 */
@Composable
internal fun ThinkingPickerOverlay(
    offset: IntOffset,
    width: Dp,
    options: List<String>,
    selected: String?,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        FathomGlassSurface(
            modifier = Modifier
                .offset { offset }
                .width(width),
            shape = RoundedCornerShape(FathomRadius.card),
            fallback = FathomColors.Panel,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
            ) {
                ThinkingRow(
                    label = "默认",
                    picked = selected.isNullOrBlank(),
                    onClick = { onPick(null) },
                )
                options.forEach { variant ->
                    ThinkingRow(
                        label = thinkingLabel(variant),
                        picked = variant == selected,
                        onClick = { onPick(variant) },
                    )
                }
            }
        }
    }
}

/** 一档思考强度：一行字，选中铺淡蓝底并挂勾（与模型行同一口径，行高更紧）。 */
@Composable
private fun ThinkingRow(label: String, picked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (picked) FathomColors.AccentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, top = 3.dp, end = 6.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = if (picked) FathomColors.AccentHi else FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (picked) {
            Spacer(Modifier.width(4.dp))
            Text(
                text = "✓",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.AccentHi,
            )
        }
    }
}
