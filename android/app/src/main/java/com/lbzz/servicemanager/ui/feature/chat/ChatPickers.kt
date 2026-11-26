package com.lbzz.servicemanager.ui.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomSpace
import com.lbzz.servicemanager.ui.data.ModelCatalog
import com.lbzz.servicemanager.ui.shell.LocalGuardNav
import com.lbzz.servicemanager.ui.shell.Route

/**
 * 聊天页两个浮层的定位与装配：模型选择（点顶栏模型名）与思考档位（点顶栏「思考·档位」）。
 *
 * 2026-11-26 审计从 ChatScreen.kt 拆出，只搬位置、不改行为：
 * - 两个面板都贴在各自那颗字的正下方，所以坐标由调用方从顶栏量好传进来（整页坐标系）；
 * - 常驻组合、用 open 开关（收起动画要在组合里跑完，不能 `if (open)` 包一层）；
 * - 选完的落盘与推守护由调用方做（它手上有 context 与协程作用域），这里只报「选了哪个」。
 *
 * 面板本体在 [ModelPickerOverlay] / [ThinkingPickerOverlay]（ChatModelPanel.kt）。
 */
@Composable
internal fun ChatPickerOverlays(
    modelOpen: Boolean,
    onModelOpenChange: (Boolean) -> Unit,
    effortOpen: Boolean,
    onEffortOpenChange: (Boolean) -> Unit,
    catalog: ModelCatalog?,
    diskModel: Pair<String, String>?,
    diskVariant: String?,
    pickerLeftPx: Int,
    pickerBottomPx: Int,
    effortLeftPx: Int,
    effortBottomPx: Int,
    pageLeftPx: Int,
    pageTopPx: Int,
    pageWidthPx: Int,
    /** 选中一个模型：group.id / model.id / 保留的思考档位（不支持则为 null）。 */
    onPickModel: (provider: String, model: String, variant: String?) -> Unit,
    /** 选中一个思考档位：null = 默认档。 */
    onPickVariant: (variant: String?) -> Unit,
) {
    val nav = LocalGuardNav.current
    val density = LocalDensity.current
    val gapPx = with(density) { FathomSpace.sm.toPx() }.toInt()
    val edgePx = with(density) { FathomSpace.md.toPx() }.toInt()

    val curSel = ChatModelSelection.current ?: diskModel
    val curVariant = (if (ChatModelSelection.current != null) ChatModelSelection.variant
    else diskVariant)?.takeIf { v ->
        curSel != null && v in catalog?.variantsOf(curSel.first, curSel.second).orEmpty()
    }

    // 模型选择：分组只占一行字、用量压在同一行右端，模型全部平铺不折叠
    run {
        val left = (pickerLeftPx - pageLeftPx).coerceAtLeast(edgePx)
        val top = pickerBottomPx - pageTopPx + gapPx
        val widthPx = (pageWidthPx - left - edgePx).coerceAtLeast(0)
        ModelPickerOverlay(
            open = modelOpen,
            offset = IntOffset(left, top),
            width = with(density) { widthPx.toDp() },
            catalog = catalog,
            selected = curSel,
            onPick = { group, model ->
                // 同一个思考档位在新模型上也支持就留着，否则回到默认档
                onPickModel(group.id, model.id, curVariant?.takeIf { it in model.variants })
                onModelOpenChange(false)
            },
            // 余额页入口：点分组行右端的用量数字（顶栏不再挂这枚数字）
            onOpenBalance = {
                onModelOpenChange(false)
                nav.push(Route("balance", "余额"))
            },
            onDismiss = { onModelOpenChange(false) },
        )
    }

    // 思考档位：只摆当前模型支持的档位 + 默认
    run {
        val options = curSel?.let { (provider, model) -> catalog?.variantsOf(provider, model) }.orEmpty()
        val current = curVariant?.takeIf { it in options }
        if (curSel != null && options.isNotEmpty()) {
            val left = (effortLeftPx - pageLeftPx).coerceAtLeast(edgePx)
            val top = effortBottomPx - pageTopPx + gapPx
            val widthPx = (pageWidthPx - left - edgePx).coerceAtLeast(0)
            ThinkingPickerOverlay(
                open = effortOpen,
                offset = IntOffset(left, top),
                // 档位名只有几个字母：面板只按内容宽
                width = with(density) { widthPx.toDp().coerceAtMost(88.dp) },
                options = options,
                selected = current,
                onPick = { variant ->
                    onPickVariant(variant)
                    onEffortOpenChange(false)
                },
                onDismiss = { onEffortOpenChange(false) },
            )
        }
    }
}
