package com.lbzz.componentlibrary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import com.lbzz.componentlibrary.docs.ApiDocsScreen
import com.lbzz.componentlibrary.docs.DashboardScreen
import com.lbzz.componentlibrary.docs.DocsAddressScreen
import com.lbzz.componentlibrary.docs.DocsApi
import com.lbzz.componentlibrary.docs.DocsSettingsScreen
import com.lbzz.componentlibrary.docs.DocsUiState
import com.lbzz.componentlibrary.docs.MdDocScreen
import com.lbzz.componentlibrary.docs.MemoryScreen
import com.lbzz.componentlibrary.files.FilesScreen
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomPageLayer

private const val PICK_LIBRARY = "library"
private const val PICK_API = "api"
private const val PICK_FILES = "files"
private const val PICK_MEMORY = "memory"

/**
 * AI资产 App 的根页面：**首页是仪表盘**，各板块只从首页卡片进（2026-12-04 用户定：
 * 侧边栏去掉，入口全部收进首页卡片）。
 *
 * 设置（地址 / 主题 / 字号）是首页最末一张卡（2026-12-05 用户定：右上角齿轮撤掉）。
 * 资产全景图 2026-12-04 从本 App 摘掉：浏览器「应用」栏里已经能开同一张图。
 */
@Composable
fun DevDocsApp(modifier: Modifier = Modifier) {
    val context = LocalContext.current

    var picked by rememberSaveable { mutableStateOf("") }
    var memoryFile by rememberSaveable { mutableStateOf("") }
    var memoryName by rememberSaveable { mutableStateOf("") }
    // 文件页进来时直接落的目录：从仪表盘「文件」卡进落在临时区
    var filesStart by rememberSaveable { mutableStateOf("") }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var addressOpen by rememberSaveable { mutableStateOf(false) }
    var configured by remember { mutableStateOf(DocsApi.configuredBase(context)) }
    var base by remember { mutableStateOf(DocsApi.displayBase(context)) }

    val sectionOpen = picked.isNotEmpty()
    val docOpen = memoryFile.isNotBlank()
    // 退场动画期间数据不能立刻清空：留一份最后打开的记忆整篇
    var keptDoc by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(memoryFile, memoryName) {
        if (memoryFile.isNotBlank()) {
            keptDoc = memoryFile to memoryName.ifBlank { memoryFile.removeSuffix(".md") }
        }
    }

    // 别的 App 点文件/链接、在「打开方式」里选了 AI资产：外壳切到文件页，由文件页取这条路径定位并打开
    LaunchedEffect(AppIntents.pendingOpenFile, AppIntents.pendingLink) {
        if (AppIntents.pendingOpenFile.isNotBlank() || AppIntents.pendingLink != null) {
            memoryFile = ""
            memoryName = ""
            picked = PICK_FILES
        }
    }

    // 地址页/设置页的返回也走页面层；这两条是外层兜底（页面层会先接住手势）
    BackHandler(enabled = addressOpen) { addressOpen = false }
    BackHandler(enabled = settingsOpen && !addressOpen) { settingsOpen = false }

    Box(modifier.fillMaxSize().background(FathomColors.Bg)) {
        val openSettings = {
            addressOpen = false
            settingsOpen = true
        }
        val home = {
            memoryFile = ""
            memoryName = ""
            picked = ""
        }

        Box(Modifier.fillMaxSize()) {
            // 首页常驻最底层：进板块是盖上去的一层，退回来时仪表盘的滚动位置和已取的数据都还在
            DashboardScreen(
                onOpenSettings = openSettings,
                onOpenHub = { picked = PICK_API },
                onOpenLibrary = { picked = PICK_LIBRARY },
                // 文件卡落在临时区（卡上的数就是那里的），记忆卡进记忆列表
                onOpenFiles = {
                    filesStart = "~/AI/.tmp"
                    picked = PICK_FILES
                },
                onOpenMemory = { picked = PICK_MEMORY },
            )

            // 板块层：返回时按住能看到它缩成纸卡、露出首页；退场滑完才真正移出组合
            FathomPageLayer(
                visible = sectionOpen,
                predictiveBack = if (sectionOpen && !docOpen) ({ home() }) else null,
            ) {
                when (picked) {
                    PICK_FILES -> FilesScreen(
                        initialPath = filesStart,
                        onBack = home,
                        // 别的 App「打开方式」选的 AI资产：外壳先把它落到文件页，页内打开后清掉
                        openPath = AppIntents.pendingOpenFile,
                        onOpenHandled = { AppIntents.consumeOpenFile() },
                    )

                    PICK_LIBRARY -> ComponentLibraryApp(onBack = home)

                    PICK_MEMORY -> MemoryScreen(
                        base = base,
                        onBack = home,
                        onOpen = { entry ->
                            memoryFile = entry.file
                            memoryName = entry.name
                        },
                    )

                    PICK_API -> ApiDocsScreen(
                        base = base,
                        onBack = home,
                    )
                }
            }

            // 记忆整篇再叠一层：底下继续画记忆列表，返回只退这一层
            FathomPageLayer(
                visible = docOpen,
                predictiveBack = if (docOpen) ({ memoryFile = ""; memoryName = "" }) else null,
            ) {
                keptDoc?.let { (file, name) ->
                    MdDocScreen(
                        id = file,
                        title = name,
                        base = base,
                        onBack = { memoryFile = ""; memoryName = "" },
                        loader = { DocsApi.memoryDoc(file) },
                    )
                }
            }

            // 设置两页都走同一套页面转场：设置页盖在内容上，地址页再盖在设置页上；
            // 返回时逐层向右滑出，底层内容原地不动。
            FathomPageLayer(
                visible = settingsOpen,
                predictiveBack = if (settingsOpen && !addressOpen) ({ settingsOpen = false }) else null,
            ) {
                DocsSettingsScreen(
                    configured = configured,
                    effective = base,
                    theme = DocsUiState.theme,
                    font = DocsUiState.font,
                    onBack = { settingsOpen = false },
                    onOpenAddress = { addressOpen = true },
                    onTheme = { DocsUiState.setTheme(context, it) },
                    onFont = { DocsUiState.setFont(context, it) },
                )
            }
            FathomPageLayer(
                visible = addressOpen,
                predictiveBack = if (addressOpen) ({ addressOpen = false }) else null,
            ) {
                DocsAddressScreen(
                    configured = configured,
                    effective = base,
                    onBack = { addressOpen = false },
                    onSaved = { value ->
                        configured = value
                        base = DocsApi.displayBase(context)
                    },
                )
            }
        }
    }
}
