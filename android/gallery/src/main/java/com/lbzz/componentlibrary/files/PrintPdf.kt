package com.lbzz.componentlibrary.files

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import java.io.File

/**
 * PDF 打印：交给系统打印服务（PrintManager），目的地由系统打印对话框选（打印机或「另存为 PDF」）。
 *
 * 传进来的是 cacheDir 里的一份快照：打印任务排队期间阅读页可能已退场、把预览缓存删了，
 * 直接给原缓存文件会印出一张空纸。快照只在打印任务结束（[PrintDocumentAdapter.onFinish]）后删掉。
 *
 * 整篇打印直接拷原文件——矢量与扫描件都保持原分辨率，不经过一次有损重采样；
 * 只选部分页时才用 PdfRenderer 重新拼一份 PDF，免得把没选中的页也印出去。
 */
internal fun printPdf(context: Context, snapshot: File, name: String, pageCount: Int): Boolean {
    val manager = context.printActivity().getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return false
    return runCatching {
        manager.print(name, PdfPrintAdapter(snapshot, name, pageCount), PrintAttributes.Builder().build())
        true
    }.getOrDefault(false)
}

/** PrintManager 要从 Activity 起（部分机型给应用上下文会直接抛），往上剥一层拿 Activity。 */
private fun Context.printActivity(): Context {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return this
}

private class PdfPrintAdapter(
    private val source: File,
    private val name: String,
    private val pageCount: Int,
) : PrintDocumentAdapter() {

    private var info: PrintDocumentInfo? = null

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback?,
        extras: Bundle?,
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback?.onLayoutCancelled()
            return
        }
        val current = info ?: buildInfo().also { info = it }
        callback?.onLayoutFinished(current, newAttributes != oldAttributes)
    }

    override fun onWrite(
        pages: Array<out PageRange>?,
        destination: ParcelFileDescriptor?,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback?,
    ) {
        if (destination == null) {
            callback?.onWriteFailed("没有可写入的目标文件")
            return
        }
        if (cancellationSignal?.isCanceled == true) {
            callback?.onWriteCancelled()
            return
        }
        val allPages = pages.isNullOrEmpty() ||
            (pages.size == 1 && pages[0].start <= 0 && pages[0].end >= pageCount - 1)
        try {
            if (allPages) {
                ParcelFileDescriptor.AutoCloseOutputStream(destination).use { out ->
                    source.inputStream().use { it.copyTo(out, 8192) }
                }
            } else {
                writeSelectedPages(pages, destination)
            }
            callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: Exception) {
            callback?.onWriteFailed(e.message ?: "写入打印数据失败")
        }
    }

    override fun onFinish() {
        runCatching { source.delete() }
    }

    private fun buildInfo(): PrintDocumentInfo =
        PrintDocumentInfo.Builder(name)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(if (pageCount > 0) pageCount else PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
            .build()

    /** 只印选中的页：按原页尺寸排版，144dpi 位图铺满页面。 */
    private fun writeSelectedPages(ranges: Array<out PageRange>, destination: ParcelFileDescriptor) {
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        val doc = PdfDocument()
        try {
            descriptor = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(descriptor)
            var index = 0
            for (range in ranges) {
                val last = minOf(range.end, renderer.pageCount - 1)
                for (pageNo in range.start..last) {
                    if (pageNo < 0) continue
                    val page = renderer.openPage(pageNo)
                    try {
                        val width = (page.width * PRINT_DPI / 72f).toInt().coerceAtLeast(1)
                        val height = (page.height * PRINT_DPI / 72f).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        val target = doc.startPage(
                            PdfDocument.PageInfo.Builder(page.width, page.height, index + 1).create(),
                        )
                        target.canvas.drawBitmap(
                            bitmap,
                            null,
                            Rect(0, 0, page.width, page.height),
                            null,
                        )
                        doc.finishPage(target)
                        bitmap.recycle()
                        index++
                    } finally {
                        runCatching { page.close() }
                    }
                }
            }
            ParcelFileDescriptor.AutoCloseOutputStream(destination).use { doc.writeTo(it) }
        } finally {
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
            doc.close()
        }
    }

    private companion object {
        const val PRINT_DPI = 144f
    }
}
