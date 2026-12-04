package com.lbzz.componentlibrary

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.lbzz.componentlibrary.docs.DevTopBar
import com.lbzz.componentlibrary.docs.DocsPageColumn
import com.lbzz.guard.components.FathomCatalog

/**
 * 组件库页面的栈，只有两级：清单页 → 组件页。
 *
 * 选中哪个组件只存组件名（可存盘），回来时按名字在登记表里查，
 * 不把整个 [com.lbzz.guard.components.FathomComponentEntry] 塞进状态。
 *
 * 清单页的返回键回首页（侧边栏去掉后，板块之间只靠首页卡片与返回键走）；
 * 组件页的返回键回清单页。
 */
@Composable
fun ComponentLibraryApp(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pickedName by rememberSaveable { mutableStateOf<String?>(null) }
    val picked = pickedName?.let { name -> FathomCatalog.entries.firstOrNull { it.name == name } }

    BackHandler(enabled = picked != null) { pickedName = null }

    // 横向栏交给每一层自己：[ComponentDetailScreen] 自带一条，清单页在这里包一条。
    // 外面不许再套一条——两层 pageEdge 叠起来就是两侧各 40dp，正文被往里挤一截
    // （2026-11-22 用户报「两侧距离不对」）。
    Column(modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = picked,
            transitionSpec = {
                if (targetState != null) {
                    // 进组件页：从右侧滑进来一点，配淡入，不做整屏位移
                    (slideInHorizontally { it / 8 } + fadeIn()) togetherWith fadeOut()
                } else {
                    fadeIn() togetherWith (slideOutHorizontally { it / 8 } + fadeOut())
                }
            },
            label = "component-page",
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { entry ->
            if (entry == null) {
                DocsPageColumn(Modifier.fillMaxSize()) {
                    DevTopBar(title = "组件库", onBack = onBack)
                    ComponentListScreen(onPick = { pickedName = it })
                }
            } else {
                ComponentDetailScreen(entry = entry, onBack = { pickedName = null })
            }
        }
    }
}
