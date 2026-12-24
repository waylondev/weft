package dev.waylon.weft.tv.diag

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * 电视上没有 adb 的人也能取日志：应用内起一个只读 HTTP 端口。
 * 电脑/手机浏览器打开 http://电视IP:8388/ 就是完整诊断，/report.txt 是纯文本（方便复制）。
 * 严格只读、只暴露诊断内容，不接受任何写操作。
 */
object DiagServer {

    const val PORT = 8388

    private var server: ServerSocket? = null
    private var worker: Thread? = null

    fun start() {
        if (worker != null) return
        worker = thread(name = "weft-diag-server", isDaemon = true) {
            try {
                val socket = ServerSocket(PORT)
                server = socket
                Diag.localIp = LocalIp.find()
                Diag.serverPort = PORT
                Diag.serverError = null
                Diag.log("diag", "上报服务已开 http://${Diag.localIp}:$PORT/")
                while (!socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    thread(name = "weft-diag-conn", isDaemon = true) { serve(client) }
                }
            } catch (t: Throwable) {
                Diag.serverPort = 0
                Diag.serverError = t.message ?: t::class.simpleName
                Diag.log("diag", "上报服务启动失败: ${Diag.serverError}")
            }
        }
    }

    fun restart() {
        runCatching { server?.close() }
        server = null
        worker = null
        start()
    }

    /** 关掉监听（设置里关诊断端口时调用）。关完要把状态改回"未启动"，否则诊断页会显示一个假地址。 */
    fun stop() {
        runCatching { server?.close() }
        server = null
        worker = null
        Diag.serverPort = 0
        Diag.serverError = null
        Diag.log("diag", "上报服务已关")
    }

    // 客户端随时可能半路断掉（浏览器刷新、健康检查探测、扫码工具扫一下就关）。
    // 早期这里没有兜底，写 socket 抛 Broken pipe 会变成未捕获异常，
    // 非主线程未捕获异常会直接杀掉整个进程——用户在播放页点一下「评论」就闪退过一次。
    private fun serve(client: Socket) = runCatching {
        client.use { socket ->
            socket.soTimeout = 4_000
            val requestLine = runCatching {
                BufferedReader(InputStreamReader(socket.getInputStream())).readLine() ?: ""
            }.getOrDefault("")
            val path = requestLine.split(' ').getOrNull(1) ?: "/"
            val body = Diag.report()
            val (status, type, payload) = when {
                path.startsWith("/report.txt") -> Triple("200 OK", "text/plain; charset=utf-8", body)
                // 报告只留日志尾 30 条：够"一屏可拍照"，不够排查"按了没反应"这类时序问题
                // （一次缓冲就能刷掉那几行）。全量单独给一个端点，按需拉。
                path.startsWith("/log.txt") -> Triple(
                    "200 OK",
                    "text/plain; charset=utf-8",
                    Diag.eventsTail(Diag.eventCount()).joinToString("\n"),
                )
                path.startsWith("/health") -> Triple("200 OK", "text/plain; charset=utf-8", "ok")
                else -> Triple("200 OK", "text/html; charset=utf-8", html(body))
            }
            val bytes = payload.toByteArray(Charsets.UTF_8)
            val header = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: ").append(type).append("\r\n")
                append("Content-Length: ").append(bytes.size).append("\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().apply {
                write(header.toByteArray(Charsets.UTF_8))
                write(bytes)
                flush()
            }
        }
    }.onFailure {
        Diag.log("diag", "连接中断: ${it::class.simpleName}")
    }

    private fun html(report: String): String = """
        <!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>Weft 诊断</title>
        <style>
          body{margin:0;background:#06070a;color:#f3f6f8;
               font:14px/1.65 ui-monospace,SFMono-Regular,Menlo,Consolas,monospace}
          .wrap{max-width:920px;padding:24px}
          h1{font:600 18px/1.3 system-ui,sans-serif;color:#5be0be;margin:0 0 4px}
          .hint{color:#98a4b3;font:13px system-ui,sans-serif;margin:0 0 18px}
          pre{white-space:pre-wrap;word-break:break-all;background:#101319;border:1px solid #2b323c;
              border-radius:14px;padding:18px;margin:0}
          a{color:#4fd3ff;text-decoration:none;font:13px system-ui,sans-serif}
        </style></head><body><div class="wrap">
        <h1>Weft 诊断</h1>
        <p class="hint">这份内容可以直接全选复制发给开发。纯文本：<a href="/report.txt">/report.txt</a>
        · 全量日志：<a href="/log.txt">/log.txt</a></p>
        <pre>${report.replace("&", "&amp;").replace("<", "&lt;")}</pre>
        </div></body></html>
    """.trimIndent()
}

/** 取一个局域网 IPv4：优先非回环、非虚拟的口段。 */
object LocalIp {
    fun find(): String {
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull() ?: "本机IP未取到"
    }
}
