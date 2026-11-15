package com.lbzz.guard.components

/**
 * 组件库登记表（机械闸门的数据源）。
 *
 * 规则：`components` 模块里每个公开 `@Composable` 必须在这里登记一条，
 * 构建前的 `tools/check-design-rules.py` 会对着源码扫一遍，漏登记直接构建失败。
 * 页面里想用的东西如果这里没有，先在组件库实现并登记，不许在页面里自己拼 Surface + 圆角。
 *
 * 字段口径：
 * - [name]   函数名，页面 import 时看到的就是它；
 * - [purpose] 一句话用途，写"什么时候该用它"，不写实现；
 * - [params] 关键参数，只列会改变行为的，颜色细节不进这里；
 * - [source] 源文件相对仓库根的路径（文档里的 file:// 链接直接拿它拼）。
 */
data class GuardComponentEntry(
    val name: String,
    val purpose: String,
    val params: String,
    val source: String,
)

object GuardCatalog {
    const val MODULE = "components"
    const val SOURCE_ROOT = "components/src/main/java/com/lbzz/guard/components"

    val entries: List<GuardComponentEntry> = listOf(
        GuardComponentEntry(
            name = "GuardCard",
            purpose = "所有分组的容器：黑底 + 18dp 圆角，无边框；点按自带按压缩放与触觉",
            params = "onClick 可空（为空则纯展示，不可点）",
            source = "$SOURCE_ROOT/GuardComponents.kt",
        ),
        GuardComponentEntry(
            name = "SectionLabel",
            purpose = "卡片上方那行小标题，统一 12sp 灰字，别在页面里手写",
            params = "text",
            source = "$SOURCE_ROOT/GuardComponents.kt",
        ),
        GuardComponentEntry(
            name = "PillButton",
            purpose = "主/次/危险/幽灵四态胶囊按钮，尺寸与反馈统一，禁止再自造按钮",
            params = "tone、enabled、leading 图标",
            source = "$SOURCE_ROOT/GuardComponents.kt",
        ),
        GuardComponentEntry(
            name = "GuardRow",
            purpose = "列表行：身份 + 次要说明 + 右侧状态，明细进详情不进行内",
            params = "subtitle、status、statusColor、onClick",
            source = "$SOURCE_ROOT/GuardComponents.kt",
        ),
        GuardComponentEntry(
            name = "GuardSwitchRow",
            purpose = "带开关的整行设置项，点整行切态，触觉与滑块统一",
            params = "checked、onCheckedChange、subtitle",
            source = "$SOURCE_ROOT/GuardComponents.kt",
        ),
        GuardComponentEntry(
            name = "GuardToggleSwitch",
            purpose = "紧凑开关本体（38×22dp 基准），尺寸随字号档位同比缩放；设置行与服务行统一用它，不用 Material 大号 Switch",
            params = "checked、onCheckedChange（null 则只显示）、enabled",
            source = "$SOURCE_ROOT/GuardComponents.kt",
        ),
        GuardComponentEntry(
            name = "ExpandableCard",
            purpose = "可展开卡片：收起态只留标题行，展开高度走同一组弹簧",
            params = "expanded、onToggle、body",
            source = "$SOURCE_ROOT/GuardComponents.kt",
        ),
        GuardComponentEntry(
            name = "GuardBar",
            purpose = "细进度条（服务占用、额度），固定 6dp 高，不用 Material 大号",
            params = "progress 0f..1f",
            source = "$SOURCE_ROOT/GuardComponents.kt",
        ),
        GuardComponentEntry(
            name = "GuardSlider",
            purpose = "连续滑条：字号这类要随手拖、没有整档边界的数值用它，别再摆一排档位按钮；需要松手才生效就在 onValueChangeFinished 提交",
            params = "value、onValueChange、valueRange、onValueChangeFinished",
            source = "$SOURCE_ROOT/GuardComponents.kt",
        ),
        GuardComponentEntry(
            name = "AnimatedHeightLayout",
            purpose = "View 层竖直容器：内容换块（骨架→真值、某块显隐、折叠栏展开收起）时高度弹簧过渡，不再硬跳；Compose 侧对应 animateContentSize",
            params = "animateContentChange { 换内容 }；animateFold(expanded) 折叠/展开；只用在 wrap_content 高度的位置",
            source = "$SOURCE_ROOT/AnimatedHeightLayout.kt",
        ),
        GuardComponentEntry(
            name = "WorkingOrb",
            purpose = "进行中过程的点阵球；只给正在跑的过程用，完成态不摆图标",
            params = "running",
            source = "$SOURCE_ROOT/WorkingOrb.kt",
        ),
        GuardComponentEntry(
            name = "MessageBubble",
            purpose = "一条对话内容：用户消息实底气泡靠右，AI 正文平铺靠左，都不加边框",
            params = "text、mine",
            source = "$SOURCE_ROOT/ChatComponents.kt",
        ),
        GuardComponentEntry(
            name = "ToolLine",
            purpose = "工具过程一行：动作名 + 一句话目标，进行中摆点阵球，完成/出错只留一个点",
            params = "title、detail、state(running|done|error)",
            source = "$SOURCE_ROOT/ChatComponents.kt",
        ),
        GuardComponentEntry(
            name = "Composer",
            purpose = "聊天输入栏：胶囊输入 + 一个主按钮，忙碌时同一位置变「打断」",
            params = "text、onText、busy、onSend、onStop、placeholder",
            source = "$SOURCE_ROOT/ChatComponents.kt",
        ),
        GuardComponentEntry(
            name = "EmptyHint",
            purpose = "居中提示行：空态说明、中断标记，别在页面里手写灰色小字",
            params = "text",
            source = "$SOURCE_ROOT/ChatComponents.kt",
        ),
        GuardComponentEntry(
            name = "LoadingHint",
            purpose = "行内加载：提示跟着被加载的那一行/那一段走，不抢整块版面",
            params = "text（默认「正在读取…」）",
            source = "$SOURCE_ROOT/LoadingComponents.kt",
        ),
        GuardComponentEntry(
            name = "LoadingBlock",
            purpose = "整块加载：内容区还没有东西可显示时占住版面，居中一转圈加一行说明",
            params = "text（默认「正在读取…」）",
            source = "$SOURCE_ROOT/LoadingComponents.kt",
        ),
        GuardComponentEntry(
            name = "GuardPullRefresh",
            purpose = "下拉刷新唯一入口：包住整页（含页头），指示器从页面最上方滑出，不从列表容器里出",
            params = "refreshing、onRefresh、modifier",
            source = "$SOURCE_ROOT/RefreshComponents.kt",
        ),
        GuardComponentEntry(
            name = "GuardNoticeHost",
            purpose = "底部提示条：操作结果弹一句、2.6 秒自己退场，替代原生 Toast（页面不各写定时器）",
            params = "state（来自 rememberGuardNotice）、modifier",
            source = "$SOURCE_ROOT/NoticeComponents.kt",
        ),
        GuardComponentEntry(
            name = "rememberGuardNotice",
            purpose = "提示条状态入口：state.show(文字) 弹一句，同一条再弹也会重新计时",
            params = "无（返回 GuardNoticeState）",
            source = "$SOURCE_ROOT/NoticeComponents.kt",
        ),
        GuardComponentEntry(
            name = "GuardNoticeBar",
            purpose = "只读提示条：不带动画与定时，调用方自己决定显示与否",
            params = "text、modifier",
            source = "$SOURCE_ROOT/NoticeComponents.kt",
        ),
        GuardComponentEntry(
            name = "MarkdownView",
            purpose = "Markdown 正文唯一渲染入口：标题/段落/列表/引用/代码块/表格 + 行内粗体、代码、链接；文档页、组件库、聊天回答共用，别在页面里另写解析",
            params = "markdown、onHeadingOffset（回报标题纵向位置，点导航滚动归宿主页）",
            source = "$SOURCE_ROOT/MarkdownView.kt",
        ),
        GuardComponentEntry(
            name = "DocArticle",
            purpose = "文档正文容器：静态 md 正文 + 可选标题行 + 可选文末数据块（键值/表格/代码）。文档站所有大类共用，正文改文件即生效，会变的数据走数据块",
            params = "markdown、header（标题行插槽）、blocks（DocBlock.Keys/Table/Code）",
            source = "$SOURCE_ROOT/DocArticle.kt",
        ),
        GuardComponentEntry(
            name = "AnimatedNumber",
            purpose = "数字过渡：只滚数字本身，前后缀文字（「已使用」「个工具」「¥」）原地不动；" +
                "变大向下滚、变小向上滚，不硬切。整串一起滚等于整行在跳",
            params = "value、prefix、suffix、style、color、maxLines、textAlign",
            source = "$SOURCE_ROOT/NumberComponents.kt",
        ),
    )

    fun entry(name: String): GuardComponentEntry? = entries.firstOrNull { it.name == name }
}
