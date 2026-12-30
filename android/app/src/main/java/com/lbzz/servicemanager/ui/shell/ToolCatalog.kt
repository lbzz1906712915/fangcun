package com.lbzz.servicemanager.ui.shell

/**
 * 工具页槽位唯一目录：槽位 id 是路由 id，moduleId 是 `/api/v1/modules` 里的能力 id。
 * 工具页网格、侧栏入口计数与子页面路由都从这份目录派生，新增/下线工具只改这里。
 */
data class ToolSlot(
    val id: String,
    val moduleId: String,
    val base: Boolean = false,
)

val ToolSlots = listOf(
    ToolSlot("rules", "rules"),
    ToolSlot("skills", "skills"),
    ToolSlot("schedule", "schedule"),
    ToolSlot("memory", "memory"),
    ToolSlot("manju", "manju"),
    ToolSlot("env", "env"),
    ToolSlot("modules", "modules"),
    ToolSlot("files", "files", base = true),
    ToolSlot("services", "overview"),
    ToolSlot("mac", "mac"),
    ToolSlot("apidocs", "apidocs"),
)

/** 走热更模块宿主的路由：工具槽位里非内置的项，另加只由文件页/外部参数进入的建模预览。 */
val PluginRouteIds: Set<String> =
    ToolSlots.asSequence().filterNot { it.base }.map { it.id }.toSet() + "modeling"
