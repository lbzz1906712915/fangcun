package com.lbzz.servicemanager.ui.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomRadius
import com.lbzz.guard.components.FathomSpace
import com.lbzz.guard.components.FathomButton
import com.lbzz.guard.components.FathomButtonTone
import com.lbzz.servicemanager.ui.components.GuardSubPage
import com.lbzz.servicemanager.ui.data.GuardApi
import com.lbzz.servicemanager.ui.data.FathomParam
import com.lbzz.servicemanager.ui.data.GuardTool
import com.lbzz.servicemanager.ui.data.JsonEndpoint
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 服务端工具表单页（原 `showToolForm` 的 AlertDialog）。
 *
 * 口径照旧：
 * - 控件由清单声明自动生成（select / slider / text / textarea），默认值预填、必填只卡文本类；
 * - 提交调该工具自己的 endpoint（GET 不带 body，其余按 JSON 提交）；
 * - 结果就地显示在表单下方，状态以真实回包为准，回包带 url 就出播放器（见 ToolResultList）。
 *
 * 一页里"表单在上、结果在下"，与旧弹窗里表单后面紧跟结果区是同一顺序，
 * 页头返回等价旧的「关闭」按钮。
 */
@Composable
fun ToolFormScreen(
    tool: GuardTool,
    endpoint: JsonEndpoint,
    params: List<FathomParam>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insetTop: Boolean = true,
) {
    // 文本/下拉取值：初始化即预填默认值（下拉取不到默认值时落第一项，与旧 Spinner 一致）
    val textValues = remember(params) {
        mutableStateMapOf<String, String>().apply {
            params.forEach { p ->
                when (p.type) {
                    "slider" -> Unit
                    "select" -> put(
                        p.key,
                        p.options.firstOrNull { it.value == p.default }?.value
                            ?: p.options.firstOrNull()?.value.orEmpty(),
                    )
                    else -> put(p.key, p.default)
                }
            }
        }
    }
    // 滑条取值：存档位下标，值 = min + 下标 × step，避免浮点长尾（旧 SeekBar 同一算法）
    val sliderIndex = remember(params) {
        mutableStateMapOf<String, Int>().apply {
            params.filter { it.type == "slider" }.forEach { put(it.key, SliderAxis.of(it).defaultIndex) }
        }
    }
    var result by remember { mutableStateOf<ToolResultState>(ToolResultState.Idle) }
    var submitting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (submitting) return
        if (endpoint.path.isBlank()) {
            result = ToolResultState.Failed("清单缺少执行端点")
            return
        }
        // 必填只卡文本类，与旧弹窗同一口径（select / slider 永远有值）
        val missing = params.any { p ->
            p.required && p.type != "select" && p.type != "slider" &&
                textValues[p.key].orEmpty().isBlank()
        }
        if (missing) {
            result = ToolResultState.Failed("必填项还没填")
            return
        }
        val body = JSONObject()
        params.forEach { p ->
            when (p.type) {
                "select" -> {
                    // 没有选项声明的下拉无从取值，旧实现同样跳过这个 key
                    if (p.options.isNotEmpty()) body.put(p.key, textValues[p.key].orEmpty())
                }
                "slider" -> body.put(p.key, SliderAxis.of(p).value(sliderIndex[p.key] ?: 0))
                else -> body.put(p.key, textValues[p.key].orEmpty().trim())
            }
        }
        val method = endpoint.method.uppercase()
        submitting = true
        result = ToolResultState.Busy
        scope.launch {
            try {
                // 读超时给足 130 秒（音色合成实测 10-30 秒、守护侧硬上限 120 秒）
                val resp = GuardApi.json(
                    path = endpoint.path,
                    method = method,
                    body = if (method == "GET") null else body.toString(),
                    readTimeoutMs = 130_000,
                )
                result = ToolResultState.Done(
                    seconds = resp.opt("seconds")?.takeIf { it != JSONObject.NULL }?.toString(),
                    audioUrl = resp.optString("url"),
                )
            } catch (e: Exception) {
                result = ToolResultState.Failed(e.message ?: "执行失败")
            } finally {
                submitting = false
            }
        }
    }

    // 无参数工具：旧外壳点开即执行，这里进页就提交一次
    var autoSubmitted by remember(params) { mutableStateOf(false) }
    LaunchedEffect(params) {
        if (params.isEmpty() && !autoSubmitted) {
            autoSubmitted = true
            submit()
        }
    }

    GuardSubPage(
        title = tool.name,
        onBack = onBack,
        modifier = modifier,
        insetTop = insetTop,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = FathomSpace.pageEdge,
                    top = FathomSpace.xs,
                    end = FathomSpace.pageEdge,
                    bottom = FathomSpace.xxl,
                ),
        ) {
            params.forEach { p ->
                ParamLabel(p)
                when (p.type) {
                    "select" -> SelectInput(p, textValues[p.key].orEmpty()) { textValues[p.key] = it }
                    "slider" -> SliderInput(p, sliderIndex[p.key] ?: 0) { sliderIndex[p.key] = it }
                    "textarea" -> TextInput(textValues[p.key].orEmpty(), multiline = true) {
                        textValues[p.key] = it
                    }
                    else -> TextInput(textValues[p.key].orEmpty(), multiline = false) {
                        textValues[p.key] = it
                    }
                }
            }
            ToolResultList(result, Modifier.fillMaxWidth())
            Row(
                Modifier.fillMaxWidth().padding(top = FathomSpace.xl),
                horizontalArrangement = Arrangement.spacedBy(FathomSpace.sm),
            ) {
                FathomButton(
                    text = "执行",
                    onClick = { submit() },
                    modifier = Modifier.weight(1f),
                    tone = FathomButtonTone.Primary,
                    enabled = !submitting,
                )
                FathomButton(
                    text = "关闭",
                    onClick = onBack,
                    modifier = Modifier.weight(1f),
                    tone = FathomButtonTone.Ghost,
                )
            }
        }
    }
}

