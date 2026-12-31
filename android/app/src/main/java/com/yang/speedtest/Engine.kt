package com.yang.speedtest

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * 测速引擎：节点池与网页版同步。国内：华为云/清华/南大/火山引擎镜像的
 * Ubuntu ISO、npmmirror（阿里）CDN 大文件；海外：Cloudflare 公开测速端点
 * （anycast 就近，唯一有上传端点）、unpkg CDN、Vultr 新加坡/东京/首尔、
 * Hetzner/OVH 新加坡测速文件。下载/延迟先探测各节点延迟，自动选最低的；
 * 上传无国内公开端点，固定走 Cloudflare（境外），界面如实标注。
 * 三网延迟：电信/移动优先测广东花瓣 TCPing 地址（TCP 连接计时），
 * 测不通自动回退官网 HTTPS 往返；联通无广东地址，测官网。
 */
object Engine {

    data class Server(
        val name: String,
        val region: String,
        val domestic: Boolean,
        val pingUrl: String,
        val downUrl: String,
        val upUrl: String?,
        /** 探测/延迟是否用 Range 小请求（静态大文件节点为 true） */
        val rangePing: Boolean = false,
        /** 下载是否从随机偏移开始（大文件节点，避免各连接读同一段） */
        val rangeOffset: Boolean = false,
        /** 随机偏移上限（字节），须小于文件大小，避免 416 */
        val rangeMaxBytes: Long = 0
    ) {
        val display: String get() = "$name（$region）"
    }

    private const val ISO = "/ubuntu-releases/24.04/ubuntu-24.04.4-desktop-amd64.iso"

    val HUAWEI = Server(
        "华为云镜像", "国内", true,
        "https://mirrors.huaweicloud.com$ISO",
        "https://mirrors.huaweicloud.com$ISO",
        null, rangePing = true, rangeOffset = true, rangeMaxBytes = 4_000_000_000L
    )
    val TUNA = Server(
        "清华镜像", "北京", true,
        "https://mirrors.tuna.tsinghua.edu.cn$ISO",
        "https://mirrors.tuna.tsinghua.edu.cn$ISO",
        null, rangePing = true, rangeOffset = true, rangeMaxBytes = 4_000_000_000L
    )
    val NJU = Server(
        "南大镜像", "南京", true,
        "https://mirrors.nju.edu.cn$ISO",
        "https://mirrors.nju.edu.cn$ISO",
        null, rangePing = true, rangeOffset = true, rangeMaxBytes = 4_000_000_000L
    )
    // 火山引擎镜像的 24.04.4 ISO 实测超时/503，24.04.3 正常，用 24.04.3
    val VOLCES = Server(
        "火山引擎镜像", "国内", true,
        "https://mirrors.volces.com/ubuntu-releases/24.04/ubuntu-24.04.3-desktop-amd64.iso",
        "https://mirrors.volces.com/ubuntu-releases/24.04/ubuntu-24.04.3-desktop-amd64.iso",
        null, rangePing = true, rangeOffset = true, rangeMaxBytes = 4_000_000_000L
    )
    // 阿里云 mirrors.aliyun.com 的 ISO 会 302 跳明文 http（App 禁明文），
    // 改用阿里旗下 npmmirror CDN 的大文件（electron 包约 105MB，Range 206）
    val NPM = Server(
        "npmmirror", "阿里·国内", true,
        "https://cdn.npmmirror.com/binaries/electron/31.0.0/electron-v31.0.0-linux-x64.zip",
        "https://cdn.npmmirror.com/binaries/electron/31.0.0/electron-v31.0.0-linux-x64.zip",
        null, rangePing = true, rangeOffset = true, rangeMaxBytes = 60_000_000L
    )
    val CF = Server(
        "Cloudflare", "境外·就近", false,
        "https://speed.cloudflare.com/__down?bytes=0",
        "https://speed.cloudflare.com/__down?bytes=100000000",
        "https://speed.cloudflare.com/__up"
    )
    val VULTR_SG = Server(
        "Vultr", "新加坡", false,
        "https://sgp-ping.vultr.com/vultr.com.100MB.bin",
        "https://sgp-ping.vultr.com/vultr.com.100MB.bin",
        null, rangePing = true, rangeOffset = true, rangeMaxBytes = 60_000_000L
    )
    val VULTR_TOKYO = Server(
        "Vultr", "东京", false,
        "https://hnd-jp-ping.vultr.com/vultr.com.100MB.bin",
        "https://hnd-jp-ping.vultr.com/vultr.com.100MB.bin",
        null, rangePing = true, rangeOffset = true, rangeMaxBytes = 60_000_000L
    )
    val VULTR_SEOUL = Server(
        "Vultr", "首尔", false,
        "https://sel-kor-ping.vultr.com/vultr.com.100MB.bin",
        "https://sel-kor-ping.vultr.com/vultr.com.100MB.bin",
        null, rangePing = true, rangeOffset = true, rangeMaxBytes = 60_000_000L
    )
    val HETZNER_SG = Server(
        "Hetzner", "新加坡", false,
        "https://sin-speed.hetzner.com/1GB.bin",
        "https://sin-speed.hetzner.com/1GB.bin",
        null, rangePing = true, rangeOffset = true, rangeMaxBytes = 800_000_000L
    )
    val OVH_SG = Server(
        "OVH", "新加坡", false,
        "https://sin1-sgp.speedtest.network.ovh.net/files/1Gb.dat",
        "https://sin1-sgp.speedtest.network.ovh.net/files/1Gb.dat",
        null, rangePing = true, rangeOffset = true, rangeMaxBytes = 80_000_000L
    )
    // unpkg：探测用小文件 package.json，下载用 9MB 的 typescript.js 循环读
    val UNPKG = Server(
        "unpkg CDN", "海外", false,
        "https://unpkg.com/typescript@5.4.5/package.json",
        "https://unpkg.com/typescript@5.4.5/lib/typescript.js",
        null
    )

