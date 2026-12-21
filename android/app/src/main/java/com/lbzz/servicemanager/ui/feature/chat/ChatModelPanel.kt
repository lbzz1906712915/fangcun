package com.lbzz.servicemanager.ui.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomGlassPopover
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.ui.data.GuardModel
import com.lbzz.servicemanager.ui.data.GuardModelGroup
import com.lbzz.servicemanager.ui.data.ModelCatalog
import com.lbzz.servicemanager.ui.data.ModelPickHidden
import com.lbzz.servicemanager.ui.feature.quota.TopQuota

/**
 * 顶栏模型选择器的悬浮面板（2026-11-25 用户定）。
 *
 * 点顶栏模型名不再进「模型」页，直接在模型名正下方弹这块面板：
 * - 分组只占一行字：组名靠左，这家的用量（订阅制百分比 / 免费）
 *   压在同一行右端、靠右对齐；点这枚数字进余额页（顶栏那枚额度已撤，2026-11-25 用户定）；
 * - 组里的模型全部平铺列出，不再有折叠栏；点一行即选中并收起面板；
 * - 面板只摆组名与模型名，不显示单价（2026-11-25 用户定）；最宽 180dp、最高 300dp，
 *   行距收到 2dp，一行一行贴着排（用户两次要求再收窄，2026-11-25；2026-12-14 再收到 180dp）。
 *
 * 垫层只接点击、不着色（2026-11-25 用户定：不要黑色背景），点面板外任一位置即关；
 * 用户还定：OpenCode Go 分组名后面不缀厂商名。
 */
@Composable
internal fun ModelPickerOverlay(
    open: Boolean,
    offset: IntOffset,
    width: Dp,
    catalog: ModelCatalog?,
    selected: Pair<String, String>?,
    onPick: (GuardModelGroup, GuardModel) -> Unit,
    onOpenBalance: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 白名单按当前连着的守机平台取（守护自述的 darwin/windows，不是手机系统）；
    // 订阅 revision：抽屉里切 Mac/Windows 后平台要跟着换，不能停在上一台的口径上。
    val deviceRevision = GuardChannel.revision
    val platform = GuardChannel.activeDevice(LocalContext.current).platform
    FathomGlassPopover(
        open = open,
        onDismiss = onDismiss,
        offset = offset,
        modifier = Modifier
            // 紧凑：只占选择器到屏幕右边的一段，最长 180dp，超出自己滚
            .width(width.coerceAtMost(180.dp))
            .heightIn(max = 300.dp),
        shape = RoundedCornerShape(FathomRadius.card),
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
                    for (group in catalog.groups) {
                        if (ModelPickHidden.groupHidden(group.id, platform)) continue
                        // 用户点名拿掉的模型不摆进列表（ModelPickHidden），库里仍留着
                        val enabled = group.models.filter {
                            it.enabled && !ModelPickHidden.contains(group.id, it.id, platform)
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

/** 思考强度档位的标签：直接照 OpenCode 的 variant id 原样显示（default / low / high / max…），不翻译。 */
internal fun thinkingLabel(variant: String?): String =
    variant?.trim()?.lowercase()?.ifEmpty { null } ?: "default"

/**
 * 顶栏「思考」的悬浮弹窗（2026-11-25 用户定）：贴着思考档位那颗字的正下方弹出，
 * 只摆这枚模型支持的几档（来自 /api/v1/models 的 variants），加一档 default。
 *
 * 与模型浮层同一套交互：垫层只接点击、不着色，点面板外任一位置即收；
 * 面板固定窄宽（档位名都很短），行距与选中样式跟模型行一致。
 */
@Composable
internal fun ThinkingPickerOverlay(
    open: Boolean,
    offset: IntOffset,
    width: Dp,
    options: List<String>,
    selected: String?,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    FathomGlassPopover(
        open = open,
        onDismiss = onDismiss,
        offset = offset,
        modifier = Modifier.width(width),
        shape = RoundedCornerShape(FathomRadius.card),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
        ) {
            ThinkingRow(
                label = "default",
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
