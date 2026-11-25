package com.lbzz.browser.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * 装安装包：浏览器自己带 `REQUEST_INSTALL_PACKAGES`，但「安装未知应用」是特殊权限，
 * 系统只认设置页里那一下手动开关——没开就跳过去，开完回来点安装包就能装。
 */
object InstallPackages {

    fun isApk(item: PhoneDownload): Boolean =
        item.mime.contains("android.package-archive", ignoreCase = true) ||
            item.name.endsWith(".apk", ignoreCase = true)

    /** 本 App 现在能不能拉起系统安装器。 */
    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** 跳到「安装未知应用」里本 App 那一项；部分系统没有这一页就退回应用详情页。 */
    fun openSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val direct = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val detail = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(direct) }
            .recoverCatching { context.startActivity(detail) }
    }

    /** 拉起系统安装器；失败返回 false，由调用方如实提示。 */
    fun install(context: Context, item: PhoneDownload): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                PhoneDownloads.shareUri(context, item),
                "application/vnd.android.package-archive",
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.isSuccess
}
