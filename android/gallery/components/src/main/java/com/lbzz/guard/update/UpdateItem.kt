package com.lbzz.guard.update

/**
 * 一条可用的新版本：包地址、版本号、大小与 sha256 全部来自守护的 /dl/versions.json。
 *
 * [minVersionCode] 是启动强更下限：低于它的安装版本会整屏拦住（缺失时按 [versionCode] 算）。
 */
data class UpdateItem(
    val versionCode: Long,
    val versionName: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val minVersionCode: Long = 0,
)