    val DOMESTIC = listOf(HUAWEI, TUNA, NJU, VOLCES, NPM)
    val OVERSEAS = listOf(CF, VULTR_SG, VULTR_TOKYO, VULTR_SEOUL, HETZNER_SG, OVH_SG, UNPKG)
    val ALL = DOMESTIC + OVERSEAS

    /** 国内大文件镜像：下载吞吐通常不被 CDN 限流，自动选节点时保底入围吞吐短测 */
    val MIRRORS = listOf(NJU, HUAWEI, TUNA, VOLCES)

    @Volatile var cancelled = false

    private fun open(url: String, method: String = "GET", noCache: Boolean = true): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 8000
        c.readTimeout = 15000
        c.useCaches = false
        c.setRequestProperty("User-Agent", "YangSpeedTest/3.9 (Android)")
        // 下载静态大文件时不要发 Cache-Control: no-cache：会逼 CDN 回源/
        // 重新校验，边缘缓存明明能跑满却被拖慢。探测/延迟才需要防缓存。
        if (noCache) c.setRequestProperty("Cache-Control", "no-cache")
        return c
    }

    /**
     * 探测单个节点延迟（ms）：最多采样 3 次取最小成功值；全部失败才算不可达（-1）。
     * 预热那次失败不直接判死刑——瞬时抖动/限流不该把可用节点误判为不可达。
     */
    fun probeLatency(s: Server): Double {
        var best = -1.0
        repeat(3) {
            try {
                // 探测用短超时：挂死的节点不能拖到下载阶段还占着线程/带宽
                val t = onePing(s, connectTimeoutMs = 4000, readTimeoutMs = 4000)
                if (best < 0 || t < best) best = t
            } catch (_: Exception) {
                // 单次失败继续试
            }
        }
        return best
    }

    /**
     * 并行探测候选节点延迟，返回全部可达节点按探测延迟升序的列表
     * （空列表表示全部不可达）。下载阶段按此顺序逐个尝试、失败回退下一个，
     * 不再只押注延迟最低的那一个。onProbe 回报每个节点的探测结果（-1 不可达）。
     */
    fun pickRanked(
        candidates: List<Server>,
        onProbe: (Server, Double) -> Unit = { _, _ -> }
    ): List<Pair<Server, Double>> {
        val pool = Executors.newFixedThreadPool(candidates.size.coerceAtLeast(1))
        val results = candidates.map { s ->
            s to pool.submit<Double> { probeLatency(s) }
        }
        pool.shutdown()
        val ranked = mutableListOf<Pair<Server, Double>>()
        for ((s, f) in results) {
            val ms = try { f.get(15, TimeUnit.SECONDS) } catch (_: Exception) {
                f.cancel(true); -1.0
            }
            onProbe(s, ms)
            if (ms >= 0) ranked.add(s to ms)
        }
        return ranked.sortedBy { it.second }
    }

    /** 延迟：多次采样，返回 (中位 ms, 抖动 ms, 成功次数)。onSample 回报每次结果。 */
    fun ping(s: Server, samples: Int = 10, onSample: (Double) -> Unit = {}): Triple<Double, Double, Int> {
        val times = mutableListOf<Double>()
        // 预热一次（建连/TLS 不计入）
        try { onePing(s) } catch (_: Exception) {}
        repeat(samples) {
            if (cancelled) return@repeat
            try {
                val t = onePing(s)
                times.add(t)
                onSample(t)
            } catch (_: Exception) {
                // 单次失败跳过
            }
            try { Thread.sleep(120) } catch (_: Exception) {}
        }
        if (times.isEmpty()) return Triple(-1.0, -1.0, 0)
        val sorted = times.sorted()
        val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2]
        else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
        var jitter = 0.0
        if (times.size > 1) {
            var sum = 0.0
            for (i in 1 until times.size) sum += abs(times[i] - times[i - 1])
            jitter = sum / (times.size - 1)
        }
        return Triple(median, jitter, times.size)
    }

    private fun onePing(s: Server, connectTimeoutMs: Int = 8000, readTimeoutMs: Int = 15000): Double {
        val url = s.pingUrl + if (s.pingUrl.contains("?")) "&r=${System.nanoTime()}" else "?r=${System.nanoTime()}"
        val start = System.nanoTime()
        val c = open(url)
        c.connectTimeout = connectTimeoutMs
        c.readTimeout = readTimeoutMs
        if (s.rangePing) c.setRequestProperty("Range", "bytes=0-1023")
        val code = c.responseCode
        if (code !in 200..299) { c.disconnect(); throw RuntimeException("HTTP $code") }
        // 读完小响应体。不 disconnect：让连接回池复用（keep-alive），
        // 否则每次采样都含 TCP+TLS 握手，延迟会被测高一截。
        // 排水封顶 64KB：万一节点忽略 Range 返回整个大文件，不能把
        // 探测线程拖去下几个 GB、还占着带宽拖垮后面的下载测速。
        try {
            val buf = ByteArray(4096)
            val ins: InputStream = c.inputStream
            var drained = 0
            while (drained < 65536) {
                val n = ins.read(buf)
                if (n <= 0) break
                drained += n
            }
            ins.close()
            if (drained >= 65536) c.disconnect()
        } catch (_: Exception) {
            c.disconnect()
        }
        return (System.nanoTime() - start) / 1_000_000.0
    }

    /** 下载结果：mbps、实际收到字节、失败原因（成功为 null） */
    data class DownloadResult(val mbps: Double, val bytes: Long, val error: String?)

    /**
     * 下载测速：多连接并发跑 durationMs，onProgress 回报实时 Mbps 与已用比例。
     *
     * v9 针对「下载很慢」的修复：
     * - 并发 4→6 连接，单连接被限流时靠并发补齐（约 300Mbps 宽带需要）；
     * - Range 节点按 16MB 分段、随机偏移逐段请求，读完不断开以复用连接，
     *   不再一条连接从头拖到尾被服务端按长连接限速；npmmirror/Vultr/
     *   Hetzner/OVH 也纳入分段（偏移上限按文件大小）；
     * - 下载请求不发 Cache-Control: no-cache（逼 CDN 回源会拖慢），
     *   并声明 Accept-Encoding: identity 避免透明 gzip；
     * - 结果按稳定段计算：丢弃 warmupMs 爬坡期，用采样点算
     *   (结束字节-爬坡结束字节)/(结束时刻-爬坡结束时刻)；
     * - 计时在到达时长那一刻快照，不把停线程/等连接关闭的时间摊进分母
     *   （旧版 awaitTermination 最多多算 3 秒，结果被稀释约四分之一）；
     * - 早停阈值可调：正式测 3.5 秒不足 1.5MB（约 <3.4Mbps）判定太慢
     *   立即返回带原因，让上层换节点；吞吐短测用更短的阈值。
     */
    fun download(s: Server, durationMs: Long = 9_000, conns: Int = 6,
                 warmupMs: Long = 1_500,
                 earlyAbortMs: Long = 3_500, earlyAbortBytes: Long = 1_500_000,
                 onProgress: (Double, Float) -> Unit): DownloadResult {
        val total = AtomicLong(0)
        val stop = AtomicBoolean(false)
        val alive = java.util.concurrent.atomic.AtomicInteger(conns)
        val lastError = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val active = java.util.Collections.newSetFromMap(
            java.util.concurrent.ConcurrentHashMap<HttpURLConnection, Boolean>()
        )
        val pool = Executors.newFixedThreadPool(conns)
        val start = System.currentTimeMillis()
        repeat(conns) {
            pool.execute {
                val buf = ByteArray(128 * 1024)
                var failures = 0
                try {
                    while (!stop.get() && !cancelled) {
                        var conn: HttpURLConnection? = null
                        try {
                            // 静态文件不加缓存击穿参数、不发 no-cache：
                            // 带随机 query 或逼 CDN 回源都会让节点明明可用却下不动。
                            val c = open(s.downUrl, noCache = false)
                            conn = c
                            active.add(c)
                            c.connectTimeout = 6000
                            c.readTimeout = 8000
                            c.setRequestProperty("Accept-Encoding", "identity")
                            if (s.rangeOffset && s.rangeMaxBytes > 0) {
                                val off = (Math.random() * s.rangeMaxBytes).toLong()
                                c.setRequestProperty("Range", "bytes=$off-${off + CHUNK_BYTES - 1}")
                            }
                            val code = c.responseCode
                            if (code !in 200..299) {
                                lastError.set("HTTP $code")
                                c.disconnect()
                                break // 被拒就别 hammer，交给上层换节点
                            }
                            val ins = c.inputStream
                            var eof = false
                            while (!stop.get() && !cancelled) {
                                val n = ins.read(buf)
                                if (n <= 0) { eof = true; break }
                                total.addAndGet(n.toLong())
                                failures = 0
                            }
                            try { ins.close() } catch (_: Exception) {}
                            // 完整读完一段就保留连接回池复用（省 TLS 握手）；
                            // 中途被停的连接必须断开，否则线程卡在 read 里
                            // 继续占带宽，拖慢下一个节点/上传阶段。
                            if (!eof) c.disconnect()
                        } catch (e: Exception) {
                            if (!stop.get() && !cancelled) {
                                lastError.set(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
                            }
                            try { conn?.disconnect() } catch (_: Exception) {}
                            failures++
                            if (failures >= 3) break
                            if (!stop.get()) try { Thread.sleep(300) } catch (_: Exception) {}
                        } finally {
                            conn?.let { active.remove(it) }
                        }
                    }
                } finally {
                    alive.decrementAndGet()
                }
            }
        }
        // 采样点 (已用毫秒, 累计字节)，结果取稳定段
        val samples = mutableListOf<Pair<Long, Long>>()
        var lastBytes = 0L
        var lastTime = start
        var aborted = false
        var endElapsed = 0L
        var endBytes = 0L
        while (true) {
            Thread.sleep(200)
            val now = System.currentTimeMillis()
            val elapsed = now - start
            val bytes = total.get()
            samples.add(elapsed to bytes)
            val dt = (now - lastTime) / 1000.0
            val instant = if (dt > 0) (bytes - lastBytes) * 8.0 / dt / 1_000_000.0 else 0.0
            lastBytes = bytes; lastTime = now
            onProgress(instant, (elapsed.toFloat() / durationMs).coerceIn(0f, 1f))
            endElapsed = elapsed; endBytes = bytes
            if (elapsed >= durationMs || cancelled) break
            // 早停：连接全死了，或到检查点数据量仍明显太慢
            if ((alive.get() == 0 && elapsed >= 800) ||
                (elapsed >= earlyAbortMs && bytes < earlyAbortBytes)
            ) { aborted = true; break }
        }
        // 先快照再停线程：等线程退出的时间不计入测速时长
        stop.set(true)
        for (c in active) try { c.disconnect() } catch (_: Exception) {}
        pool.shutdownNow()
        pool.awaitTermination(2, TimeUnit.SECONDS)
        val warm = samples.firstOrNull { it.first >= warmupMs }
        val mbps = if (warm != null && endElapsed > warm.first + 500 && endBytes > warm.second) {
            (endBytes - warm.second) * 8.0 / ((endElapsed - warm.first) / 1000.0) / 1_000_000.0
        } else if (endElapsed > 0) {
            endBytes * 8.0 / (endElapsed / 1000.0) / 1_000_000.0
        } else 0.0
        val error = when {
            cancelled -> "已停止"
            endBytes == 0L -> lastError.get() ?: "无数据"
            aborted && endBytes < earlyAbortBytes -> lastError.get() ?: "太慢"
            else -> null
        }
        return DownloadResult(mbps, endBytes, error)
    }

    /** Range 分段大小：每连接每段 16MB */
    private const val CHUNK_BYTES = 16_000_000L

    /** 上传测速：多连接 POST 数据到 __up。无上传端点时返回 -1。 */
    fun upload(s: Server, durationMs: Long = 8_000, conns: Int = 3,
               onProgress: (Double, Float) -> Unit): Double {
        val upUrl = s.upUrl ?: return -1.0
        val total = AtomicLong(0)
        val stop = AtomicBoolean(false)
        val pool = Executors.newFixedThreadPool(conns)
        val start = System.currentTimeMillis()
        val chunk = ByteArray(64 * 1024) { (it % 251).toByte() }
        repeat(conns) {
            pool.execute {
                while (!stop.get() && !cancelled) {
                    try {
                        val c = open(upUrl, "POST")
                        c.doOutput = true
                        c.setChunkedStreamingMode(64 * 1024)
                        c.setRequestProperty("Content-Type", "application/octet-stream")
                        val out = c.outputStream
                        // 每连接单次最多发 25MB，慢网也能在时长内结束一轮
                        var sent = 0L
                        while (!stop.get() && !cancelled && sent < 25_000_000L) {
                            out.write(chunk)
                            sent += chunk.size
                            total.addAndGet(chunk.size.toLong())
                        }
                        try { out.flush(); out.close() } catch (_: Exception) {}
                        try { c.responseCode } catch (_: Exception) {}
                        c.disconnect()
                    } catch (_: Exception) {
                        if (!stop.get()) try { Thread.sleep(300) } catch (_: Exception) {}
                    }
                }
            }
        }
        var warmBytes = 0L
        var warmTime = start
        var lastBytes = 0L
        var lastTime = start
        while (true) {
            Thread.sleep(200)
            val now = System.currentTimeMillis()
            val elapsed = now - start
            val bytes = total.get()
            if (elapsed in 1000..1400 && warmBytes == 0L) { warmBytes = bytes; warmTime = now }
            val dt = (now - lastTime) / 1000.0
            val instant = if (dt > 0) (bytes - lastBytes) * 8.0 / dt / 1_000_000.0 else 0.0
            lastBytes = bytes; lastTime = now
            onProgress(instant, (elapsed.toFloat() / durationMs).coerceIn(0f, 1f))
            if (elapsed >= durationMs || cancelled) break
        }
        // 先快照再停线程，等线程退出的时间不摊进分母（与下载一致）
        val end = System.currentTimeMillis()
        val bytes = total.get()
        stop.set(true)
        pool.shutdownNow()
        pool.awaitTermination(2, TimeUnit.SECONDS)
        if (bytes == 0L) return -1.0
        return if (warmBytes > 0 && end > warmTime) {
            (bytes - warmBytes) * 8.0 / ((end - warmTime) / 1000.0) / 1_000_000.0
        } else {
            bytes * 8.0 / ((end - start) / 1000.0) / 1_000_000.0
        }
    }

    // ---------- 三网延迟 ----------
    // 电信/移动优先测广东花瓣 TCPing 地址（华为云 CDN 节点，域名:80，
    // NodeSeek 2026-12-29 分享清单，双栈但有效期不确定）：TCP 连接计时，
    // 更接近真实往返延迟。地址失效/测不通自动回退官网 HTTPS 往返
    // （取官网 favicon 小文件，预热建连后多采样、复用连接）。
    // 联通清单里没有广东地址，保持官网方式。都不是 ICMP ping，
    // 数值看相对快慢；界面标注每家实际用的方式。

    /** TCPing 候选地址：显示名 + 域名（端口固定 80） */
    data class TcpTarget(val label: String, val host: String)

    data class Carrier(
        val key: String,
        val name: String,
        /** 工具页行内标注：计划用的方式/节点 */
        val nodeLabel: String,
        /** 官网 HTTPS 回退地址 */
        val url: String,
        /** TCPing 候选（按顺序试，第一个测通就用；空=只测官网） */
        val tcpTargets: List<TcpTarget> = emptyList()
    )

    /**
     * 三网结果：中位/抖动/最低（ms），测不了时全为 -1；
     * method 为实际用的方式标注（如「TCPing·广州电信」「官网」）。
     */
    data class CarrierResult(
        val median: Double,
        val jitter: Double,
        val min: Double,
        val method: String = ""
    )

    val CARRIERS = listOf(
        Carrier(
            "ct", "电信", "TCPing·广州电信", "https://www.189.cn/favicon.ico",
            listOf(TcpTarget("广州电信", "all-1ff061dc56a8a7a94760e113ae7dcbd5.cc.cdnhwc5.com"))
        ),
        Carrier("cu", "联通", "官网 10010.com", "https://www.10010.com/favicon.ico"),
        Carrier(
            "cm", "移动", "TCPing·广州移动", "https://www.10086.cn/favicon.ico",
            listOf(
                TcpTarget("广州移动", "all-b0eb1dc7028f052fdac4c3f193e046e1.cc.cdnhwc5.com"),
                TcpTarget("东莞移动", "all-eaf8f8c092ad041bbe7a24e2f331794c.cc.cdnhwc5.com")
            )
        )
    )

    /** 采样统计：中位/抖动/最低 */
    private fun statsOf(times: List<Double>): Triple<Double, Double, Double> {
        val sorted = times.sorted()
        val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2]
        else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
        var jitter = 0.0
        if (times.size > 1) {
            var sum = 0.0
            for (i in 1 until times.size) sum += abs(times[i] - times[i - 1])
            jitter = sum / (times.size - 1)
        }
        return Triple(median, jitter, sorted.first())
    }

    /** 单次 TCP 连接计时（ms）：连上即断，不发数据；失败返回 null。 */
    private fun tcpSample(host: String, timeoutMs: Int = 2000): Double? {
        val start = System.nanoTime()
        return try {
            Socket().use { it.connect(InetSocketAddress(host, 80), timeoutMs) }
            (System.nanoTime() - start) / 1_000_000.0
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 测单个 TCPing 地址：预热 1 次（DNS 解析不计入）+ 采样 7 次。
     * 前 3 次全失败判定地址不通、立即返回 null 走回退，不拖时间；
     * 成功样本不足 3 个也算不通。
     */
    private fun tcpLatency(t: TcpTarget): CarrierResult? {
        if (cancelled) return null
        tcpSample(t.host) // 预热：DNS + 首连不计入
        val times = mutableListOf<Double>()
        var failures = 0
        repeat(7) {
            if (cancelled) return@repeat
            val s = tcpSample(t.host)
            if (s != null) times.add(s) else failures++
            if (times.isEmpty() && failures >= 3) return null
            try { Thread.sleep(80) } catch (_: Exception) {}
        }
        if (times.size < 3) return null
        val (median, jitter, min) = statsOf(times)
        return CarrierResult(median, jitter, min, "TCPing·${t.label}")
    }

    /** 单次 HTTPS 往返计时（ms）：读完小响应体、不 disconnect 以复用连接；失败返回 null。 */
    private fun carrierSample(url: String): Double? {
        val start = System.nanoTime()
        return try {
            val c = open(url + "?r=" + System.nanoTime())
            c.connectTimeout = 6000
            c.readTimeout = 6000
            val code = c.responseCode
            if (code !in 200..399) { c.disconnect(); return null }
            try {
                val buf = ByteArray(4096)
                val ins: InputStream = c.inputStream
                var read = 0
                while (read < 65536) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    read += n
                }
                ins.close()
            } catch (_: Exception) {
                c.disconnect()
            }
            (System.nanoTime() - start) / 1_000_000.0
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 测单个运营商：先按顺序试 TCPing 候选（电信广州、移动广州→东莞），
     * 测通就用；全不通回退官网 HTTPS（预热 1 次 + 采样 7 次）。
     * 回退必须可靠：TCPing 地址失效不能让三网测不出来。
     */
    fun carrierLatency(c: Carrier): CarrierResult {
        val fail = CarrierResult(-1.0, -1.0, -1.0)
        if (cancelled) return fail
        for (t in c.tcpTargets) {
            tcpLatency(t)?.let { return it }
            if (cancelled) return fail
        }
        carrierSample(c.url) // 预热：建连/TLS 不计入
        val times = mutableListOf<Double>()
        repeat(7) {
            if (cancelled) return@repeat
            carrierSample(c.url)?.let { times.add(it) }
            try { Thread.sleep(80) } catch (_: Exception) {}
        }
        if (times.size < 3) return fail
        val (median, jitter, min) = statsOf(times)
        val method = if (c.tcpTargets.isEmpty()) "官网" else "官网（TCPing不通）"
        return CarrierResult(median, jitter, min, method)
    }

    /**
     * 并行测三网延迟，onResult 逐个回报 (carrier, 结果)，
     * 返回 key -> 结果 的结果表（median -1 表示测不了）。
     */
    fun carriersLatency(
        onResult: (Carrier, CarrierResult) -> Unit = { _, _ -> }
    ): Map<String, CarrierResult> {
        val pool = Executors.newFixedThreadPool(CARRIERS.size)
        val futures = CARRIERS.map { c -> c to pool.submit<CarrierResult> { carrierLatency(c) } }
        pool.shutdown()
        val out = mutableMapOf<String, CarrierResult>()
        for ((c, f) in futures) {
            // TCPing 失败再回退官网最坏要多花十几秒，等待上限放宽到 60 秒
            val r = try { f.get(60, TimeUnit.SECONDS) }
            catch (_: Exception) { CarrierResult(-1.0, -1.0, -1.0) }
            out[c.key] = r
            onResult(c, r)
        }
        return out
    }

    /** 一句话结论 */
    fun verdict(ping: Double, jitter: Double, down: Double, up: Double): String {
        val game = when {
            ping < 0 -> "延迟没测出来"
            ping <= 40 && jitter <= 10 -> "打游戏很跟手"
            ping <= 80 && jitter <= 20 -> "打游戏基本流畅"
            ping <= 150 -> "打游戏会有点拖"
            else -> "打游戏会明显卡"
        }
        val video = when {
            down >= 50 -> "4K 视频随便拖"
            down >= 25 -> "4K 视频能看，拖动稍等"
            down >= 10 -> "1080P 没问题"
            down >= 5 -> "720P 还行，高清吃力"
            down > 0 -> "看视频容易转圈"
            else -> "下载没测出来"
        }
        val upload = when {
            up < 0 -> "上传没测出来"
            up >= 30 -> "发大文件很快"
            up >= 10 -> "发视频不算慢"
            up >= 3 -> "发文件要等一会儿"
            else -> "上传偏慢，发文件会等很久"
        }
        return "$game；$video；$upload。"
    }
}
