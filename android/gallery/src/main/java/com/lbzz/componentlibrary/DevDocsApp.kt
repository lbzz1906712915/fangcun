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

/** 页面：首页（仪表盘）/ 中枢 / 文件 / 组件库 / 记忆。 */
private sealed interface DevSection {
    /** 首页：仪表盘（Mac 指标 + 服务 + 环境 + 中枢 / 组件库 / 文件 / 记忆卡）。 */
    data object Home : DevSection
    /** 文件页：电脑侧文件浏览、预览与批量操作。 */
    data object Files : DevSection
    data object Library : DevSection
    /** 「记忆」板块：只读列表（按类型分组），点一条进整篇。 */
    data object Memory : DevSection
    /** 一篇记忆的整篇。 */
    data class MemoryDoc(val file: String, val name: String) : DevSection
    /** 中枢（功能模块接口）。 */
    data object Api : DevSection
}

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

    val section: DevSection = if (memoryFile.isNotBlank()) {
        DevSection.MemoryDoc(memoryFile, memoryName.ifBlank { memoryFile.removeSuffix(".md") })
    } else when (picked) {
        PICK_FILES -> DevSection.Files
        PICK_LIBRARY -> DevSection.Library
        PICK_API -> DevSection.Api
        PICK_MEMORY -> DevSection.Memory
        else -> DevSection.Home
    }

    // 别的 App 点文件/链接、在「打开方式」里选了 AI资产：外壳切到文件页，由文件页取这条路径定位并打开
    LaunchedEffect(AppIntents.pendingOpenFile, AppIntents.pendingLink) {
        if (AppIntents.pendingOpenFile.isNotBlank() || AppIntents.pendingLink != null) {
            memoryFile = ""
            memoryName = ""
            picked = PICK_FILES
        }
    }

    // 子页返回：回首页。记忆整篇按返回退回记忆列表。
    BackHandler(
        enabled = picked.isNotEmpty() && !settingsOpen && !addressOpen,
    ) {
        memoryFile = ""
        memoryName = ""
        picked = ""
    }
    BackHandler(
        enabled = memoryFile.isNotBlank() && !settingsOpen && !addressOpen,
    ) {
        memoryFile = ""
        memoryName = ""
    }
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
            when (val now = section) {
                DevSection.Home -> DashboardScreen(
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

                DevSection.Files -> FilesScreen(
                    initialPath = filesStart,
                    onBack = home,
                    // 别的 App「打开方式」选的 AI资产：外壳先把它落到文件页，页内打开后清掉
                    openPath = AppIntents.pendingOpenFile,
                    onOpenHandled = { AppIntents.consumeOpenFile() },
                )

                DevSection.Library -> ComponentLibraryApp(onBack = home)

                DevSection.Memory -> MemoryScreen(
                    base = base,
                    onBack = home,
                    onOpen = { entry ->
                        memoryFile = entry.file
                        memoryName = entry.name
                    },
                )

                is DevSection.MemoryDoc -> MdDocScreen(
                    id = now.file,
                    title = now.name,
                    base = base,
                    onBack = { memoryFile = ""; memoryName = "" },
                    loader = { DocsApi.memoryDoc(now.file) },
                )

                DevSection.Api -> ApiDocsScreen(
                    base = base,
                    onBack = home,
                )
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
