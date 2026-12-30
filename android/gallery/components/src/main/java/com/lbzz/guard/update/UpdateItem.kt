package com.lbzz.guard.update

/** 更新类型：强制更新必须装完才能进 App，非强制更新可以点取消继续用。 */
enum class UpdateType { Force, Optional }

/**
 * 一条可用的新版本：包地址、版本号、大小与 sha256 全部来自守护的 /dl/versions.json。
 *
 * [updateType] 缺失时按旧口径推断：[minVersionCode] 是启动强更下限，低于它才拦。
 */
data class UpdateItem(
    val versionCode: Long,
    val versionName: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val minVersionCode: Long = 0,
    val updateType: UpdateType? = null,
) {
    /** 这台安装版本要不要被整屏拦住更新。 */
    fun forcedFor(installedCode: Long): Boolean = when (updateType) {
        UpdateType.Force -> true
        UpdateType.Optional -> false
        null -> installedCode < if (minVersionCode > 0) minVersionCode else versionCode
    }
}
