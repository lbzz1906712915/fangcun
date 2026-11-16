package com.lbzz.componentlibrary.docs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import org.json.JSONArray
import org.json.JSONObject

/**
 * 接口清单的数据模型与共用小件（2026-11-15 收口）。
 *
 * 接口正文已经不在端上拼：守护把每条接口渲染成静态 md，页面用 DocArticle 渲染，
 * 这里只留「清单」（模块/路径/热度/调用量）和调用记录弹窗、方法徽章、热度色档。
 * 所有接口页面共用这一份，别再另建第二个接口详情渲染。
 */

internal data class ApiModule(val name: String, val routes: List<ApiRoute>)

/**
 * 从搜索结果点开接口时要定位的那一条：模块名 + 方法 + 路径。
 * 与菜单「接口」页同一个页面、同一份正文（`/api/v1/api-docs/md`），不是搜索片段。
 */
internal data class ApiTarget(val module: String, val method: String, val path: String)

internal data class ApiRoute(
    val method: String,
    val path: String,
    val purpose: String,
    val plane: String,
    val total: Int,
    val recent7: Int,
    val lastUsed: String,
    val heat: Float,
    val recent: List<Pair<String, String>>,
) {
    val key: String get() = "$method $path"
}

internal fun parseApiDocs(root: JSONObject): List<ApiModule> {
    val arr = root.optJSONArray("modules") ?: JSONArray()
    val out = ArrayList<ApiModule>(arr.length())
    for (i in 0 until arr.length()) {
        val m = arr.optJSONObject(i) ?: continue
        val raw = m.optJSONArray("routes") ?: JSONArray()
        val routes = ArrayList<ApiRoute>(raw.length())
        for (j in 0 until raw.length()) {
            val r = raw.optJSONObject(j) ?: continue
            val recentArr = r.optJSONArray("recent") ?: JSONArray()
            val recent = ArrayList<Pair<String, String>>(recentArr.length())
            for (k in 0 until recentArr.length()) {
                val o = recentArr.optJSONObject(k) ?: continue
                recent.add(o.optString("at") to o.optString("src"))
            }
            routes.add(
                ApiRoute(
                    method = r.optString("method").uppercase(),
                    path = r.optString("path"),
                    purpose = r.optString("purpose"),
                    plane = if (r.optString("plane") == "tools") "工具面" else "管理面",
                    total = r.optInt("total"),
                    recent7 = r.optInt("recent7"),
                    lastUsed = if (r.isNull("lastUsed")) "从没调过" else r.optString("lastUsed"),
                    heat = r.optDouble("heat", 0.0).toFloat(),
                    recent = recent,
                ),
            )
        }
        out.add(ApiModule(m.optString("name"), routes))
    }
    return out
}

@Composable
internal fun ApiCallsDialog(route: ApiRoute, onDismiss: () -> Unit) {
    val body = if (route.recent.isEmpty()) {
        "还没有调用记录\n（守护重启后开始计数，调用过就会出现在这里）"
    } else {
        buildString {
            route.recent.forEach { (at, src) -> append("$at · $src\n") }
            if (route.total > route.recent.size) append("… 累计 ${route.total} 次，只展示最近 ${route.recent.size} 笔")
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(route.key, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FathomFonts.Mono), color = FathomColors.White) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium, color = FathomColors.FgSoft) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭", color = FathomColors.Accent) } },
        containerColor = FathomColors.Card,
    )
}

@Composable
internal fun HeatDot(heat: Float) {
    Box(
        Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(heatColor(heat)),
    )
    Spacer(Modifier.width(FathomSpace.sm))
}

@Composable
internal fun MethodBadge(method: String) {
    val (bg, fg) = when (method) {
        "GET" -> FathomColors.Accent to FathomColors.AccentInk
        "POST" -> FathomColors.Green to FathomColors.GreenInk
        "DELETE", "PUT", "PATCH" -> FathomColors.Red to FathomColors.RedSoft
        else -> FathomColors.Muted to FathomColors.Bg
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .padding(horizontal = FathomSpace.sm, vertical = 2.dp),
    ) {
        Text(
            text = method,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
        )
    }
}

/** 热度六档（股市口径），与旧外壳 heatStops 同色。 */
private fun heatLevel(heat: Float): Int = when {
    heat < 0.12f -> 0
    heat < 0.30f -> 1
    heat < 0.50f -> 2
    heat < 0.70f -> 3
    heat < 0.86f -> 4
    else -> 5
}

private val heatNames = arrayOf("冰点", "过冷", "微冷", "微热", "过热", "沸点")

internal fun heatLabel(heat: Float): String = heatNames[heatLevel(heat)]

internal fun heatColor(heat: Float): Color = when (heatLevel(heat)) {
    0 -> FathomColors.HeatIce
    1 -> FathomColors.HeatCold
    2 -> FathomColors.HeatCool
    3 -> FathomColors.HeatWarm
    4 -> FathomColors.HeatHot
    else -> FathomColors.HeatBoil
}

internal fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("接口", text))
}
