package com.lbzz.guard.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 侧边栏从哪一侧滑出。 */
enum class FathomDrawerSide { Start, End }

/**
 * 抽屉宽度（唯一口径）：手机按屏宽取固定比例、跟着屏宽走，平板一律固定宽度。
 * 平板屏再宽抽屉也不跟着变宽，否则半屏都是抽屉、正文没地方站。
 */
object FathomDrawerWidth {
    /** 平板档的固定宽度。 */
    val tablet = 320.dp

    /** 手机档占屏宽的比例。 */
    const val phoneRatio = 0.34f

    /** 宽一档：平板固定宽度与手机比例（会话抽屉这类长标题清单用）。 */
    val tabletWide = 344.dp
    const val phoneWideRatio = 0.45f

    /**
     * 面板宽度。[wide] 为真时整档加宽（手机 45%、平板 344dp），
     * 给会话标题这种一行放不下的清单用；两档都按同一套断点算，页面不要自己写比例。
     */
    fun of(screenWidth: Dp, wide: Boolean = false): Dp =
        if (screenWidth >= FathomBreakpoint.tablet) {
            if (wide) tabletWide else tablet
        } else {
            screenWidth * if (wide) phoneWideRatio else phoneRatio
        }
}

/** 侧边栏底部那一行靠哪边摆。 */
enum class FathomDrawerFooterAlign { Start, Center }

/**
 * 侧边栏（抽屉）：左/右同一个实现，自带遮罩、滑入滑出与底部脚栏。
 *
 * 宽度由宿主给（不同页面要的宽度不一样），底部脚栏按 [footerAlign] 靠左或居中；
 * 靠边那一侧多让出一档内边距——手机屏幕是曲面屏，图标贴着圆角边会点不到、也难看。
 *
 * [onFooterClick] 非空时整条脚栏（含上下内边距）都是这一个动作的点击区，
 * 不要求用户点中间那个小图标。
 */
@Composable
fun FathomDrawer(
    visible: Boolean,
    onDismiss: () -> Unit,
    side: FathomDrawerSide,
    width: Dp,
    modifier: Modifier = Modifier,
    footerAlign: FathomDrawerFooterAlign = FathomDrawerFooterAlign.Start,
    content: @Composable () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    onFooterClick: (() -> Unit)? = null,
) {
    val fromStart = side == FathomDrawerSide.Start
    val scrimSource = remember { MutableInteractionSource() }

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(interactionSource = scrimSource, indication = null, onClick = onDismiss),
            )
        }
        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(tween(220)) { if (fromStart) -it else it },
            exit = slideOutHorizontally(tween(180)) { if (fromStart) -it else it },
        ) {
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Column(
                    Modifier
                        .width(width)
                        .fillMaxHeight()
                        .background(FathomColors.Panel)
                        // 抽屉顶到屏幕两端：内容让开状态栏与手势条，底色仍然铺满
                        .statusBarsPadding()
                        .navigationBarsPadding(),
                ) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                    if (footer != null) {
                        DrawerFooter(
                            side = side,
                            align = footerAlign,
                            onClick = onFooterClick,
                            footer = footer,
                        )
                    }
                }
            }
        }
    }
}

/** 底部脚栏：压暗一层 + 内缩细线，靠边那侧多留一档，避开曲面屏边缘。 */
@Composable
private fun DrawerFooter(
    side: FathomDrawerSide,
    align: FathomDrawerFooterAlign,
    onClick: (() -> Unit)?,
    footer: @Composable () -> Unit,
) {
    // 脚栏内容贴到屏幕边那一侧（左边栏 + 靠左排）多让一档，避开曲面屏边缘；
    // 居中或右边栏时内容本来就不贴边，不用加
    val hugEdge = side == FathomDrawerSide.Start && align == FathomDrawerFooterAlign.Start
    val inset = if (hugEdge) FathomSpace.md + FathomSpace.md else FathomSpace.md
    val interaction = remember { MutableInteractionSource() }
    val view = LocalView.current

    Column(
        Modifier
            .fillMaxWidth()
            .background(FathomColors.PanelDark)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = ripple(color = FathomColors.Accent),
                        role = Role.Button,
                    ) {
                        Haptics.tap(view)
                        onClick()
                    }
                } else Modifier,
            ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.md)
                .height(1.dp)
                .background(FathomColors.BorderSoft),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = if (side == FathomDrawerSide.Start) inset else FathomSpace.md,
                    end = if (side == FathomDrawerSide.End) inset else FathomSpace.md,
                    top = FathomSpace.md,
                    bottom = FathomSpace.md,
                ),
            horizontalArrangement = if (align == FathomDrawerFooterAlign.Center) {
                Arrangement.Center
            } else {
                Arrangement.Start
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            footer()
        }
    }
}

/** 抽屉里的一行：选中态用强调底色，长标题省略（左右两侧边栏共用）。 */
@Composable
fun FathomDrawerItem(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium.copy(
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        ),
        color = if (selected) FathomColors.AccentHi else FathomColors.FgSoft,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (selected) FathomColors.AccentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = FathomSpace.md, vertical = FathomSpace.sm + FathomSpace.xxs),
    )
}
