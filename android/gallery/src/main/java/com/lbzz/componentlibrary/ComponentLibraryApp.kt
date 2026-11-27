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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.lbzz.componentlibrary.docs.DevTopBar
import com.lbzz.componentlibrary.docs.DocsPageColumn
import com.lbzz.guard.components.FathomCatalog

/**
 * 组件库 App 的页面栈，只有两级：清单页 → 组件页。
 *
 * 选中哪个组件只存组件名（可存盘），回来时按名字在登记表里查，
 * 不把整个 [com.lbzz.guard.components.FathomComponentEntry] 塞进状态。
 *
 * 顶部开关跟着页面走：清单页是 [DevTopBar]（标题 + 侧边栏入口），
 * 组件页在返回 chip 右侧给一个同样的开关。
 *
 * [onDetail] 把「现在是不是在组件页」回报给根页面：组件页是子页面，没有侧边栏把手
 * （2026-11-22 用户定），而它由本页自己持有选中项，根页面看不到。
 */
@Composable
fun ComponentLibraryApp(
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    onDetail: (Boolean) -> Unit = {},
    /** 进页直接打开哪个组件（资产图点组件节点跳过来时用）：按登记表里的英文名查，查不到就留在清单页。 */
    initialPick: String = "",
) {
    var pickedName by rememberSaveable {
        mutableStateOf(initialPick.takeIf { name -> FathomCatalog.entries.any { it.name == name } })
    }
    val picked = pickedName?.let { name -> FathomCatalog.entries.firstOrNull { it.name == name } }

    // 用 SideEffect 而不是 LaunchedEffect：进详情的那一帧就把状态报上去，
    // 根页面同一帧内重组掉把手/侧栏，不会先闪一下把手再消失
    SideEffect { onDetail(picked != null) }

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
                    DevTopBar(title = "组件库", onMenu = onMenu)
                    ComponentListScreen(onPick = { pickedName = it })
                }
            } else {
                ComponentDetailScreen(entry = entry, onBack = { pickedName = null }, onMenu = onMenu)
            }
        }
    }
}
