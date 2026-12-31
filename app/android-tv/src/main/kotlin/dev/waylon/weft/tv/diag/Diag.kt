package dev.waylon.weft.tv.diag

import android.content.Context
import dev.waylon.weft.tv.BuildConfig
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * 应用内诊断：所有真机读数在这里汇总，最终以「一屏可拍照」的形式交给用户。
 *
 * 设计约束：
 * - 只有 app 模块依赖 android.*，core/provider 仍然纯净；
 * - Provider 里既有的 println 通过 [LogTee] 织进事件环，不改造 Provider；
 * - 所有字段 volatile，读侧（Compose）任何时刻取到的都是完整值。
 */
object Diag {

    private const val MAX_EVENTS = 2000
    private val lock = Any()
    private val events = ArrayDeque<String>()
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    /** 进程启动时刻，用来算冷启动。 */
    val processStartAt: Long = System.currentTimeMillis()

    @Volatile var coldStartMs: Long = -1
    @Volatile var activityFirstDrawMs: Long = -1

    // --- 设备信息（启动时采集一次） ---
    @Volatile var deviceLine: String = "未采集"
    @Volatile var socLine: String = "未采集"
    @Volatile var osLine: String = "未采集"
    @Volatile var screenLine: String = "未采集"
    @Volatile var memoryLine: String = "未采集"
    @Volatile var codecLines: List<String> = emptyList()

    // --- 播放会话 ---
    @Volatile var sessionTitle: String = "-"
    @Volatile var playerStartAt: Long = -1
    @Volatile var firstFrameMs: Long = -1
    @Volatile var decoderName: String = "-"
    @Volatile var decoderInitMs: Long = -1
    @Volatile var videoFormat: String = "-"
    @Volatile var droppedFrames: Int = 0
    @Volatile var audioUnderruns: Int = 0
    @Volatile var rebufferCount: Int = 0
    @Volatile var rebufferTotalMs: Long = 0
    @Volatile var bitrateKbps: Int = 0
    @Volatile var playStarts: Int = 0
    @Volatile var lastError: String = "-"

    // --- 环境 ---
    @Volatile var localIp: String = "-"
    @Volatile var serverPort: Int = 0
    @Volatile var serverError: String? = null
    @Volatile var lastExportPath: String? = null

    fun log(tag: String, message: String) {
        // 入环前统一脱敏：事件环同时供屏幕报告、文件导出与 8388 端口读取。
        val safe = DiagRedact.redact(message)
        val line = "${clock.format(Date())} [$tag] $safe"
        synchronized(lock) {
            if (events.size >= MAX_EVENTS) events.removeFirst()
            events.addLast(line)
        }
    }

    fun eventsTail(count: Int): List<String> = synchronized(lock) {
        events.toList().takeLast(count)
    }

    fun eventCount(): Int = synchronized(lock) { events.size }

    /** 每次起播重置会话级读数，避免上一集的数字串台。 */
    fun beginSession(title: String) {
        sessionTitle = title
        playerStartAt = System.currentTimeMillis()
        firstFrameMs = -1
        decoderName = "-"
        decoderInitMs = -1
        videoFormat = "-"
        droppedFrames = 0
        audioUnderruns = 0
        rebufferCount = 0
        rebufferTotalMs = 0
        bitrateKbps = 0
        playStarts += 1
        log("play", "起播 #$playStarts · $title")
    }

    fun markFirstFrame() {
        if (firstFrameMs >= 0) return
        val start = playerStartAt
        firstFrameMs = if (start > 0) System.currentTimeMillis() - start else -1
        log("play", "首帧 ${firstFrameMs}ms · 解码器 $decoderName")
    }

    fun noteDecoder(name: String, initMs: Long) {
        decoderName = name
        decoderInitMs = initMs
        log("codec", "解码器 $name · 初始化 ${initMs}ms")
    }

    fun noteFormat(desc: String) {
        videoFormat = desc
        log("codec", "视频格式 $desc")
    }

