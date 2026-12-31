package com.yang.speedtest

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 分享测速结果：主页与历史记录页共用（文字 + Bento 风格图片） */
object Share {

    fun fmt(v: Double): String = when {
        v < 0 -> "—"
        v < 10 -> String.format(Locale.US, "%.1f", v)
        else -> String.format(Locale.US, "%.0f", v)
    }

    /** 历史/分享用的三网延迟一行；全没测返回 null */
    fun carrierLine(r: Result): String? {
        val parts = listOf(
            "电信" to r.ctMs, "联通" to r.cuMs, "移动" to r.cmMs
        ).filter { it.second >= 0 }
        if (parts.isEmpty()) return null
        return "三网延迟：" + parts.joinToString(" · ") { "${it.first} ${fmt(it.second)} ms" }
    }

    fun shareText(r: Result): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        return "【网速测速】${sdf.format(Date(r.ts))}\n" +
            "下载 ${fmt(r.downMbps)} Mbps · 上传 ${if (r.upMbps < 0) "未测出" else fmt(r.upMbps) + " Mbps"}\n" +
            "延迟 ${fmt(r.pingMs)} ms · 抖动 ${fmt(r.jitterMs)} ms\n" +
            "网络：${r.network}（服务器 ${r.server}）\n" +
            (carrierLine(r)?.plus("\n") ?: "") +
            Engine.verdict(r.pingMs, r.jitterMs, r.downMbps, r.upMbps)
    }

    fun share(activity: Activity, r: Result) {
        // 生成分享图片存入相册，再连同文字一起分享；失败则只分享文字
        var imageUri: android.net.Uri? = null
        try {
            val bmp = makeShareBitmap(r)
            val name = "speedtest_${r.ts}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/网速测速")
                }
            }
            val uri = activity.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                activity.contentResolver.openOutputStream(uri)?.use {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                imageUri = uri
            }
        } catch (_: Exception) {}

        val intent = Intent(Intent.ACTION_SEND).apply {
            if (imageUri != null) {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, imageUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                type = "text/plain"
            }
            putExtra(Intent.EXTRA_TEXT, shareText(r))
            putExtra(Intent.EXTRA_SUBJECT, "网速测速结果")
        }
        try {
            activity.startActivity(Intent.createChooser(intent, "分享测速结果"))
        } catch (_: Exception) {
            Toast.makeText(activity, "没有可用的分享应用", Toast.LENGTH_SHORT).show()
        }
    }

    private fun makeShareBitmap(r: Result): Bitmap {
        // 与 app 一致的 Bento 风格：浅米白底 + 白色大圆角卡 + 深墨绿/薄荷绿/橙
        val w = 1080; val h = 800
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Ui.BG)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // 白卡 + 细边框
        paint.color = Ui.CARD
        canvas.drawRoundRect(40f, 40f, w - 40f, h - 40f, 44f, 44f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = Ui.BORDER
        canvas.drawRoundRect(40f, 40f, w - 40f, h - 40f, 44f, 44f, paint)
        paint.style = Paint.Style.FILL
        // 标题 + 橙点
        paint.color = Ui.DEEP
        paint.textSize = 56f
        paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        canvas.drawText("网速测速", 96f, 150f, paint)
        val titleW = paint.measureText("网速测速")
        paint.color = Ui.ORANGE
        canvas.drawCircle(96f + titleW + 34f, 128f, 13f, paint)
        paint.textSize = 33f
        paint.color = Ui.SUB
        paint.typeface = android.graphics.Typeface.DEFAULT
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        canvas.drawText("${sdf.format(Date(r.ts))} · ${r.network} · 节点 ${r.server}", 96f, 212f, paint)

        // 下载大数字
        paint.color = Ui.DEEP
        paint.textSize = 170f
        paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        canvas.drawText(fmt(r.downMbps), 96f, 405f, paint)
        paint.textSize = 44f
        paint.color = Ui.ACCENT
        canvas.drawText("Mbps 下载", 96f, 468f, paint)

        paint.color = Ui.TEXT
        paint.textSize = 47f
        canvas.drawText(
            "上传 ${if (r.upMbps < 0) "—" else fmt(r.upMbps)} Mbps    延迟 ${fmt(r.pingMs)} ms    抖动 ${fmt(r.jitterMs)} ms",
            96f, 560f, paint
        )
        var y = 635f
        carrierLine(r)?.let {
            paint.color = Ui.ACCENT
            paint.textSize = 40f
            canvas.drawText(it, 96f, y, paint)
            y += 72f
        }
        paint.color = Color.parseColor("#D95D0E")
        paint.textSize = 40f
        canvas.drawText(Engine.verdict(r.pingMs, r.jitterMs, r.downMbps, r.upMbps), 96f, y, paint)
        return bmp
    }
}
