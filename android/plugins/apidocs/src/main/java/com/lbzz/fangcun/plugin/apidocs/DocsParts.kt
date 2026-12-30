package com.lbzz.fangcun.plugin.apidocs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDialog
import com.lbzz.guard.components.FathomDialogAction
import com.lbzz.guard.components.FathomSpace
import org.json.JSONArray
import org.json.JSONObject



/**
 * 接口清单的数据模型与共用小件（2026-11-15 收口）。
 *
 * 接口正文已经不在端上拼：守护把每条接口渲染成静态 md，页面用 DocArticle 渲染，
 * 这里只留「清单」（模块/路径/调用量）和调用记录弹窗、方法徽章。
 * 所有接口页面共用这一份，别再另建第二个接口详情渲染。
 */

internal data class ApiModule(val name: String, val routes: List<ApiRoute>)

internal data class ApiRoute(
    val method: String,
    val path: String,
    val purpose: String,
    val plane: String,
    val total: Int,
    val recent7: Int,
    val lastUsed: String,
    val recent: List<Pair<String, String>>,
    /** 守护那边的隧道开关状态：开了这条接口就能从外网直接调，关着只在本机回环可用。 */
    val tunnel: Boolean = false,
    /** 连接/自述入口固定开着（关了就再也连不回来），界面只显示不给切。 */
    val tunnelLocked: Boolean = false,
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
                    recent = recent,
                    tunnel = r.optBoolean("tunnel"),
                    tunnelLocked = r.optBoolean("tunnelLocked"),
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
    FathomDialog(
        onDismiss = onDismiss,
        title = route.key,
        titleMono = true,
        message = body,
        cancel = FathomDialogAction("关闭", tone = FathomButtonTone.Transparent, onClick = onDismiss),
    )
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

internal fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("接口", text))
}