    fun noteDrop(frames: Int, elapsedMs: Long) {
        droppedFrames += frames
        if (frames > 0) log("play", "丢帧 +$frames（累计 $droppedFrames，窗口 ${elapsedMs}ms）")
    }

    fun noteRebuffer(durationMs: Long) {
        rebufferCount += 1
        rebufferTotalMs += durationMs
        log("play", "缓冲 $durationMs ms（第 $rebufferCount 次，累计 $rebufferTotalMs ms）")
    }

    fun noteAudioUnderrun() {
        audioUnderruns += 1
        log("play", "音频欠载 +1（累计 $audioUnderruns）")
    }

    fun noteError(message: String) {
        lastError = DiagRedact.redact(message)
        log("error", message)
    }

    fun noteBitrate(kbps: Int) {
        bitrateKbps = kbps
    }

    /** 供电视屏幕直接展示与拍照的纯文本报告。 */
    fun report(): String {
        val sb = StringBuilder(2048)
        val now = System.currentTimeMillis()
        sb.appendLine("=== WEFT / ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ===")
        sb.appendLine("生成时间   ${stamp.format(Date(now))}")
        sb.appendLine("运行时长   ${fmtDuration(now - processStartAt)}")
        sb.appendLine("冷启动     ${if (coldStartMs >= 0) "$coldStartMs ms" else "未取到"}")
        sb.appendLine()
        sb.appendLine("— 设备 —")
        sb.appendLine(deviceLine)
        sb.appendLine(socLine)
        sb.appendLine(osLine)
        sb.appendLine(screenLine)
        sb.appendLine(memoryLine)
        if (codecLines.isNotEmpty()) {
            sb.appendLine("— 硬解能力 —")
            codecLines.forEach { sb.appendLine(it) }
        }
        sb.appendLine()
        sb.appendLine("— 播放 —")
        sb.appendLine("当前内容   $sessionTitle")
        sb.appendLine("起播耗时   ${if (firstFrameMs >= 0) "$firstFrameMs ms" else "未播放 / 未出画"}")
        sb.appendLine("解码器     $decoderName（初始化 ${if (decoderInitMs >= 0) "$decoderInitMs ms" else "-"}）")
        sb.appendLine("视频格式   $videoFormat")
        sb.appendLine("实时码率   ${if (bitrateKbps > 0) "$bitrateKbps kbps" else "-"}")
        sb.appendLine("丢帧累计   $droppedFrames 帧")
        sb.appendLine("缓冲次数   $rebufferCount 次 / 累计 $rebufferTotalMs ms")
        sb.appendLine("音频欠载   $audioUnderruns 次")
        sb.appendLine("最近错误   $lastError")
        sb.appendLine()
        sb.appendLine("— 网络 —")
        sb.appendLine("本机地址   $localIp")
        sb.appendLine(
            if (serverPort > 0) "上报服务   http://$localIp:$serverPort/"
            else "上报服务   未启动 ${serverError ?: ""}",
        )
        lastExportPath?.let { sb.appendLine("导出文件   $it") }
        sb.appendLine()
        sb.appendLine("— 事件日志（最多 $MAX_EVENTS 条 / 共 ${eventCount()}） —")
        eventsTail(MAX_EVENTS).forEach { sb.appendLine(it) }
        return sb.toString()
    }

    /** 写一份到外部私有目录，文件管理器 / U 盘可直接取出。 */
    fun export(context: Context): String? = runCatching {
        val dir = context.getExternalFilesDir("diag") ?: context.filesDir.resolve("diag")
        dir.mkdirs()
        val file = dir.resolve("weft-diag-${System.currentTimeMillis()}.txt")
        file.writeText(report())
        lastExportPath = file.absolutePath
        log("diag", "已导出 ${file.absolutePath}")
        file.absolutePath
    }.getOrElse {
        noteError("导出失败: ${it.message}")
        null
    }

    fun fmtDuration(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 60 -> "${s} 秒"
            s < 3600 -> "${s / 60} 分 ${s % 60} 秒"
            else -> "${s / 3600} 时 ${(s % 3600) / 60} 分"
        }
    }
}
