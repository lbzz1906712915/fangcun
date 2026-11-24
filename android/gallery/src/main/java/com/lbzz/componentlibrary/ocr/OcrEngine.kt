package com.lbzz.componentlibrary.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 一行识别结果：文字 + 外框（像素）。自动判方向用它。 */
internal data class OcrLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

/** 识别结果：整段文字 + 逐行外框。 */
internal data class OcrResult(
    val text: String,
    val lines: List<OcrLine>,
) {
    val isEmpty: Boolean get() = text.isBlank()
}

/**
 * 文字识别：ML Kit 中文包（随包内置，不依赖 Google Play 服务，国内机可用）。
 *
 * 现在只用它判断方向（看行框是宽扁还是瘦高）；出图不再依赖识别框。
 */
internal object OcrEngine {
    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun recognize(bitmap: Bitmap): OcrResult = suspendCancellableCoroutine { continuation ->
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result ->
                val lines = mutableListOf<OcrLine>()
                for (block in result.textBlocks) {
                    for (line in block.lines) {
                        line.boundingBox?.let {
                            lines += OcrLine(line.text, it.left, it.top, it.right, it.bottom)
                        }
                    }
                }
                if (continuation.isActive) {
                    continuation.resume(OcrResult(result.text, lines))
                }
            }
            .addOnFailureListener { error ->
                if (continuation.isActive) continuation.resumeWithException(error)
            }
    }

    /**
     * 判断文档该转多少度才正（0/90/180/270），认不出来返回 0。
     *
     * 中文识别器认竖排，所以「认得出字」不能当方向依据——横躺的文档它照样认，
     * 只是把一行行字当成竖排的列。真正的判据是**行框的形状**：字横着写，行框必是宽扁的；
     * 字竖着排，行框必是瘦高的。四个方向各认一遍，谁「宽扁行里的字数」多就是谁。
     *
     * 探测用小图（长边 [DETECT_SIDE]）：方向判断不需要全分辨率，快一倍多。
     */
    suspend fun detectRotation(bitmap: Bitmap): Int {
        val small = DocImage.scaleDown(bitmap, DETECT_SIDE)
        try {
            val scores = IntArray(4)
            for (i in 0 until 4) {
                val rotation = i * 90
                val candidate = if (rotation == 0) small else DocImage.rotate(small, rotation)
                val result = runCatching { recognize(candidate) }.getOrNull()
                if (candidate !== small) candidate.recycle()
                scores[i] = result?.let { flatScore(it) } ?: 0
            }
            val best = scores.indices.maxByOrNull { scores[it] } ?: 0
            val bestScore = scores[best]
            if (best == 0 || bestScore < MIN_HEADLINE_CHARS) return 0
            // 原样已经有八成本事就不动：竖排文档、竖着拍的表格别被误转
            if (scores[0] * 5 >= bestScore * 4) return 0
            return best * 90
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }

    /** 横排行里的字数：只有「宽 ≥ 高」的行框才算横着写的一行，竖排的列不计分。 */
    private fun flatScore(result: OcrResult): Int =
        result.lines.sumOf { line ->
            val count = line.text.count { it.isLetterOrDigit() }
            val wide = line.right - line.left >= line.bottom - line.top
            if (wide && count >= 2) count else 0
        }

    private const val DETECT_SIDE = 1400

    /** 用来判方向的最少字数：再少就说明这图本来就没多少字，别瞎转。 */
    private const val MIN_HEADLINE_CHARS = 12
}
