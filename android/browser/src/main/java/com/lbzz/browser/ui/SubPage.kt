package com.lbzz.browser.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomPullRefresh
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomText

/**
 * 子页面骨架（迁移期唯一入口）：页头（可选返回）+ 标题，下面一整块内容区。
 *
 * 旧外壳的 withUnifiedBackBar 只给自带 `page_back` 的 View 页用；Compose 页自己画页头，
 * 由 openPage 的 bare 参数跳过注入，返回动作直接回调到这里（默认接旧壳的 popOverlay）。
 * 浏览器首页不挂返回：那里点一下就是退出 App，留着只会和「回首页」的图标混在一起。
 *
 * 尺寸照抄旧页头：左右 20dp、上 4dp、下 2dp，返回块 28dp、标题 15sp 粗体、间隔 8dp。
 *
 * 下拉刷新走 [refreshing] / [onRefresh]：这一层包住整页（含页头），
 * 指示器从页面最上方滑出，不会像只包列表那样从内容容器顶部冒出来。
 */
@Composable
fun GuardSubPage(
    title: String,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** 是否自己让开状态栏：在 Compose 外壳里为 true；嵌在旧外壳内容区时为 false（那层已经让过了）。 */
    insetTop: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    subHeader: (@Composable () -> Unit)? = null,
    /** 下拉刷新：true 时指示器常驻在页面顶部，直到数据回来。 */
    refreshing: Boolean = false,
    /** 传了就启用下拉刷新；不传的页面（如纯表单）不挂手势。 */
    onRefresh: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shell = modifier
        .fillMaxSize()
        .background(FathomColors.Bg)
        .let { if (insetTop) it.statusBarsPadding() else it }
    if (onRefresh == null) {
        Column(shell) {
            SubPageBody(title, onBack, actions, subHeader, content)
        }
    } else {
        FathomPullRefresh(refreshing = refreshing, onRefresh = onRefresh, modifier = shell) {
            Column(Modifier.fillMaxSize()) {
                SubPageBody(title, onBack, actions, subHeader, content)
            }
        }
    }
}

/** 页头 + 副横条 + 内容区，与是否挂下拉刷新无关。 */
@Composable
private fun ColumnScope.SubPageBody(
    title: String,
    onBack: (() -> Unit)?,
    actions: (@Composable RowScope.() -> Unit)?,
    subHeader: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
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
        if (onBack != null) {
            BackChip(onBack)
            Spacer(Modifier.width(FathomSpace.md))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = FathomText.page.sp,
            ),
            color = FathomColors.White,
            modifier = Modifier.weight(1f),
        )
        if (actions != null) Row(verticalAlignment = Alignment.CenterVertically) { actions() }
    }
    subHeader?.invoke()
    Column(Modifier.fillMaxWidth().weight(1f), content = content)
}

@Composable
private fun BackChip(onBack: () -> Unit) {
    Box(
        Modifier
            // 字号可调：给最小尺寸，字号放大时 chip 跟着长，别把「‹」裁掉
            .defaultMinSize(minWidth = 28.dp, minHeight = 28.dp)
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.Panel)
            .clickable(role = Role.Button) { onBack() }
            .semantics { contentDescription = "返回" },
        contentAlignment = Alignment.Center,
    ) {
        // 不引矢量图依赖：一个角标箭头，观感与旧 chip_back 一致
        Text(
            text = "‹",
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = FathomColors.FgSoft,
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
