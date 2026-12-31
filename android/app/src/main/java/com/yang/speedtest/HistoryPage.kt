package com.yang.speedtest

import android.app.AlertDialog
import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 历史记录页（dock 第四页）：顶部整合统计（次数 / 平均与最高下载 / 最近一次）
 * + 趋势图，下面列表展示每次测速；点条目看详情，可分享单次结果，
 * 单条删除与清空都先确认。数据仍用现有 SQLite，不丢历史。
 * 作为普通 View 嵌入 MainActivity 的 dock 页面容器，切换到本页时 refresh()。
 */
class HistoryPage(private val ctx: Activity, private val db: Db) {

    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Ui.BG)
        val p = Ui.dp(ctx, 16)
        setPadding(p, p, p, Ui.dp(ctx, 116))
    }

    val view: ScrollView = ScrollView(ctx).apply {
        setBackgroundColor(Ui.BG)
        addView(root)
    }

    private fun fmt(v: Double): String = Share.fmt(v)

    /** 统计小格：大数字 + 小字标签 */
    private fun statCell(value: String, label: String, color: Int = Ui.TEXT): LinearLayout {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.title(ctx, value, 24f, color))
        col.addView(Ui.sub(ctx, label))
        return col
    }

    fun refresh() {
        root.removeAllViews()
        val entrance = mutableListOf<View>()
        val list = db.all()

        // 头部：标题 + 橙点
        val headRow = Ui.row(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        headRow.addView(Ui.title(ctx, "历史记录", 24f))
        headRow.addView(Ui.dot(ctx, Ui.ORANGE, 9).apply {
            (layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = Ui.dp(ctx, 6); marginEnd = 0
            }
        })
        root.addView(headRow); entrance.add(headRow)
        root.addView(Ui.spacer(ctx, 12))

        if (list.isEmpty()) {
            val empty = Ui.card(ctx)
            empty.addView(Ui.title(ctx, "还没有记录", 18f))
            empty.addView(Ui.spacer(ctx, 6))
            empty.addView(Ui.sub(ctx, "去测速页测一次，结果会自动存到这里。"))
            root.addView(empty); entrance.add(empty)
            entrance.forEachIndexed { i, v -> Ui.springIn(v, i * 65L) }
            return
        }

        // 整合统计卡：次数 / 平均下载 / 最高下载 + 最近一次 + 平均上传/延迟
        val stats = Ui.card(ctx)
        val statsLab = Ui.row(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        statsLab.addView(Ui.dot(ctx, Ui.ACCENT))
        statsLab.addView(Ui.label(ctx, "历史统计"))
        stats.addView(statsLab)
        stats.addView(Ui.spacer(ctx, 10))
        val avgDown = list.map { it.downMbps }.average()
        val maxDown = list.maxOf { it.downMbps }
        val statRow = Ui.row(ctx)
        statRow.addView(statCell("${list.size}", "测速次数"))
        statRow.addView(statCell(fmt(avgDown), "平均下载 Mbps", Ui.DEEP))
        statRow.addView(statCell(fmt(maxDown), "最高下载 Mbps", Ui.ACCENT))
        stats.addView(statRow)
        val avgUp = list.map { it.upMbps }.filter { it >= 0 }
            .let { if (it.isEmpty()) -1.0 else it.average() }
        val avgPing = list.map { it.pingMs }.filter { it >= 0 }
            .let { if (it.isEmpty()) -1.0 else it.average() }
        stats.addView(Ui.spacer(ctx, 8))
        stats.addView(Ui.sub(
            ctx,
            "平均上传 ${fmt(avgUp)} Mbps · 平均延迟 ${fmt(avgPing)} ms"
        ))
        val latest = list.first()
        val sdfFull = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        stats.addView(Ui.body(
            ctx,
            "最近一次：${sdfFull.format(Date(latest.ts))} · 下载 ${fmt(latest.downMbps)} Mbps" +
                " · 上传 ${fmt(latest.upMbps)} Mbps · 延迟 ${fmt(latest.pingMs)} ms",
            14f, Ui.DEEP
        ).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, Ui.dp(ctx, 6), 0, 0)
        })
        root.addView(stats); entrance.add(stats)

        // 趋势图卡（最近 20 次）
        val trendCard = Ui.card(ctx)
        val trendLab = Ui.row(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        trendLab.addView(Ui.dot(ctx, Ui.ORANGE))
        trendLab.addView(Ui.label(ctx, "最近趋势"))
        trendCard.addView(trendLab)
        val trend = TrendView(ctx)
        trend.data = list.take(20)
        trendCard.addView(trend)
        root.addView(trendCard); entrance.add(trendCard)

        // 记录列表
        val sdf = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        for ((idx, r) in list.withIndex()) {
            val card = Ui.card(ctx)
            val top = Ui.row(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(Ui.body(ctx, sdf.format(Date(r.ts)), 14f, Ui.SUB).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            top.addView(Ui.body(ctx, r.network, 13f, Ui.SUB))
            card.addView(top)
            // 下载大字 + 上传/延迟/抖动
            val mainRow = Ui.row(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, Ui.dp(ctx, 4), 0, 0)
            }
            mainRow.addView(Ui.title(ctx, fmt(r.downMbps), 30f, Ui.DEEP))
            mainRow.addView(Ui.body(ctx, " Mbps 下载", 14f, Ui.ACCENT).apply {
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            mainRow.addView(Ui.body(
                ctx,
                "上传 ${fmt(r.upMbps)} · 延迟 ${fmt(r.pingMs)} ms · 抖动 ${fmt(r.jitterMs)} ms",
                13f, Ui.SUB
            ))
            card.addView(mainRow)
            if (r.server.isNotBlank()) card.addView(Ui.sub(ctx, "节点：${r.server}"))
            Share.carrierLine(r)?.let { card.addView(Ui.sub(ctx, it)) }
            card.addView(Ui.sub(ctx, Engine.verdict(r.pingMs, r.jitterMs, r.downMbps, r.upMbps)))
            // 条目操作：分享 / 删除
            val btnRow = Ui.row(ctx).apply {
                setPadding(0, Ui.dp(ctx, 8), 0, 0)
            }
            btnRow.addView(smallBtn("分享", Ui.DEEP) { Share.share(ctx, r) })
            btnRow.addView(Ui.spacer(ctx, 4).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 10), 1)
            })
            btnRow.addView(smallBtn("删除", Ui.DANGER) { confirmDelete(r) })
            card.addView(btnRow)
            card.setOnClickListener { showDetail(r) }
            card.setOnLongClickListener { confirmDelete(r); true }
            root.addView(card)
            if (idx < 4) entrance.add(card)
        }
        root.addView(Ui.sub(ctx, "点一条记录看详情，长按可以删除。"))
        root.addView(Ui.spacer(ctx, 12))

        // 清空（确认后）
        val clearBtn = Ui.button(ctx, "清空全部历史").apply {
            setTextColor(Ui.DANGER)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                AlertDialog.Builder(ctx)
                    .setTitle("清空全部测速记录？")
                    .setMessage("共 ${list.size} 条记录，清空后无法恢复。")
                    .setPositiveButton("清空") { _, _ ->
                        db.clear()
                        Toast.makeText(ctx, "历史已清空", Toast.LENGTH_SHORT).show()
                        refresh()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
        Ui.pressSpring(clearBtn)
        root.addView(clearBtn); entrance.add(clearBtn)
        root.addView(Ui.spacer(ctx, 20))

        entrance.forEachIndexed { i, v -> Ui.springIn(v, i * 65L) }
    }

    private fun smallBtn(text: String, color: Int, onClick: () -> Unit): Button =
        Ui.button(ctx, text).apply {
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            textSize = 13f
            setTextColor(color)
            val ph = Ui.dp(ctx, 16); val pv = Ui.dp(ctx, 7)
            setPadding(ph, pv, ph, pv)
            setOnClickListener { onClick() }
            Ui.pressSpring(this)
        }

    private fun confirmDelete(r: Result) {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        AlertDialog.Builder(ctx)
            .setTitle("删除这条记录？")
            .setMessage("${sdf.format(Date(r.ts))} · 下载 ${fmt(r.downMbps)} Mbps")
            .setPositiveButton("删除") { _, _ -> db.delete(r.id); refresh() }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 条目详情：全部字段 + 分享/删除 */
    private fun showDetail(r: Result) {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
        val lines = mutableListOf(
            "时间：${sdf.format(Date(r.ts))}",
            "下载：${fmt(r.downMbps)} Mbps",
            "上传：${if (r.upMbps < 0) "未测出" else fmt(r.upMbps) + " Mbps"}（境外节点，结果偏保守）",
            "延迟：${fmt(r.pingMs)} ms · 抖动：${fmt(r.jitterMs)} ms",
            "网络：${r.network}",
            "节点：${r.server.ifBlank { "—" }}"
        )
        Share.carrierLine(r)?.let { lines.add(it) }
        lines.add("")
        lines.add(Engine.verdict(r.pingMs, r.jitterMs, r.downMbps, r.upMbps))
        AlertDialog.Builder(ctx)
            .setTitle("测速详情")
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton("分享") { _, _ -> Share.share(ctx, r) }
            .setNeutralButton("删除") { _, _ -> confirmDelete(r) }
            .setNegativeButton("关闭", null)
            .show()
    }
}
