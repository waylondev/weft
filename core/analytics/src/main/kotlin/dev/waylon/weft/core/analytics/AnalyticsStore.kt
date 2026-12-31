package dev.waylon.weft.core.analytics

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 事件的本机持久化：应用私有目录下的单个 JSONL 文件，一行一条。
 *
 * - 单线程串行追加，避免并发写坏行；
 * - 超过 [MAX_EVENTS] 时丢弃最旧、只保留最新 [KEEP_EVENTS]，文件体积有上界；
 * - 开关存 SharedPreferences，默认开；关闭后 [append] 直接丢弃，不写盘；
 * - 导出为带缩进的 JSON 数组到应用专属外部目录（无需存储权限），可直接 adb pull。
 *
 * 本类不发起任何网络请求，也不读取账号/凭证类数据（采集什么由上层桥接器决定）。
 */
class AnalyticsStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val dir = File(appContext.filesDir, DIR_NAME).apply { mkdirs() }
    private val file = File(dir, FILE_NAME)

    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "weft-analytics").apply { isDaemon = true }
    }
    private val lineCount = AtomicLong(0)

    init {
        lineCount.set(countLines())
        if (lineCount.get() >= MAX_EVENTS) io.execute { pruneLocked() }
    }

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    fun append(event: AnalyticsEvent) {
        if (!enabled) return
        io.execute {
            runCatching {
                file.appendText(event.toJsonLine() + "\n", Charsets.UTF_8)
                val count = lineCount.incrementAndGet()
                if (count >= MAX_EVENTS) pruneLocked()
            }
        }
    }

    /** 最近 [limit] 条，按时间倒序（新→旧）。阻塞 IO，调用方应放在后台线程。 */
    fun recent(limit: Int = 30): List<AnalyticsEvent> = runCatching {
        if (!file.exists()) return emptyList()
        file.readLines(Charsets.UTF_8)
            .filter { it.isNotBlank() }
            .asReversed()
            .take(limit)
            .mapNotNull { line -> runCatching { AnalyticsEvent.fromJson(JSONObject(line)) }.getOrNull() }
    }.getOrDefault(emptyList())

    /** 汇总统计，供设置页展示。阻塞 IO。 */
    fun stats(): Stats = runCatching {
        if (!file.exists()) return Stats(0, 0, 0L, 0L, 0L)
        var total = 0
        var today = 0
        var first = Long.MAX_VALUE
        var last = 0L
        val todayStamp = dayStamp(System.currentTimeMillis())
        file.forEachLine { line ->
            if (line.isBlank()) return@forEachLine
            total++
            val obj = runCatching { JSONObject(line) }.getOrNull() ?: return@forEachLine
            val ts = obj.optLong("ts")
            if (ts > 0) {
                if (ts < first) first = ts
                if (ts > last) last = ts
                if (dayStamp(ts) == todayStamp) today++
            }
        }
        Stats(
            total = total,
            today = today,
            firstTs = if (first == Long.MAX_VALUE) 0L else first,
            lastTs = last,
            bytes = file.length(),
        )
    }.getOrDefault(Stats(0, 0, 0L, 0L, 0L))

    /** 导出为 JSON 数组文件，返回该文件；失败时落到私有目录的错误文件。 */
    fun exportJson(): File = runCatching {
        val array = JSONArray()
        if (file.exists()) {
            file.forEachLine { line ->
                if (line.isNotBlank()) runCatching { array.put(JSONObject(line)) }
            }
        }
        val exportDir = appContext.getExternalFilesDir(null) ?: dir
        val out = File(exportDir, "weft-analytics-${fileStamp()}.json")
        out.writeText(array.toString(2), Charsets.UTF_8)
        out
    }.getOrElse { error ->
        File(dir, "export-error.txt").apply { writeText(error.message.orEmpty(), Charsets.UTF_8) }
    }

    /** 清空全部事件。 */
    fun clear() {
        io.execute {
            runCatching { file.writeText("", Charsets.UTF_8) }
            lineCount.set(0)
        }
    }

    /** 保留最新 [KEEP_EVENTS] 行，丢弃最旧。仅在 io 单线程上调用。 */
    private fun pruneLocked() {
        if (!file.exists()) return
        val lines = file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        if (lines.size <= KEEP_EVENTS) {
            lineCount.set(lines.size.toLong())
            return
        }
        val kept = lines.takeLast(KEEP_EVENTS)
        file.writeText(kept.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        lineCount.set(kept.size.toLong())
    }

    private fun countLines(): Long = runCatching {
        if (!file.exists()) 0L
        else file.useLines { lines -> lines.count { it.isNotBlank() }.toLong() }
    }.getOrDefault(0L)

    private fun dayStamp(ts: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ts))

    private fun fileStamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    data class Stats(
        val total: Int,
        val today: Int,
        val firstTs: Long,
        val lastTs: Long,
        val bytes: Long,
    )

    private companion object {
        const val PREFS_NAME = "weft_analytics"
        const val KEY_ENABLED = "enabled"
        const val DIR_NAME = "analytics"
        const val FILE_NAME = "events.jsonl"
        const val MAX_EVENTS = 20_000L
        const val KEEP_EVENTS = 12_000
    }
}
