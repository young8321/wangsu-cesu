package com.yang.speedtest

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/**
 * 极简仪表盘层（v18 轻量样式）：中央大圆环仪表 + 下方速度曲线。
 * 圆环：270° 渐变弧线随速度推进（对数刻度 0~1000 Mbps）、刻度与
 * 数字标签、弧线内侧短针弹簧跟随；大数字由外部 SmoothNumberView
 * 叠在圆环中央。曲线按杨的想法分阶段单线绘制：下载只画青蓝线，
 * 上传清掉下载线只画橙线，测完两条一起显示。
 * 性能：背景是静态预渲染位图（DeepBackgroundView），这里每帧只画
 * 圆环弧线/短针（单次 Path/arc 绘制）和一条曲线，无粒子逐点绘制；
 * 弹簧动画用 Choreographer 对齐 vsync，静止后自动停帧。
 * 空闲时只显示圆环轨道/刻度，中央是开始按钮；点后 morph 为仪表。
 */
class GaugeView(ctx: Context) : View(ctx) {
    enum class CurveMode { DOWN, UP, BOTH }
    var curveMode: CurveMode = CurveMode.DOWN
        private set
    var value: Double = 0.0
        set(v) {
            field = v
            var sampled = false
            if (v > 0 && needleVisible) {
                // 瞬时值是 200ms 窗口的原始吞吐：上传写 socket 缓冲会
                // 突发式冲高再归零，直接画就是锯齿尖峰。先限幅 + EMA
                // 平滑再显示/采样，数字和曲线都稳。
                val ema = smooth(v)
                numberView?.text = format(ema)
                sampled = sample(ema)
                setNeedleTarget(ema)
            } else {
                numberView?.text = format(v)
                setNeedleTarget(v)
            }
            // 曲线只在新采样点到来时刷新（约 6 次/秒，与测速回调对齐），
            // 不逐帧重绘；圆环由弹簧帧循环单独脏圆环区
            if (sampled) {
                if (plotDirty.right > plotDirty.left)
                    postInvalidateOnAnimation(
                        plotDirty.left, plotDirty.top, plotDirty.right, plotDirty.bottom
                    )
                else postInvalidateOnAnimation()
            }
        }
    var label: String = "Mbps"
        set(v) {
            if (field != v) { field = v; displayEma = 0.0; lastSampleMs = 0L }
            onLabel?.invoke(v)
        }
    var onLabel: ((String) -> Unit)? = null
    var numberView: SmoothNumberView? = null

    /** 测速/测完时 true：画短针+曲线；空闲 false：只画圆环轨道/刻度，
     *  弧线进度弹簧缩回 0（开始按钮在圆环中央） */
    var needleVisible: Boolean = true
        set(v) { field = v; curveDirty = true; invalidate() }

    /** 底部指标区（指标行+进度条+dock）占的高度，曲线绘图区避开它 */
    var bottomInsetPx: Int = Ui.dp(ctx, 190)
        set(v) { if (field != v) { field = v; curveDirty = true; invalidate() } }

    /** 圆环下方阶段/结论文字区的底边（px）：曲线（含图例）必须排在
     *  它下面，MainActivity 按文字实际高度实时同步，避免曲线穿字 */
    var curveTopInsetPx: Int = 0
        set(v) { if (field != v) { field = v; curveDirty = true; invalidate() } }

    private val downSamples = mutableListOf<Float>()
    private val upSamples = mutableListOf<Float>()
    private var lastSampleMs = 0L
    // 下载/上传各有自己的纵轴上限：单线阶段按本阶段峰值缩放，
    // 上传线不会被下载峰值压扁；测完双线共用两者较大者
    private var displayMaxDown = 10f
    private var displayMaxUp = 10f
    private var peakDown = 0f
    private var peakUp = 0f
    private var displayEma = 0.0
    private val plotDirty = android.graphics.Rect()
    // 曲线/圆环静态层缓存位图：硬件加速下 invalidate 会重录整个 View
    // 的绘制命令，弹簧逐帧脏圆环区时若每帧重画曲线路径+刻度就顿挫；
    // 缓存后每帧只贴两张图 + 画进度弧/短针
    private var curveDirty = true
    private var curveBitmap: android.graphics.Bitmap? = null
    private var curveBmpLeft = 0
    private var curveBmpTop = 0
    private var ringBitmap: android.graphics.Bitmap? = null
    private var ringBmpLeft = 0
    private var ringBmpTop = 0
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var sampleIntervalMs = 160L

