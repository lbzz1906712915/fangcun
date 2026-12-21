package com.lbzz.componentlibrary

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 站外入口的登记处（与方寸 `GuardLaunch` / `LinkDownload` 同一套口径）。
 *
 * Activity 只负责收 Intent 并登记，界面自己来取：
 * - 「分享到 AI资产」收到文件：先在 Activity 里传到电脑，结果由 Toast 报（分享是后台行为，不抢界面）；
 * - 别的 App 点链接在「打开方式」里选到 AI资产：这里挂一条待办，文件页/全局弹窗问是否下载到电脑；
 * - `com.lbzz.componentlibrary.action.OPEN_FILE` 带 `path`：直接落到该文件所在目录并打开阅读器。
 *
 * 全部是 Compose 可观察状态，登记后界面自然重组；不持有 Context，不缓存文件。
 */
object AppIntents {
    /** 待办的「下载到电脑」链接；null = 没有。 */
    var pendingLink by mutableStateOf<String?>(null)
        private set

    /** 待打开的文件绝对路径（来自 OPEN_FILE 或「打开方式」传完的那份）；空 = 没有。 */
    var pendingOpenFile by mutableStateOf("")
        private set

    /**
     * 站外往电脑传过文件的次数。
     *
     * 「分享到 AI资产」在 Activity 里直接传，不经过文件页；页面只要盯着这个数变了就重读目录，
     * 正在看 `~/Project/.tmp/` 时分享完立刻能看到新文件，不用手动下拉。
     */
    var uploads by mutableStateOf(0)
        private set

    /** 打开方式里选 AI资产 进来的链接：只登记，等用户确认再抓。 */
    fun offerLink(url: String?) {
        pendingLink = url?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun dismissLink() {
        pendingLink = null
    }

    /** 外部要打开某个文件：登记后由外壳切到文件页、进阅读器。 */
    fun openFile(path: String?) {
        pendingOpenFile = path?.trim().orEmpty()
    }

    fun consumeOpenFile(): String {
        val value = pendingOpenFile
        pendingOpenFile = ""
        return value
    }

    /** 站外传完文件（分享 / 打开方式）后喊一声：文件页据此重读当前目录。 */
    fun noteUpload() {
        uploads += 1
    }
}
