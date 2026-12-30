package com.lbzz.servicemanager.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.servicemanager.ui.data.GuardApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** 底座卡片读数：工具框架只认自己的内置工具（模块、文件），其余卡片由各热更模块自己给。 */
internal data class SidebarCard(
    val value: String,
    val unit: String,
    val note: String,
    val warn: Boolean = false,
)

internal object SidebarDock {
    var files by mutableStateOf<SidebarCard?>(null)
    /** 当前设备已加载的内置能力与已安装模块包 id；工具列表据此筛选入口。 */
    var installed by mutableStateOf<Set<String>?>(null)

    private val toolIds = ToolSlots.map { it.moduleId }

    /** 工具页当前可见的入口数；还没读到模块清单时为 null，不显示假数字。 */
    val toolCount: Int?
        get() = installed?.let { present -> toolIds.count { it in present } }

    private var loading = false
    private var pending = false

    /**
     * 读模块清单与内置文件卡读数。加载期间又有新的调用（例如切了设备）时，
     * 记一笔待重载，本轮结束后立刻补拉一次，不让旧设备的结果盖住新设备。
     */
    suspend fun load() {
        if (loading) {
            pending = true
            return
        }
        loading = true
        try {
            do {
                pending = false
                fetchOnce()
            } while (pending)
        } finally {
            loading = false
        }
    }

    private suspend fun fetchOnce() {
            coroutineScope {
                val modulesReq = async { runCatching { GuardApi.json("/api/v1/modules") } }
                val filesReq = async { runCatching { GuardApi.json("/api/v1/files?path=~/Project") } }

                modulesReq.await()
                    .onSuccess { root ->
                        val arr = root.optJSONArray("modules")
                        val present = HashSet<String>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val item = arr.optJSONObject(i) ?: continue
                                val id = item.optString("id")
                                if (item.optBoolean("enabled")) {
                                    val installable = item.optBoolean("installable")
                                    if (id.isNotBlank() && (!installable || item.optString("status") == "ready")) {
                                        present += id
                                    }
                                }
                            }
                        }
                        installed = present
                    }

                filesReq.await()
                    .onSuccess { root ->
                        val arr = root.optJSONArray("entries")
                        var bytes = 0L
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val entry = arr.optJSONObject(i) ?: continue
                                if (!entry.optBoolean("dir")) bytes += entry.optLong("size", 0L)
                            }
                        }
                        files = SidebarCard(
                            value = root.optInt("count", arr?.length() ?: 0).toString(),
                            unit = "个",
                            note = "共 ${sizeLabel(bytes)}",
                        )
                    }
                    .onFailure { if (files == null) files = SidebarCard("--", "", "读取失败", warn = true) }
            }
    }

    private fun sizeLabel(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / 1073741824.0)
        bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / 1048576.0)
        bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
