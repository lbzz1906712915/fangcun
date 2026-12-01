package com.lbzz.servicemanager.ui.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomBar
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomCard
import com.lbzz.guard.components.FathomCardGroup
import com.lbzz.guard.components.FathomChip
import com.lbzz.guard.components.FathomChipTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomListCard
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.SectionLabel
import com.lbzz.servicemanager.ui.feature.chat.AsrModels
import com.lbzz.servicemanager.ui.feature.chat.VoiceInput

/**
 * 「离线语音」设置卡（2026-12-01 用户定）：模型不进 APK，按需下载。
 *
 * 每项一行：左边名称与说明，右边一个动作——
 * 已下载显示「已下载」标识（点它是删除），没下载显示体积（点了就开始下），
 * 下载中显示百分比与细进度条。清单从守护 `/dl/asr/models.json` 取。
 *
 * 两个模型分工不同，必须写清楚：流式那个是「边说边出字」，整句那个是「松手校准 + 标点」。
 */
@Composable
internal fun VoiceModelCard() {
    val context = LocalContext.current

    // 进页面拉一次清单：装没装按本机标记判断，清单只决定「能下什么、多大」
    LaunchedEffect(Unit) { AsrModels.refresh(context) }

    Column(Modifier.fillMaxWidth()) {
        SectionLabel("离线语音")
        val items = AsrModels.items
        if (items.isNullOrEmpty()) {
            FathomCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(FathomSpace.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        AsrModels.error ?: "正在读取模型清单…",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.Muted,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(FathomSpace.md))
                    FathomButton(
                        text = "重试",
                        onClick = { AsrModels.refresh(context) },
                        tone = FathomButtonTone.Secondary,
                        size = FathomButtonSize.Small,
                    )
                }
            }
        } else {
            FathomCardGroup {
                // 读一次递增值让整组跟着重画：装完/删掉时标识要立刻换
                key(AsrModels.generation) {
                    items.forEach { item ->
                        ModelRow(
                            name = item.name,
                            description = item.description,
                            installed = AsrModels.installed(context, item.id),
                            progress = AsrModels.progress[item.id],
                            sizeText = mb(item.totalSize),
                            required = item.id == VoiceInput.STREAM_ID,
                            onInstall = {
                                AsrModels.clearError()
                                AsrModels.install(context, item)
                            },
                            onRemove = {
                                AsrModels.remove(context, item.id)
                                VoiceInput.releaseRecognizers()
                            },
                        )
                    }
                }
            }
        }
        val error = AsrModels.error
        if (!error.isNullOrBlank()) {
            Text(
                error,
                style = MaterialTheme.typography.labelSmall,
                color = FathomColors.Red,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
        }
    }
}

@Composable
private fun ModelRow(
    name: String,
    description: String,
    installed: Boolean,
    progress: Float?,
    sizeText: String,
    required: Boolean,
    onInstall: () -> Unit,
    onRemove: () -> Unit,
) {
    FathomListCard(
        title = name,
        description = description,
        trailing = {
            when {
                progress != null -> Column(horizontalAlignment = Alignment.End) {
                    Text(
                        "${(progress * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = FathomColors.AccentHi,
                    )
                    Spacer(Modifier.height(FathomSpace.xxs))
                    FathomBar(progress = progress, modifier = Modifier.width(72.dp))
                }
                installed -> FathomChip(
                    text = "已下载",
                    tone = FathomChipTone.Green,
                    onClick = onRemove,
                    onClickLabel = "删除这个模型",
                )
                else -> FathomButton(
                    text = if (required) "下载 $sizeText" else sizeText,
                    onClick = onInstall,
                    tone = FathomButtonTone.Secondary,
                    size = FathomButtonSize.Small,
                )
            }
        },
    )
}

/** 167360920 → "160MB"：设置页只报个量级，小数位是噪音。 */
private fun mb(bytes: Long): String = "${bytes / 1024 / 1024}MB"
