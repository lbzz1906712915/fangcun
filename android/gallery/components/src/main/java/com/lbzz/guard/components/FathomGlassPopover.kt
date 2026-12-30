package com.lbzz.guard.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** 进出场时沿锚点方向的那一小段位移：8dp，多了就成了"飞进来"。 */
private val PopoverSlide = 8.dp

/**
 * 就地玻璃浮层（组件库唯一口径）：位置由调用点算好，传 [offset] 进来，铺一层玻璃板装内容。
 *
 * 与 [FathomMenu]、[FathomPopupActions] 的分工：那两个自己带锚点、按锚点算位置；
 * 这个不管锚点，只负责「进出场动画 + 点外部收起 + 玻璃底」，给内容完全自定义的浮层用
 * （模型选择面板、思考档位面板这类紧贴某一颗字的浮层）。
 *
 * 进出场就是淡入淡出 + 一小段位移：透明度走 [Motion.fade]（160ms tween），位移走
 * [Motion.spatial] 弹簧 8dp，展开从锚点方向滑到位、收起沿原路滑回并淡掉，跑完才摘浮层。
 * 不缩放、不弹簧改高度：这两样在玻璃上都会把圆角和模糊拖出细节，看着一顿一顿的。
 *
 * **玻璃照旧是真模糊，但模糊强度跟着淡入淡出一起收**（`blurStrength = 进度`）：Haze 糊底
 * 不跟着整层 `alpha` 淡，只压 `alpha` 会先剩一块**方角**糊底（2026-11-26 用户连报两次
 * 「先变成没有圆角的玻璃面板」）。半径收到 0 时糊底就等于背景本身，一点痕迹都没有。
 *
 * **玻璃和内容必须分层**：玻璃只做位移（`graphicsLayer` 不带 alpha），内容单独一层淡。
 * 只要整块套了 `alpha` 就成了离屏图层，糊底会丢掉这一层的圆角裁剪、露出方角
 * （2026-12-02 用户报「模型选择器的玻璃弹窗框仍然有拆切问题」）。内容那层的离屏没关系——
 * 玻璃的 backdrop 节点不在它里面。
 *
 * 宽高不在这里定：想要多宽、要不要限高，都由调用点写进 [modifier]（宽度、heightIn）。
 * [open] 由宿主持有；逐帧只改绘制属性，不在组合期读动画值，也不触发重量。
 */
@Composable
fun FathomGlassPopover(
    open: Boolean,
    onDismiss: () -> Unit,
    offset: IntOffset,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(FathomRadius.card),
    /** 玻璃背后加磨砂模糊（同 FathomGlassSurface.frosted）；默认磨砂模糊，透明玻璃传 false。 */
    frosted: Boolean = FathomGlass.frostedDefault,
    /**
     * 展开那一下要不要震。默认震：面板是被点开出来的，手里得有一点"开了"的回执
     * （2026-11-28 用户定）。对象是纯程序化弹出（首屏自动展开一类）时传 false。
     */
    openHaptic: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    // 收起要先把动画跑完再摘浮层，不能一关就消失
    var mounted by remember { mutableStateOf(open) }
    // 两个进度分开：透明度只走短 tween，位移走弹簧；合成一个弹簧会让透明度带一点回弹
    val fade = remember { Animatable(if (open) 1f else 0f) }
    val slide = remember { Animatable(if (open) 0f else 1f) }
    val view = LocalView.current
    // 触觉只在"由收起到展开"这一下出：首次组合就是开的（首屏自动展开）不震，
    // 也不重复震——宿主导了别的触觉时由它传 openHaptic = false
    var announced by remember { mutableStateOf(open) }

    LaunchedEffect(open) {
        if (open) {
            if (openHaptic && !announced) Haptics.tap(view)
            announced = true
            mounted = true
            // 两段并行跑：透明度和位移各自独立，串起来会变成"先亮完再滑"，多等一倍时长
            coroutineScope {
                launch { fade.animateTo(1f, Motion.fade) }
                launch { slide.animateTo(0f, Motion.spatial) }
            }
        } else if (mounted) {
            announced = false
            coroutineScope {
                launch { fade.animateTo(0f, Motion.fade) }
                launch { slide.animateTo(1f, Motion.spatial) }
            }
            mounted = false
        }
    }

    if (mounted) {
        // 浮层是一块独立玻璃面板：即使从玻璃里的控件弹出，也重新作为外层玻璃渲染。
        CompositionLocalProvider(LocalFathomInsideGlass provides false) {
            Box(Modifier.fillMaxSize()) {
                // 垫层只接点击、不着色：点面板外任一位置收起
                Box(
                    Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        ),
                )
                // 玻璃和内容分成两层兄弟：玻璃那层只做位移（不套透明度），内容单独一层淡。
                // 反过来把整块（玻璃 + 内容）套一个 alpha 就会出问题：那是一个离屏图层，
                // 系统合成器画 backdrop 糊底时会丢掉这一层的圆角裁剪，露出方角
                // （2026-12-02 用户报「模型选择器的玻璃弹窗框仍然有拆切问题」）。
                Box(
                    modifier
                        .offset { offset }
                        // 展开方向是"从锚点那边滑过来"：收起位往上（更贴锚点）偏 8dp
                        .graphicsLayer { translationY = -PopoverSlide.toPx() * slide.value },
                ) {
                    FathomGlassSurface(
                        modifier = Modifier.matchParentSize(),
                        shape = shape,
                        frosted = frosted,
                        // 糊底不跟着层透明度走，只能靠半径一起收（见类注释）
                        blurStrength = { fade.value },
                        fade = { fade.value },
                        fallback = FathomColors.Panel,
                        content = {},
                    )
                    // 内容在浮层玻璃内部：不再叠玻璃，也不铺不透明容器底
                    CompositionLocalProvider(LocalFathomInsideGlass provides true) {
                        // 内容自己这一层可以放心套透明度：它不在玻璃那层的图层里，裁不到糊底
                        Box(Modifier.graphicsLayer { alpha = fade.value }) {
                            content()
                        }
                    }
                }
            }
        }
    }
}
