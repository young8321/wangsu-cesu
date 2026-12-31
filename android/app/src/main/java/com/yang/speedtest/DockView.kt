package com.yang.speedtest

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 液态玻璃 dock（杨 2026-12-31 12:28：要液态玻璃感、能在上面滑动切换）。
 *
 * 质感：半透明玻璃底（内容能透出来）+ 柔和垂直渐变 + 均匀淡描边；
 * 高亮滑块是更饱和的青蓝玻璃渐变 + 柔和外发光。所有高光弧线/折射线/
 * 镜面斜闪/斜向光泽已按杨反馈彻底去掉（v26 去掉 dock 本体两条弧后，
 * 滑块底部折射弧和光泽带在深色下仍显成线，v28 一并清除），
 * 不画任何明显的线条元素。Android 没有任意 View 的背景模糊
 * API（RenderEffect 只能模糊自身），minSdk 26 下用多层渐变模拟，
 * 不做实时模糊，保流畅。
 *
 * 交互：点按切换；手指在 dock 上左右滑，滑块跟随手指（带液态
 * 拉伸：滑得越快横向拉得越长、纵向略压扁），滑过中点即预览
 * 切换页面，松手弹簧吸附到最近项。dock 区域内拦截横向手势，
 * 不与页面内纵向滚动冲突。
 *
 * 扩大/回缩（杨 2026-12-31 13:00 观察酷安 dock）：手指按下/滑动时
 * 胶囊整体弹簧扩大到约 1.045 倍，松手弹性回缩（略过冲到 1 以下
 * 再落回）；快速点按也补一次完整的扩大→回缩脉冲。整体缩放只走
 * View scale 变换、不动布局尺寸（v23 钉死的 68dp 不变），触摸坐标
 * 按当前 scale 换算回未缩放坐标，滑块不因扩大而漂移。
 *
 * 尺寸由外部钉死（高 68dp，v23 修复），本 View 只在自身范围内绘制。
 */
class LiquidDockView(ctx: Context) : View(ctx) {

    /** 松手吸附 / 点按选定后回调（最终页） */
    var onSelect: ((Int) -> Unit)? = null

    /** 滑动中滑块越过中点时回调（预览切页，松手以 onSelect 为准） */
    var onPreview: ((Int) -> Unit)? = null

    private val tabs = listOf("◉" to "测速", "⚒" to "工具", "☰" to "历史记录")
    private var selectedIndex = 0
    private var targetIndex = 0

    // 几何（onSizeChanged 计算）
    private val padPx = Ui.dpf(ctx, 6f)
    private var itemW = 0f
    private var innerH = 0f

    // 滑块状态：中心 x + 液态拉伸量（0~0.22）
    private var centerX = 0f
    private var stretch = 0f
    private var pressed = false
    private var animator: ValueAnimator? = null

    // 整体扩大/回缩状态（酷安式：按下扩大、松手弹性回缩）
    private var dockScale = 1f
    private var scaleAnimator: ValueAnimator? = null
    private var downTimeMs = 0L

    // 触摸状态
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var tabBeforeDrag = 0
    private var previewIndex = -1
    private var velocityTracker: VelocityTracker? = null
    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val outerRect = RectF()
    private val pillRect = RectF()
    private val clipPath = Path()

