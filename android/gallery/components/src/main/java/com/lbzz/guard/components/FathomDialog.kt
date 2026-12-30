package com.lbzz.guard.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 弹窗面板圆角：与卡片同一档，浮层里不再另立一种圆角。 */
private val DialogShape = RoundedCornerShape(FathomRadius.card)

/** 面板最大宽度：再宽就是一大块板，短句要来回扫。 */
private val DialogMaxWidth = 420.dp

/** 面板投影：浮层里最重的一档，压住后面那层画面。 */
private val DialogShadow = 24.dp

/** 遮罩浓度：弹窗背后那层画面要退后，但不压成黑屏。 */
private const val DialogScrimDark = 0.42f
private const val DialogScrimLight = 0.28f

/**
 * 弹窗（组件库唯一口径）：一块普通面板 + 标题 + 正文 + 右下角动作按钮。
 *
 * 与 Material `AlertDialog` 的分工：那个不归我们用，字号与按钮各自一套。
 * 面板不套玻璃（2026-11-22 用户定）：`Dialog` 是独立窗口，取不到宿主画面，
 * 做出来只是一块半透明的暗纱，字还得靠实色托住；直接给 [FathomColors.Sheet] 实底，
 * 加 1dp 边线与投影就够了，深浅两档都跟主题走。
 *
 * 版式统一：标题 `titleLarge`（路径、接口 key 这类内容传 [titleMono] 走等宽）、
 * 正文 `bodyMedium`、按钮走 [FathomButton]——确认 Primary、破坏性 Danger、
 * 取消 Transparent（面板上只留字）。页面不再各写一份字号与 TextButton 配色。
 * 需要第三个动作（编辑面板里的"删除"）传 [leading]，它单独贴左边，不与取消/确认挤在一起。
 *
 * 只在这一屏要弹的时候组合它（`if (target != null) FathomDialog(...)`），
 * 关掉就是离开组合，宿主不用再管开合状态。
 *
 * @param onDismiss 点遮罩、按系统返回时回调，宿主在这里把数据清空
 * @param title 标题一句话
 * @param titleMono 标题用等宽：路径、压缩包条目、接口 key 这类内容
 * @param message 正文一句话；要给列表或输入框就留空，改传 [content]
 * @param confirm 右下角主按钮；null 就不出
 * @param cancel 主按钮左边的次要按钮（取消）；null 就不出
 * @param content 正文区：滚动列表、输入框、详情块都放这里，高度上限由调用点给
 */
@Composable
fun FathomDialog(
    onDismiss: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    titleMono: Boolean = false,
    message: String? = null,
    confirm: FathomDialogAction? = null,
    cancel: FathomDialogAction? = null,
    /** 第三个动作，贴左边单独放：编辑面板里的「删除」这类与取消/确认不同性质的动作。 */
    leading: FathomDialogAction? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val scrimSource = remember { MutableInteractionSource() }
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, Motion.spatial) }

    Dialog(
        onDismissRequest = onDismiss,
        // 宽度不交给平台的默认档（那会把面板夹成窄条）：自己铺满整屏再居中，遮罩也才有地方画。
        // decorFitsSystemWindows = false 才拿得到无裁切的全屏窗口。
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // 弹窗是独立窗口里的实色面板：不继承宿主玻璃面板的"内部不再叠玻璃"上下文
        CompositionLocalProvider(LocalFathomInsideGlass provides false) {
        Box(Modifier.fillMaxSize()) {
            // 遮罩只铺一层，不压死：面板之外点一下就是关
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        FathomGlass.BlackMist.copy(
                            alpha = if (FathomThemeState.dark) DialogScrimDark else DialogScrimLight,
                        ),
                    )
                    .clickable(
                        interactionSource = scrimSource,
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
            // 面板是后画的兄弟节点：点在面板上的手势到不了下面那层遮罩
            Box(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .imePadding()
                    .padding(horizontal = FathomSpace.xxl),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier
                        .graphicsLayer {
                            alpha = reveal.value
                            val grow = 0.94f + 0.06f * reveal.value
                            scaleX = grow
                            scaleY = grow
                            transformOrigin = TransformOrigin.Center
                        }
                        .shadow(DialogShadow, DialogShape)
                        .clip(DialogShape)
                        .background(FathomColors.Sheet)
                        .border(1.dp, FathomColors.BorderSoft, DialogShape)
                        .widthIn(max = DialogMaxWidth)
                        .fillMaxWidth()
                        .padding(FathomSpace.xxl),
                ) {
                    if (title.isNotBlank()) {
                        Text(
                            text = title,
                            style = if (titleMono) {
                                MaterialTheme.typography.bodyMedium
                                    .copy(fontFamily = FathomFonts.Mono)
                            } else {
                                MaterialTheme.typography.titleLarge
                            },
                            color = FathomColors.White,
                        )
                    }
                    if (message != null) {
                        Spacer(Modifier.height(FathomSpace.sm))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = FathomColors.FgSoft,
                        )
                    }
                    if (content != null) {
                        Spacer(Modifier.height(FathomSpace.lg))
                        content()
                    }
                    if (confirm != null || cancel != null || leading != null) {
                        Spacer(Modifier.height(FathomSpace.xl))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(
                                FathomSpace.md,
                                Alignment.End,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (leading != null) {
                                DialogActionButton(leading)
                                Spacer(Modifier.weight(1f))
                            }
                            if (cancel != null) DialogActionButton(cancel)
                            if (confirm != null) DialogActionButton(confirm)
                        }
                    }
                }
            }
        }
        }
    }
}

/** 弹窗里的一个动作：字 + 观感 + 回调，样式统一由 [FathomButton] 出。 */
data class FathomDialogAction(
    val label: String,
    val tone: FathomButtonTone = FathomButtonTone.Primary,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@Composable
private fun DialogActionButton(action: FathomDialogAction) {
    FathomButton(
        text = action.label,
        onClick = action.onClick,
        tone = action.tone,
        enabled = action.enabled,
    )
}