    fun resetCurve() {
        downSamples.clear()
        upSamples.clear()
        displayMaxDown = 10f
        displayMaxUp = 10f
        peakDown = 0f
        peakUp = 0f
        displayEma = 0.0
        lastSampleMs = 0L
        curveMode = CurveMode.DOWN
        sampleIntervalMs = 160L
        curveDirty = true
        setNeedleTarget(0.0)
        invalidate()
    }

    /** 停止/失败回空闲：清曲线，弧线弹簧缩回 0，圆环轨道保留 */
    fun resetToIdle() {
        downSamples.clear()
        upSamples.clear()
        displayEma = 0.0
        lastSampleMs = 0L
        curveMode = CurveMode.DOWN
        sampleIntervalMs = 160L
        curveDirty = true
        setNeedleTarget(0.0)
        invalidate()
    }

    /** 进入上传阶段：清掉画面上的下载线，只画上传线（数据保留，测完双线一起出） */
    fun beginUploadCurve() {
        curveMode = CurveMode.UP
        upSamples.clear()
        displayMaxUp = 10f
        peakUp = 0f
        displayEma = 0.0
        lastSampleMs = 0L
        sampleIntervalMs = 160L
        curveDirty = true
        setNeedleTarget(0.0)
        invalidate()
    }

    /** 全部测完：下载+上传两条线一起显示 */
    fun showFinalCurves() {
        curveMode = CurveMode.BOTH
        curveDirty = true
        invalidate()
    }

    /** 阶段结束定格最终值：数字显示精确结果，不再往曲线里采样 */
    fun snapTo(v: Double) {
        displayEma = v
        numberView?.text = format(v)
        setNeedleTarget(v)
    }


    // ---------- 圆环仪表：对数刻度 + 弹簧短针 ----------
    // 270° 弧，开口在下方；fraction = ln(1+v)/ln(1001)，0~1000 Mbps
    private var displayFraction = 0f
    private var needleVelocity = 0f
    private var targetFraction = 0f
    private var springRunning = false
    private var lastSpringNs = 0L
    private val ringDirty = android.graphics.Rect()

    private fun fractionOf(v: Double): Float =
        (kotlin.math.ln(1.0 + v.coerceAtLeast(0.0)) / kotlin.math.ln(1001.0))
            .toFloat().coerceIn(0f, 1f)

    private fun setNeedleTarget(v: Double) {
        targetFraction = fractionOf(v)
        startSpring()
    }

