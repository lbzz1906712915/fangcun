package com.lbzz.scan.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * 手机侧文件缓存：模型和 16 张转盘图只下第一次，后续打开直接读本地。
 * 模型按任务 + updatedAt 分版本，重新定标后会拿新文件；预览图按任务缓存。
 */
object ScanCache {
    private fun modelsDir(context: Context): File =
        File(context.filesDir, "scan_cache/models").apply { mkdirs() }

    private fun previewDir(context: Context, jobId: String): File =
        File(context.filesDir, "scan_cache/previews/$jobId").apply { mkdirs() }

    private fun stamp(updatedAt: String): String =
        updatedAt.replace(Regex("[^0-9A-Za-z]"), "").ifBlank { "0" }

    private fun modelFile(context: Context, job: ScanJob): File =
        File(modelsDir(context), "${job.id}_${stamp(job.updatedAt)}.stl")

    fun cachedModel(context: Context, job: ScanJob): File? =
        modelFile(context, job).takeIf { it.isFile && it.length() > 0 }

    suspend fun ensureModel(context: Context, job: ScanJob): File {
        val target = modelFile(context, job)
        if (target.isFile && target.length() > 0) return target
        val part = File(target.parentFile, "${target.name}.part")
        try {
            GuardApi.downloadFile("/api/v1/model3d/jobs/${job.id}/file/model.stl", part)
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
        } catch (e: Exception) {
            part.delete()
            throw e
        }
        return target
    }

    suspend fun ensurePreview(context: Context, jobId: String, index: Int): Bitmap? {
        val dir = previewDir(context, jobId)
        val file = File(dir, "preview_${index.toString().padStart(2, '0')}.jpg")
        if (!file.isFile || file.length() == 0L) {
            val bytes = GuardApi.bytes("/api/v1/model3d/jobs/$jobId/file/preview_${index.toString().padStart(2, '0')}.jpg")
            val part = File(dir, "${file.name}.part")
            part.writeBytes(bytes)
            if (!part.renameTo(file)) {
                part.copyTo(file, overwrite = true)
                part.delete()
            }
        }
        return BitmapFactory.decodeFile(file.absolutePath)
    }

    fun clearJob(context: Context, jobId: String) {
        runCatching {
            modelsDir(context).listFiles()?.filter { it.name.startsWith("${jobId}_") }?.forEach { it.delete() }
        }
        runCatching { File(context.filesDir, "scan_cache/previews/$jobId").deleteRecursively() }
    }
}
