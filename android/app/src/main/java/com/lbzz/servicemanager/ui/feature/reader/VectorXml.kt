package com.lbzz.servicemanager.ui.feature.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 安卓矢量图（`<vector>`）自己解析、自己画：系统 VectorDrawable 那条路在任意文件上会抛异常，
 * 一抛就只剩「当文本读」，看不出图标形状。这里只认 pathData / 颜色 / 分组变换这几样，
 * 遇到引用资源（@color、@dimen）的属性直接判为读不了，页面退回文本。
 */
internal sealed interface VectorParse {
    data object NotVector : VectorParse

    data class Failed(val reason: String) : VectorParse

    data class Ok(val spec: VectorSpec) : VectorParse
}

internal class VectorShape(
    val path: Path,
    val fill: Int?,
    val fillAlpha: Float,
    val stroke: Int?,
    val strokeWidth: Float,
    val strokeAlpha: Float,
    val matrix: Matrix,
)

internal class VectorSpec(
    val viewportWidth: Float,
    val viewportHeight: Float,
    val shapes: List<VectorShape>,
)

private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

/** 读整份矢量图；根标签不是 `<vector>` 报 NotVector，属性读不了报 Failed。 */
internal fun parseVectorXml(text: String): VectorParse = runCatching {
    val parser = Xml.newPullParser()
    parser.setInput(StringReader(text))
    var type = parser.next()
    while (type != XmlPullParser.START_TAG && type != XmlPullParser.END_DOCUMENT) type = parser.next()
    if (type != XmlPullParser.START_TAG || parser.name != "vector") return VectorParse.NotVector

    val viewportWidth = attr(parser, "viewportWidth")?.toFloatOrNull()
        ?: return VectorParse.Failed("缺 viewportWidth")
    val viewportHeight = attr(parser, "viewportHeight")?.toFloatOrNull()
        ?: return VectorParse.Failed("缺 viewportHeight")

    val shapes = mutableListOf<VectorShape>()
    val stack = ArrayDeque<Matrix>()
    var current = Matrix()
    var event = parser.next()
    while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
            XmlPullParser.START_TAG -> when (parser.name) {
                "group" -> {
                    val group = groupMatrix(parser) ?: return VectorParse.Failed("分组的变换属性读不了")
                    val next = Matrix(current)
                    next.preConcat(group)
                    stack.addLast(current)
                    current = next
                }
                "path" -> {
                    val data = attr(parser, "pathData")
                        ?: return VectorParse.Failed("path 缺 pathData")
                    val path = buildPath(data) ?: return VectorParse.Failed("pathData 解析失败")
                    shapes.add(
                        VectorShape(
                            path = path,
                            fill = colorAttr(parser, "fillColor"),
                            fillAlpha = attr(parser, "fillAlpha")?.toFloatOrNull() ?: 1f,
                            stroke = colorAttr(parser, "strokeColor"),
                            strokeWidth = attr(parser, "strokeWidth")?.toFloatOrNull() ?: 0f,
                            strokeAlpha = attr(parser, "strokeAlpha")?.toFloatOrNull() ?: 1f,
                            matrix = Matrix(current),
                        ),
                    )
                }
                // clip-path 之类不认：只影响裁切，图形本身照画
                else -> Unit
            }
            XmlPullParser.END_TAG -> if (parser.name == "group" && stack.isNotEmpty()) {
                current = stack.removeLast()
            }
        }
        event = parser.next()
    }
    VectorParse.Ok(VectorSpec(viewportWidth, viewportHeight, shapes))
}.getOrElse { VectorParse.Failed(it.message ?: it::class.java.simpleName) }

/** 画成位图：视口等比铺进正方形，留透明底，页面用自己的底色衬。 */
internal fun renderVectorBitmap(spec: VectorSpec, size: Int): Bitmap {
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val scale = min(size / spec.viewportWidth, size / spec.viewportHeight)
    canvas.scale(scale, scale)
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    spec.shapes.forEach { shape ->
        canvas.save()
        canvas.concat(shape.matrix)
        shape.fill?.let { color ->
            fillPaint.color = color
            fillPaint.alpha = (shape.fillAlpha.coerceIn(0f, 1f) * 255).toInt()
            canvas.drawPath(shape.path, fillPaint)
        }
        if (shape.stroke != null && shape.strokeWidth > 0f) {
            strokePaint.color = shape.stroke
            strokePaint.alpha = (shape.strokeAlpha.coerceIn(0f, 1f) * 255).toInt()
            strokePaint.strokeWidth = shape.strokeWidth
            strokePaint.strokeCap = Paint.Cap.ROUND
            strokePaint.strokeJoin = Paint.Join.ROUND
            canvas.drawPath(shape.path, strokePaint)
        }
        canvas.restore()
    }
    return out
}

private fun attr(parser: XmlPullParser, name: String): String? {
    val direct = parser.getAttributeValue(ANDROID_NS, name)
    if (direct != null) return direct
    for (i in 0 until parser.attributeCount) {
        if (parser.getAttributeName(i) == name) return parser.getAttributeValue(i)
    }
    return null
}

