package com.lbzz.servicemanager.ui.components

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import com.lbzz.guard.components.WorkingOrbView
import com.lbzz.guard.components.FathomFonts
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomDuration
import com.lbzz.guard.components.FathomText
import com.lbzz.servicemanager.R

/**
 * 「工作过程」面板（照 OpenCode 安卓版的 Working 区搬过来）。
 *
 * 结构：
 * - 头部一排字：`已使用 7 个工具` + 尖角；没有球、没有状态词（"进行中"这类一律不显示）。
 * - 展开后是一个圆角底盘，逐条列工具：小图标 + 工具名（正文同字号，白色 Medium）+ 参数/命令（小一号灰字），
 *   每条只占一排，超出省略。
 * - 正在跑的那一条（最后一条）做透明度呼吸，表示还在动。
 *
 * 交互动画（照 OpenCode 的手感）：
 * - 高度走 260ms 减速曲线，同一条曲线里写入透明度；
 * - 各行按 18ms 级联上浮淡入（delay 依次累加），收起时整体淡出后再收高度；
 * - 尖角 220ms 旋转 90°。
 */
class ProcessPanelView @JvmOverloads constructor(
    context: Context,
    attrs: android.util.AttributeSet? = null,
) : LinearLayout(context, attrs) {

    /** 一条工具调用（图标资源、中文工具名、参数/命令、是否正在进行）。 */
    data class Row(val iconRes: Int, val name: String, val detail: String, val running: Boolean)

    private val orb = WorkingOrbView(context)
    private val header = LinearLayout(context)
    /** 头部文案槽：只有数字那一截做过渡，所以拆成「已使用 / 数字 / 个工具」三段 */
    private val headerSlot = FrameLayout(context)
    private val headerRow = LinearLayout(context)
    private val headerPrefix = TextView(context)
    private val headerNumSlot = FrameLayout(context)
    private val headerNum = TextView(context)
    private val headerNumGhost = TextView(context)
    private val headerSuffix = TextView(context)
    private val headerIdle = TextView(context)
    private val chevron = ImageView(context)
    private val card = LinearLayout(context)
    private val rows = LinearLayout(context)

    private var expanded = false

    /** 展开态变化回调（宿主用它把状态记回消息对象）。 */
    var onExpandedChange: ((Boolean) -> Unit)? = null
    private var rowsVersion = -1
    private var animator: ValueAnimator? = null
    /** 头部数字过渡的动画器：新的一次先取消旧的，避免两层停在半透明 */
    private var countAnim: ValueAnimator? = null
    private var maxBodyHeight = 0
    private var breathing: ValueAnimator? = null
    private var breathingTarget: View? = null
    /** 上次为多少行量过高度：行数没变、单行又是 maxLines=1，就不必每 tick 重新测量。 */
    private var measuredForRows = -1

    /** 一行工具视图的句柄：流式刷新只改文字/图标，不删掉重建（2026-11-13 性能审查）。 */
    private class RowView(
        val root: LinearLayout,
        val icon: ImageView,
        val name: TextView,
        val detail: TextView,
    )

    private val rowViews = ArrayList<RowView>(5)

    init {
        orientation = VERTICAL
        setPadding(0, 0, 0, 0)

        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.minimumHeight = dp(32)
        header.isClickable = true
        header.isFocusable = true
        header.contentDescription = "工作过程"
        // 整行都要能点：旧版这里用默认 wrap_content，头部宽度只等于右侧尖角，
        // 点文字部分没反应（"已使用的工具展不开"的根因）
        header.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

        // 头部左侧的点阵球（照 OpenCode 的 Working 行）：只有正在跑的过程才显示；
        // 已完成的历史过程不摆图标（2026-11-13 用户定：做完的窗口前面不要那个动态图标）。
        orb.layoutParams = LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) }
        orb.setMode(WorkingOrbView.Mode.Working)
        // 2026-12-02 用户定：过程窗口左侧只要点阵本身，不套玻璃球壳（球心辉光 + 边光）
        orb.setBare(true)
        orb.freeze()
        orb.visibility = GONE
        header.addView(orb)

        // 与聊天正文同档：过程窗口是正文的补充，不允许多出一号（2026-11-14 用户定）
        headerRow.orientation = HORIZONTAL
        headerRow.gravity = Gravity.CENTER_VERTICAL
        for (tv in arrayOf(headerPrefix, headerNum, headerNumGhost, headerSuffix, headerIdle)) {
            styleHeader(tv)
        }
        headerPrefix.text = "已使用"
        headerSuffix.text = "个工具"
        headerIdle.text = "正在准备…"
        // 数字两层叠在同一个槽里：旧值滑出、新值滑入，两侧的「已使用 / 个工具」不动
        for (tv in arrayOf(headerNum, headerNumGhost)) {
            tv.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
            headerNumSlot.addView(tv)
        }
        headerNumGhost.visibility = GONE
        headerNum.visibility = GONE
        headerNumSlot.visibility = GONE
        headerRow.addView(headerPrefix)
        headerRow.addView(
            headerNumSlot,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            },
        )
        headerRow.addView(headerSuffix)
        headerSlot.addView(
            headerRow,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        headerSlot.addView(
            headerIdle,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        headerIdle.visibility = GONE
        headerRow.visibility = GONE
        chevron.apply {
            setImageResource(R.drawable.ic_arrow_down)
            imageTintList = android.content.res.ColorStateList.valueOf(
                FathomColors.MutedDim.toArgb(),
            )
            rotation = -90f
            alpha = 0.85f
            layoutParams = LayoutParams(dp(16), dp(16)).apply { marginStart = dp(5) }
        }
        header.addView(headerSlot, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(chevron)
        header.setOnClickListener { toggle() }
        addView(header)

        card.orientation = VERTICAL
        // 底盘颜色跟着主题走（原生 View 取创建时的色，换主题要重建 Activity）
        card.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(FathomColors.CardInner.toArgb())
        }
        card.setPadding(dp(12), dp(6), dp(12), dp(6))
        card.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0)
        card.alpha = 0f
        card.addView(rows.apply { orientation = VERTICAL })
        addView(card)
    }

    /** 过程是否在跑：跑着才显示并转动点阵球；跑完连图标一起收起（不常驻动画、不留静态帧）。 */
    fun setRunning(running: Boolean) {
        if (running) {
            orb.visibility = VISIBLE
            orb.setMode(WorkingOrbView.Mode.Working)
            orb.setRunning(true)
        } else {
            orb.setRunning(false)
            orb.freeze()
            orb.visibility = GONE
        }
    }

    /** 头部文案：`已使用 N 个工具`（OpenCode 的 "Used N tools" 同款，不做状态词）。
     *
     *  只有数字那一截走「数字过渡」（与 Compose 那边的 AnimatedNumber 同一条口径）：
     *  旧数字按数值方向滑出淡掉、新数字从反方向顶上来；两侧的「已使用 / 个工具」原地不动。 */
    fun setCount(count: Int) {
        if (count <= 0) {
            // 「正在准备…」不是读数，直接换文案，不给它套滚动
            countAnim?.cancel()
            settleNumber()
            headerRow.visibility = GONE
            headerIdle.visibility = VISIBLE
            return
        }
        val to = count.toString()
        headerIdle.visibility = GONE
        headerRow.visibility = VISIBLE
        headerNumSlot.visibility = VISIBLE
        headerNum.visibility = VISIBLE
        val from = headerNum.text?.toString().orEmpty()
        if (from == to) return
        // 还没有旧数字（第一次落字）或还没量过高度：直接换，不播过渡
        if (from.isEmpty() || headerNum.height <= 0) {
            countAnim?.cancel()
            settleNumber()
            headerNum.text = to
            return
        }
        rollNumber(from, to)
    }

    private fun styleHeader(tv: TextView) {
        tv.textSize = FathomText.caption
        tv.setTextColor(FathomColors.Muted.toArgb())
        tv.letterSpacing = FathomText.trackingTight
        tv.maxLines = 1
    }

    /** 数值变大向下滚（新数字从下方进），变小向上滚；两串里有一串不是数就按"变大"处理。 */
    private fun rollNumber(from: String, to: String) {
        countAnim?.cancel()
        val rising = isRising(from, to)
        val h = headerNum.height.coerceAtLeast(dp(14)).toFloat()
        headerNumGhost.text = from
        headerNumGhost.visibility = VISIBLE
        headerNumGhost.alpha = 1f
        headerNumGhost.translationY = 0f
        headerNum.text = to
        headerNum.alpha = 0f
        headerNum.translationY = if (rising) h else -h
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FathomDuration.fade.toLong()
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                val p = it.animatedFraction
                headerNumGhost.translationY = (if (rising) -h else h) * p
                headerNumGhost.alpha = 1f - p
                headerNum.translationY = (if (rising) h else -h) * (1f - p)
                headerNum.alpha = p
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    settleNumber()
                }
            })
        }
        countAnim = anim
        anim.start()
    }

    /** 过渡收尾/取消都走这里：幽灵数字撤掉、当前数字复位，别让它停在半透明。 */
    private fun settleNumber() {
        headerNumGhost.visibility = GONE
        headerNumGhost.text = ""
        headerNumGhost.alpha = 1f
        headerNumGhost.translationY = 0f
        headerNum.alpha = 1f
        headerNum.translationY = 0f
    }

    private fun isRising(from: String, to: String): Boolean {
        val a = from.filter { it.isDigit() || it == '.' }.toDoubleOrNull() ?: return true
        val b = to.filter { it.isDigit() || it == '.' }.toDoubleOrNull() ?: return true
        return b >= a
    }

    fun setMaxBodyHeight(px: Int) {
        // 宿主每次绑定都会调一次，值没变就别重新量（5 行测量虽小，但流式每 240ms 一次）
        if (px == maxBodyHeight) return
        maxBodyHeight = px
        measuredForRows = -1
        if (expanded) setCardHeight(bodyHeight())
    }

    /** 改高度必须显式 requestLayout：直接给 layoutParams.height 赋值不会触发重新测量，
     *  展开动画看起来"点了没反应"就是这么来的（2026-11-13 根因）。 */
    private fun setCardHeight(px: Int) {
        val lp = card.layoutParams as LayoutParams
        if (lp.height == px) return
        lp.height = px
        card.layoutParams = lp
        card.requestLayout()
    }

    /** 换一批行：内容没变就不重建（流式刷新每 120ms 一次）。
     *
     * totalCount 是这条过程一共用过多少个工具（头部报总数），list 只放要展示的尾部几条：
     * 卡面高度有上限、又没有内部滚动，行数多了下面就被裁掉看不到（2026-11-13 用户报
     * "只能看前面十个、后面的看不到"）——所以只渲染最后 5 条。 */
    fun setRows(list: List<Row>, totalCount: Int = list.size) {
        // 面板自己也是可点的：头部那排字很窄，点偏一点也应该展开
        isClickable = true
        setOnClickListener { toggle() }
        val version = list.hashCode() * 31 + totalCount
        if (version == rowsVersion) return
        rowsVersion = version
        if (list.isEmpty()) {
            rows.removeAllViews()
            rowViews.clear()
            card.visibility = View.GONE
            setCount(0)
            if (expanded) collapseImmediate()
            return
        }
        card.visibility = View.VISIBLE
        setCount(totalCount)
        // 行视图复用：只补/减差额，已有行原地改字（旧版整组 removeAllViews + 重建，
        // 流式每 240ms 造十几个 View，是滚动与展开动画抖动的固定开销）。
        while (rowViews.size > list.size) {
            val old = rowViews.removeAt(rowViews.size - 1)
            rows.removeView(old.root)
        }
        for ((index, row) in list.withIndex()) {
            val holder = if (index < rowViews.size) rowViews[index] else newRow().also {
                rowViews.add(it)
                rows.addView(it.root)
            }
            bindRow(holder, row, index == list.lastIndex)
        }
        // 行数没变就不重新量高：工具行是 maxLines=1，文字变长变短都不会改变高度
        if (expanded && rowViews.size != measuredForRows) {
            measuredForRows = rowViews.size
            setCardHeight(bodyHeight())
        }
        // 收起时不跑呼吸：不可见的东西不该占帧预算
        startBreathing(expanded && list.lastOrNull()?.running == true)
    }

    /** 建一行视图（只在行数增加时调用一次，之后走 [bindRow] 原地更新）。 */
    private fun newRow(): RowView {
        val line = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5); bottomMargin = dp(5)
            }
        }
        val icon = ImageView(context).apply {
            imageTintList = android.content.res.ColorStateList.valueOf(
                FathomColors.MutedDim.toArgb(),
            )
            layoutParams = LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(9) }
        }
        val name = TextView(context).apply {
            // 工具名与聊天正文同字号，只靠白色 + Medium 区别于参数行（旧版 14sp 半粗，比聊天正文显大）
            textSize = FathomText.body
            setTextColor(FathomColors.White.toArgb())
            setTypeface(FathomFonts.sans)
            letterSpacing = FathomText.trackingTight
            maxLines = 1
        }
        val detail = TextView(context).apply {
            textSize = FathomText.caption
            setTextColor(FathomColors.Muted.toArgb())
            letterSpacing = FathomText.trackingTight
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        line.addView(icon)
        line.addView(name)
        line.addView(detail)
        return RowView(line, icon, name, detail)
    }

    /** 原地更新一行：图标没换就不重设，文字没变就不 setText（setText 会触发测量与重绘）。 */
    private fun bindRow(holder: RowView, row: Row, isLast: Boolean) {
        if (holder.icon.tag != row.iconRes) {
            holder.icon.setImageResource(row.iconRes)
            holder.icon.tag = row.iconRes
        }
        if (holder.name.text != row.name) holder.name.text = row.name
        val detail = if (row.detail.isBlank()) "" else " " + row.detail
        if (holder.detail.text != detail) holder.detail.text = detail
        holder.root.tag = isLast && row.running
        holder.root.alpha = 1f
        holder.root.translationY = 0f
    }

    /** 正在跑的那条呼吸：整行透明度 1→0.45→1，只跑一条，滚动时冻结。 */
    private fun startBreathing(on: Boolean) {
        if (!on) {
            breathing?.cancel(); breathing = null; breathingTarget = null
            return
        }
        val target = (0 until rows.childCount).map { rows.getChildAt(it) }.lastOrNull { it.tag == true }
            ?: return
        // 行视图是复用的，目标没变就沿用正在跑的呼吸，别每 240ms 重建一个动画器
        if (breathing != null && breathingTarget === target && breathing!!.isStarted) return
        breathing?.cancel()
        breathingTarget = target
        target.alpha = 1f
        breathing = ValueAnimator.ofFloat(1f, 0.42f).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                if (!WorkingOrbView.scrollPaused) target.alpha = it.animatedValue as Float
            }
            start()
        }
    }

    fun toggle() {
        if (expanded) collapse() else expand()
        onExpandedChange?.invoke(expanded)
    }

    /** 绑定时的初始态：直接设定、不播动画（回收复用后回到列表时不该自己展开一遍）。 */
    fun setExpandedState(value: Boolean) {
        if (value == expanded) return
        expanded = value
        chevron.rotation = if (value) 0f else -90f
        if (value) {
            setCardHeight(bodyHeight())
            card.alpha = 1f
            for (i in 0 until rows.childCount) {
                rows.getChildAt(i).alpha = 1f
                rows.getChildAt(i).translationY = 0f
            }
            startBreathing(rows.childCount > 0)
        } else {
            collapseImmediate()
        }
    }

    fun expand() {
        if (expanded) return
        expanded = true
        chevron.animate().rotation(0f).setDuration(220).start()
        val target = bodyHeight()
        animator?.cancel()
        animator = ValueAnimator.ofInt(0, target).apply {
            duration = 260
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener {
                val h = it.animatedValue as Int
                setCardHeight(h)
                card.alpha = (h.toFloat() / target.coerceAtLeast(1)).coerceIn(0f, 1f)
                // 各行级联上浮：越靠下的行越晚到位
                val progress = (h.toFloat() / target.coerceAtLeast(1)).coerceIn(0f, 1f)
                for (i in 0 until rows.childCount) {
                    val delay = i * 0.08f
                    val p = ((progress - delay) / (1f - delay).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
                    val v = rows.getChildAt(i)
                    v.alpha = if (v.tag == true) v.alpha else p
                    v.translationY = (1f - p) * dp(6)
                }
            }
            start()
        }
        startBreathing(rows.childCount > 0)
    }

    fun collapse() {
        if (!expanded) return
        expanded = false
        chevron.animate().rotation(-90f).setDuration(220).start()
        animator?.cancel()
        val start = (card.layoutParams as LayoutParams).height
        animator = ValueAnimator.ofInt(start, 0).apply {
            duration = 220
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                val h = it.animatedValue as Int
                setCardHeight(h)
                card.alpha = if (start <= 0) 0f else (h.toFloat() / start).coerceIn(0f, 1f)
                for (i in 0 until rows.childCount) {
                    val v = rows.getChildAt(i)
                    v.alpha = card.alpha
                    if (v.tag == true) v.alpha = card.alpha
                    v.translationY = 0f
                }
            }
            start()
        }
        breathing?.cancel(); breathing = null; breathingTarget = null
    }

    private fun collapseImmediate() {
        expanded = false
        setCardHeight(0)
        card.alpha = 0f
        chevron.rotation = -90f
    }

    fun isExpanded(): Boolean = expanded

    private fun bodyHeight(): Int {
        val w = width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        rows.measure(
            View.MeasureSpec.makeMeasureSpec(w - dp(24), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val content = rows.measuredHeight + dp(12)
        val fallback = dp(220)
        val h = if (content > dp(12)) content else fallback
        return if (maxBodyHeight > 0) h.coerceAtMost(maxBodyHeight) else h
    }

    override fun onDetachedFromWindow() {
        breathing?.cancel(); breathingTarget = null; animator?.cancel(); countAnim?.cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
