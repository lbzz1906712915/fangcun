package com.lbzz.servicemanager.ui.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomInput
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.servicemanager.R
import com.lbzz.servicemanager.ui.data.ChatQuestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 需要用户动手的两张卡：权限确认（permission）与提问（question）。
 *
 * 2026-11-26 审计从 ChatScreen.kt 拆出。
 */
// ---- 权限确认卡 ----
// 守护契约的 permission 事件只带 requestId/state，不带被放行的动作详情；
// 卡片只用能确认的事实，不编造要执行的命令。终态由 permission.replied 撤卡。
@Composable
internal fun PermissionCard(permission: ChatPermission, onError: (String) -> Unit) {
    var submitting by remember(permission.requestId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit(response: String) {
        if (submitting) return
        submitting = true
        scope.launch {
            runCatching {
                ChatExtras.permissionReply(permission.sessionId, permission.requestId, response)
            }.onFailure { error ->
                // 应答失败把卡片放回来重试，终态仍以事件流为准
                onError("提交失败：${error.message ?: "守护没回应"}")
                submitting = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.xs)
            .background(FathomColors.Card, RoundedCornerShape(FathomRadius.card))
            .padding(FathomSpace.lg),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
    ) {
        Text(
            "需要你的确认",
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
        )
        Text(
            "引擎在等人工放行，允许后继续执行",
            style = MaterialTheme.typography.bodySmall,
            color = FathomColors.Muted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            FathomButton(
                "允许一次",
                tone = FathomButtonTone.Secondary,
                enabled = !submitting,
                onClick = { submit("once") },
            )
            FathomButton(
                "总是允许",
                tone = FathomButtonTone.Ghost,
                enabled = !submitting,
                onClick = { submit("always") },
            )
            FathomButton(
                "拒绝",
                tone = FathomButtonTone.Danger,
                enabled = !submitting,
                onClick = { submit("reject") },
            )
        }
    }
}

// ---- 提问卡 ----

/**
 * 提问卡：守护一次可能带好几题（引擎的 AskUserQuestion 一个请求最多四题）。
 *
 * 一题一屏按顺序过：点选项就算答完、往后走；多选要再点「确定」。
 * 题号左侧有前进/后退：答过的题可以翻回去看已选项或改答案，改完再往后走，
 * 组内全答完才提交（2026-12-18 用户定，避免点错就只能跳过）。
 * 自定义回答只有输入内容后才出现「回答」按钮（2026-11-16 用户定）。
 * 「跳过」只跳这一题，整组全空才改走拒绝，跟旧版「跳过」语义一致。
 *
 * 旧版每张卡各自提交、只带自己那一题的答案，守护按题序取，后面的题就成了空答案，
 * 看起来像"点了第一题就跳过后面的"——这是真 bug，现在攒齐全组再交，题序不会错位。
 */
@Composable
internal fun QuestionCard(
    requestId: String,
    questions: List<ChatQuestion>,
    onSubmit: suspend (List<List<String>>) -> Unit,
    onReject: suspend () -> Unit,
    onError: (String) -> Unit,
) {
    var index by remember(requestId) { mutableStateOf(0) }
    var answers by remember(requestId) {
        mutableStateOf(List(questions.size) { emptyList<String>() })
    }
    var submitted by remember(requestId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // 每题的勾选与自定义输入分开记：翻回上一题时按原样还原，没提交的草稿也不丢
    val selections = remember(requestId) { mutableStateMapOf<Int, Set<String>>() }
    val customs = remember(requestId, questions.size) { List(questions.size) { TextFieldState() } }
    val customState = customs.getOrNull(index) ?: remember(requestId) { TextFieldState() }
    val selected = selections[index] ?: emptySet()
    val custom = customState.text.toString()
    val question = questions.getOrNull(index)

    /** 翻到某一题：第一次进入时用已存答案还原勾选与自定义输入，之后保留正在编辑的草稿。 */
    fun goTo(target: Int) {
        if (target !in questions.indices) return
        index = target
        if (target in selections) return
        val saved = answers.getOrElse(target) { emptyList() }
        selections[target] = saved.filter { it in questions[target].options }.toSet()
        customs[target].setTextAndPlaceCursorAtEnd(
            saved.firstOrNull { it !in questions[target].options }.orEmpty(),
        )
    }

    /** 交掉当前这题：写进对应位置，再往后走；最后一题答完整组提交。 */
    fun commit(answer: List<String>) {
        val next = answers.toMutableList()
        while (next.size < questions.size) next.add(emptyList())
        next[index] = answer
        answers = next
        selections[index] = answer.filter { it in questions[index].options }.toSet()
        customs[index].setTextAndPlaceCursorAtEnd(
            answer.firstOrNull { it !in questions[index].options }.orEmpty(),
        )
        if (index + 1 < questions.size) {
            goTo(index + 1)
        } else {
            submitted = true
            val reject = next.all { it.isEmpty() }
            // 交卷失败（守护没连上、提问已过期等）把卡片放回来重试，别一直卡在「已作答，等回复…」。
            // 回答成功后守护会先广播 question 终态，卡片随即退场并取消本协程——那是正常收尾，不当失败。
            scope.launch {
                try {
                    if (reject) onReject() else onSubmit(next)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    submitted = false
                    val prefix = if (reject) "跳过失败：" else "回答失败："
                    onError(prefix + (error.message ?: "守护没回应"))
                }
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FathomSpace.pageEdge, vertical = FathomSpace.xs)
            .background(FathomColors.Card, RoundedCornerShape(FathomRadius.card))
            .padding(FathomSpace.lg),
        verticalArrangement = Arrangement.spacedBy(FathomSpace.sm),
    ) {
        if (submitted) {
            Text(
                "已作答，等回复…",
                style = MaterialTheme.typography.bodySmall,
                color = FathomColors.Muted,
            )
            return@Column
        }
        if (question == null) return@Column
        if (questions.size > 1) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FathomSpace.xs),
            ) {
                FathomIconButton(
                    icon = painterResource(R.drawable.ic_back),
                    contentDescription = "上一题",
                    onClick = { goTo(index - 1) },
                    enabled = index > 0,
                    size = FathomButtonSize.Small,
                    shape = FathomButtonShape.Circle,
                    glass = false,
                )
                FathomIconButton(
                    icon = painterResource(R.drawable.ic_arrow_right),
                    contentDescription = "下一题",
                    onClick = { goTo(index + 1) },
                    enabled = index + 1 < questions.size,
                    size = FathomButtonSize.Small,
                    shape = FathomButtonShape.Circle,
                    glass = false,
                )
                Text(
                    "第 ${index + 1} / ${questions.size} 题",
                    style = MaterialTheme.typography.labelSmall,
                    color = FathomColors.MutedDim,
                )
            }
        }
        // 引擎的 header（小标题）和正文分两行显示：只留标题会让人不知道在答什么
        if (question.header.isNotBlank() && question.header != question.text) {
            Text(
                question.header,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Muted,
            )
        }
        Text(
            question.text,
            style = MaterialTheme.typography.bodyMedium,
            color = FathomColors.White,
        )
        question.options.forEach { option ->
            val checked = option in selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FathomRadius.row))
                    .background(if (checked) FathomColors.AccentSoft else FathomColors.Panel)
                    .clickable {
                        if (question.multiple) {
                            selections[index] =
                                if (checked) selected - option else selected + option
                        } else {
                            // 单选：点了就算答完，直接往后走
                            selections[index] = setOf(option)
                            commit(listOf(option))
                        }
                    }
                    .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            ) {
                // 多选给个方框勾：只有底色变化看不出"能勾好几项"
                if (question.multiple) {
                    Box(
                        Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (checked) FathomColors.Accent else FathomColors.PanelDark),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (checked) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                tint = FathomColors.White,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
                Text(
                    option,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (checked) FathomColors.Accent else FathomColors.FgSoft,
                )
            }
        }
        if (question.multiple) {
            Text(
                if (selected.isEmpty()) "可多选，选好后点「确定」"
                else "已选 ${selected.size} 项，点「确定」提交",
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.MutedDim,
            )
        }
        FathomInput(
            state = customState,
            placeholder = "自定义回答…",
            maxLines = 4,
            fade = false,
            glass = false,
            fill = FathomColors.PanelDark,
            verticalPadding = FathomSpace.md,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm)) {
            // 多选：勾选项与自定义补充一起交（自定义只是追加一条，不顶掉已选项）
            if (question.multiple && (selected.isNotEmpty() || custom.isNotBlank())) {
                FathomButton(
                    "确定",
                    tone = FathomButtonTone.Secondary,
                    onClick = {
                        // 按选项原顺序交，不按点击先后：引擎按题序取值
                        val picked = question.options.filter { it in selected }
                        val extra = custom.trim()
                        commit(if (extra.isEmpty()) picked else picked + extra)
                    },
                )
            }
            // 单选：回答钮只在写了自定义回答时出现；点选项本身就走，不用再按
            if (!question.multiple && custom.isNotBlank()) {
                FathomButton(
                    "回答",
                    tone = FathomButtonTone.Secondary,
                    onClick = { commit(listOf(custom.trim())) },
                )
            }
            FathomButton("跳过", tone = FathomButtonTone.Ghost, onClick = { commit(emptyList()) })
        }
    }
}
