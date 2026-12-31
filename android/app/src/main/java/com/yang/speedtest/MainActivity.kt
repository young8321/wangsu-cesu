package com.yang.speedtest

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.telephony.TelephonyManager
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/**
 * 底部 dock 三页结构（杨 2026-12-31 11:15）：
 *  - 测速：只留测速，极简仪表盘（浅色静态背景 + 中央圆环仪表 +
 *    开始按钮 + 大数字 + 速度曲线 + 底部指标行），分享测完才出现；
 *  - 工具：三网延迟检测、网络信息
 *    （最近一次指标/结论/流量提示、测速节点卡杨 2026-12-31
 *    要求去掉，节点选择在测速页左上角胶囊，不丢功能）；
 *  - 历史记录：统计 / 趋势 / 列表 / 详情 / 分享 / 删除。
 * 测速逻辑、节点池、三网检测、数据库沿用；v18 换轻量仪表盘样式
 * （粒子地球测速卡顿，换静态背景 + 圆环弧线/短针单次绘制）。
 */
class MainActivity : Activity() {

    private lateinit var db: Db
    private lateinit var historyPage: HistoryPage

    // 页面容器与 dock
    private val pages = mutableListOf<View>()
    private lateinit var dockView: LiquidDockView
    private var currentTab = 0

    // 测速页
    private lateinit var speedPage: FrameLayout
    private lateinit var gauge: GaugeView
    private lateinit var bgView: DeepBackgroundView
    private lateinit var startBtn: android.widget.Button
    private lateinit var stopBtn: android.widget.Button
    private lateinit var centerCol: LinearLayout
    private lateinit var phaseTv: TextView
    private lateinit var speedVerdictTv: TextView
    private lateinit var doneBtnRow: LinearLayout
    private lateinit var shareBtn: android.widget.Button
    private lateinit var progress: ProgressBar
    private lateinit var overlayDown: TextView
    private lateinit var overlayUp: TextView
    private lateinit var overlayPing: TextView
    private lateinit var overlayJitter: TextView
    private lateinit var nodePill: android.widget.Button
    private lateinit var netPill: TextView

    // 工具页
    private lateinit var netTv: TextView
    // 三网延迟行控件：方式标注（TCPing/官网）、数值、抖动/最低小字、「最快」徽章
    private class CarrierRow(
        val method: TextView, val value: TextView, val sub: TextView, val badge: TextView
    )
    private val carrierViews = mutableMapOf<String, CarrierRow>()
    private lateinit var carrierVerdictTv: TextView
    private lateinit var carrierBtn: android.widget.Button
    @Volatile private var carrierRunning = false

    // 检查更新
    private lateinit var updateStatusTv: TextView
    private lateinit var updateBtn: android.widget.Button
    private lateinit var downloadBtn: android.widget.Button
    @Volatile private var updateRunning = false
    private var pendingRelease: Updater.Release? = null
    private var pendingApk: java.io.File? = null

    @Volatile private var running = false
    private var done = false
    private var last: Result? = null

    // 节点模式：0=自动（全部节点短测吞吐选最快），1=国内（自动），2=海外（自动），
    // >=3 为手动指定 Engine.ALL[mode-3]
    private var modeIdx = 0

    private fun modeLabels(): List<String> =
        listOf("自动（选最快节点）", "国内节点（自动）", "海外节点（自动）") +
            Engine.ALL.map { it.display }