private fun colorAttr(parser: XmlPullParser, name: String): Int? {
    val raw = attr(parser, name) ?: return null
    return parseColor(raw)
}

/** #RGB / #ARGB / #RRGGBB / #AARRGGBB；引用资源（@color/…）读不了，返回 null。 */
private fun parseColor(raw: String): Int? {
    val text = raw.trim()
    if (!text.startsWith("#")) return null
    val hex = text.substring(1)
    if (hex.any { it.digitToIntOrNull(16) == null }) return null
    val argb = when (hex.length) {
        3 -> {
            val r = hex[0].digitToInt(16) * 17
            val g = hex[1].digitToInt(16) * 17
            val b = hex[2].digitToInt(16) * 17
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        4 -> {
            val a = hex[0].digitToInt(16) * 17
            val r = hex[1].digitToInt(16) * 17
            val g = hex[2].digitToInt(16) * 17
            val b = hex[3].digitToInt(16) * 17
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        6 -> 0xFF000000.toInt() or hex.toLong(16).toInt()
        8 -> hex.toLong(16).toInt()
        else -> return null
    }
    return argb
}

private fun groupMatrix(parser: XmlPullParser): Matrix? {
    val matrix = Matrix()
    val translateX = attr(parser, "translateX")?.toFloatOrNull() ?: 0f
    val translateY = attr(parser, "translateY")?.toFloatOrNull() ?: 0f
    val scaleX = attr(parser, "scaleX")?.toFloatOrNull() ?: 1f
    val scaleY = attr(parser, "scaleY")?.toFloatOrNull() ?: 1f
    val rotation = attr(parser, "rotation")?.toFloatOrNull() ?: 0f
    val pivotX = attr(parser, "pivotX")?.toFloatOrNull() ?: 0f
    val pivotY = attr(parser, "pivotY")?.toFloatOrNull() ?: 0f
    // 属性里出现读不了的数值（@dimen 之类）就整组放弃
    listOf("translateX", "translateY", "scaleX", "scaleY", "rotation", "pivotX", "pivotY").forEach { name ->
        val raw = attr(parser, name) ?: return@forEach
        if (raw.trim().startsWith("@")) return null
    }
    matrix.postTranslate(translateX, translateY)
    matrix.postScale(scaleX, scaleY, pivotX, pivotY)
    matrix.postRotate(rotation, pivotX, pivotY)
    return matrix
}

private val TOKEN = Regex("[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?")
private val COMMAND = Regex("[MmLlHhVvCcSsQqTtAaZz]")

/** SVG 路径语法（安卓 pathData 同款）→ Path；语法不对返回 null。 */
private fun buildPath(data: String): Path? {
    val tokens = TOKEN.findAll(data).map { it.value }.toList()
    if (tokens.isEmpty()) return null
    val path = Path()
    var index = 0
    var command = ' '
    var x = 0f
    var y = 0f
    var startX = 0f
    var startY = 0f
    var ctrlX = 0f
    var ctrlY = 0f
    var previous = ' '

    fun next(): Float? = if (index < tokens.size) tokens[index++].toFloatOrNull() else null

    while (index < tokens.size) {
        val token = tokens[index]
        if (token.length == 1 && COMMAND.matches(token)) {
            command = token[0]
            index++
        } else if (command == ' ') {
            return null
        }
        val relative = command.isLowerCase()
        when (command.uppercaseChar()) {
            'M' -> {
                val nx = next() ?: return null
                val ny = next() ?: return null
                x = if (relative) x + nx else nx
                y = if (relative) y + ny else ny
                path.moveTo(x, y)
                startX = x
                startY = y
                ctrlX = x
                ctrlY = y
                // M 后面连着的坐标对是隐式 lineTo
                command = if (relative) 'l' else 'L'
            }
            'L' -> {
                val nx = next() ?: return null
                val ny = next() ?: return null
                x = if (relative) x + nx else nx
                y = if (relative) y + ny else ny
                path.lineTo(x, y)
                ctrlX = x
                ctrlY = y
            }
            'H' -> {
                val nx = next() ?: return null
                x = if (relative) x + nx else nx
                path.lineTo(x, y)
                ctrlX = x
                ctrlY = y
            }
            'V' -> {
                val ny = next() ?: return null
                y = if (relative) y + ny else ny
                path.lineTo(x, y)
                ctrlX = x
                ctrlY = y
            }
            'C' -> {
                val x1 = next() ?: return null
                val y1 = next() ?: return null
                val x2 = next() ?: return null
                val y2 = next() ?: return null
                val nx = next() ?: return null
                val ny = next() ?: return null
                val ax = if (relative) x + x1 else x1
                val ay = if (relative) y + y1 else y1
                val bx = if (relative) x + x2 else x2
                val by = if (relative) y + y2 else y2
                x = if (relative) x + nx else nx
                y = if (relative) y + ny else ny
                path.cubicTo(ax, ay, bx, by, x, y)
                ctrlX = bx
                ctrlY = by
            }
            'S' -> {
                val x2 = next() ?: return null
                val y2 = next() ?: return null
                val nx = next() ?: return null
                val ny = next() ?: return null
                val reflect = previous == 'C' || previous == 'S'
                val ax = if (reflect) 2 * x - ctrlX else x
                val ay = if (reflect) 2 * y - ctrlY else y
                val bx = if (relative) x + x2 else x2
                val by = if (relative) y + y2 else y2
                x = if (relative) x + nx else nx
                y = if (relative) y + ny else ny
                path.cubicTo(ax, ay, bx, by, x, y)
                ctrlX = bx
                ctrlY = by
            }
            'Q' -> {
                val x1 = next() ?: return null
                val y1 = next() ?: return null
                val nx = next() ?: return null
                val ny = next() ?: return null
                val ax = if (relative) x + x1 else x1
                val ay = if (relative) y + y1 else y1
                x = if (relative) x + nx else nx
                y = if (relative) y + ny else ny
                path.quadTo(ax, ay, x, y)
                ctrlX = ax
                ctrlY = ay
            }
            'T' -> {
                val nx = next() ?: return null
                val ny = next() ?: return null
                val reflect = previous == 'Q' || previous == 'T'
                val ax = if (reflect) 2 * x - ctrlX else x
                val ay = if (reflect) 2 * y - ctrlY else y
                x = if (relative) x + nx else nx
                y = if (relative) y + ny else ny
                path.quadTo(ax, ay, x, y)
                ctrlX = ax
                ctrlY = ay
            }
            'A' -> {
                val rx = next() ?: return null
                val ry = next() ?: return null
                val rotate = next() ?: return null
                val large = next() ?: return null
                val sweep = next() ?: return null
                val nx = next() ?: return null
                val ny = next() ?: return null
                val tx = if (relative) x + nx else nx
                val ty = if (relative) y + ny else ny
                arcTo(path, x, y, rx, ry, rotate, large != 0f, sweep != 0f, tx, ty)
                x = tx
                y = ty
                ctrlX = x
                ctrlY = y
            }
            'Z' -> {
                path.close()
                x = startX
                y = startY
                ctrlX = x
                ctrlY = y
                // Z 之后必须跟新命令
                if (index < tokens.size && !COMMAND.matches(tokens[index])) return null
            }
            else -> return null
        }
        previous = command.uppercaseChar()
    }
    return path
}

/** SVG 弧（端点参数）→ 椭圆中心参数；旋转角不为 0 时先画未旋转的弧再绕中心转。 */
private fun arcTo(
    path: Path,
    x1: Float,
    y1: Float,
    rxIn: Float,
    ryIn: Float,
    rotationDeg: Float,
    largeArc: Boolean,
    sweep: Boolean,
    x2: Float,
    y2: Float,
) {
    var rx = abs(rxIn)
    var ry = abs(ryIn)
    if (rx == 0f || ry == 0f || (x1 == x2 && y1 == y2)) {
        path.lineTo(x2, y2)
        return
    }
    val phi = rotationDeg * PI.toFloat() / 180f
    val cosPhi = cos(phi)
    val sinPhi = sin(phi)
    val dx = (x1 - x2) / 2f
    val dy = (y1 - y2) / 2f
    val x1p = cosPhi * dx + sinPhi * dy
    val y1p = -sinPhi * dx + cosPhi * dy
    val lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
    if (lambda > 1f) {
        val factor = sqrt(lambda)
        rx *= factor
        ry *= factor
    }
    val numerator = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
    val denominator = rx * rx * y1p * y1p + ry * ry * x1p * x1p
    val sign = if (largeArc != sweep) 1f else -1f
    val coef = sign * sqrt((numerator / denominator).coerceAtLeast(0f))
    val cxp = coef * rx * y1p / ry
    val cyp = -coef * ry * x1p / rx
    val cx = cosPhi * cxp - sinPhi * cyp + (x1 + x2) / 2f
    val cy = sinPhi * cxp + cosPhi * cyp + (y1 + y2) / 2f
    val theta1 = atan2((y1p - cyp) / ry, (x1p - cxp) / rx)
    var delta = atan2((-y1p - cyp) / ry, (-x1p - cxp) / rx) - theta1
    if (!sweep && delta > 0f) delta -= 2f * PI.toFloat()
    if (sweep && delta < 0f) delta += 2f * PI.toFloat()
    val oval = RectF(cx - rx, cy - ry, cx + rx, cy + ry)
    val startDeg = theta1 * 180f / PI.toFloat()
    val sweepDeg = delta * 180f / PI.toFloat()
    if (rotationDeg == 0f) {
        path.arcTo(oval, startDeg, sweepDeg, false)
        return
    }
    val segment = Path()
    segment.arcTo(oval, startDeg, sweepDeg, false)
    val rotate = Matrix().apply { postRotate(rotationDeg, cx, cy) }
    segment.transform(rotate)
    path.addPath(segment)
}
