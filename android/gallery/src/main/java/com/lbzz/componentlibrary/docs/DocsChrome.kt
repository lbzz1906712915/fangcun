package com.lbzz.componentlibrary.docs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lbzz.componentlibrary.R
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import kotlinx.coroutines.delay

/**
 * 页头口径：侧栏换成把手（`FathomDrawerToggle.Handle`）之后，左上角那个菜单按钮不再出现；
 * 手机上把手浮在页头最左，标题要从它右边开始。
 *
 * 由根页面 `DevDocsApp` 统一提供，各页面的 `onMenu` 参数原样留着——按钮出不出现、
 * 左边让不让位只在这里说一次，不在每个页面各写一遍（2026-11-18 用户定）。
 */
internal data class DocsChrome(
    val showMenu: Boolean = true,
    val startInset: Dp = 0.dp,
)

internal val LocalDocsChrome = compositionLocalOf { DocsChrome() }

/**
 * AI资产落地各页共用的页头条：左上角是侧边栏入口（把手形态下不出现），右边放当前页自己的动作。
 * 页面标题只在这里出现一次，正文里不再重复。
 */
@Composable
internal fun DevTopBar(
    title: String,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val chrome = LocalDocsChrome.current
    Row(
        modifier
            .fillMaxWidth()
            .padding(
                start = FathomSpace.sm + chrome.startInset,
                top = FathomSpace.sm,
                end = FathomSpace.pageEdge,
                bottom = FathomSpace.xs,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (chrome.showMenu) {
            FathomIconButton(
                icon = painterResource(R.drawable.ic_menu),
                contentDescription = "打开侧边栏",
                onClick = onMenu,
                size = FathomButtonSize.Small,
                shape = FathomButtonShape.Square,
            )
            Spacer(Modifier.width(FathomSpace.sm))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = FathomColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
    }
}

/**
 * 复制动作：点一下把文字放进剪贴板，并短暂变成蓝色「已复制」。
 * 只用端上一份实现，别处不要再写「复制完没反馈」的裸 Text。
 */
@Composable
internal fun CopyChip(text: String, modifier: Modifier = Modifier, label: String = "复制") {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Text(
        text = if (copied) "已复制" else label,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = if (copied) FathomColors.Accent else FathomColors.Muted,
        modifier = modifier
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(if (copied) FathomColors.AccentSoft else Color.Transparent)
            .clickable {
                copyToClipboard(context, text)
                copied = true
            }
            .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xs),
    )
}

/** 文档里的 `{{base}}` 换成设置页里的当前接口地址（没设置时是自动选中的那一档）。 */
internal fun withBase(markdown: String, base: String): String =
    if (markdown.contains(DocsApi.BASE_TOKEN)) markdown.replace(DocsApi.BASE_TOKEN, base) else markdown

/**
 * 搜索框：面板底色 + 细边，空的时候不显示任何提示语（用户要求），有内容时右侧给一个清除。
 * 全 App 只有首页一个搜索，别处不要再写第二个输入框。
 */
@Composable
internal fun DocsSearchField(
    query: String,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.pill))
            .background(FathomColors.Panel)
            .border(1.dp, FathomColors.Border, RoundedCornerShape(FathomRadius.pill))
            .padding(start = FathomSpace.lg, end = FathomSpace.md, top = FathomSpace.md, bottom = FathomSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = FathomColors.White),
            cursorBrush = SolidColor(FathomColors.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.weight(1f),
        )
        if (query.isNotEmpty()) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(FathomRadius.full))
                    .clickable(role = Role.Button) { onQuery("") }
                    .padding(horizontal = FathomSpace.sm, vertical = FathomSpace.xxs),
            ) {
                Text(
                    text = "✕",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FathomColors.Muted,
                )
            }
        }
    }
}
