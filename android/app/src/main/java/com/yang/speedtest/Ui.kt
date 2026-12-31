package com.yang.speedtest

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Bento 风格（与网页版一致）：浅米白底、深墨绿主调、薄荷绿强调、一点橙，
 * 大圆角卡片 + 细边框 + 柔和投影，粗体标题 + 小号灰色说明。
 */
object Ui {
    /** 跟随系统深/浅色（杨 2026-12-31 12:44）：MainActivity 在建 UI 前
     *  按 uiMode 调 applyTheme，系统切换主题时 Activity 重建自动跟随。
     *  浅色 = Bento 暖米白 + 深墨绿/薄荷绿/橙；深色 = 深蓝黑测速页
     *  + 深绿黑工具/历史页。颜色都是 var，建 View 时读取当前一套。 */
    var isDark = false
        private set
    var BG = Color.parseColor("#F4F1EA")
    var CARD = Color.parseColor("#FFFFFF")
    var CARD2 = Color.parseColor("#E7F3EC")
    var DEEP = Color.parseColor("#0B3D2E")
    var DEEP2 = Color.parseColor("#14532D")
    var TEXT = Color.parseColor("#15211B")
    var SUB = Color.parseColor("#6E7A72")
    var ACCENT = Color.parseColor("#12A15C")
    var MINT = Color.parseColor("#35D07F")
    var ORANGE = Color.parseColor("#F26B1D")
    val GOLD get() = ORANGE
    val GREEN get() = MINT
    var BORDER = Color.parseColor("#E4DECF")
    var DANGER = Color.parseColor("#D64545")
    var ON_DEEP = Color.parseColor("#F2F7F3")
    var ON_DEEP_SUB = Color.parseColor("#6E7A72")
    var PURPLE = Color.parseColor("#12A15C")
    var PURPLE_LIGHT = Color.parseColor("#12A15C")
    // 测速页专用
    var SPEED_BG_TOP = Color.parseColor("#F7F4ED")
    var SPEED_BG_BOTTOM = Color.parseColor("#F1EDE2")
    var BIG_NUM = Color.parseColor("#0B3D2E")
    var GAUGE_TRACK = Color.parseColor("#DBE8DE")
    var GAUGE_INNER = Color.argb(60, 18, 161, 92)
    var GAUGE_TICK = Color.argb(110, 110, 122, 114)
    var GAUGE_LABEL = Color.argb(190, 110, 122, 114)
    var ARC_DOWN_START = Color.parseColor("#0B3D2E")
    var ARC_DOWN_END = Color.parseColor("#35D07F")
    var ARC_UP_START = Color.parseColor("#FBBF24")
    var ARC_UP_END = Color.parseColor("#F97316")
    var NEEDLE = Color.parseColor("#0B3D2E")
    var UP_COLOR = Color.parseColor("#F26B1D")
    var GRID = Color.argb(70, 228, 222, 207)
    var GRID_BASE = Color.argb(130, 205, 198, 180)
    var NEBULA1 = Color.parseColor("#BFE8D2"); var NEBULA1_A = 64
    var NEBULA2 = Color.parseColor("#FBD9BE"); var NEBULA2_A = 52
    var NEBULA3 = Color.parseColor("#D9EFE2"); var NEBULA3_A = 58
    var STAR = Color.rgb(18, 120, 80); var STAR_A_MIN = 22; var STAR_A_SPAN = 42
    var PILL_TEXT = Color.parseColor("#0B3D2E")
    var PILL_TOP = Color.argb(215, 255, 255, 255)
    var PILL_BOTTOM = Color.argb(190, 231, 243, 236)
    var PILL_STROKE = Color.argb(150, 190, 205, 190)
    var START_TOP = Color.parseColor("#1B7A4B")
    var START_BOTTOM = Color.parseColor("#0B3D2E")
    var START_HALO = Color.argb(46, 53, 208, 127)
    var START_STROKE = Color.argb(170, 160, 240, 195)
    var PROGRESS_BG = Color.argb(70, 11, 61, 46)
    // dock 液态玻璃
    var DOCK_BODY = intArrayOf(
        Color.argb(168, 255, 255, 255), Color.argb(118, 240, 248, 255),
        Color.argb(150, 214, 232, 246))
    var DOCK_RIM = Color.argb(72, 120, 155, 195)
    var DOCK_PILL = intArrayOf(
        Color.argb(196, 224, 242, 254), Color.argb(178, 165, 216, 252),
        Color.argb(205, 125, 197, 248))
    var DOCK_SELECTED = Color.parseColor("#0369A1")
    var DOCK_UNSELECTED = Color.parseColor("#5B6B7C")
    var DOCK_GLOW = Color.rgb(56, 189, 248)
    var DOCK_GLOW_SHADOW = Color.argb(110, 14, 165, 233)

