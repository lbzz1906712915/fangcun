package com.lbzz.guard.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

/**
 * 列表项卡：一项一张卡，标题与副标题左对齐、动作贴右端。
 *
 * 这是列表页的统一形态（2026-11-22 用户定）：服务、排班、环境、模型、余额、进程、隧道
 * 这些页面的每一项都走它，不再「一张大卡里塞多行 + 发丝线」，也不再让页面自己拼
 * `clip + background(Card) + padding`。
 *
 * 卡面本身交给 [FathomCard]：透明主题下、或画在玻璃面板里（[LocalFathomGlassPanel]：
 * 底部抽屉、侧栏）时，整张卡就是一块真玻璃，雾跟主题走（浅色白雾、深色黑雾），
 * 页面不用管材质。
 *
 * @param title 主标题：服务名、任务名、运行时名、模型组名，一行、超出省略。
 * @param subtitle 副标题：端口、时刻、版本、端口说明这类一句补充说明，一行、超出省略。
 * @param subtitleColor 副标题颜色：默认次要灰；这一行要表达状态（可更新/已是最新）时传状态色。
 * @param description 第三行说明：这项是干什么用的，完整展示、不截断；不需要就不传。
 * @param descriptionContent 第三行的自定义内容：说明要拆成多行小点这类排布时传它，优先于 [description]。
 * @param leading 标题左边的一小块：状态竖条、图标。不要在这里放按钮。
 * @param titleTrailing 标题右边紧挨着的一小块：运行状态胶囊、类型标签。
 *   状态属于这个条目本身时就放这里，别甩到最右端跟开关混在一排。
 * @param trailing 右端动作：胶囊、开关、图标钮、小按钮。多个动作自己用 Row 排。
 * @param onClick 非空时整卡可点（进详情、选中）；右端动作自己的点击不会误触到这里。
 */
@Composable
fun FathomListCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleColor: Color = FathomColors.Muted,
    description: String? = null,
    descriptionContent: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    titleTrailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    FathomCard(modifier = modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(FathomSpace.md))
            }
            // 标题与副标题同时给左对齐的起点：左列永远从同一条竖线开始，右边动作才不会把字顶歪
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FathomColors.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // 标题自己先吃宽度，胶囊放不下时先收标题
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (titleTrailing != null) {
                        Spacer(Modifier.width(FathomSpace.sm))
                        titleTrailing()
                    }
                }
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = subtitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = FathomSpace.xxs),
                    )
                }
                if (descriptionContent != null) {
                    descriptionContent()
                } else if (description != null) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.labelSmall,
                        color = FathomColors.MutedDim,
                        modifier = Modifier.padding(top = FathomSpace.xxs),
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(FathomSpace.md))
                Row(verticalAlignment = Alignment.CenterVertically) { trailing() }
            }
        }
    }
}
