package com.lbzz.servicemanager.ui.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDrawerActionSize
import com.lbzz.guard.components.FathomGlassPopover
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.Haptics
import com.lbzz.guard.components.pressFeedback
import com.lbzz.guard.update.GuardChannel
import com.lbzz.servicemanager.R
import kotlin.math.roundToInt

/** 设备列表浮层的宽度按最长设备名实测收缩，只留上下限；高度写死，浮层才能按条数算准并挂在按钮正上方。 */
private val DevicePanelMinWidth = 56.dp
private val DevicePanelMaxWidth = 120.dp
private val DevicePanelMaxHeight = 300.dp
private val DeviceRowHeight = 30.dp
private val DeviceDotSize = 6.dp

/** 单行除文字以外的横向占用：外层 margin、行内留白、状态点与它后面的间隔。 */
private val DeviceRowChrome = FathomSpace.xxs * 2 + FathomSpace.xs * 3 + DeviceDotSize

/** 侧栏脚栏的设备按钮：贴在设置图标右侧靠右展示，点开设备列表。 */
@Composable
internal fun SidebarDeviceAction(
    onClick: () -> Unit,
    onAnchor: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    GuardChannel.revision
    val label = GuardChannel.displayName(context, GuardChannel.activeDevice(context))
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .heightIn(min = FathomDrawerActionSize)
            .clip(RoundedCornerShape(FathomRadius.row))
            .pressFeedback(interaction)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = FathomColors.Accent),
                role = Role.Button,
            ) {
                Haptics.tap(view)
                onClick()
            }
            .onGloballyPositioned { onAnchor(it.boundsInWindow()) }
            .padding(horizontal = FathomSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_desktop),
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            colorFilter = ColorFilter.tint(FathomColors.Muted),
        )
        Spacer(Modifier.width(FathomSpace.xs))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = FathomColors.FgSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 120.dp),
        )
    }
}

/** 侧栏设备列表浮层：贴在设备按钮正上方，右沿对齐按钮右沿，越界夹回屏幕内。 */
@Composable
internal fun DevicePickerHost(
    open: Boolean,
    anchor: Rect,
    onPick: (GuardChannel.Device) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    GuardChannel.revision
    val devices = GuardChannel.devices(context)
    val active = GuardChannel.activeDevice(context).id
    DeviceDock.online
    var origin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val labels = devices.map { GuardChannel.displayName(context, it) }
    val textStyle = MaterialTheme.typography.bodySmall
    val measurer = rememberTextMeasurer()
    val panelWidth = remember(labels, textStyle, measurer, density) {
        val widestPx = labels.maxOfOrNull { label ->
            measurer.measure(
                text = AnnotatedString(label),
                style = textStyle,
                maxLines = 1,
            ).size.width
        } ?: 0
        with(density) {
            // 多留 2dp 吸收 px→dp 取整，免得最长一条刚好差半像素被省略号截掉
            (widestPx.toDp() + DeviceRowChrome + FathomSpace.xxs)
                .coerceIn(DevicePanelMinWidth, DevicePanelMaxWidth)
        }
    }
    val panelHeight = (FathomSpace.xxs * 2 + DeviceRowHeight * devices.size)
        .coerceAtMost(DevicePanelMaxHeight)
    val gapPx = with(density) { FathomSpace.sm.roundToPx() }
    val offset = remember(anchor, panelWidth, panelHeight, origin, size, density, gapPx) {
        val widthPx = with(density) { panelWidth.roundToPx() }
        val heightPx = with(density) { panelHeight.roundToPx() }
        val x = (anchor.right - widthPx)
            .coerceIn(0f, (size.width - widthPx).coerceAtLeast(0).toFloat())
        val y = (anchor.top - heightPx - gapPx)
            .coerceIn(0f, (size.height - heightPx).coerceAtLeast(0).toFloat())
        IntOffset((x - origin.x).roundToInt(), (y - origin.y).roundToInt())
    }
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                origin = it.positionInWindow()
                size = it.size
            },
    ) {
        FathomGlassPopover(
            open = open,
            onDismiss = onDismiss,
            offset = offset,
            modifier = Modifier
                .width(panelWidth)
                .heightIn(max = DevicePanelMaxHeight),
            shape = RoundedCornerShape(FathomRadius.card),
        ) {
            LazyColumn(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(vertical = FathomSpace.xxs),
            ) {
                items(devices, key = { it.id }) { device ->
                    val selected = device.id == active
                    val online = DeviceDock.isOnline(context, device)
                    val label = GuardChannel.displayName(context, device)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(DeviceRowHeight)
                            .padding(horizontal = FathomSpace.xxs)
                            .clip(RoundedCornerShape(FathomRadius.row))
                            .background(if (selected && online) FathomColors.AccentSoft else Color.Transparent)
                            .clickable(enabled = online) { onPick(device) }
                            .padding(horizontal = FathomSpace.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(DeviceDotSize)
                                .clip(CircleShape)
                                .background(if (online) FathomColors.Green else FathomColors.MutedDim),
                        )
                        Spacer(Modifier.width(FathomSpace.xs))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                !online -> FathomColors.MutedDim
                                selected -> FathomColors.AccentHi
                                else -> FathomColors.White
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