    fun applyTheme(dark: Boolean) {
        isDark = dark
        if (!dark) {
            BG = Color.parseColor("#F4F1EA"); CARD = Color.parseColor("#FFFFFF")
            CARD2 = Color.parseColor("#E7F3EC"); DEEP = Color.parseColor("#0B3D2E")
            DEEP2 = Color.parseColor("#14532D"); TEXT = Color.parseColor("#15211B")
            SUB = Color.parseColor("#6E7A72"); ACCENT = Color.parseColor("#12A15C")
            MINT = Color.parseColor("#35D07F"); ORANGE = Color.parseColor("#F26B1D")
            BORDER = Color.parseColor("#E4DECF"); DANGER = Color.parseColor("#D64545")
            ON_DEEP_SUB = Color.parseColor("#6E7A72")
            PURPLE = Color.parseColor("#12A15C"); PURPLE_LIGHT = Color.parseColor("#12A15C")
            SPEED_BG_TOP = Color.parseColor("#F7F4ED")
            SPEED_BG_BOTTOM = Color.parseColor("#F1EDE2")
            BIG_NUM = Color.parseColor("#0B3D2E")
            GAUGE_TRACK = Color.parseColor("#DBE8DE")
            GAUGE_INNER = Color.argb(60, 18, 161, 92)
            GAUGE_TICK = Color.argb(110, 110, 122, 114)
            GAUGE_LABEL = Color.argb(190, 110, 122, 114)
            ARC_DOWN_START = Color.parseColor("#0B3D2E")
            ARC_DOWN_END = Color.parseColor("#35D07F")
            ARC_UP_START = Color.parseColor("#FBBF24")
            ARC_UP_END = Color.parseColor("#F97316")
            NEEDLE = Color.parseColor("#0B3D2E")
            UP_COLOR = Color.parseColor("#F26B1D")
            GRID = Color.argb(70, 228, 222, 207)
            GRID_BASE = Color.argb(130, 205, 198, 180)
            NEBULA1 = Color.parseColor("#BFE8D2"); NEBULA1_A = 64
            NEBULA2 = Color.parseColor("#FBD9BE"); NEBULA2_A = 52
            NEBULA3 = Color.parseColor("#D9EFE2"); NEBULA3_A = 58
            STAR = Color.rgb(18, 120, 80); STAR_A_MIN = 22; STAR_A_SPAN = 42
            PILL_TEXT = Color.parseColor("#0B3D2E")
            PILL_TOP = Color.argb(215, 255, 255, 255)
            PILL_BOTTOM = Color.argb(190, 231, 243, 236)
            PILL_STROKE = Color.argb(150, 190, 205, 190)
            START_TOP = Color.parseColor("#1B7A4B")
            START_BOTTOM = Color.parseColor("#0B3D2E")
            START_HALO = Color.argb(46, 53, 208, 127)
            START_STROKE = Color.argb(170, 160, 240, 195)
            PROGRESS_BG = Color.argb(70, 11, 61, 46)
            DOCK_BODY = intArrayOf(
                Color.argb(168, 255, 255, 255), Color.argb(118, 240, 248, 255),
                Color.argb(150, 214, 232, 246))
            DOCK_RIM = Color.argb(72, 120, 155, 195)
            DOCK_PILL = intArrayOf(
                Color.argb(196, 224, 242, 254), Color.argb(178, 165, 216, 252),
                Color.argb(205, 125, 197, 248))
            DOCK_SELECTED = Color.parseColor("#0369A1")
            DOCK_UNSELECTED = Color.parseColor("#5B6B7C")
            DOCK_GLOW = Color.rgb(56, 189, 248)
            DOCK_GLOW_SHADOW = Color.argb(110, 14, 165, 233)
        } else {
            BG = Color.parseColor("#0C1712"); CARD = Color.parseColor("#16241C")
            CARD2 = Color.parseColor("#1C3327"); DEEP = Color.parseColor("#8FE8B8")
            DEEP2 = Color.parseColor("#35D07F"); TEXT = Color.parseColor("#EDF5EF")
            SUB = Color.parseColor("#9DB3A6"); ACCENT = Color.parseColor("#35D07F")
            MINT = Color.parseColor("#35D07F"); ORANGE = Color.parseColor("#FF8A3D")
            BORDER = Color.parseColor("#26392E"); DANGER = Color.parseColor("#FF7A7A")
            ON_DEEP_SUB = Color.parseColor("#A5B4D4")
            PURPLE = Color.parseColor("#0EA5E9"); PURPLE_LIGHT = Color.parseColor("#7DD3FC")
            SPEED_BG_TOP = Color.parseColor("#020617")
            SPEED_BG_BOTTOM = Color.parseColor("#071A33")
            BIG_NUM = Color.WHITE
            GAUGE_TRACK = Color.argb(38, 125, 211, 252)
            GAUGE_INNER = Color.argb(34, 125, 211, 252)
            GAUGE_TICK = Color.argb(90, 165, 196, 232)
            GAUGE_LABEL = Color.argb(150, 165, 196, 232)
            ARC_DOWN_START = Color.parseColor("#22D3EE")
            ARC_DOWN_END = Color.parseColor("#2563EB")
            ARC_UP_START = Color.parseColor("#FBBF24")
            ARC_UP_END = Color.parseColor("#F97316")
            NEEDLE = Color.WHITE
            UP_COLOR = Color.parseColor("#F5A65B")
            GRID = Color.argb(26, 190, 200, 255)
            GRID_BASE = Color.argb(52, 190, 200, 255)
            NEBULA1 = Color.parseColor("#0E4D92"); NEBULA1_A = 40
            NEBULA2 = Color.parseColor("#0B7285"); NEBULA2_A = 30
            NEBULA3 = Color.parseColor("#123A6E"); NEBULA3_A = 34
            STAR = Color.rgb(190, 220, 255); STAR_A_MIN = 50; STAR_A_SPAN = 110
            PILL_TEXT = Color.WHITE
            PILL_TOP = Color.argb(36, 255, 255, 255)
            PILL_BOTTOM = Color.argb(36, 255, 255, 255)
            PILL_STROKE = Color.argb(90, 255, 255, 255)
            START_TOP = Color.parseColor("#38BDF8")
            START_BOTTOM = Color.parseColor("#2563EB")
            START_HALO = Color.argb(52, 14, 165, 233)
            START_STROKE = Color.argb(170, 186, 230, 253)
            PROGRESS_BG = Color.argb(40, 255, 255, 255)
            DOCK_BODY = intArrayOf(
                Color.argb(150, 38, 54, 72), Color.argb(118, 22, 34, 50),
                Color.argb(150, 14, 26, 42))
            DOCK_RIM = Color.argb(72, 150, 180, 215)
            DOCK_PILL = intArrayOf(
                Color.argb(205, 56, 130, 200), Color.argb(190, 28, 100, 190),
                Color.argb(215, 20, 80, 170))
            DOCK_SELECTED = Color.parseColor("#E0F2FE")
            DOCK_UNSELECTED = Color.parseColor("#93A7BC")
            DOCK_GLOW = Color.rgb(56, 189, 248)
            DOCK_GLOW_SHADOW = Color.argb(130, 14, 165, 233)
        }
    }

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()
    fun dpf(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density

    /** 白色 Bento 卡片：20dp 大圆角、细边框、柔和投影 */
    fun card(ctx: Context, fill: Int = CARD): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(ctx, 20).toFloat()
            setStroke(dp(ctx, 1), BORDER)
        }
        elevation = dpf(ctx, 2f)
        val p = dp(ctx, 16)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(ctx, 12) }
    }

    /** 浅色渐变卡片（薄荷浅底，与 Bento 浅色统一） */
    fun cardDeep(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(CARD2, BG)
        ).apply {
            cornerRadius = dp(ctx, 24).toFloat()
            setStroke(dp(ctx, 1), BORDER)
        }
        elevation = dpf(ctx, 3f)
        val p = dp(ctx, 16)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(ctx, 12) }
    }

    fun title(ctx: Context, s: String, size: Float = 20f, color: Int = TEXT): TextView =
        TextView(ctx).apply {
            text = s; textSize = size; setTextColor(color)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            letterSpacing = -0.01f
        }

    fun body(ctx: Context, s: String, size: Float = 15f, color: Int = TEXT): TextView =
        TextView(ctx).apply { text = s; textSize = size; setTextColor(color) }

    fun sub(ctx: Context, s: String): TextView = body(ctx, s, 13f, SUB)

    /** 小标签：大写感小字 + 前置彩色圆点由调用方拼，这里只给文字样式 */
    fun label(ctx: Context, s: String, color: Int = SUB): TextView = TextView(ctx).apply {
        text = s; textSize = 12f; setTextColor(color)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        letterSpacing = 0.08f
    }

    /**
     * 按钮：胶囊圆角。primary = 液态玻璃质感的深绿玻璃
     * （半透明渐变 + 顶部高光层 + 亮描边）；次按钮 = 白底细边框。
     */
    fun button(ctx: Context, s: String, primary: Boolean = false): Button = Button(ctx).apply {
        text = s
        isAllCaps = false
        textSize = 15f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        stateListAnimator = null
        elevation = dpf(ctx, if (primary) 4f else 1.5f)
        if (primary) {
            setTextColor(Color.WHITE)
            val base = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.argb(235, 16, 92, 66), Color.argb(245, 9, 56, 42))
            ).apply {
                cornerRadius = dp(ctx, 999).toFloat()
                setStroke(dp(ctx, 1), Color.argb(140, 160, 240, 195))
            }
            // 顶部高光：上半截白渐隐，模拟玻璃反光
            val gloss = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(90, 255, 255, 255), Color.argb(0, 255, 255, 255))
            ).apply { cornerRadius = dp(ctx, 999).toFloat() }
            background = LayerDrawable(arrayOf(base, gloss)).apply {
                setLayerInset(1, dp(ctx, 2), dp(ctx, 2), dp(ctx, 2), dp(ctx, 22))
            }
        } else {
            setTextColor(TEXT)
            background = GradientDrawable().apply {
                setColor(CARD)
                cornerRadius = dp(ctx, 999).toFloat()
                setStroke(dp(ctx, 1), BORDER)
            }
        }
        val ph = dp(ctx, 18); val pv = dp(ctx, 12)
        setPadding(ph, pv, ph, pv)
    }

    /**
     * 圆形开始按钮：深绿液态玻璃（渐变 + 顶部高光 + 外圈半透明光晕环），
     * 浅色测速页圆环中央，点击开始测速。
     */
    fun gaugeStartButton(ctx: Context, s: String): Button = Button(ctx).apply {
        text = s
        isAllCaps = false
        textSize = 21f
        setTextColor(Color.WHITE)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        stateListAnimator = null
        elevation = dpf(ctx, 6f)
        val halo = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(START_HALO)
        }
        val base = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(START_TOP, START_BOTTOM)
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(ctx, 1), START_STROKE)
        }
        val gloss = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(110, 255, 255, 255), Color.argb(0, 255, 255, 255))
        ).apply { shape = GradientDrawable.OVAL }
        val ring = dp(ctx, 9)
        background = LayerDrawable(arrayOf(halo, base, gloss)).apply {
            setLayerInset(1, ring, ring, ring, ring)
            setLayerInset(2, ring + dp(ctx, 3), ring + dp(ctx, 3), ring + dp(ctx, 3), dp(ctx, 58))
        }
        setPadding(dp(ctx, 12), dp(ctx, 12), dp(ctx, 12), dp(ctx, 12))
    }

    /** 浅色页小胶囊按钮（节点/停止/分享）：半透明白玻璃 + 深墨绿字 */
    fun deepPillButton(ctx: Context, s: String): Button = Button(ctx).apply {
        text = s
        isAllCaps = false
        textSize = 13f
        setTextColor(PILL_TEXT)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        stateListAnimator = null
        minHeight = 0
        minimumHeight = 0
        minWidth = 0
        minimumWidth = 0
        elevation = dpf(ctx, 2f)
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(PILL_TOP, PILL_BOTTOM)
        ).apply {
            cornerRadius = dp(ctx, 999).toFloat()
            setStroke(dp(ctx, 1), PILL_STROKE)
        }
        setPadding(dp(ctx, 16), dp(ctx, 7), dp(ctx, 16), dp(ctx, 7))
    }

    /** 深绿胶囊主按钮（测速页「再测一次」）：深绿渐变 + 顶部高光 */
    fun purplePillButton(ctx: Context, s: String): Button = Button(ctx).apply {
        text = s
        isAllCaps = false
        textSize = 16f
        setTextColor(Color.WHITE)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        stateListAnimator = null
        elevation = dpf(ctx, 5f)
        val base = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(START_TOP, START_BOTTOM)
        ).apply {
            cornerRadius = dp(ctx, 999).toFloat()
            setStroke(dp(ctx, 1), START_STROKE)
        }
        val gloss = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(90, 255, 255, 255), Color.argb(0, 255, 255, 255))
        ).apply { cornerRadius = dp(ctx, 999).toFloat() }
        background = LayerDrawable(arrayOf(base, gloss)).apply {
            setLayerInset(1, dp(ctx, 2), dp(ctx, 2), dp(ctx, 2), dp(ctx, 24))
        }
        setPadding(dp(ctx, 30), dp(ctx, 13), dp(ctx, 30), dp(ctx, 13))
    }

    /** 彩色小圆点（卡片标签前的点缀） */
    fun dot(ctx: Context, color: Int, sizeDp: Int = 8): View = View(ctx).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
            .apply { marginEnd = dp(ctx, 6) }
    }

    fun spacer(ctx: Context, h: Int): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(ctx, h))
    }

    fun row(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    /** 弹簧感入场：轻微上浮 + 缩放回弹（overshoot），delayMs 做错落 */
    fun springIn(v: View, delayMs: Long = 0) {
        v.alpha = 0f
        v.translationY = dpf(v.context, 18f)
        v.scaleX = 0.97f; v.scaleY = 0.97f
        v.animate()
            .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setDuration(520)
            .setStartDelay(delayMs)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()
    }

    /** 按下回弹：给可点元素加一点物理感 */
    fun pressSpring(v: View) {
        v.setOnTouchListener { view, ev ->
            when (ev.action) {
                android.view.MotionEvent.ACTION_DOWN ->
                    view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(260)
                        .setInterpolator(OvershootInterpolator(2.2f)).start()
            }
            false
        }
    }
}
