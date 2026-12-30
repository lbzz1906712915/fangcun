package com.lbzz.guard.components.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.AttributeSet
import android.util.LruCache
import android.view.Choreographer
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.floor

/** 逐页 PDF 容器：每页按屏宽自适应，渲染带位图缓存，避免一次性把所有页加载进内存造成 OOM 闪退。 */
class PdfPageView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val bgPaint = Paint().apply { color = Color.WHITE }
    private var userScale = 1f
    private var translateX = 0f
    private var translateY = 0f
    private var focusX = 0f
    private var focusY = 0f
    private val scaleDetector = ScaleGestureDetector(context, ScaleListener())
    private val gestureDetector = GestureDetector(context, GestureListener())
    private val pageSpacing = (4 * resources.displayMetrics.density)
    // 惯性：松手后按速度继续滚，撞到头尾或速度耗尽才停
    private val velocityTracker = VelocityTracker.obtain()
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat()
    // 力度很大的甩动要能连着翻很多页：上限放到系统默认的三倍
    private val maxFlingVelocity = (ViewConfiguration.get(context).scaledMaximumFlingVelocity * 3).toFloat()
    private var flingVelocityY = 0f
    private var flingLastNanos = 0L
    private var gestureScaled = false
    private val flingFrame = Choreographer.FrameCallback { nanos -> stepFling(nanos) }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "PdfPageView-IO").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    // 位图缓存：按页号复用，容量与窗口大小对齐（preloadRadius*2+1 = 3），仅做"页号→bitmap"查表，不在这里 recycle：
