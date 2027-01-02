package dev.waylon.weft.tv.diag

import android.content.Context
import java.io.OutputStream
import java.io.PrintStream
import java.io.PrintWriter
import java.io.StringWriter

/**
 * 不改造 Provider 也能拿到它们的诊断输出：
 * 把 System.out / System.err 织成一条分流管道，原样打印的同时抄一份进事件环。
 * Provider 里的 println 是既有事实，这里只是把它收进可拍照的一屏里。
 */
object LogTee {

    private var installed = false

    fun install() {
        if (installed) return
        installed = true
        runCatching {
            System.setOut(PrintStream(LineTee(System.out, "out"), true, "UTF-8"))
            System.setErr(PrintStream(LineTee(System.err, "err"), true, "UTF-8"))
        }
    }

    private class LineTee(
        private val delegate: PrintStream,
        private val channel: String,
    ) : OutputStream() {
        private val buffer = StringBuilder()

        override fun write(b: Int) {
            delegate.write(b)
            if (b == '\n'.code) flushLine() else if (b != '\r'.code) buffer.append(b.toChar())
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            for (i in off until off + len) {
                val c = b[i].toInt().toChar()
                if (c == '\n') flushLine() else if (c != '\r') buffer.append(c)
            }
        }

        override fun flush() {
            delegate.flush()
        }

        private fun flushLine() {
            val line = buffer.toString().trim()
            buffer.setLength(0)
            if (line.isEmpty()) return
            // 第三方库自带的启动噪声（SLF4J 没绑实现）对定位没有价值，滤掉
            if (line.startsWith("SLF4J") || line.startsWith("https://www.slf4j.org")) return
            // 太长的一行截断，避免把整页 JSON 灌进事件环
            Diag.log(channel, if (line.length > 300) line.take(300) + "…" else line)
        }
    }
}

/** 崩溃不能只留在 logcat 里——用户拍不到 logcat。 */
object CrashCatcher {

    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                // 异常 message 可能携带带凭证的完整 URL（如网络异常）；崩溃文件落盘前与事件环走同一套脱敏。
                val text = DiagRedact.redact("thread=${thread.name}\n$sw")
                Diag.noteError("崩溃: ${error::class.simpleName}: ${error.message}")
                val dir = context.filesDir.resolve("crash").apply { mkdirs() }
                dir.resolve("crash-${System.currentTimeMillis()}.txt").writeText(text)
                Diag.export(context)
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