    // 弹簧积分（略欠阻尼，带一点回弹感），Choreographer 对齐 vsync；
    // 静止后停帧，测速中也只脏圆环区域
    private val springCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNs: Long) {
            if (!springRunning) return
            val dt = if (lastSpringNs == 0L) 1f / 60f
                else ((frameTimeNs - lastSpringNs) / 1e9f).coerceIn(0.001f, 0.05f)
            lastSpringNs = frameTimeNs
            val stiffness = 110f
            val damping = 16f
            val accel = stiffness * (targetFraction - displayFraction) -
                damping * needleVelocity
            needleVelocity += accel * dt
            displayFraction += needleVelocity * dt
            if (displayFraction < -0.02f) { displayFraction = -0.02f; needleVelocity = 0f }
            if (displayFraction > 1.02f) { displayFraction = 1.02f; needleVelocity = 0f }
            if (ringDirty.right > ringDirty.left)
                postInvalidateOnAnimation(
                    ringDirty.left, ringDirty.top, ringDirty.right, ringDirty.bottom
                )
            else postInvalidateOnAnimation()
            val settled = abs(targetFraction - displayFraction) < 0.0006f &&
                abs(needleVelocity) < 0.002f
            if (settled) {
                displayFraction = targetFraction
                needleVelocity = 0f
                springRunning = false
                lastSpringNs = 0L
                invalidate()
            } else {
                android.view.Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    private fun startSpring() {
        if (springRunning || !isAttachedToWindow) return
        if (abs(targetFraction - displayFraction) < 0.0006f) {
            displayFraction = targetFraction
            invalidate()
            return
        }
        springRunning = true
        lastSpringNs = 0L
        android.view.Choreographer.getInstance().postFrameCallback(springCallback)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); startSpring() }
    override fun onDetachedFromWindow() {
        springRunning = false
        android.view.Choreographer.getInstance().removeFrameCallback(springCallback)
        super.onDetachedFromWindow()
    }

    /** 圆环几何：中心 (cx, cy)，半径 r；与 MainActivity 按钮/数字定位一致 */
    private fun ringGeom(): Triple<Float, Float, Float> = Triple(
        width * 0.5f, height * CENTER_Y_FRACTION,
        minOf(width * 0.36f, height * 0.20f)
    )

    companion object {
        /** 圆环中心在页面高度的比例，MainActivity 定位开始按钮/大数字共用 */
        const val CENTER_Y_FRACTION = 0.32f
        private const val ARC_START = 135f
        private const val ARC_SWEEP = 270f
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val tickLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val ringRect = RectF()
    private var arcShader: LinearGradient? = null
    private var arcShaderKey = ""


    /** 圆环静态层（内圈/刻度/标签/轨道）渲染进缓存位图，只在尺寸变化时重画 */
    private fun renderStaticRing(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // 内圈 faint 细环（仪表盘层次感）
        ringPaint.shader = null
        ringPaint.strokeWidth = 1f
        ringPaint.color = Ui.GAUGE_INNER
        val innerR = r - Ui.dpf(context, 26f)
        canvas.drawCircle(cx, cy, innerR, ringPaint)

        // 刻度：小刻度一圈，主刻度 0/10/100/1000 带数字标签
        tickPaint.strokeWidth = Ui.dpf(context, 1.6f)
        tickPaint.color = Ui.GAUGE_TICK
        for (i in 0..27) {
            val ang = Math.toRadians((ARC_START + ARC_SWEEP * i / 27f).toDouble())
            val major = i % 9 == 0
            val r1 = r + Ui.dpf(context, 9f)
            val r2 = r + Ui.dpf(context, if (major) 17f else 13f)
            canvas.drawLine(
                cx + (kotlin.math.cos(ang) * r1).toFloat(),
                cy + (kotlin.math.sin(ang) * r1).toFloat(),
                cx + (kotlin.math.cos(ang) * r2).toFloat(),
                cy + (kotlin.math.sin(ang) * r2).toFloat(),
                tickPaint
            )
        }
        tickLabelPaint.textSize = Ui.dpf(context, 10.5f)
        tickLabelPaint.color = Ui.GAUGE_LABEL
        for (v in listOf(0.0, 10.0, 100.0, 1000.0)) {
            val ang = Math.toRadians(
                (ARC_START + ARC_SWEEP * fractionOf(v)).toDouble()
            )
            val lr = r + Ui.dpf(context, 28f)
            val lx = cx + (kotlin.math.cos(ang) * lr).toFloat()
            val ly = cy + (kotlin.math.sin(ang) * lr).toFloat() +
                Ui.dpf(context, 3.5f)
            canvas.drawText(v.toInt().toString(), lx, ly, tickLabelPaint)
        }

        // 轨道弧
        ringPaint.strokeWidth = Ui.dpf(context, 11f)
        ringPaint.color = Ui.GAUGE_TRACK
        canvas.drawArc(ringRect, ARC_START, ARC_SWEEP, false, ringPaint)

    }

    private fun drawRing(canvas: Canvas) {
        val (cx, cy, r) = ringGeom()
        if (r <= 0f) return
        val pad = Ui.dpf(context, 34f)
        ringDirty.set(
            (cx - r - pad).toInt(), (cy - r - pad).toInt(),
            (cx + r + pad).toInt(), (cy + r + pad).toInt()
        )
        ringRect.set(cx - r, cy - r, cx + r, cy + r)
        val isUp = curveMode == CurveMode.UP
        val arcColor = if (isUp) upColor else Ui.PURPLE_LIGHT

        // 静态层贴缓存图（刻度/标签/轨道不逐帧重画）
        val bmpL = ringDirty.left; val bmpT = ringDirty.top
        val bmpW = ringDirty.width(); val bmpH = ringDirty.height()
        var rb = ringBitmap
        if (rb == null || rb.width != bmpW || rb.height != bmpH) {
            rb?.recycle()
            rb = android.graphics.Bitmap.createBitmap(
                bmpW, bmpH, android.graphics.Bitmap.Config.ARGB_8888
            )
            ringBitmap = rb
            val bc = Canvas(rb)
            bc.translate(-bmpL.toFloat(), -bmpT.toFloat())
            renderStaticRing(bc, cx, cy, r)
        }
        ringBmpLeft = bmpL; ringBmpTop = bmpT
        canvas.drawBitmap(rb, bmpL.toFloat(), bmpT.toFloat(), bmpPaint)

        // 进度弧：渐变单次绘制；辉光层 + 主弧
        val sweep = ARC_SWEEP * displayFraction.coerceIn(0f, 1f)
        if (sweep > 0.5f) {
            val key = "${width}x$height-$isUp"
            if (arcShader == null || arcShaderKey != key) {
                arcShader = if (isUp) LinearGradient(
                    cx - r, cy, cx + r, cy,
                    Ui.ARC_UP_START, Ui.ARC_UP_END,
                    Shader.TileMode.CLAMP
                ) else LinearGradient(
                    cx - r, cy, cx + r, cy,
                    Ui.ARC_DOWN_START, Ui.ARC_DOWN_END,
                    Shader.TileMode.CLAMP
                )
                arcShaderKey = key
            }
            ringPaint.shader = arcShader
            ringPaint.alpha = if (Ui.isDark) 70 else 42
            ringPaint.strokeWidth = Ui.dpf(context, 19f)
            canvas.drawArc(ringRect, ARC_START, sweep, false, ringPaint)
            ringPaint.alpha = 255
            ringPaint.strokeWidth = Ui.dpf(context, 11f)
            canvas.drawArc(ringRect, ARC_START, sweep, false, ringPaint)
            ringPaint.shader = null
        }

        // 短针 + 弧端光点：只在弧线内侧，不压中央数字
        if (needleVisible || displayFraction > 0.002f) {
            val ang = Math.toRadians(
                (ARC_START + ARC_SWEEP * displayFraction.coerceIn(0f, 1f)).toDouble()
            )
            val cosA = kotlin.math.cos(ang).toFloat()
            val sinA = kotlin.math.sin(ang).toFloat()
            tickPaint.strokeWidth = Ui.dpf(context, 3.2f)
            tickPaint.color = Ui.NEEDLE
            canvas.drawLine(
                cx + cosA * (r - Ui.dpf(context, 24f)),
                cy + sinA * (r - Ui.dpf(context, 24f)),
                cx + cosA * (r - Ui.dpf(context, 8f)),
                cy + sinA * (r - Ui.dpf(context, 8f)),
                tickPaint
            )
            dotPaint.color = Color.argb(90,
                Color.red(arcColor), Color.green(arcColor), Color.blue(arcColor))
            canvas.drawCircle(cx + cosA * r, cy + sinA * r, Ui.dpf(context, 10f), dotPaint)
            dotPaint.color = Color.WHITE
            canvas.drawCircle(cx + cosA * r, cy + sinA * r, Ui.dpf(context, 4.2f), dotPaint)
            dotPaint.color = arcColor
            canvas.drawCircle(cx + cosA * r, cy + sinA * r, Ui.dpf(context, 2.2f), dotPaint)
        }
    }

    private fun smooth(v: Double): Double {
        if (displayEma <= 0) {
            displayEma = v * 0.6
            return displayEma
        }
        // 尖峰限幅：单窗突发最多按当前水平的 2 倍 + 40 计入
        val capped = minOf(v, maxOf(displayEma * 2.0, displayEma + 40.0))
        val alpha = if (capped > displayEma) 0.38 else 0.22
        displayEma += (capped - displayEma) * alpha
        return displayEma
    }

    /** 采样一个曲线点；返回是否真的加了点（调用方据此决定要不要刷曲线）。
     *  约 160ms 一个点（~6 次/秒）；单阶段最多保留 84 个点，满了把
     *  相邻点两两平均降采样并把间隔翻倍，点数有界、绘制不随时间变贵 */
    private fun sample(ema: Double): Boolean {
        if (!needleVisible || ema <= 0) return false
        val now = SystemClock.uptimeMillis()
        if (now - lastSampleMs < sampleIntervalMs) return false
        lastSampleMs = now
        val isUp = label.contains("上传")
        val list = if (isUp) upSamples else downSamples
        val f = ema.toFloat()
        list.add(f)
        if (list.size > 84) {
            var w = 0
            var i = 0
            while (i + 1 < list.size) {
                list[w++] = (list[i] + list[i + 1]) / 2f
                i += 2
            }
            if (i < list.size) list[w++] = list[i]
            while (list.size > w) list.removeAt(list.size - 1)
            sampleIntervalMs = minOf(sampleIntervalMs * 2, 1280L)
        }
        curveDirty = true
        // 纵轴上限只在采样时平滑跟随本阶段峰值（单调向上），不在
        // onDraw 里逐帧追赶，避免额外帧循环和曲线上下跳
        if (isUp) {
            if (f > peakUp) peakUp = f
            val targetMax = max(10f, peakUp * 1.18f)
            if (targetMax > displayMaxUp)
                displayMaxUp += (targetMax - displayMaxUp) * 0.5f
        } else {
            if (f > peakDown) peakDown = f
            val targetMax = max(10f, peakDown * 1.18f)
            if (targetMax > displayMaxDown)
                displayMaxDown += (targetMax - displayMaxDown) * 0.5f
        }
        return true
    }

    private fun format(v: Double): String =
        String.format(java.util.Locale.US, "%.1f", if (v <= 0) 0.0 else v)

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        val height = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY)
            MeasureSpec.getSize(h) else (width * 0.60f).toInt()
        setMeasuredDimension(width, height)
    }

    private val upColor get() = Ui.UP_COLOR
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
    }
    // 复用的路径/点缓冲，onDraw 不分配对象
    private val seriesPath = Path()
    private val fillPath = Path()
    private val ptsX = FloatArray(160)
    private val ptsY = FloatArray(160)
    private var fillShader: LinearGradient? = null
    private var fillShaderTop = -1f
    private var fillShaderBottom = -1f
    private var fillShaderColor = 0

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        drawRing(canvas)
        if (!needleVisible) return
        // 曲线绘图区：独立分区——上方避开阶段/结论文字区
        // （curveTopInsetPx 由 MainActivity 按文字实际底边同步，图例
        // 排在文字下方），下方避开底部指标行，互不重叠
        val left = width * 0.07f
        val right = width * 0.93f
        val bottom = height - bottomInsetPx - Ui.dpf(context, 14f)
        val legendZone = Ui.dpf(context, 20f)
        var top = bottom - minOf(height * 0.15f, Ui.dpf(context, 120f))
        val minTop = maxOf(height * 0.57f, curveTopInsetPx + legendZone)
        if (top < minTop) top = minTop
        if (bottom - top < Ui.dpf(context, 36f)) return
        val plotW = right - left
        val plotH = bottom - top
        // 记录曲线区（含图例），新采样点到来时只脏这一块
        plotDirty.set(
            (left - Ui.dpf(context, 10f)).toInt(),
            (top - legendZone - Ui.dpf(context, 6f)).toInt(),
            (right + Ui.dpf(context, 10f)).toInt(),
            (bottom + Ui.dpf(context, 10f)).toInt()
        )
        // 曲线缓存位图：只在新采样/模式/分区变化时重画，弹簧逐帧
        // 重录本 View 时只贴图，不重算路径（治「曲线卡」）
        val bmpL = plotDirty.left; val bmpT = plotDirty.top
        val bmpW = plotDirty.width(); val bmpH = plotDirty.height()
        var cb = curveBitmap
        if (curveDirty || cb == null || cb.width != bmpW || cb.height != bmpH ||
            curveBmpLeft != bmpL || curveBmpTop != bmpT
        ) {
            if (cb == null || cb.width != bmpW || cb.height != bmpH) {
                cb?.recycle()
                cb = android.graphics.Bitmap.createBitmap(
                    bmpW, bmpH, android.graphics.Bitmap.Config.ARGB_8888
                )
                curveBitmap = cb
            } else {
                cb.eraseColor(Color.TRANSPARENT)
            }
            curveBmpLeft = bmpL; curveBmpTop = bmpT
            val bc = Canvas(cb)
            bc.translate(-bmpL.toFloat(), -bmpT.toFloat())
            drawCurveContent(bc, left, right, top, bottom, plotW, plotH)
            curveDirty = false
        }
        canvas.drawBitmap(cb, bmpL.toFloat(), bmpT.toFloat(), bmpPaint)
    }

    /** 曲线内容（网格/双线/图例）画进缓存位图；坐标为 View 绝对坐标 */
    private fun drawCurveContent(
        canvas: Canvas, left: Float, right: Float,
        top: Float, bottom: Float, plotW: Float, plotH: Float
    ) {

        // faint 网格 + 基线
        linePaint.shader = null
        linePaint.strokeWidth = 1f
        linePaint.color = Ui.GRID
        for (i in 1..2) {
            val y = bottom - plotH * i / 3f
            canvas.drawLine(left, y, right, y, linePaint)
        }
        linePaint.color = Ui.GRID_BASE
        canvas.drawLine(left, bottom, right, bottom, linePaint)

        // 分阶段单线：下载阶段只画下载线，上传阶段只画上传线，
        // 测完双线顺序排（下载在前、上传接在下载之后）一起显示。
        // 单线阶段时间轴按本阶段采样数铺开，纵轴按本阶段峰值缩放。
        val total = downSamples.size + upSamples.size
        val denom = when (curveMode) {
            CurveMode.DOWN -> max(46, downSamples.size - 1).toFloat()
            CurveMode.UP -> max(46, upSamples.size - 1).toFloat()
            CurveMode.BOTH -> max(84, total - 1).toFloat()
        }
        val yMax = when (curveMode) {
            CurveMode.DOWN -> displayMaxDown
            CurveMode.UP -> displayMaxUp
            CurveMode.BOTH -> max(displayMaxDown, displayMaxUp)
        }

        fun drawSeries(samples: List<Float>, offset: Int, color: Int, withFill: Boolean) {
            val n = samples.size
            if (n == 0) return
            for (i in 0 until n) {
                // 3 点移动平均再压一层抖动
                var sum = 0f; var cnt = 0
                for (k in max(0, i - 2)..i) { sum += samples[k]; cnt++ }
                val v = sum / cnt
                ptsX[i] = left + plotW * (offset + i) / denom
                ptsY[i] = bottom - (v / yMax).coerceIn(0f, 1f) * plotH
            }
            if (n == 1) {
                dotPaint.color = color
                canvas.drawCircle(ptsX[0], ptsY[0], Ui.dpf(context, 3f), dotPaint)
                return
            }
            seriesPath.reset()
            seriesPath.moveTo(ptsX[0], ptsY[0])
            for (i in 1 until n) {
                val mx = (ptsX[i - 1] + ptsX[i]) / 2f
                seriesPath.cubicTo(mx, ptsY[i - 1], mx, ptsY[i], ptsX[i], ptsY[i])
            }
            if (withFill) {
                fillPath.reset()
                fillPath.addPath(seriesPath)
                fillPath.lineTo(ptsX[n - 1], bottom)
                fillPath.lineTo(ptsX[0], bottom)
                fillPath.close()
                if (fillShader == null || fillShaderTop != top ||
                    fillShaderBottom != bottom || fillShaderColor != color) {
                    fillShader = LinearGradient(
                        0f, top, 0f, bottom,
                        Color.argb(96, Color.red(color), Color.green(color), Color.blue(color)),
                        Color.argb(0, Color.red(color), Color.green(color), Color.blue(color)),
                        Shader.TileMode.CLAMP
                    )
                    fillShaderTop = top; fillShaderBottom = bottom
                    fillShaderColor = color
                }
                fillPaint.shader = fillShader
                canvas.drawPath(fillPath, fillPaint)
                fillPaint.shader = null
            }
            // 光晕 + 主线
            linePaint.color = Color.argb(if (Ui.isDark) 64 else 40, Color.red(color), Color.green(color), Color.blue(color))
            linePaint.strokeWidth = Ui.dpf(context, 7f)
            canvas.drawPath(seriesPath, linePaint)
            linePaint.color = color
            linePaint.strokeWidth = Ui.dpf(context, 2.6f)
            canvas.drawPath(seriesPath, linePaint)
            // 末端光点
            dotPaint.color = Color.argb(90, Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawCircle(ptsX[n - 1], ptsY[n - 1], Ui.dpf(context, 7f), dotPaint)
            dotPaint.color = Color.WHITE
            canvas.drawCircle(ptsX[n - 1], ptsY[n - 1], Ui.dpf(context, 3f), dotPaint)
            dotPaint.color = color
            canvas.drawCircle(ptsX[n - 1], ptsY[n - 1], Ui.dpf(context, 1.6f), dotPaint)
        }

        when (curveMode) {
            CurveMode.DOWN ->
                drawSeries(downSamples, 0, Ui.PURPLE_LIGHT, withFill = true)
            CurveMode.UP ->
                drawSeries(upSamples, 0, upColor, withFill = true)
            CurveMode.BOTH -> {
                drawSeries(downSamples, 0, Ui.PURPLE_LIGHT, withFill = true)
                drawSeries(upSamples, max(0, downSamples.size - 1), upColor, withFill = false)
            }
        }

        // 图例：只标当前显示的线
        legendPaint.textSize = Ui.dpf(context, 11f)
        var lx = left
        if (curveMode != CurveMode.UP && downSamples.isNotEmpty()) {
            legendPaint.color = Ui.PURPLE_LIGHT
            canvas.drawText("— 下载", lx, top - Ui.dpf(context, 7f), legendPaint)
            lx += Ui.dpf(context, 52f)
        }
        if (curveMode != CurveMode.DOWN && upSamples.isNotEmpty()) {
            legendPaint.color = upColor
            canvas.drawText("— 上传", lx, top - Ui.dpf(context, 7f), legendPaint)
        }
    }
}