// recycle 由 ensureLoadedAround iterator.remove 完 BitmapCache 后随 loadedPages.remove 同步释放，保证 loadedPages 还引用时不会被提前回收
    private val bitmapCache = object : LruCache<Int, Bitmap>(3) {
        override fun sizeOf(key: Int, value: Bitmap): Int = 1
        override fun entryRemoved(evicted: Boolean, key: Int, oldValue: Bitmap, newValue: Bitmap?) {
            // 不 recycle：loadedPages 可能仍持有引用；recycle 时机由 ensureLoadedAround 显式控制
        }
    }
    // 当前已加载的页号集合；按页号升序保存位图
    private val loadedPages = LinkedHashMap<Int, Bitmap>()
    // onDraw 逐帧复用，避免每页每帧 new RectF
    private val pageRect = RectF()
    private val pageBitmapRect = RectF()
    // 文档元信息
    private var pageCount: Int = 0
    private var pageWidth: Int = 0
    private var pageHeight: Int = 0
    private var source: PageSource? = null
    // 节流：滚动到哪里要预渲染前几页和后几页
    private var lastRenderTriggerY = 0f
    private var lastReportedPage = -1
    // 默认先渲染首页，并按"视口可见 + 上下预热"两屏
    private val preloadRadius = 2
    // 渲染任务合并：避免在拖动过程中反复 openPage
    private val pendingRenders = HashSet<Int>()
    /** 当前可视中心页（0 基）；外部 UI（页码 chip）需要时调用 */
    var currentPageIndex: Int = 0
        private set
    var currentPageCount: Int = 0
        private set
    /** 滚动停止 / 翻页完成时回调，参数是 1 基页号；外部绑定页码显示与编辑跳转 */
    var onPageChanged: ((Int) -> Unit)? = null

    // 页码 chip：悬浮在 PDF 之上，TextView ↔ EditText 切换做"点击编辑跳转"
    private val pageChip: TextView
    private val pageJump: EditText
    // 停手超过 1 秒就收起：滑动、缩放、点按都会把它叫出来并重新计时；正在输入页码时不收
    private val hideChipRunnable = Runnable {
        if (pageJump.visibility != View.VISIBLE) pageChip.visibility = View.GONE
    }

    init {
        setWillNotDraw(false)
        isClickable = true; isFocusable = true
        val density = resources.displayMetrics.density
        val padV = (10 * density).toInt()
        val padH = (14 * density).toInt()
        val chipBg = Color.argb(170, 0, 0, 0)
        pageChip = TextView(context).apply {
            setTextColor(Color.parseColor("#EAF0F6"))
            setBackgroundColor(chipBg)
            setPadding(padH, padV, padH, padV)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            isClickable = true
            isFocusable = true
            setOnClickListener { enterJumpMode() }
        }
        pageJump = EditText(context).apply {
            setTextColor(Color.parseColor("#EAF0F6"))
            setBackgroundColor(chipBg)
            setPadding(padH, padV, padH, padV)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_NUMBER
            imeOptions = EditorInfo.IME_ACTION_DONE
            visibility = View.GONE
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_NEXT) {
                    commitJump(); true
                } else false
            }
            setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) commitJump() }
        }
        val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = (12 * density).toInt()
        }
        addView(pageChip, lp)
        addView(pageJump, lp)
        pageChip.visibility = View.GONE
        pageJump.visibility = View.GONE
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun enterJumpMode() {
        if (currentPageCount <= 0) return
        mainHandler.removeCallbacks(hideChipRunnable)
        pageJump.setText((currentPageIndex + 1).toString())
        pageJump.visibility = View.VISIBLE
        pageChip.visibility = View.GONE
        pageJump.requestFocus()
        pageJump.selectAll()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(pageJump, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun commitJump() {
        if (pageJump.visibility != View.VISIBLE) return
        val n = pageJump.text.toString().trim().toIntOrNull()
        pageJump.visibility = View.GONE
        pageJump.clearFocus()
        pageChip.visibility = View.VISIBLE
        val current = currentPageIndex + 1
        if (n != null && n != current && n in 1..currentPageCount) jumpToPage(n)
        // 退出编辑收键盘
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(pageJump.windowToken, 0)
        renderPageChip()
    }

    private fun renderPageChip() {
        mainHandler.removeCallbacks(hideChipRunnable)
        if (currentPageCount <= 0) {
            pageChip.visibility = View.GONE
            return
        }
        // 正在输入页码：chip 让位给输入框，也不计时
        if (pageJump.visibility == View.VISIBLE) return
        pageChip.text = " ${currentPageIndex + 1} / ${currentPageCount} 页 "
        pageChip.visibility = View.VISIBLE
        mainHandler.postDelayed(hideChipRunnable, CHIP_HIDE_DELAY_MS)
    }

    /** 上层传一个能异步按页号取位图的数据源。 */
    fun interface PageSource {
        /** 在工作线程回调；返回 null 表示该页渲染失败（占位）。 */
        fun load(index: Int, targetWidth: Int, callback: (Bitmap?) -> Unit)
    }

    fun setSource(source: PageSource, pageCount: Int, pageWidth: Int, pageHeight: Int) {
        this.source = source
        this.pageCount = pageCount
        this.pageWidth = pageWidth
        this.pageHeight = pageHeight
        currentPageCount = pageCount
        currentPageIndex = 0
        lastReportedPage = -1
        ensureLoadedAround(currentCenterPage())
        renderPageChip()
    }

    /** 切到新文档前调用：清空缓存与状态。 */
    fun reset() {
        cancelFling()
        cancelPending()
        bitmapCache.evictAll()
        loadedPages.clear()
        source = null
        pageCount = 0; pageWidth = 0; pageHeight = 0
        userScale = 1f; translateX = 0f; translateY = 0f
        lastRenderTriggerY = 0f
        currentPageIndex = 0; currentPageCount = 0
        lastReportedPage = -1
        pageChip.visibility = View.GONE
        pageJump.visibility = View.GONE
        renderPageChip()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clampOffset()
        ensureLoadedAround(currentCenterPage())
        invalidate()
    }

    /** 缩放时把每页重新居中，避免缩放围绕焦点后停在偏右。 */
    private fun recenter() {
        val viewportWidth = width.toFloat()
        val perPageBase = viewportWidth / pageWidth
        val scale = perPageBase * userScale
        val scaledW = pageWidth * scale
        if (scaledW <= viewportWidth) translateX = 0f
        val contentH = totalContentHeight()
        val viewH = height.toFloat()
        if (contentH <= viewH) translateY = 0f
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelFling()
        mainHandler.removeCallbacks(hideChipRunnable)
        cancelPending()
        ioExecutor.shutdownNow()
    }

    private fun cancelPending() {
        pendingRenders.clear()
    }

    private fun cancelFling() {
        flingVelocityY = 0f
        Choreographer.getInstance().removeFrameCallback(flingFrame)
    }

    /** 停稳：把偏移夹回合法范围、页码与预热对齐到最终位置。 */
    private fun settle() {
        clampOffset()
        val center = currentCenterPage()
        currentPageIndex = center
        ensureLoadedAround(center)
        reportPageIfChanged()
        renderPageChip()
        invalidate()
    }

    private fun stopFling() {
        if (flingVelocityY == 0f) return
        cancelFling()
        settle()
    }

    private fun startFling(velocityY: Float) {
        val v = velocityY.coerceIn(-maxFlingVelocity, maxFlingVelocity)
        if (kotlin.math.abs(v) < minFlingVelocity) return
        flingVelocityY = v
        flingLastNanos = 0L
        Choreographer.getInstance().removeFrameCallback(flingFrame)
        Choreographer.getInstance().postFrameCallback(flingFrame)
    }

    /** 惯性滚动的一帧：按速度推进、指数衰减；撞到头尾或速度耗尽就停。 */
    private fun stepFling(nanos: Long) {
        val v = flingVelocityY
        if (v == 0f) return
        val dt = if (flingLastNanos == 0L) 0f else ((nanos - flingLastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        flingLastNanos = nanos
        val contentH = totalContentHeight()
        val viewH = height.toFloat()
        if (contentH <= viewH) {
            stopFling()
            return
        }
        val minY = viewH - contentH
        val next = translateY + v * dt
        translateY = next.coerceIn(minY, 0f)
        flingVelocityY = v * kotlin.math.exp(-FLING_FRICTION * dt)
        val center = currentCenterPage()
        currentPageIndex = center
        // 惯性滑得远：预热要跟上，否则停下来那一页还是「加载中」
        if (kotlin.math.abs(translateY - lastRenderTriggerY) > viewH * 1.5f) {
            lastRenderTriggerY = translateY
            ensureLoadedAround(center)
        }
        reportPageIfChanged()
        renderPageChip()
        invalidate()
        if (next > 0f || next < minY || kotlin.math.abs(flingVelocityY) < minFlingVelocity) {
            stopFling()
        } else {
            Choreographer.getInstance().postFrameCallback(flingFrame)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 在输入页数的编辑框之外点一下：立刻退出编辑，页码比例 chip 回来
        if (event.actionMasked == MotionEvent.ACTION_DOWN && pageJump.visibility == View.VISIBLE) commitJump()
        scaleDetector.onTouchEvent(event)
        if (!scaleDetector.isInProgress) gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            // 手指一落下就把惯性让位、速度从头算；页码同时叫出来并重新计时
            MotionEvent.ACTION_DOWN -> {
                cancelFling()
                gestureScaled = false
                velocityTracker.clear()
                velocityTracker.addMovement(event)
                renderPageChip()
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker.addMovement(event)
                renderPageChip()
            }
            MotionEvent.ACTION_UP -> {
                velocityTracker.addMovement(event)
                velocityTracker.computeCurrentVelocity(1000)
                val velocityY = velocityTracker.yVelocity
                velocityTracker.clear()
                clampOffset()
                val center = currentCenterPage()
                currentPageIndex = center
                ensureLoadedAround(center)
                reportPageIfChanged()
                renderPageChip()
                // 单指拖拽松手才带惯性；捏合缩放不甩
                if (!gestureScaled) startFling(velocityY)
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_UP -> {
                velocityTracker.clear()
                clampOffset()
                val center = currentCenterPage()
                currentPageIndex = center
                ensureLoadedAround(center)
                reportPageIfChanged()
                renderPageChip()
            }
        }
        return true
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        return super.dispatchTouchEvent(ev)
    }

    override fun computeScroll() {
        super.computeScroll()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (pageCount <= 0 || pageWidth <= 0 || pageHeight <= 0) return
        val viewportWidth = width.toFloat()
        val perPageBase = viewportWidth / pageWidth
        val scale = perPageBase * userScale
        val spacing = pageSpacing
        // 整组实际绘制宽度：比屏宽就贴左，否则水平居中
        val groupW = pageWidth * scale
        val groupLeft = if (groupW < viewportWidth) (viewportWidth - groupW) / 2f else 0f
        canvas.save()
        canvas.translate(translateX + groupLeft, translateY)
        val h = pageHeight * scale
        val drawW = pageWidth * scale
        val step = h + spacing
        if (step <= 0f) {
            canvas.restore()
            return
        }
        // 只画视口内（含上下各一页预热）的页：几百页 PDF 不再每帧把全部页和 RectF 画一遍。
        val viewportTop = -translateY
        val viewportBottom = viewportTop + height
        val first = floor((viewportTop - step) / step).toInt().coerceIn(0, pageCount - 1)
        val last = floor((viewportBottom + step) / step).toInt().coerceIn(first, pageCount - 1)
        for (index in first..last) {
            val y = index * step
            val bmp = loadedPages[index]
            pageRect.set(0f, y, drawW, y + h)
            canvas.drawRect(pageRect, bgPaint)
            if (bmp != null && !bmp.isRecycled) {
                pageBitmapRect.set(0f, y, drawW, y + h)
                canvas.drawBitmap(bmp, null, pageBitmapRect, paint)
            } else {
                paint.color = Color.argb(180, 110, 110, 110)
                paint.textSize = 12f * resources.displayMetrics.density
                val msg = if (!pendingRenders.contains(index) && !loadedPages.containsKey(index)) "第 ${index + 1} 页 加载失败" else "第 ${index + 1} 页 加载中…"
                canvas.drawText(msg, 12f, y + 20f * resources.displayMetrics.density, paint)
                paint.color = Color.WHITE
            }
        }
        canvas.restore()
    }

    private fun totalContentHeight(): Float {
        if (pageHeight <= 0 || pageCount <= 0) return 0f
        val viewportWidth = width.toFloat().coerceAtLeast(1f)
        val perPageBase = viewportWidth / pageWidth
        val scale = perPageBase * userScale
        return (pageHeight * pageCount + pageSpacing * (pageCount - 1)) * scale
    }

    /** 重新算最小缩放：保证所有页面拼起来宽度不超过屏宽、整组高度不超过屏高（按"全局最佳观察"）。 */
    private fun fitScale(): Float {
        if (pageCount <= 0 || pageWidth <= 0 || pageHeight <= 0 || width <= 0 || height <= 0) return 1f
        val viewportWidth = width.toFloat()
        val scaleW = viewportWidth / pageWidth
        val totalH = pageHeight * pageCount + pageSpacing * (pageCount - 1).coerceAtLeast(0)
        val scaleH = height.toFloat() / totalH
        return minOf(scaleW, scaleH)
    }

    private fun clampOffset() {
        if (pageCount <= 0 || pageWidth <= 0) return
        val viewportWidth = width.toFloat()
        val perPageBase = viewportWidth / pageWidth
        val scale = perPageBase * userScale
        val contentH = totalContentHeight()
        val viewH = height.toFloat()
        val maxY = if (contentH > viewH) 0f else (viewH - contentH) / 2f
        val minY = viewH - contentH - maxY
        translateY = translateY.coerceIn(minY, maxY)
        // 绘制时已经做了水平居中，translateX 只在内容比屏宽时控制左右滑动
        val scaledW = pageWidth * scale
        translateX = if (scaledW > viewportWidth) {
            translateX.coerceIn(viewportWidth - scaledW, 0f)
        } else 0f
    }

    private fun currentCenterPage(): Int {
        if (pageCount <= 0 || pageHeight <= 0) return 0
        val viewportWidth = width.toFloat().coerceAtLeast(1f)
        val perPageBase = viewportWidth / pageWidth
        val scale = perPageBase * userScale
        val pagePx = pageHeight * scale + pageSpacing
        // 视口中心的 y（在内容坐标系里）：translateY 是顶部偏移，所以中心 = -translateY + viewH/2
        val viewH = height.toFloat()
        val centerY = (-translateY + viewH / 2f).coerceAtLeast(0f)
        val idx = (centerY / pagePx).toInt().coerceIn(0, pageCount - 1)
        return idx
    }

    private fun ensureLoadedAround(center: Int) {
        val src = source ?: return
        if (pageCount <= 0) return
        val targetWidth = (resources.displayMetrics.widthPixels).coerceAtLeast(720)
        val from = (center - preloadRadius).coerceAtLeast(0)
        val to = (center + preloadRadius).coerceAtMost(pageCount - 1)
        for (i in from..to) {
            if (!loadedPages.containsKey(i) && pendingRenders.add(i)) {
                ioExecutor.execute { src.load(i, targetWidth) { bmp -> onPageLoaded(i, bmp) } }
            }
        }
        // 远处页可丢弃：当前页 ± 1（共 3 页）保留，前一页留住不让用户感觉页面"消失"，刚好不让 OOM
        val keep = (preloadRadius * 2 + 1)
        val keepFrom = (center - keep).coerceAtLeast(0)
        val keepTo = (center + keep).coerceAtMost(pageCount - 1)
        val iterator = loadedPages.keys.iterator()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (key < keepFrom || key > keepTo) {
                iterator.remove()                                       // 用迭代器自身删除：onPageLoaded 在主线程同时改 loadedPages，原生 remove 会撞 CME
                val bmp = bitmapCache.remove(key)                       // 取查表里的位图引用后才能 recycle（loadedPages.iterator.remove 不能取值）
                bmp?.takeIf { !it.isRecycled }?.recycle()               // 不 recycle 会被 native heap 残留，窗口期仍可见但马上被丢
            }
        }
    }

    private fun onPageLoaded(index: Int, bmp: Bitmap?) {
        mainHandler.post {
            pendingRenders.remove(index)
            if (bmp != null && !bmp.isRecycled) {
                loadedPages[index] = bmp
                bitmapCache.put(index, bmp)
                invalidate()
            } else {
                // 渲染失败：从 pendingRenders 已移除，下次 ensureLoadedAround 可重试；invalidate 让 onDraw 显示"渲染失败"
                invalidate()
            }
        }
    }

    /** 通知外部页码变化（仅在翻页边界跨越时触发一次） */
    private fun reportPageIfChanged() {
        val oneBased = currentPageIndex + 1
        if (oneBased != lastReportedPage) {
            lastReportedPage = oneBased
            renderPageChip()
            onPageChanged?.invoke(oneBased)
        }
    }

    /** 外部跳页：从 1 起。越界自动夹紧，且把可视中心移到目标页顶部。 */
    fun jumpToPage(pageNumber: Int) {
        cancelFling()
        if (pageCount <= 0 || pageHeight <= 0) return
        val target = (pageNumber - 1).coerceIn(0, pageCount - 1)
        val viewportWidth = width.toFloat().coerceAtLeast(1f)
        val perPageBase = viewportWidth / pageWidth
        val scale = perPageBase * userScale
        val pagePx = pageHeight * scale + pageSpacing
        // 期望 translateY 使得第 target 页顶部贴到视口顶部 → translateY = -target * pagePx
        translateY = (-target * pagePx).coerceIn(-((pagePx * pageCount) - height), 0f)
        currentPageIndex = target
        clampOffset()
        ensureLoadedAround(currentCenterPage())
        invalidate()
        reportPageIfChanged()
    }

    private inner class ScaleListener : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            gestureScaled = true
            focusX = detector.focusX
            focusY = detector.focusY
            return true
        }
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val factor = detector.scaleFactor
            val minScale = fitScale()
            val newScale = (userScale * factor).coerceIn(minScale, MAX_SCALE)
            val realFactor = if (userScale == 0f) 1f else newScale / userScale
            val wasWider = (pageWidth * (width.toFloat() / pageWidth) * userScale) > width.toFloat()
            userScale = newScale
            // 仅在比屏宽时按"焦点对齐"算 translate；缩到比屏宽小就直接交给绘制层的水平居中
            if (wasWider) {
                translateX = focusX - (focusX - translateX) * realFactor
            } else {
                translateX = 0f
            }
            val contentH = totalContentHeight()
            val viewH = height.toFloat()
            if (contentH > viewH) {
                translateY = focusY - (focusY - translateY) * realFactor
            } else {
                translateY = 0f
            }
            focusX = detector.focusX
            focusY = detector.focusY
            recenter()
            val center = currentCenterPage()
            currentPageIndex = center
            ensureLoadedAround(center)
            invalidate()
            reportPageIfChanged()
            renderPageChip()
            return true
        }
    }

    private inner class GestureListener : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (pageCount <= 0 || pageWidth <= 0) return false
            val viewportWidth = width.toFloat().coerceAtLeast(1f)
            val perPageBase = viewportWidth / pageWidth
            val scale = perPageBase * userScale
            val contentH = totalContentHeight()
            val viewH = height.toFloat()
            if (contentH > viewH) translateY = (translateY - dy).coerceAtLeast(viewH - contentH).coerceAtMost(0f)
            val scaledW = pageWidth * scale
            if (scaledW > viewportWidth) translateX = (translateX - dx).coerceAtLeast(viewportWidth - scaledW).coerceAtMost(0f)
            // 节流：滚动超过一屏才触发重新预热，避免来回调度；累计超过 1.5 屏才预热，避免快速小滑动反复开 PdfRenderer
            if (kotlin.math.abs(translateY - lastRenderTriggerY) > viewH * 1.5f) {
                lastRenderTriggerY = translateY
                ensureLoadedAround(currentCenterPage())
            }
            // 页码跟着滑动实时走：停在第几页就显示第几页，停手 1 秒后收起
            currentPageIndex = currentCenterPage()
            reportPageIfChanged()
            renderPageChip()
            invalidate()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            focusX = e.x; focusY = e.y
            val target = if (userScale > 1.05f) 1f else 2.2f
            val factor = target / userScale
            userScale = target
            translateX = focusX - (focusX - translateX) * factor
            translateY = focusY - (focusY - translateY) * factor
            recenter()
            ensureLoadedAround(currentCenterPage())
            invalidate()
            renderPageChip()
            return true
        }
    }

    companion object {
        private const val MAX_SCALE = 5f
        private const val CHIP_HIDE_DELAY_MS = 1000L
        // 指数衰减系数：越小滑得越远（力度很大的甩动能连着翻好几页）
        private const val FLING_FRICTION = 2.2f
    }
}
