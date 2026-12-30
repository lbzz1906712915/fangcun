package com.lbzz.componentlibrary

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.lbzz.componentlibrary.docs.DevTopBar
import com.lbzz.componentlibrary.docs.DocsPageScaffold
import com.lbzz.guard.components.FathomCatalog
import com.lbzz.guard.components.FathomPageLayer

/**
 * 组件库页面的栈，只有两级：清单页 → 组件页。
 *
 * 选中哪个组件只存组件名（可存盘），回来时按名字在登记表里查，
 * 不把整个 [com.lbzz.guard.components.FathomComponentEntry] 塞进状态。
 *
 * 清单页的返回键回首页（侧边栏去掉后，板块之间只靠首页卡片与返回键走）；
 * 组件页的返回键回清单页。组件页是叠在清单上的一层子页面：
 * 返回转场与按住预览都走组件库页面层，退场期间清单不明、滚动位置也还在。
 */
@Composable
fun ComponentLibraryApp(
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var pickedName by rememberSaveable { mutableStateOf<String?>(null) }
    val picked = pickedName?.let { name -> FathomCatalog.entries.firstOrNull { it.name == name } }
    // 退场动画期间 entry 不能立刻消失，留一份最后打开的那条
    var kept by remember { mutableStateOf<com.lbzz.guard.components.FathomComponentEntry?>(null) }
    LaunchedEffect(picked) { if (picked != null) kept = picked }

    // 横向栏交给每一层自己：[ComponentDetailScreen] 自带一条，清单页在这里包一条。
    // 外面不许再套一条——两层 pageEdge 叠起来就是两侧各 40dp，正文被往里挤一截
    // （2026-11-22 用户报「两侧距离不对」）。
    Box(modifier.fillMaxSize()) {
        DocsPageScaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = { backdrop, onHeightChanged ->
                DevTopBar(
                    title = "组件库",
                    onBack = onBack,
                    backdrop = backdrop,
                    onHeightChanged = onHeightChanged,
                )
            },
        ) { topInset, backdrop ->
            ComponentListScreen(
                onPick = { pickedName = it },
                modifier = Modifier.fillMaxSize(),
                topInset = topInset,
                backdrop = backdrop,
            )
        }
        FathomPageLayer(
            visible = picked != null,
            predictiveBack = { pickedName = null },
        ) {
            kept?.let { entry ->
                ComponentDetailScreen(entry = entry, onBack = { pickedName = null })
            }
        }
    }
}
