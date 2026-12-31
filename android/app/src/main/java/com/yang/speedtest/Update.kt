package com.yang.speedtest

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 检查更新：查 GitHub 仓库 young8321/wangsu-cesu 最新 Release，
 * 与当前 versionName 比较；有新版下载 APK 后调系统安装器覆盖安装
 * （同签名，历史保留）。首次安装需用户允许「未知来源安装」，
 * 界面会引导去系统设置打开。
 */
object Updater {

    private const val LATEST_API =
        "https://api.github.com/repos/young8321/wangsu-cesu/releases/latest"

    data class Release(
        val tag: String,        // 如 v3.9
        val version: String,    // 去掉 v 前缀，如 3.9
        val notes: String,      // 更新说明（Release body）
        val apkUrl: String,     // APK 下载地址，无 APK 附件时为空
        val apkSize: Long
    )

    /** 当前版本号（versionName，如 3.9）与构建号（versionCode） */
    fun currentVersion(ctx: Context): Pair<String, Long> {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return (info.versionName ?: "0") to info.longVersionCode
    }

    /** 版本比较：a>b 返回正数，a<b 负数，相等 0（按点分段逐段比数字） */
    fun compareVersions(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").split(".")
        val pb = b.trim().removePrefix("v").split(".")
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val na = pa.getOrNull(i)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
            val nb = pb.getOrNull(i)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
            if (na != nb) return na - nb
        }
        return 0
    }

    /** 查最新 Release；网络/解析失败抛异常，由界面提示，不崩。 */
    fun fetchLatest(): Release {
        val c = URL(LATEST_API).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 15000
        c.useCaches = false
        c.setRequestProperty("User-Agent", "YangSpeedTest (Android)")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        val code = c.responseCode
        if (code !in 200..299) { c.disconnect(); throw RuntimeException("HTTP $code") }
        val text = c.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(text)
        val tag = json.optString("tag_name")
        var apkUrl = ""
        var apkSize = 0L
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                    apkUrl = a.optString("browser_download_url")
                    apkSize = a.optLong("size")
                    break
                }
            }
        }
        return Release(
            tag = tag,
            version = tag.trim().removePrefix("v"),
            notes = json.optString("body").trim(),
            apkUrl = apkUrl,
            apkSize = apkSize
        )
    }

    /** 更新包存放目录（应用专属外部目录，无需存储权限） */
    fun updateDir(ctx: Context): File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.cacheDir
        return File(base, "updates").apply { mkdirs() }
    }

    /**
     * 下载 APK 到更新目录，onProgress 回报 0-100（总大小未知时 -1）。
     * 先下到 .tmp，完整下完再改名，避免半截包被拿去安装。
     */
    fun downloadApk(ctx: Context, rel: Release, onProgress: (Int) -> Unit): File {
        val dir = updateDir(ctx)
        val out = File(dir, "wangsu-cesu-${rel.tag}.apk")
        val tmp = File(dir, out.name + ".tmp")
        val c = URL(rel.apkUrl).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 30000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "YangSpeedTest (Android)")
        val code = c.responseCode
        if (code !in 200..299) { c.disconnect(); throw RuntimeException("HTTP $code") }
        val total = if (c.contentLengthLong > 0) c.contentLengthLong else rel.apkSize
        var done = 0L
        var lastPct = -1
        c.inputStream.use { ins ->
            tmp.outputStream().use { os ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    os.write(buf, 0, n)
                    done += n
                    val pct = if (total > 0) (done * 100 / total).toInt() else -1
                    if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                }
            }
        }
        if (done == 0L) { tmp.delete(); throw RuntimeException("下载为空") }
        if (out.exists()) out.delete()
        if (!tmp.renameTo(out)) { tmp.delete(); throw RuntimeException("保存失败") }
        return out
    }

    /** 已下载更新包的 content:// 地址（经 ApkProvider 授权给系统安装器） */
    fun apkUri(ctx: Context, file: File): Uri =
        Uri.parse("content://${ctx.packageName}.fileprovider/updates/${file.name}")
}

/**
 * 极简 FileProvider（工程无 AndroidX，自己实现）：只暴露更新目录里的
 * APK 给系统安装器，路径做规范化校验，不能越出 updates 目录。
 */
class ApkProvider : ContentProvider() {

    private fun fileFor(uri: Uri): File {
        val ctx = context ?: throw IllegalStateException("no context")
        val dir = Updater.updateDir(ctx)
        val name = uri.lastPathSegment ?: throw IllegalArgumentException("bad uri")
        val file = File(dir, name)
        if (!file.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
            throw SecurityException("path outside updates dir")
        }
        return file
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val file = fileFor(uri)
        return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            addRow(arrayOf(file.name, file.length()))
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    override fun update(
        uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?
    ): Int = throw UnsupportedOperationException()
}
