package com.lbzz.guard.components.files

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.guard.components.FathomButtonShape
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomButtonSize
import com.lbzz.guard.components.FathomIconButton
import com.lbzz.guard.components.FathomIconToggleButton
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.R
import kotlinx.coroutines.launch

/**
 * 文件预览页：页头 + 内容区一整套，App 只给路径、连接层和「整页退出去」的回调。
 *
 * 页头动作对所有 App 同一份：编辑/保存（正文可编辑时）、分享（文档/图片/SVG）。
 * 打印不单摆按钮：分享面板里本来就有系统的打印项，多一颗钮只是重复。
 * 格式分流在 [FathomFileOpener] 里，链接落点在 [resolveFileLink] / [openExternalLink] 里，
 * 都不留给 App 各写一份。
 *
 * 正文里的目录项与本地文件链接在页内换文件：自己记一摞，返回先退这一摞，退完才调 [onBack]。
 *
 * @param source 各 App 自己的连接层（基址解析口径不同，组件不统一实现）
 * @param insetTop 是否自己让开状态栏；嵌在已经让过状态栏的外壳里时传 false
 * @param modelPane 三维模型预览实现（stl/obj/ply/3mf/glb/gltf）：引擎放 App 侧，
 *        只在需要 3D 预览的 App 里接；不传时模型文件页提示当前 App 不支持。
 */
@Composable
fun FathomFileScreen(
    path: String,
    source: FathomFileSource,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
    modelPane: (@Composable (FathomFileOpenerState, Modifier) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stack by remember(path) { mutableStateOf(listOf(path)) }
    val openHtml: (String) -> Unit = { target ->
        scope.launch { openHtmlInBrowser(context, target, { source.baseUrl() }, source.deviceId, source.authToken) }
    }
    val opener = rememberFathomFileOpener(
        path = stack.last(),
        source = source,
        onOpenPath = { target -> if (isHtmlFile(target)) openHtml(target) else stack = stack + target },
        onOpenLink = { url, text ->
            val local = resolveFileLink(url, inlineFilePaths(text))
            if (local != null) {
                if (isHtmlFile(local)) openHtml(local) else stack = stack + local
            } else {
                openExternalLink(context, url)
            }
        },
    )
    val back: () -> Unit = { if (stack.size > 1) stack = stack.dropLast(1) else onBack() }
    // 视频不走文件子页页头：点开直接进整页播放器，点画面呼出/隐藏控制器
    if (opener.mode == ReaderMode.Video) {
        BackHandler { back() }
        VideoPane(
            state = opener,
            modifier = modifier.fillMaxSize(),
            onBack = back,
        )
        return
    }
    // 图片与视频同规格：点开直接整页黑底看图，不套子页页头；沿用 [ImagePane] 的捏合/双击/拖拽缩放。
    if (opener.mode == ReaderMode.Image || opener.mode == ReaderMode.Svg) {
        BackHandler { back() }
        androidx.compose.foundation.layout.Box(modifier.fillMaxSize().background(Color.Black)) {
            ImagePane(
                state = opener,
                modifier = Modifier.fillMaxSize(),
                svg = opener.mode == ReaderMode.Svg,
            )
        }
        return
    }
    // 系统返回与页头返回钮同一口径：先退页内这一摞，退完才把整页交回 App
    BackHandler(enabled = stack.size > 1) { stack = stack.dropLast(1) }

    FathomSubPage(
        title = opener.name,
        // 文件名不占两排：一排放不下就尾部省略，字号也比页头标题降一档
        titleContent = {
            Text(
                text = opener.name,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        onBack = { if (stack.size > 1) stack = stack.dropLast(1) else onBack() },
        modifier = modifier,
        insetTop = insetTop,
        actions = {
            if (opener.canEdit) {
                // 编辑与保存是同一颗钮：未进编辑态显示铅笔，进去显示对勾；保存中置灰点不动。
                FathomIconToggleButton(
                    offIcon = painterResource(R.drawable.ic_pencil),
                    onIcon = painterResource(R.drawable.ic_check),
                    checked = opener.isEditing,
                    contentDescription = if (opener.isEditing) "保存" else "编辑",
                    enabled = !opener.isSaving,
                    size = FathomButtonSize.Small,
                    onClick = opener::toggleEdit,
                )
            }
            if (opener.canShare) {
                if (opener.canEdit) Spacer(Modifier.width(FathomSpace.sm))
                FathomIconButton(
                    icon = painterResource(R.drawable.ic_share),
                    contentDescription = "分享",
                    enabled = !opener.isSharing,
                    size = FathomButtonSize.Small,
                    shape = FathomButtonShape.Square,
                    onClick = opener::share,
                )
            }
        },
    ) { topInset ->
        FathomFileOpener(opener, Modifier.weight(1f).padding(top = topInset), modelPane = modelPane)
    }
}
