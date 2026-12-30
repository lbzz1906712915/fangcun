package com.lbzz.guard.plugin

import androidx.compose.runtime.Composable

/** 可热更功能模块的统一入口；底座反射加载实现类后调用 Content 渲染页面。 */
interface FangcunModule {
    @Composable
    fun Content(host: ModuleHost, onBack: () -> Unit)
}
