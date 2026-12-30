package com.lbzz.guard.update

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * 同签名的自家 App 之间共享守护令牌与 88FRP 面板账号。
 * 主 App 配对一次，浏览器等独立 App 直接领取，不再各自配对或写死面板账号。
 */
class GuardShareProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val ctx = context ?: return null
        val cols: Array<out String> = projection?.takeIf { it.isNotEmpty() } ?: arrayOf("value")
        val row = MatrixCursor(cols)
        val segment = uri.lastPathSegment
        if (segment == "auth_token") {
            val token = GuardChannel.authToken(ctx)
            row.addRow(cols.map { if (it == "value") token else "" }.toTypedArray())
        } else if (segment == "panel_account") {
            val pair = GuardChannel.sharedPanelAccount(ctx) ?: return null
            row.addRow(cols.map {
                if (it == "username") pair.first else if (it == "password") pair.second else ""
            }.toTypedArray())
        } else {
            return null
        }
        return row
    }

    override fun getType(uri: Uri): String? = "text/plain"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
