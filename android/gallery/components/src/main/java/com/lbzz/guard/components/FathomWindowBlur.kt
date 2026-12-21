package com.lbzz.guard.components

import android.content.Context
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

/**
 * 独立窗口（Popup / Dialog 里的浮层）的真模糊：窗口级「模糊身后」。
 *
 * [FathomGlassSurface] 走的是**同一窗口内**的 Haze source，采不到独立窗口外那一层；
 * 菜单这类放在 Popup 里的浮层用它只会剩一块方角空底（2026-11-26 用户连报两次）。
 * Android 12（API 31）起系统另给了窗口级的路子：给窗口置
 * `FLAG_BLUR_BEHIND` + `blurBehindRadius`，由系统合成器把这块窗口**后面的真实画面**糊掉，
 * 窗口自己不铺底就行——这是独立窗口里唯一能真玻璃化的做法。
 *
 * 系统可能整机没开跨窗口模糊（部分厂商默认关掉），所以调用点必须先问 [canBlur]：
 * 不给就把不透明白面铺回去，别给用户一块透明空板。
 */
internal object FathomWindowBlur {

    /** 能不能用：系统版本够 + 这台机器开着跨窗口模糊。 */
    fun canBlur(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val wm = context.getSystemService(WindowManager::class.java) ?: return false
        return runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)
    }

    /**
     * 改当前窗口的模糊身后半径（0 = 关掉）。窗口参数只有独立窗口那条路拿得到：
     * 视图的 root 就是这块窗口的内容根，系统把那份 [WindowManager.LayoutParams]
     * 设成了它的 layoutParams，所以改完 `updateViewLayout` 就是改这个窗口本身。
     *
     * @return 真改到了才算 true：视图还没挂上窗口时返回 false，调用方重试几帧。
     */
    fun apply(view: View, radiusPx: Int): Boolean {
        val root = view.rootView ?: return false
        val params = root.layoutParams as? WindowManager.LayoutParams ?: return false
        val manager = view.context.getSystemService(WindowManager::class.java) ?: return false
        return runCatching {
            if (radiusPx <= 0) {
                params.flags = params.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            } else {
                params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                params.blurBehindRadius = radiusPx
            }
            manager.updateViewLayout(root, params)
            true
        }.getOrDefault(false)
    }

    /**
     * 动画进度（0..1）→ 窗口模糊半径的像素档。半径必须跟着进度收，不能只压整层 alpha：
     * alpha 作用不到合成器画的那层糊底，收到一半会先剩一块方角糊底
     * （同 [FathomGlassSurface] 的 `blurStrength`）。每次改半径都要走一次
     * `updateViewLayout`，所以量化到 1/8 档，别让动画每帧都推一次窗口参数。
     */
    fun radiusSteps(maxPx: Int, progress: Float): Int {
        if (maxPx <= 0) return 0
        val raw = maxPx * progress.coerceIn(0f, 1f)
        if (raw < 1f) return 0
        return (raw / maxPx * 8f).roundToInt().coerceIn(1, 8) * maxPx / 8
    }

    /** 浮层默认的窗口模糊半径：与抽屉同一档厚磨砂。 */
    val defaultRadius: Dp = 22.dp
}

/**
 * 把窗口级模糊挂到当前浮层所在的窗口上，半径按 [progress]（0..1）跟着淡入淡出收放。
 *
 * 只在 Popup / Dialog 自己那块窗口里有用（组件库内部用，页面别直接调）。
 * 返回**这一帧是不是真的糊上了**：调用点按它决定要不要铺不透明底——
 * 窗口不是独立窗口、视图还没挂上、厂商关了跨窗口模糊时返回 false，
 * 那时把实色面铺回去，别给用户一块透明空板。
 *
 * 离开组合时把模糊一并关掉，不留糊着的残影。
 */
@Composable
internal fun FathomPopupWindowBlur(
    radius: Dp = FathomWindowBlur.defaultRadius,
    progress: () -> Float,
): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val context = LocalContext.current
    if (!remember(context) { FathomWindowBlur.canBlur(context) }) return false
    val view = LocalView.current
    val maxPx = with(LocalDensity.current) { radius.roundToPx() }
    val latest = rememberUpdatedState(progress)
    // 真糊上了没有：由窗口调用结果回填，调用点据此决定玻璃是"透"还是"实"。
    var applied by remember(view) { mutableStateOf(false) }
    // 首次组合时这块 Popup 的内容还没挂进窗口（layoutParams 还不是窗口参数），
    // 得等 attach 之后再挂模糊，所以把「挂上了没有」当状态跟着走。
    var attached by remember(view) { mutableStateOf(view.isAttachedToWindow) }
    DisposableEffect(view) {
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                attached = true
            }

            override fun onViewDetachedFromWindow(v: View) {
                attached = false
            }
        }
        view.addOnAttachStateChangeListener(listener)
        onDispose {
            view.removeOnAttachStateChangeListener(listener)
            FathomWindowBlur.apply(view, 0)
        }
    }
    LaunchedEffect(view, maxPx, attached) {
        if (!attached) return@LaunchedEffect
        snapshotFlow { FathomWindowBlur.radiusSteps(maxPx, latest.value()) }
            .distinctUntilChanged()
            .collect { radiusPx ->
                val ok = FathomWindowBlur.apply(view, radiusPx)
                // 粘住不发散：一旦真糊上过，这一块浮层就按"有糊底"排版，别让实底在
                // 动画中途闪一下又撤掉；半径收到 0 只是按计划收，不回退成失败。
                if (ok && radiusPx > 0 && !applied) applied = true
            }
    }
    return applied
}