    // 缓存的渐变（尺寸变化时重建，每帧只贴不算）
    private var bodyShader: Shader? = null
    private var pillShader: Shader? = null

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "底部导航，可点按或左右滑动切换页面"
        elevation = Ui.dpf(ctx, 14f)
        // 投影按胶囊轮廓走（背景是自绘的，没有 outline 就没有影）
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
            }
        }
    }

    private fun itemCenter(i: Int): Float = padPx + itemW * (i + 0.5f)

    private fun clampCenter(x: Float): Float =
        if (itemW <= 0f) x else x.coerceIn(itemCenter(0), itemCenter(tabs.size - 1))

    /** 外部切页时同步滑块（点按/滑动选定后回调里再调也不会重复动画） */
    fun setSelected(index: Int, animate: Boolean) {
        selectedIndex = index
        if (itemW <= 0f) { targetIndex = index; return }
        if (dragging) return
        if (index == targetIndex && animator?.isRunning == true) return
        targetIndex = index
        if (animate) animateCenterTo(itemCenter(index), 420, overshoot = 1.15f)
        else {
            animator?.cancel(); animator = null
            centerX = itemCenter(index); stretch = 0f; invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        // 扩大锚点：水平居中、底部对齐——胶囊向上长高，底边不吃底部边距
        pivotX = w / 2f
        pivotY = h.toFloat()
        itemW = (w - padPx * 2) / tabs.size
        innerH = h - padPx * 2
        if (!dragging) {
            animator?.cancel(); animator = null
            centerX = itemCenter(selectedIndex)
            targetIndex = selectedIndex
            stretch = 0f
        }
        val hf = h.toFloat()
        // 玻璃底：柔和垂直渐变，内容能透出来才有玻璃感。
        // 不叠斜向光泽/镜面光斑：深色下会显成横贯 dock 的线（杨反馈）。
        bodyShader = LinearGradient(
            0f, 0f, 0f, hf, Ui.DOCK_BODY,
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        rebuildPillShaders()
    }

    private fun rebuildPillShaders() {
        if (innerH <= 0f) return
        val top = padPx; val bottom = padPx + innerH
        // 滑块玻璃：青蓝半透明柔和渐变（无高光层/斜闪，避免显成线）
        pillShader = LinearGradient(
            0f, top, 0f, bottom, Ui.DOCK_PILL,
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (itemW <= 0f) return
        val w = width.toFloat(); val h = height.toFloat()
        val radius = h / 2f
        outerRect.set(0.5f, 0.5f, w - 0.5f, h - 0.5f)

        clipPath.reset()
        clipPath.addRoundRect(outerRect, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        // 玻璃底（只有柔和渐变，无光泽带/光斑/高光弧线）
        fillPaint.shader = bodyShader
        canvas.drawRect(outerRect, fillPaint)
        fillPaint.shader = null

        drawPill(canvas)
        canvas.restore()

        // 外描边：均匀淡色一圈（不用渐变 rim，顶部亮边会显成线）
        strokePaint.shader = null
        strokePaint.color = Ui.DOCK_RIM
        strokePaint.strokeWidth = Ui.dpf(context, 1f)
        canvas.drawRoundRect(outerRect, radius, radius, strokePaint)

        drawItems(canvas)
    }

    private fun drawPill(canvas: Canvas) {
        val pillW = itemW * (1f + stretch)
        val pillH = innerH * (1f - stretch * 0.38f)
        val cy = height / 2f
        pillRect.set(
            centerX - pillW / 2f, cy - pillH / 2f,
            centerX + pillW / 2f, cy + pillH / 2f
        )
        val r = pillH / 2f

        // 外发光（青蓝柔光，让滑块像浮在玻璃上）
        fillPaint.shader = null
        fillPaint.color = Color.argb(
            if (pressed) 120 else 84,
            Color.red(Ui.DOCK_GLOW), Color.green(Ui.DOCK_GLOW), Color.blue(Ui.DOCK_GLOW)
        )
        fillPaint.setShadowLayer(
            Ui.dpf(context, 10f), 0f, Ui.dpf(context, 2f), Ui.DOCK_GLOW_SHADOW
        )
        canvas.drawRoundRect(pillRect, r, r, fillPaint)
        fillPaint.clearShadowLayer()

        // 玻璃体
        fillPaint.shader = pillShader
        canvas.drawRoundRect(pillRect, r, r, fillPaint)

        fillPaint.shader = null
        // 不画顶部高光层/镜面斜闪/边缘亮线/底部折射弧：
        // v27 深色下这些叠加显成线条（杨 12:54「那个线条又出现了」），
        // 滑块只靠渐变体 + 柔和外发光区分。
    }

    private fun drawItems(canvas: Canvas) {
        val cy = height / 2f
        tabs.forEachIndexed { i, (icon, label) ->
            val cx = itemCenter(i)
            // 离滑块越近越「选中」：颜色/图标大小连续过渡，滑动时跟手
            val weight = 1f - min(1f, abs(centerX - cx) / itemW)
            val color = lerpColor(UNSELECTED, SELECTED, weight)
            textPaint.color = color
            textPaint.textSize = sp(18f) * (1f + 0.14f * weight)
            canvas.drawText(icon, cx, cy - Ui.dpf(context, 1f), textPaint)
            textPaint.textSize = sp(11f)
            canvas.drawText(label, cx, cy + Ui.dpf(context, 17f), textPaint)
        }
    }

    private fun sp(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics
    )

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int): Int {
            val av = (a shr shift) and 0xFF
            val bv = (b shr shift) and 0xFF
            return (av + (bv - av) * t).toInt().coerceIn(0, 255)
        }
        return Color.argb(ch(24), ch(16), ch(8), ch(0))
    }

    // ---------- 整体扩大/回缩（酷安式弹性） ----------

    private fun applyDockScale(s: Float) {
        dockScale = s
        scaleX = s
        scaleY = s
    }

    /** 弹簧缩放胶囊整体；overshoot>0 时落点带弹性过冲 */
    private fun animateDockScale(target: Float, durationMs: Long, overshoot: Float) {
        scaleAnimator?.cancel()
        scaleAnimator = ValueAnimator.ofFloat(dockScale, target).apply {
            duration = durationMs
            interpolator = if (overshoot > 0f) OvershootInterpolator(overshoot)
            else DecelerateInterpolator()
            addUpdateListener { applyDockScale(it.animatedValue as Float) }
            start()
        }
    }

    /** 快速点按时按下扩大还没跑满就松手了，补一次完整的扩大→回缩脉冲 */
    private fun pulseDockScale() {
        scaleAnimator?.cancel()
        scaleAnimator = ValueAnimator.ofFloat(dockScale, PRESSED_SCALE, 0.992f, 1f).apply {
            duration = 480
            interpolator = DecelerateInterpolator()
            addUpdateListener { applyDockScale(it.animatedValue as Float) }
            start()
        }
    }

    /**
     * 触摸坐标换算回未缩放的布局坐标：View 缩放后系统给的 event.x 是
     * 逆变换过的，胶囊扩大过程中同一屏幕位置的 local x 会往中心漂，
     * 不换算滑块跟手位置会偏几 dp。
     */
    private fun layoutX(event: MotionEvent): Float =
        pivotX + (event.x - pivotX) * dockScale

    private fun layoutY(event: MotionEvent): Float =
        pivotY + (event.y - pivotY) * dockScale

    override fun onDetachedFromWindow() {
        scaleAnimator?.cancel(); scaleAnimator = null
        animator?.cancel(); animator = null
        applyDockScale(1f)
        super.onDetachedFromWindow()
    }

    // ---------- 交互：点按 + 滑动跟随 ----------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (itemW <= 0f) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = layoutX(event); downY = layoutY(event)
                downTimeMs = event.eventTime
                dragging = false
                pressed = true
                tabBeforeDrag = selectedIndex
                previewIndex = -1
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                // 按下胶囊整体弹簧扩大（酷安式），滑动中保持扩大
                animateDockScale(PRESSED_SCALE, 300, overshoot = 1.2f)
                // 按下先让滑块滑到手指下（液态玻璃 tab bar 的手感），
                // 快速点按时松手会再吸附到项中心
                animateCenterTo(clampCenter(downX), 190, overshoot = 0.6f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val lx = layoutX(event); val ly = layoutY(event)
                if (!dragging && abs(lx - downX) > touchSlop &&
                    abs(lx - downX) > abs(ly - downY)
                ) {
                    dragging = true
                    animator?.cancel(); animator = null
                }
                if (dragging) {
                    val target = clampCenter(lx)
                    // 略带滞后的跟随，滑块像液体一样被手指拖着走
                    centerX += (target - centerX) * 0.72f
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = abs(velocityTracker?.xVelocity ?: 0f)
                    val wantStretch = min(0.22f, vx / 5200f)
                    stretch += (wantStretch - stretch) * 0.45f
                    val nearest = nearestIndex(centerX)
                    if (nearest != previewIndex) {
                        val prev = previewIndex
                        previewIndex = nearest
                        // 首次进入拖动且还在原项时不震、不预览；之后越界才切
                        if (prev >= 0 || nearest != tabBeforeDrag) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onPreview?.invoke(nearest)
                        }
                    }
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                velocityTracker?.addMovement(event)
                pressed = false
                val index = if (dragging) nearestIndex(centerX) else indexAt(layoutX(event))
                // 松手弹性回缩；快速点按扩大没跑满，补一次完整脉冲
                if (event.eventTime - downTimeMs < 240) pulseDockScale()
                else animateDockScale(1f, 400, overshoot = 1.5f)
                dragging = false
                recycleTracker()
                selectFromTouch(index)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = false
                dragging = false
                animateDockScale(1f, 400, overshoot = 1.5f)
                recycleTracker()
                // 取消则回到拖动前的页（预览切走的也要切回来）
                selectedIndex = tabBeforeDrag
                targetIndex = tabBeforeDrag
                animateCenterTo(itemCenter(tabBeforeDrag), 320, overshoot = 1.1f)
                onSelect?.invoke(tabBeforeDrag)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun recycleTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun indexAt(x: Float): Int =
        ((x - padPx) / itemW).toInt().coerceIn(0, tabs.size - 1)

    private fun nearestIndex(cx: Float): Int {
        var best = 0
        var bestDist = Float.MAX_VALUE
        for (i in tabs.indices) {
            val d = abs(cx - itemCenter(i))
            if (d < bestDist) { bestDist = d; best = i }
        }
        return best
    }

    private fun selectFromTouch(index: Int) {
        val changed = index != selectedIndex
        selectedIndex = index
        targetIndex = index
        val dist = abs(itemCenter(index) - centerX)
        val duration = (240 + min(220f, dist * 0.55f)).toLong()
        animateCenterTo(itemCenter(index), duration, overshoot = 1.35f)
        if (changed) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        onSelect?.invoke(index)
    }

    /** 滑块弹簧滑向目标；途中带一点液态拉伸，落点回弹 */
    private fun animateCenterTo(target: Float, durationMs: Long, overshoot: Float) {
        animator?.cancel()
        val start = centerX
        val dist = abs(target - start)
        val maxStretch = min(0.18f, 0.03f + dist / max(1f, itemW) * 0.09f)
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = if (overshoot > 0f) OvershootInterpolator(overshoot)
            else DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedFraction
                centerX = start + (target - start) * (anim.animatedValue as Float)
                stretch = sin(f * Math.PI).toFloat() * maxStretch
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    stretch = 0f
                    invalidate()
                }
            })
            start()
        }
    }

    companion object {
        private val SELECTED get() = Ui.DOCK_SELECTED
        private val UNSELECTED get() = Ui.DOCK_UNSELECTED

        /** 按下/滑动时胶囊整体扩大到的倍数（酷安式，克制不夸张） */
        private const val PRESSED_SCALE = 1.045f
    }
}