/**
 * 浅色静态背景：暖米白底 + 极淡薄荷/暖橙微光 + 极淡星点，
 * 与工具/历史页 Bento 浅色和液态玻璃 dock 统一（杨 2026-12-31
 * 选定测速页改浅色）。全部预渲染成半分辨率位图，onDraw 只贴
 * 一张图，无帧循环、无逐点绘制，保流畅。
 */
class DeepBackgroundView(ctx: Context) : View(ctx) {
    private var bgBitmap: android.graphics.Bitmap? = null
    private var bgW = -1
    private var bgH = -1
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dstRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && (w != bgW || h != bgH)) {
            bgW = w; bgH = h
            bgBitmap?.recycle()
            bgBitmap = render(w, h)
        }
    }

    private fun render(w: Int, h: Int): android.graphics.Bitmap {
        // 半分辨率渲染再放大：星云/星点柔和不锐，内存和填充都省
        val bw = max(1, w / 2)
        val bh = max(1, h / 2)
        val bmp = android.graphics.Bitmap.createBitmap(
            bw, bh, android.graphics.Bitmap.Config.ARGB_8888
        )
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // 底色渐变
        p.shader = LinearGradient(
            0f, 0f, bw.toFloat(), bh.toFloat(),
            Ui.SPEED_BG_TOP, Ui.SPEED_BG_BOTTOM,
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), p)
        // 星云微光（两团，克制）
        fun nebula(cxf: Float, cyf: Float, rf: Float, color: Int, alpha: Int) {
            p.shader = RadialGradient(
                bw * cxf, bh * cyf, bw * rf,
                Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)),
                Color.argb(0, Color.red(color), Color.green(color), Color.blue(color)),
                Shader.TileMode.CLAMP
            )
            c.drawCircle(bw * cxf, bh * cyf, bw * rf, p)
        }
        nebula(0.20f, 0.16f, 0.48f, Ui.NEBULA1, Ui.NEBULA1_A)
        nebula(0.82f, 0.84f, 0.44f, Ui.NEBULA2, Ui.NEBULA2_A)
        nebula(0.50f, 0.32f, 0.52f, Ui.NEBULA3, Ui.NEBULA3_A)
        p.shader = null
        // 静态星点：固定种子，每次渲染一致
        val rnd = Random(7)
        p.style = Paint.Style.FILL
        repeat(120) {
            val x = rnd.nextFloat() * bw
            val y = rnd.nextFloat() * bh
            val r = 0.5f + rnd.nextFloat() * 1.1f
            val a = Ui.STAR_A_MIN + (rnd.nextFloat() * Ui.STAR_A_SPAN).toInt()
            p.color = Color.argb(a, Color.red(Ui.STAR), Color.green(Ui.STAR), Color.blue(Ui.STAR))
            c.drawCircle(x, y, r, p)
        }
        return bmp
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bgBitmap ?: return
        dstRect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(bmp, null, dstRect, bmpPaint)
    }
}

