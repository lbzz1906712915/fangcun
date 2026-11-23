package com.lbzz.servicemanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomIconButtonSlot
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomText

/**
 * 子页面是不是装在底部抽屉里（由 [com.lbzz.servicemanager.ui.shell.GuardNavHost] 提供）。
 *
 * 抽屉里的子页面不铺页面底色、也不让状态栏：抽屉只占屏高 70%、不到屏幕顶，
 * 面板本身是玻璃，底色由抽屉给；让一次状态栏反而在面板里空出一条。
 */
val LocalGuardSubPageInDrawer = staticCompositionLocalOf { false }

/**
 * 子页面骨架（迁移期唯一入口）：整页形态是页头返回 + 标题，下面一整块内容区；
 * 装在底部抽屉里时（[LocalGuardSubPageInDrawer]）不画页头——没有标题、也没有返回。
 *
 * 旧外壳的 withUnifiedBackBar 只给自带 `page_back` 的 View 页用；Compose 页自己画页头，
 * 由 openPage 的 bare 参数跳过注入，返回动作直接回调到这里（默认接旧壳的 popOverlay）。
 *
 * 整页形态尺寸照抄旧页头：左右 20dp、上 4dp、下 2dp，返回块 28dp、标题 15sp 粗体、间隔 8dp。
 *
 * 下拉刷新走 [refreshing] / [onRefresh]：这一层包住整页（含页头），
 * 指示器从页面最上方滑出，不会像只包列表那样从内容容器顶部冒出来。
 */
@Composable
fun GuardSubPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** 是否自己让开状态栏：在 Compose 外壳里为 true；嵌在旧外壳内容区时为 false（那层已经让过了）。 */
    insetTop: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    subHeader: (@Composable () -> Unit)? = null,
    /** 页头标题位换成这个（文件页要摆「19项 隐6项」而不是标题）：给了就不画 [title] 文本。 */
    titleContent: (@Composable () -> Unit)? = null,
    /** 下拉刷新：true 时指示器常驻在页面顶部，直到数据回来。 */
    refreshing: Boolean = false,
    /** 传了就启用下拉刷新；不传的页面（如纯表单）不挂手势。 */
    onRefresh: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val inDrawer = LocalGuardSubPageInDrawer.current
    val shell = modifier
        .fillMaxSize()
        .then(if (inDrawer) Modifier else Modifier.background(FathomColors.Bg))
        .let { if (insetTop && !inDrawer) it.statusBarsPadding() else it }
    if (onRefresh == null) {
        Column(shell) {
            SubPageBody(title, onBack, actions, subHeader, titleContent, inDrawer, content)
        }
    } else {
        FathomPullRefresh(refreshing = refreshing, onRefresh = onRefresh, modifier = shell) {
            Column(Modifier.fillMaxSize()) {
                SubPageBody(title, onBack, actions, subHeader, titleContent, inDrawer, content)
            }
        }
    }
}

/** 页头 + 副横条 + 内容区，与是否挂下拉刷新无关。 */
@Composable
private fun ColumnScope.SubPageBody(
    title: String,
    onBack: () -> Unit,
    actions: (@Composable RowScope.() -> Unit)?,
    subHeader: (@Composable () -> Unit)?,
    titleContent: (@Composable () -> Unit)?,
    inDrawer: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 抽屉里不摆标题条：没有标题、也没有左上角返回（2026-11-22 用户定）。
    // 页面还需要的动作（如环境页的「检查全部」）留一条右对齐的窄行，不跟标题挤在一起。
    if (!inDrawer) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = FathomSpace.pageEdge,
                    top = FathomSpace.xs,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.xxs,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackChip(onBack)
            Spacer(Modifier.width(FathomSpace.md))
            if (titleContent != null) {
                // 标题位让给调用方（文件页摆项数/隐藏数），自己管样式，仍贴返回按钮靠左
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { titleContent() }
            } else {
                Text(
                    text = title,
                    // 整页子页仍是旧页头的 15sp 粗体；抽屉里这一条整个不画
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = FathomText.page.sp,
                    ),
                    color = FathomColors.White,
                    modifier = Modifier.weight(1f),
                )
            }
            if (actions != null) Row(verticalAlignment = Alignment.CenterVertically) { actions() }
        }
    } else if (actions != null) {
        // 抽屉没有页头，动作行贴面板顶边会显得抠边：上面留一档，按钮下再留一档接列表
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = FathomSpace.pageEdge,
                    top = FathomSpace.lg,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.xs,
                ),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) { actions() }
    }
    // 抽屉没有页头，内容从面板顶部留一档再开始，不贴着圆角起
    if (inDrawer) Spacer(Modifier.height(FathomSpace.lg))
    subHeader?.invoke()
    Column(Modifier.fillMaxWidth().weight(1f), content = content)
}

@Composable
private fun BackChip(onBack: () -> Unit) {
    // 壳只给最小边长（28dp），字号放大时 chip 跟着长，别把「‹」裁掉
    FathomIconButtonSlot(
        contentDescription = "返回",
        onClick = onBack,
        edge = 28.dp,
        shape = FathomButtonShape.Square,
        tint = FathomColors.FgSoft,
    ) { tint, _ ->
        // 不引矢量图依赖：一个角标箭头，观感与旧 chip_back 一致
        Text(
            text = "‹",
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = tint,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

/** 页头下的横条容器（chips、分段控件等），边距与旧页一致：左右 16dp、底部 6dp。 */
@Composable
fun SubPageStrip(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = FathomSpace.xl, top = FathomSpace.xxs, end = FathomSpace.xl, bottom = FathomSpace.sm),
        horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** 页面骨架里的空态/加载位：占满内容区、居中一行说明，不画假数据。 */
@Composable
fun SubPageHint(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
    }
}
