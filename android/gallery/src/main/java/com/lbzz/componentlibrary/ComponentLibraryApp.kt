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
import com.lbzz.guard.components.FathomCatalog

/**
 * 组件库 App 的页面栈，只有两级：清单页 → 组件页。
 *
 * 选中哪个组件只存组件名（可存盘），回来时按名字在登记表里查，
 * 不把整个 [com.lbzz.guard.components.FathomComponentEntry] 塞进状态。
 *
 * 顶部开关跟着页面走：清单页是 [DevTopBar]（侧边栏开关 + 标题），
 * 组件页在返回 chip 右侧给一个同样的开关，两级都能打开侧边栏。
 */
@Composable
fun ComponentLibraryApp(
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pickedName by rememberSaveable { mutableStateOf<String?>(null) }
    val picked = pickedName?.let { name -> FathomCatalog.entries.firstOrNull { it.name == name } }

    BackHandler(enabled = picked != null) { pickedName = null }

    Column(modifier.fillMaxSize()) {
        if (picked == null) {
            DevTopBar(title = "组件库", onMenu = onMenu)
        }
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
                ComponentListScreen(onPick = { pickedName = it })
            } else {
                ComponentDetailScreen(entry = entry, onBack = { pickedName = null }, onMenu = onMenu)
            }
        }
    }
}