/**
 * 平滑数字：整体一个 TextView 正常排版（数位间距为正常字体间距），
 * 数值变化时做插值动画从当前显示值过渡到目标值，不逐位滚动。
 * 非数字文本（如「—」「测不了」）直接显示并清除插值状态。
 */
class SmoothNumberView(ctx: Context) : TextView(ctx) {
    var numberSizeSp: Float = 20f
        set(v) { field = v; textSize = v }
    var numberColor: Int = Ui.TEXT
        set(v) { field = v; setTextColor(v) }

    private var animator: ValueAnimator? = null
    private var displayedValue: Double? = null

    init {
        textSize = numberSizeSp
        setTextColor(numberColor)
        setTypeface(typeface, Typeface.BOLD)
        letterSpacing = 0f
        includeFontPadding = false
        // 等宽数字：插值过程中宽度稳定，不左右抖
        fontFeatureSettings = "tnum"
    }

    private fun formatValue(v: Double, decimals: Int): String =
        String.format(java.util.Locale.US, "%.${decimals}f", v)

    private fun setRaw(s: String) {
        super.setText(s, BufferType.NORMAL)
    }

    override fun setText(text: CharSequence?, type: BufferType?) {
        val s = text?.toString() ?: ""
        val target = s.toDoubleOrNull()
        if (target == null) {
            animator?.cancel(); animator = null
            displayedValue = null
            if (getText()?.toString() != s) setRaw(s)
            return
        }
        val decimals = if (s.contains('.')) 1 else 0
        val from = displayedValue
        // 不可见（工具页等隐藏页的指标）不跑动画，直接定格，
        // 免得测速时一堆隐藏数字在后台逐帧 setText 抢主线程
        if (from == null || from == target || !isShown) {
            animator?.cancel(); animator = null
            displayedValue = target
            val formatted = formatValue(target, decimals)
            if (getText()?.toString() != formatted) setRaw(formatted)
            return
        }
        animator?.cancel()
        animator = ValueAnimator.ofFloat(from.toFloat(), target.toFloat()).apply {
            // 测速回调约 200ms 一次：190ms 内收尾，不与下一次更新叠帧
            duration = 190
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val v = (it.animatedValue as Float).toDouble()
                displayedValue = v
                val formatted = formatValue(v, decimals)
                if (getText()?.toString() != formatted) setRaw(formatted)
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel(); animator = null
        super.onDetachedFromWindow()
    }
}

/** 趋势小图：下载（绿，带面积填充）与延迟（橙）两条线，各自归一化 */
class TrendView(ctx: Context) : View(ctx) {
    var data: List<Result> = emptyList()
        set(v) { field = v; invalidate() }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), Ui.dp(context, 124))
    }

    override fun onDraw(canvas: Canvas) {
        if (data.size < 2) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Ui.SUB; textSize = Ui.dpf(context, 13f); textAlign = Paint.Align.CENTER
            }
            canvas.drawText("测两次以上，这里会出现趋势图", width / 2f, height / 2f, p)
            return
        }
        val pts = data.reversed() // 时间正序
        val pad = Ui.dpf(context, 10f)
        val top = Ui.dpf(context, 22f)
        val w = width - pad * 2
        val h = height - top - pad
        // 浅色网格线
        val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ui.BORDER; strokeWidth = 1f
        }
        for (i in 0..3) {
            val y = top + h * i / 3f
            canvas.drawLine(pad, y, pad + w, y, grid)
        }
        fun points(values: List<Double>): List<Pair<Float, Float>> {
            val max = (values.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
            return values.mapIndexed { i, v ->
                val x = pad + w * i / (values.size - 1)
                val y = top + h * (1 - (v / max).toFloat().coerceIn(0f, 1f))
                x to y
            }
        }
        fun line(values: List<Double>, color: Int, fill: Boolean) {
            val ps = points(values)
            if (fill) {
                val path = Path().apply {
                    moveTo(ps.first().first, top + h)
                    ps.forEach { lineTo(it.first, it.second) }
                    lineTo(ps.last().first, top + h)
                    close()
                }
                canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = Color.argb(36, Color.red(color), Color.green(color), Color.blue(color))
                    style = Paint.Style.FILL
                })
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color; style = Paint.Style.STROKE
                strokeWidth = Ui.dpf(context, 2.5f); strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val path = Path().apply {
                moveTo(ps.first().first, ps.first().second)
                ps.drop(1).forEach { lineTo(it.first, it.second) }
            }
            canvas.drawPath(path, paint)
            val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            val dotCore = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE }
            ps.forEach {
                canvas.drawCircle(it.first, it.second, Ui.dpf(context, 3.5f), dot)
                canvas.drawCircle(it.first, it.second, Ui.dpf(context, 1.6f), dotCore)
            }
        }
        line(pts.map { it.downMbps }, Ui.ACCENT, fill = true)
        line(pts.map { it.pingMs.coerceAtLeast(0.0) }, Ui.ORANGE, fill = false)
        val legend = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = Ui.dpf(context, 11f); typeface = Typeface.DEFAULT_BOLD
        }
        legend.color = Ui.ACCENT
        canvas.drawText("— 下载 Mbps", pad, Ui.dpf(context, 13f), legend)
        legend.color = Ui.ORANGE
        canvas.drawText("— 延迟 ms", pad + Ui.dpf(context, 92f), Ui.dpf(context, 13f), legend)
    }
}