    private fun modeCandidates(): List<Engine.Server> = when (modeIdx) {
        0 -> Engine.ALL
        1 -> Engine.DOMESTIC
        2 -> Engine.OVERSEAS
        else -> listOf(Engine.ALL[modeIdx - 3])
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 跟随系统深/浅色：建 UI 前按 uiMode 选配色；manifest 未声明
        // uiMode configChanges，系统切换主题时 Activity 重建自动跟随
        val night = resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK
        Ui.applyTheme(night == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        db = Db(this)
        modeIdx = getSharedPreferences("prefs", Context.MODE_PRIVATE).getInt("mode_v7", 0)
            .coerceIn(0, modeLabels().size - 1)
        buildUi()
        updateNetInfo()
        switchTab(savedInstanceState?.getInt("tab", 0) ?: 0, animate = false)
    }

    // ---------- 页面骨架：三页 + 悬浮 dock ----------

    private fun buildUi() {
        val frame = FrameLayout(this)
        val container = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val speed = buildSpeedPage()
        val tools = buildToolsPage()
        historyPage = HistoryPage(this, db)
        pages.addAll(listOf(speed, tools, historyPage.view))
        pages.forEach { container.addView(it) }
        frame.addView(container)
        frame.addView(buildDock())
        setContentView(frame)
    }

    /**
     * 液态玻璃 dock（杨 2026-12-31 12:28：要液态玻璃感、能滑动切换）：
     * 半透明玻璃胶囊（柔和渐变，无高光线条），滑块跟随手指滑动、松手吸附。
     * 高度钉死 68dp（v23 修复：WRAP_CONTENT 会被子 View 撑满全屏），
     * 左右边距 18dp、底部 16dp，悬浮在内容之上。
     */
    private fun buildDock(): LiquidDockView {
        dockView = LiquidDockView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Ui.dp(this@MainActivity, 68),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                marginStart = Ui.dp(this@MainActivity, 18)
                marginEnd = Ui.dp(this@MainActivity, 18)
                bottomMargin = Ui.dp(this@MainActivity, 16)
            }
            onSelect = { index -> switchTab(index) }
            onPreview = { index -> previewTab(index) }
        }
        return dockView
    }

    /** dock 滑动预览：滑块越过中点就先把页面切过去（无淡入动画），
     *  松手吸附后 onSelect 再走 switchTab 收尾；拖回去同样切回来。 */
    private fun previewTab(index: Int) {
        if (index == currentTab) return
        currentTab = index
        pages.forEachIndexed { i, page ->
            page.animate().cancel()
            page.visibility = if (i == index) View.VISIBLE else View.GONE
            if (i == index) { page.alpha = 1f; page.translationY = 0f }
        }
        if (index == 2) historyPage.refresh()
        if (index == 1) updateNetInfo()
    }

    private fun switchTab(index: Int, animate: Boolean = true) {
        if (index == currentTab && animate) return
        currentTab = index
        pages.forEachIndexed { i, page ->
            if (i == index) {
                page.visibility = View.VISIBLE
                if (animate) {
                    page.alpha = 0f
                    page.translationY = Ui.dpf(this, 22f)
                    page.animate().alpha(1f).translationY(0f).setDuration(320)
                        .setInterpolator(android.view.animation.DecelerateInterpolator())
                        .start()
                } else {
                    page.alpha = 1f; page.translationY = 0f
                }
            } else {
                page.animate().cancel()
                page.visibility = View.GONE
            }
        }
        dockView.setSelected(index, animate)
        if (index == 2) historyPage.refresh()
        if (index == 1) updateNetInfo()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", currentTab)
    }

    override fun onBackPressed() {
        when {
            running && currentTab == 0 -> stopTest()
            currentTab != 0 -> switchTab(0)
            else -> super.onBackPressed()
        }
    }

    // ---------- 第一页：极简仪表盘测速 ----------

    private fun buildSpeedPage(): FrameLayout {
        speedPage = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Ui.SPEED_BG_TOP, Ui.SPEED_BG_BOTTOM)
            )
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        bgView = DeepBackgroundView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            isClickable = false
        }
        speedPage.addView(bgView)
        gauge = GaugeView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            needleVisible = false
            isClickable = false
        }
        speedPage.addView(gauge)

        // 顶部：节点选择小胶囊（左）+ 网络信息（右）
        val topRow = Ui.row(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
            val ph = Ui.dp(this@MainActivity, 16)
            setPadding(ph, Ui.dp(this@MainActivity, 20), ph, 0)
        }
        nodePill = Ui.deepPillButton(this, "节点：${modeLabels()[modeIdx]}").apply {
            setOnClickListener { pickNodeMode() }
        }
        Ui.pressSpring(nodePill)
        topRow.addView(nodePill)
        topRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        netPill = Ui.body(this, "网络：检测中…", 12f, Ui.ON_DEEP_SUB).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        topRow.addView(netPill)
        speedPage.addView(topRow)

        // 中央开始按钮（圆环中心），点了 morph 为仪表开始测
        startBtn = Ui.gaugeStartButton(this, "开始测速").apply {
            val size = Ui.dp(this@MainActivity, 132)
            layoutParams = FrameLayout.LayoutParams(
                size, size, Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
            setOnClickListener { if (!running) startTest() }
        }
        Ui.pressSpring(startBtn)
        speedPage.addView(startBtn)

        // 中央大数字列：数字 + 单位，居中（测速时出现）
        centerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        }
        val bigNum = SmoothNumberView(this).apply {
            numberSizeSp = 76f
            numberColor = Ui.BIG_NUM
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            text = "0.0"
        }
        val unitTv = Ui.body(this, "Mbps", 15f, Ui.ON_DEEP_SUB).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        centerCol.addView(bigNum)
        centerCol.addView(unitTv)
        speedPage.addView(centerCol)
        gauge.numberView = bigNum
        gauge.onLabel = { unitTv.text = it }

        // 阶段文案：数字下方
        phaseTv = Ui.body(this, "", 15f, Ui.ON_DEEP_SUB).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                marginStart = Ui.dp(this@MainActivity, 24)
                marginEnd = Ui.dp(this@MainActivity, 24)
            }
        }
        speedPage.addView(phaseTv)

        // 一句话结论（测完才出现，阶段文案下方）
        speedVerdictTv = Ui.body(this, "", 14f, Ui.DEEP).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = View.GONE
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                marginStart = Ui.dp(this@MainActivity, 32)
                marginEnd = Ui.dp(this@MainActivity, 32)
            }
        }
        speedPage.addView(speedVerdictTv)

        // 右上停止（测速中出现）
        stopBtn = Ui.deepPillButton(this, "停止").apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = Ui.dp(this@MainActivity, 64)
                marginEnd = Ui.dp(this@MainActivity, 16)
            }
            visibility = View.GONE
            setOnClickListener { if (running) stopTest() }
        }
        Ui.pressSpring(stopBtn)
        speedPage.addView(stopBtn)

        // 底部区：指标行 + 进度条 + 再测一次/分享（dock 上方）
        val bottomCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            val ph = Ui.dp(this@MainActivity, 22)
            setPadding(ph, 0, ph, Ui.dp(this@MainActivity, 112))
        }
        val metricsRow = Ui.row(this)
        fun metricCell(label: String, valueColor: Int): TextView {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            }
            val value = Ui.body(this, "—", 21f, valueColor).apply {
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
            }
            col.addView(value)
            col.addView(Ui.body(this, label, 11f, Ui.ON_DEEP_SUB).apply {
                gravity = Gravity.CENTER
            })
            metricsRow.addView(col)
            return value
        }
        overlayDown = metricCell("下载 Mbps", Ui.PURPLE_LIGHT)
        overlayUp = metricCell("上传 Mbps", Ui.ORANGE)
        overlayPing = metricCell("延迟 ms", Ui.TEXT)
        overlayJitter = metricCell("抖动 ms", Ui.TEXT)
        bottomCol.addView(metricsRow)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progress = 0
            progressTintList = ColorStateList.valueOf(Ui.PURPLE_LIGHT)
            progressBackgroundTintList = ColorStateList.valueOf(Ui.PROGRESS_BG)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this@MainActivity, 6)
            ).apply { topMargin = Ui.dp(this@MainActivity, 16) }
        }
        bottomCol.addView(progress)

        // 测完才出现的按钮行：再测一次 + 分享结果
        doneBtnRow = Ui.row(this).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Ui.dp(this@MainActivity, 20) }
        }
        val againBtn = Ui.purplePillButton(this, "再测一次").apply {
            setOnClickListener { if (!running) startTest() }
        }
        Ui.pressSpring(againBtn)
        doneBtnRow.addView(againBtn)
        shareBtn = Ui.deepPillButton(this, "分享结果").apply {
            textSize = 16f
            setPadding(Ui.dp(this@MainActivity, 30), Ui.dp(this@MainActivity, 13),
                Ui.dp(this@MainActivity, 30), Ui.dp(this@MainActivity, 13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = Ui.dp(this@MainActivity, 14) }
            setOnClickListener { last?.let { Share.share(this@MainActivity, it) } }
        }
        Ui.pressSpring(shareBtn)
        doneBtnRow.addView(shareBtn)
        bottomCol.addView(doneBtnRow)
        speedPage.addView(bottomCol)
        bottomCol.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (bottomCol.height > 0) gauge.bottomInsetPx = bottomCol.height
        }

        // 分区布局：圆环 / 阶段+结论文字 / 曲线 / 指标行各占独立区域。
        // 文字区底边实时同步给曲线层（gauge.curveTopInsetPx），曲线与
        // 图例排在文字下方，测速中/测完/空闲都不重叠（v19 修结论压线）
        fun layoutSpeedZones() {
            if (speedPage.height <= 0) return
            val cy = speedPage.height * GaugeView.CENTER_Y_FRACTION
            val r = minOf(speedPage.width * 0.36f, speedPage.height * 0.20f)
            startBtn.translationY = cy - startBtn.height / 2f
            centerCol.translationY = cy - centerCol.height / 2f
            phaseTv.translationY = cy + r + Ui.dp(this@MainActivity, 16)
            speedVerdictTv.translationY = phaseTv.translationY +
                phaseTv.height + Ui.dp(this@MainActivity, 4)
            val textBottom = when {
                speedVerdictTv.visibility == View.VISIBLE ->
                    speedVerdictTv.translationY + speedVerdictTv.height
                phaseTv.visibility == View.VISIBLE ->
                    phaseTv.translationY + phaseTv.height
                else -> cy + r
            }
            gauge.curveTopInsetPx =
                (textBottom + Ui.dp(this@MainActivity, 8)).toInt()
        }
        speedPage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            layoutSpeedZones()
        }
        // 结论出现/换行导致高度变化时也要重新分区
        phaseTv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            layoutSpeedZones()
        }
        speedVerdictTv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            layoutSpeedZones()
        }
        return speedPage
    }

    // ---------- 第二页：工具（三网延迟 + 网络信息） ----------

    private fun buildToolsPage(): ScrollView {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            val p = Ui.dp(this@MainActivity, 16)
            setPadding(p, p, p, Ui.dp(this@MainActivity, 116))
        }
        val entrance = mutableListOf<View>()

        // 头部：标题 + 橙点 + 右侧小徽章
        val headRow = Ui.row(this).apply { gravity = Gravity.CENTER_VERTICAL }
        headRow.addView(Ui.title(this, "工具", 28f))
        headRow.addView(Ui.dot(this, Ui.ORANGE, 10).apply {
            (layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = Ui.dp(this@MainActivity, 6); marginEnd = 0
            }
        })
        headRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        headRow.addView(Ui.label(this, "TOOLS", Ui.DEEP).apply {
            background = GradientDrawable().apply {
                setColor(Ui.CARD2)
                cornerRadius = Ui.dp(this@MainActivity, 999).toFloat()
            }
            val ph = Ui.dp(this@MainActivity, 10); val pv = Ui.dp(this@MainActivity, 5)
            setPadding(ph, pv, ph, pv)
        })
        root.addView(headRow); entrance.add(headRow)
        netTv = Ui.sub(this, "网络：检测中…").apply {
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, 0)
        }
        root.addView(netTv); entrance.add(netTv)
        root.addView(Ui.spacer(this, 12))

        // 三网延迟卡：电信 / 联通 / 移动 各一行（中位 + 抖动/最低），最快标绿
        val carrierCard = Ui.card(this)
        val carrierLabRow = Ui.row(this).apply { gravity = Gravity.CENTER_VERTICAL }
        carrierLabRow.addView(Ui.dot(this, Ui.ACCENT))
        carrierLabRow.addView(Ui.label(this, "三网延迟 ms"))
        carrierCard.addView(carrierLabRow)
        carrierCard.addView(Ui.spacer(this, 4))
        val dotColors = mapOf(
            "ct" to Ui.ACCENT, "cu" to Ui.ORANGE, "cm" to Ui.DEEP
        )
        for (c in Engine.CARRIERS) {
            val row = Ui.row(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, Ui.dp(this@MainActivity, 5), 0, Ui.dp(this@MainActivity, 5))
            }
            row.addView(Ui.dot(this, dotColors[c.key] ?: Ui.SUB))
            row.addView(Ui.body(this, c.name, 16f).apply {
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            val methodTv = Ui.sub(this, "  ${c.nodeLabel}").apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(methodTv)
            val badge = Ui.label(this, "最快", Color.WHITE).apply {
                background = GradientDrawable().apply {
                    setColor(Ui.ACCENT)
                    cornerRadius = Ui.dp(this@MainActivity, 999).toFloat()
                }
                val ph = Ui.dp(this@MainActivity, 8); val pv = Ui.dp(this@MainActivity, 3)
                setPadding(ph, pv, ph, pv)
                visibility = View.GONE
            }
            row.addView(badge)
            val valueCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                minimumWidth = Ui.dp(this@MainActivity, 96)
            }
            val value = Ui.body(this, "—", 18f).apply {
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.END
            }
            val sub = Ui.sub(this, "").apply { gravity = Gravity.END }
            valueCol.addView(value)
            valueCol.addView(sub)
            row.addView(valueCol)
            carrierViews[c.key] = CarrierRow(methodTv, value, sub, badge)
            carrierCard.addView(row)
        }
        carrierVerdictTv = Ui.body(this, "", 14f, Ui.DEEP).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            visibility = View.GONE
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, 0)
        }
        carrierCard.addView(carrierVerdictTv)
        carrierCard.addView(Ui.sub(this, "电信/移动优先测广东 TCPing 地址（花瓣测速清单，地址可能失效，测不通自动改测官网）；联通测官网 HTTPS 往返。都不是 ICMP ping，看相对快慢就行。开了代理测的可能是代理那条路。完整测速也会自动带上三网延迟。").apply {
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, 0)
        })
        carrierBtn = Ui.button(this, "单独测三网").apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Ui.dp(this@MainActivity, 10) }
            setOnClickListener { startCarrierOnly() }
        }
        Ui.pressSpring(carrierBtn)
        carrierCard.addView(carrierBtn)
        root.addView(carrierCard); entrance.add(carrierCard)

        // 检查更新卡：查 GitHub 最新 Release，有新版下载后调系统安装器
        root.addView(Ui.spacer(this, 12))
        val updateCard = Ui.card(this)
        val updateLabRow = Ui.row(this).apply { gravity = Gravity.CENTER_VERTICAL }
        updateLabRow.addView(Ui.dot(this, Ui.ORANGE))
        updateLabRow.addView(Ui.label(this, "检查更新"))
        updateCard.addView(updateLabRow)
        val (curName, curCode) = Updater.currentVersion(this)
        updateCard.addView(Ui.body(this, "当前版本 $curName（v$curCode）", 15f).apply {
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, 0)
        })
        updateStatusTv = Ui.sub(this, "新版发布在 GitHub，点下面检查，不用再手动重装。").apply {
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, 0)
        }
        updateCard.addView(updateStatusTv)
        downloadBtn = Ui.button(this, "下载安装", primary = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Ui.dp(this@MainActivity, 10) }
            visibility = View.GONE
            setOnClickListener { onDownloadInstall() }
        }
        Ui.pressSpring(downloadBtn)
        updateCard.addView(downloadBtn)
        updateBtn = Ui.button(this, "检查更新").apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Ui.dp(this@MainActivity, 10) }
            setOnClickListener { startCheckUpdate() }
        }
        Ui.pressSpring(updateBtn)
        updateCard.addView(updateBtn)
        root.addView(updateCard); entrance.add(updateCard)

        entrance.forEachIndexed { i, v -> Ui.springIn(v, i * 65L) }
        return ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            addView(root)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
    }

    // ---------- 网络信息 / 节点选择 ----------

    private fun networkInfo(): String {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return "无网络连接"
        val caps = cm.getNetworkCapabilities(net) ?: return "未知网络"
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动数据"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线网络"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "其他网络"
        }
        var extra = ""
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            try {
                val tm = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
                val op = tm.networkOperatorName
                if (!op.isNullOrBlank()) extra = " · $op"
            } catch (_: Exception) {}
        }
        // 不显示系统估计带宽：它常和实测差很多（如估计 80、实测 284），只会误导
        return type + extra
    }

    private fun updateNetInfo() {
        val info = networkInfo()
        netTv.text = "网络：$info"
        netPill.text = info
    }

    private fun pickNodeMode() {
        if (running) return
        val labels = modeLabels()
        AlertDialog.Builder(this)
            .setTitle("选择测速节点")
            .setSingleChoiceItems(labels.toTypedArray(), modeIdx) { dialog, which ->
                modeIdx = which
                nodePill.text = "节点：${labels[which]}"
                getSharedPreferences("prefs", Context.MODE_PRIVATE)
                    .edit().putInt("mode_v7", which).apply()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun fmt(v: Double): String = when {
        v < 0 -> "—"
        v < 10 -> String.format(Locale.US, "%.1f", v)
        else -> String.format(Locale.US, "%.0f", v)
    }

    // ---------- 测速页状态切换 ----------

    /** 开始测速：按钮缩掉，数字列弹簧放大，圆环弧线/短针/曲线出现 */
    private fun morphToGauge() {
        done = false
        switchTab(0)
        startBtn.animate().cancel()
        startBtn.animate().alpha(0f).scaleX(0.7f).scaleY(0.7f).setDuration(240)
            .withEndAction { startBtn.visibility = View.GONE }
            .start()
        gauge.resetCurve()
        gauge.needleVisible = true
        centerCol.visibility = View.VISIBLE
        centerCol.animate().cancel()
        centerCol.alpha = 0f
        centerCol.scaleX = 0.86f; centerCol.scaleY = 0.86f
        centerCol.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(460).setStartDelay(80)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.4f))
            .start()
        phaseTv.visibility = View.VISIBLE
        speedVerdictTv.visibility = View.GONE
        doneBtnRow.visibility = View.GONE
        stopBtn.text = "停止"
        stopBtn.isEnabled = true
        stopBtn.alpha = 0f
        stopBtn.visibility = View.VISIBLE
        stopBtn.animate().alpha(1f).setDuration(300).setStartDelay(150).start()
        overlayDown.text = "—"; overlayUp.text = "—"
        overlayPing.text = "—"; overlayJitter.text = "—"
    }

    /** 停止/失败：开始按钮回来，阶段文案显示原因，分享不出现 */
    private fun morphToIdle() {
        done = false
        stopBtn.visibility = View.GONE
        gauge.needleVisible = false
        gauge.resetToIdle()
        centerCol.animate().cancel()
        centerCol.animate().alpha(0f).setDuration(240)
            .withEndAction { centerCol.visibility = View.GONE }
            .start()
        startBtn.visibility = View.VISIBLE
        startBtn.alpha = 0f
        startBtn.scaleX = 0.8f; startBtn.scaleY = 0.8f
        startBtn.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(420).setStartDelay(60)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.4f))
            .start()
        doneBtnRow.visibility = View.GONE
        speedVerdictTv.visibility = View.GONE
    }

    /** 测完：结果数字定格，下载+上传两条曲线一起显示，结论与按钮出现 */
    private fun showDoneState() {
        done = true
        stopBtn.visibility = View.GONE
        gauge.showFinalCurves()
        phaseTv.visibility = View.VISIBLE
        phaseTv.text = "测速完成"
        last?.let { r ->
            overlayDown.text = fmt(r.downMbps)
            overlayUp.text = if (r.upMbps < 0) "测不了" else fmt(r.upMbps)
            overlayPing.text = fmt(r.pingMs)
            overlayJitter.text = fmt(r.jitterMs)
        }
        doneBtnRow.visibility = View.VISIBLE
        Ui.springIn(doneBtnRow)
    }

    // ---------- 测速流程（沿用 v14，未改逻辑） ----------

    private fun startTest() {
        if (running || carrierRunning) return
        running = true
        Engine.cancelled = false
        morphToGauge()
        overlayDown.text = "—"; overlayUp.text = "—"
        overlayPing.text = "—"; overlayJitter.text = "—"
        resetCarrierCard()
        gauge.value = 0.0; gauge.label = "Mbps"
        updateNetInfo()
        val netLabel = networkInfo()

        Thread {
            try {
                ui { phaseTv.text = "正在探测各节点延迟…"; progress.progress = 30 }
                val ranked = Engine.pickRanked(modeCandidates())
                if (Engine.cancelled) { finishUi("已停止"); return@Thread }
                if (ranked.isEmpty()) {
                    finishUi(
                        if (modeIdx >= 3) "所选节点连不上，换个节点或用自动模式再试"
                        else "所有测速节点都连不上，检查一下网络再试"
                    )
                    return@Thread
                }

                // 自动模式不能只看探测延迟：CDN 节点探测延迟低、下载却
                // 可能被限流（v7/v8「下载很慢」就是这么来的——v5 自动选的
                // 是南大镜像才测出 284）。改为先对候选节点逐个短测下载
                // 吞吐（约 2.2 秒/个），选吞吐最高的正式测；国内大文件
                // 镜像保底入围，避免候选全是限流 CDN。手动模式不短测。
                val failures = mutableListOf<String>()
                // 候选三元组：节点、探测延迟、短测吞吐（手动模式吞吐为 -1）
                val ordered: List<Triple<Engine.Server, Double, Double>>
                if (modeIdx >= 3) {
                    ordered = listOf(Triple(ranked[0].first, ranked[0].second, -1.0))
                } else {
                    val screen = mutableListOf<Pair<Engine.Server, Double>>()
                    screen.addAll(ranked.take(3))
                    ranked.firstOrNull { it.first in Engine.MIRRORS }?.let {
                        if (it !in screen) screen.add(it)
                    }
                    if (screen.size < 4) ranked.getOrNull(3)?.let {
                        if (it !in screen) screen.add(it)
                    }
                    val screened = mutableListOf<Triple<Engine.Server, Double, Double>>()
                    for ((i, cand) in screen.withIndex()) {
                        val (srv, probeMs) = cand
                        ui {
                            phaseTv.text = "正在挑选最快节点…（${srv.display} ${i + 1}/${screen.size}）"
                            gauge.label = "下载 Mbps"
                        }
                        val sc = Engine.download(
                            srv, durationMs = 2_200, warmupMs = 600,
                            earlyAbortMs = 1_200, earlyAbortBytes = 192 * 1024
                        ) { instant, frac ->
                            ui {
                                gauge.value = instant
                                overlayDown.text = fmt(instant)
                                progress.progress = 60 + ((i + frac) / screen.size * 80).toInt()
                            }
                        }
                        if (Engine.cancelled) { finishUi("已停止"); return@Thread }
                        if (sc.mbps >= 0.5) screened.add(Triple(srv, probeMs, sc.mbps))
                        else failures.add("${srv.display} 下载${sc.error ?: "太慢"}")
                        // 已明显不限流就不用再短测后面的，省时间
                        if (sc.mbps >= 150) break
                    }
                    ordered = screened.sortedByDescending { it.third }
                }
                if (ordered.isEmpty()) {
                    val detail = failures.joinToString("；")
                    finishUi("下载测不了：$detail")
                    return@Thread
                }

                // 正式测吞吐最高的节点；若正式结果比短测塌了一大截、且
                // 第二名短测明显更高，再正式测第二名，最终取最好的一次。
                var server: Engine.Server? = null
                var ping = -1.0
                var jitter = -1.0
                var down = 0.0
                val pingOf = mutableMapOf<Engine.Server, Pair<Double, Double>>()
                for ((idx, cand) in ordered.withIndex()) {
                    if (idx >= 2) break
                    val (srv, probeMs, screenMbps) = cand
                    if (idx == 1) {
                        val firstScreen = ordered[0].third
                        val disappointing = down < firstScreen * 0.6 && screenMbps > down * 1.5
                        if (!disappointing) break
                        ui {
                            phaseTv.text = "换节点复测：${srv.display}…"
                            gauge.value = 0.0
                        }
                    }
                    ui { phaseTv.text = "测延迟中…（${srv.display}）" }
                    val (p, j, okCount) = Engine.ping(srv) { t ->
                        ui { overlayPing.text = fmt(t) }
                    }
                    if (Engine.cancelled) { finishUi("已停止"); return@Thread }
                    // 延迟测不到不淘汰节点：下载吞吐已短测验证过
                    pingOf[srv] = if (okCount > 0) p to j else -1.0 to -1.0
                    ui {
                        overlayPing.text = fmt(pingOf[srv]!!.first)
                        overlayJitter.text = fmt(pingOf[srv]!!.second)
                        progress.progress = 150
                    }

                    ui { phaseTv.text = "测下载速度中…（${srv.display}）"; gauge.label = "下载 Mbps"; gauge.resetCurve() }
                    val dl = Engine.download(srv) { instant, frac ->
                        ui {
                            gauge.value = instant
                            overlayDown.text = fmt(instant)
                            progress.progress = 150 + (frac * 450).toInt()
                        }
                    }
                    if (Engine.cancelled) { finishUi("已停止"); return@Thread }
                    if (dl.mbps > 0.1) {
                        if (server == null || dl.mbps > down) {
                            server = srv; down = dl.mbps
                            ping = pingOf[srv]!!.first; jitter = pingOf[srv]!!.second
                        }
                    } else {
                        failures.add("${srv.display} 下载${dl.error ?: "太慢"}")
                        // 第一名正式测直接废了，强制试第二名
                        if (idx == 0 && ordered.size > 1) {
                            down = 0.0
                            continue
                        }
                    }
                }
                if (server == null) {
                    val detail = failures.joinToString("；")
                    finishUi("下载测不了：$detail")
                    return@Thread
                }
                val chosenServer = server
                ui { overlayDown.text = fmt(down); gauge.snapTo(down) }

                // 上传无国内公开端点，固定走 Cloudflare（境外），如实标注。
                // 曲线分阶段单线：进入上传清掉下载线，只画上传线
                ui {
                    phaseTv.text = "测上传速度中…（境外节点 Cloudflare）"
                    gauge.label = "上传 Mbps"
                    gauge.beginUploadCurve()
                    gauge.value = 0.0
                }
                val up = Engine.upload(Engine.CF) { instant, frac ->
                    ui {
                        gauge.value = instant
                        overlayUp.text = fmt(instant)
                        progress.progress = 600 + (frac * 300).toInt()
                    }
                }
                if (Engine.cancelled) { finishUi("已停止"); return@Thread }
                ui { overlayUp.text = if (up < 0) "测不了" else fmt(up); gauge.label = "下载 Mbps"; gauge.snapTo(down) }

                // 三网延迟：并行测电信/联通/移动官网 HTTPS 往返，逐个回报
                ui { phaseTv.text = "测三网延迟中…"; progress.progress = 920 }
                val carrierMs = Engine.carriersLatency { c, res ->
                    ui { showCarrierResult(c.key, res) }
                }
                if (Engine.cancelled) { finishUi("已停止"); return@Thread }
                ui { finishCarrierCard(carrierMs) }

                val r = Result(
                    ts = System.currentTimeMillis(), pingMs = ping, jitterMs = jitter,
                    downMbps = down, upMbps = up, network = netLabel, server = chosenServer.display,
                    ctMs = carrierMs["ct"]?.median ?: -1.0,
                    cuMs = carrierMs["cu"]?.median ?: -1.0,
                    cmMs = carrierMs["cm"]?.median ?: -1.0
                )
                val id = db.insert(r)
                last = r.copy(id = id)
                val verdict = Engine.verdict(ping, jitter, down, up)
                ui {
                    speedVerdictTv.text = verdict
                    speedVerdictTv.visibility = View.VISIBLE
                    phaseTv.text = "测速完成"
                    progress.progress = 1000
                }
                finishUi(null)
            } catch (e: Exception) {
                finishUi("测速失败：${e.message ?: "未知错误"}")
            }
        }.start()
    }

    private fun resetCarrierCard() {
        for (c in Engine.CARRIERS) {
            val r = carrierViews[c.key] ?: continue
            r.method.text = "  ${c.nodeLabel}"
            r.value.text = "—"; r.value.setTextColor(Ui.TEXT)
            r.sub.text = ""
            r.badge.visibility = View.GONE
        }
        carrierVerdictTv.visibility = View.GONE
    }

    private fun showCarrierResult(key: String, res: Engine.CarrierResult) {
        val r = carrierViews[key] ?: return
        // 标注实际用的方式：TCPing·广州电信 / 官网 / 官网（TCPing不通）
        if (res.method.isNotEmpty()) r.method.text = "  ${res.method}"
        if (res.median < 0) {
            r.value.text = "测不了"; r.sub.text = ""
        } else {
            r.value.text = "${fmt(res.median)} ms"
            r.sub.text = "抖动 ${fmt(res.jitter)} · 最低 ${fmt(res.min)}"
        }
    }

    /** 三网测完：最快的标绿 + 徽章，并给出谁快谁慢差多少的结论 */
    private fun finishCarrierCard(ms: Map<String, Engine.CarrierResult>) {
        val valid = Engine.CARRIERS
            .mapNotNull { c -> ms[c.key]?.takeIf { it.median >= 0 }?.let { c to it.median } }
        if (valid.isEmpty()) {
            carrierVerdictTv.text = "三网都测不了，检查一下网络。"
            carrierVerdictTv.visibility = View.VISIBLE
            return
        }
        val fastest = valid.minByOrNull { it.second }!!
        val slowest = valid.maxByOrNull { it.second }!!
        carrierViews[fastest.first.key]?.let { r ->
            r.value.setTextColor(Ui.ACCENT)
            r.badge.visibility = View.VISIBLE
        }
        carrierVerdictTv.text = if (valid.size == 1) {
            "只有${fastest.first.name}测到了，延迟 ${fmt(fastest.second)} ms。"
        } else {
            val diff = slowest.second - fastest.second
            "${fastest.first.name}最快，比${slowest.first.name}快 ${fmt(diff)} ms。"
        }
        carrierVerdictTv.visibility = View.VISIBLE
    }

    /** 单独测三网：几乎不耗流量，不跑下载/上传，也不存历史 */
    private fun startCarrierOnly() {
        if (running || carrierRunning) return
        carrierRunning = true
        Engine.cancelled = false
        carrierBtn.isEnabled = false; carrierBtn.alpha = 0.5f
        carrierBtn.text = "测三网中…"
        resetCarrierCard()
        updateNetInfo()
        Thread {
            try {
                val ms = Engine.carriersLatency { c, res ->
                    ui { showCarrierResult(c.key, res) }
                }
                ui { if (!Engine.cancelled) finishCarrierCard(ms) }
            } catch (_: Exception) {
                ui {
                    carrierVerdictTv.text = "三网测速失败，检查一下网络。"
                    carrierVerdictTv.visibility = View.VISIBLE
                }
            } finally {
                ui {
                    carrierRunning = false
                    carrierBtn.isEnabled = true; carrierBtn.alpha = 1f
                    carrierBtn.text = "单独测三网"
                }
            }
        }.start()
    }

    // ---------- 检查更新（GitHub Release） ----------

    private fun startCheckUpdate() {
        if (updateRunning) return
        updateRunning = true
        updateBtn.isEnabled = false; updateBtn.alpha = 0.5f
        updateBtn.text = "检查中…"
        downloadBtn.visibility = View.GONE
        pendingRelease = null; pendingApk = null
        updateStatusTv.text = "正在查 GitHub 最新版本…"
        Thread {
            try {
                val rel = Updater.fetchLatest()
                val (curName, _) = Updater.currentVersion(this)
                ui {
                    if (Updater.compareVersions(rel.version, curName) > 0) {
                        pendingRelease = rel
                        val notes = rel.notes.ifEmpty { "（无更新说明）" }
                            .let { if (it.length > 500) it.take(500) + "…" else it }
                        updateStatusTv.text = "发现新版 ${rel.tag}（当前 $curName）\n$notes"
                        downloadBtn.text = if (rel.apkUrl.isEmpty()) "新版暂无安装包" else "下载安装 ${rel.tag}"
                        downloadBtn.isEnabled = rel.apkUrl.isNotEmpty()
                        downloadBtn.visibility = View.VISIBLE
                    } else {
                        updateStatusTv.text = "已是最新版本（当前 $curName，GitHub 最新 ${rel.tag}）。"
                    }
                }
            } catch (_: Exception) {
                ui { updateStatusTv.text = "检查失败，可能是网络问题，稍后再试。" }
            } finally {
                ui {
                    updateRunning = false
                    updateBtn.isEnabled = true; updateBtn.alpha = 1f
                    updateBtn.text = "检查更新"
                }
            }
        }.start()
    }

    /** 下载安装：已下好就直接装；没下好先下载，进度显示在状态行 */
    private fun onDownloadInstall() {
        val rel = pendingRelease ?: return
        pendingApk?.takeIf { it.exists() && it.length() > 0 }?.let {
            installApk(it); return
        }
        if (updateRunning) return
        updateRunning = true
        downloadBtn.isEnabled = false; downloadBtn.alpha = 0.5f
        updateStatusTv.text = "正在下载 ${rel.tag}…"
        Thread {
            try {
                val file = Updater.downloadApk(this, rel) { pct ->
                    ui {
                        updateStatusTv.text = if (pct >= 0)
                            "正在下载 ${rel.tag}… $pct%" else "正在下载 ${rel.tag}…"
                    }
                }
                ui {
                    pendingApk = file
                    downloadBtn.text = "安装 ${rel.tag}"
                    updateStatusTv.text = "下载完成，点「安装」覆盖升级，历史记录保留。"
                    installApk(file)
                }
            } catch (_: Exception) {
                ui { updateStatusTv.text = "下载失败，可能是网络问题，稍后再试。" }
            } finally {
                ui {
                    updateRunning = false
                    downloadBtn.isEnabled = true; downloadBtn.alpha = 1f
                }
            }
        }.start()
    }

    /**
     * 调系统安装器。首次需允许「未知来源安装」：没权限就引导去
     * 系统设置打开，回来再点「安装」即可（包已下好，不用重下）。
     */
    private fun installApk(file: java.io.File) {
        if (!packageManager.canRequestPackageInstalls()) {
            updateStatusTv.text =
                "首次更新需允许安装未知来源应用：已为你打开系统设置，打开「允许」后回来再点「安装」。"
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Exception) {
                updateStatusTv.text = "请到系统设置里允许本应用「安装未知来源应用」，再回来点「安装」。"
            }
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Updater.apkUri(this@MainActivity, file),
                    "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (_: Exception) {
            updateStatusTv.text = "打开安装器失败，稍后再试。"
        }
    }

    private fun stopTest() {
        Engine.cancelled = true
        phaseTv.text = "正在停止…"
        stopBtn.text = "停止中…"
        stopBtn.isEnabled = false
    }

    private fun finishUi(msg: String?) {
        ui {
            running = false
            if (msg == null) {
                showDoneState()
            } else {
                phaseTv.visibility = View.VISIBLE
                phaseTv.text = msg
                progress.progress = 0
                morphToIdle()
            }
        }
    }

    private fun ui(block: () -> Unit) {
        runOnUiThread(block)
    }

    override fun onDestroy() {
        Engine.cancelled = true
        super.onDestroy()
    }

}
