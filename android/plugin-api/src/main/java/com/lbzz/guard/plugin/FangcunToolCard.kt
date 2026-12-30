package com.lbzz.guard.plugin

import androidx.compose.runtime.Composable

/** 工具首页卡片的展示内容：标题、说明、读数、告警色和图标名都由模块自己提供。 */
data class ToolCardSpec(
    val title: String,
    val description: String,
    val value: String = "",
    val unit: String = "",
    val warn: Boolean = false,
    val icon: String = "",
)

/** 可选能力：模块在工具首页贡献自己的卡片；框架只负责网格、排序与点开路由。 */
interface FangcunToolCard {
    @Composable
    fun ToolCard(host: ModuleHost): ToolCardSpec
}
