package com.lbzz.componentlibrary.ocr

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 导出：一页 PDF（系统 `PdfDocument`，不引 iText，避开 AGPL）。
 *
 * 页面尺寸跟着图片走，不再塞进 A4：塞 A4 会在上下留出大片空白，
 * 手机上打开看到的是一张缩在中间的小图，字全糊了——和扫描全能王那种「满页就是文档」差得远。
 * 按 220 dpi 折算成点（1 点 = 1/72 英寸），一页正好是这张图，导到 A4 打印也不掉清晰度。
 *
 * Android 10 起走 MediaStore 写进「下载/扫描」，更老的系统退回 App 自己的外部目录；
 * 返回值是给人看的位置，直接显示在提示条里。
 */
internal object DocExport {

    /** 出图的印刷分辨率（dpi）：点 = 像素 × 72 / DPI。 */
    private const val EXPORT_DPI = 220f

    fun savePdf(context: Context, bitmap: Bitmap): String {
        val name = "扫描_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.pdf"
        val document = PdfDocument()
        try {
            val pageWidth = (bitmap.width * 72f / EXPORT_DPI).roundToInt().coerceAtLeast(64)
            val pageHeight = (bitmap.height * 72f / EXPORT_DPI).roundToInt().coerceAtLeast(64)
            val page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
            page.canvas.drawBitmap(
                bitmap,
                null,
                android.graphics.RectF(0f, 0f, pageWidth.toFloat(), pageHeight.toFloat()),
                android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
            )
            document.finishPage(page)
            return write(context, name) { output -> document.writeTo(output) }
        } finally {
            document.close()
        }
    }

    /**
     * 出「进算法之前那张」：裁剪后的原样位图，PNG 无损。
     *
     * 文件名里带**运行中的版本号**（取自 PackageManager，不是源码里写死的），
     * 因此拿到这张图就能同时确认两件事：手机跑的是哪一版、算法吃进去的是什么。
     * 排查用的临时出口，定位完删掉。
     */
    fun saveSource(context: Context, bitmap: Bitmap): String {
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "unknown"
        val name = "原图_v${version}_${DocDiag.text}_" +
            "${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.png"
        return write(context, name, "image/png") { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        }
    }

    private fun write(
        context: Context,
        name: String,
        mime: String = "application/pdf",
        block: (java.io.OutputStream) -> Unit,
    ): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/扫描")
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("无法创建文件")
            resolver.openOutputStream(uri)?.use(block) ?: error("无法写入文件")
            return "下载/扫描/$name"
        }
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        val file = File(dir, name)
        file.outputStream().use(block)
        return file.absolutePath
    }
}