/** 参数标题：必填项后面缀「（必填）」，其余原样（旧弹窗同一文案）。 */
@Composable
private fun ParamLabel(p: FathomParam) {
    Text(
        text = if (p.required) "${p.label}（必填）" else p.label,
        style = MaterialTheme.typography.labelMedium,
        color = FathomColors.MutedDim,
        modifier = Modifier.padding(top = FathomSpace.sm, bottom = FathomSpace.xs),
    )
}

/** 文本 / 多行文本：深底圆角输入框，外观对齐旧 `bg_input`（#111 + 12dp 圆角）。 */
@Composable
private fun TextInput(
    value: String,
    multiline: Boolean,
    onValue: (String) -> Unit,
) {
    BasicTextField(
        value = value,
        onValueChange = onValue,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = FathomColors.White),
        cursorBrush = SolidColor(FathomColors.Accent),
        singleLine = !multiline,
        minLines = if (multiline) TEXTAREA_MIN_LINES else 1,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FathomRadius.row))
            .background(FathomColors.PanelDark)
            .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.md),
    )
}

/** 下拉：点整行展开选项，选中项用强调色标出（替代旧 Spinner）。 */
@Composable
private fun SelectInput(p: FathomParam, value: String, onValue: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val current = p.options.firstOrNull { it.value == value }
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(FathomRadius.row))
                .background(FathomColors.PanelDark)
                .clickable(role = Role.Button) { expanded = true }
                .padding(horizontal = FathomSpace.lg, vertical = FathomSpace.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = current?.label ?: value,
                style = MaterialTheme.typography.bodyMedium,
                color = FathomColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("▾", style = MaterialTheme.typography.bodySmall, color = FathomColors.Muted)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = FathomColors.Card,
        ) {
            p.options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (option.value == value) FathomColors.Accent else FathomColors.White,
                        )
                    },
                    onClick = {
                        onValue(option.value)
                        expanded = false
                    },
                )
            }
        }
    }
}

/** 滑条：上一行当前值（去掉浮点长尾），下面按 step 分档拖动（替代旧 SeekBar）。 */
@Composable
private fun SliderInput(p: FathomParam, index: Int, onIndex: (Int) -> Unit) {
    val axis = remember(p) { SliderAxis.of(p) }
    Text(
        text = fmtSlider(axis.value(index)),
        style = MaterialTheme.typography.bodyMedium,
        color = FathomColors.White,
    )
    Slider(
        value = index.coerceIn(0, axis.steps).toFloat(),
        onValueChange = { onIndex(it.roundToInt()) },
        valueRange = 0f..axis.steps.toFloat(),
        colors = SliderDefaults.colors(
            thumbColor = FathomColors.Accent,
            activeTrackColor = FathomColors.Accent,
            inactiveTrackColor = FathomColors.Track,
        ),
    )
}

/** 滑条档位：值 = min + 下标 × step，档数 = (max-min)/step（旧 SeekBar 同一算法，至少一档）。 */
private class SliderAxis(
    private val min: Double,
    private val step: Double,
    val steps: Int,
    val defaultIndex: Int,
) {
    fun value(index: Int): Double = min + index.coerceIn(0, steps) * step

    companion object {
        fun of(p: FathomParam): SliderAxis {
            val lo = p.min
            val hi = if (p.max > lo) p.max else lo + 1.0
            val step = p.step.takeIf { it > 0 } ?: 0.1
            val steps = ((hi - lo) / step).toInt().coerceAtLeast(1)
            val defaultIndex = ((p.default.toDoubleOrNull() ?: lo) - lo).div(step).toInt().coerceIn(0, steps)
            return SliderAxis(lo, step, steps, defaultIndex)
        }
    }
}

/** 滑条当前值展示：去掉浮点长尾（0.5 / 1 / 2），与旧 `fmtSlider` 一致。 */
private fun fmtSlider(v: Double): String =
    String.format(Locale.US, "%.4f", v).trimEnd('0').trimEnd('.').ifBlank { "0" }

/** 多行输入的最小行数（旧 EditText minLines = 3）。 */
private const val TEXTAREA_MIN_LINES = 3
