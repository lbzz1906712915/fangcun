package com.lbzz.browser.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/**
 * LocalContext 可能被 Compose 包装过（ContextThemeWrapper 之类），
 * 要 recreate / finish / 拉起系统对话框都得往上找到真正的 Activity。
 *
 * 全 App 共用这一份：设置页重建 Activity、浏览页退出回原 App 都走它。
 */
fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** 相机权限判断：扫码页与网页表单拍照共用这一份。 */
internal fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
