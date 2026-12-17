package io.github.cherycontrol

import android.os.Handler
import android.os.Looper
import io.github.cheryvehiclesdk.SliderSession
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 在手表上开一个极小的局域网 HTTP 服务：
 * 手机浏览器打开后加载腾讯滑块验证码，划完把 ticket/randstr 回传给手表。
 */
class SliderLanServer(
    private val session: SliderSession,
    private val onMessage: (String) -> Unit,
    private val onFailure: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var thread: Thread? = null
    private var page: String? = null
    var port: Int = 0; private set

    companion object {
        const val SOURCE_URL = "https://appassets.androidplatform.net/assets/chery_slider.html"
        const val BRIDGE =
            "<script>window.spBridge={postMessage:function(s){fetch('/result',{method:'POST',headers:{'Content-Type':'text/plain'},body:s});}};</script>"
        fun localAddresses(): List<String> {
            val out = ArrayList<String>()
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces()
                while (ifaces.hasMoreElements()) {
                    val nif = ifaces.nextElement()
                    if (!nif.isUp || nif.isLoopback) continue
                    for (addr in nif.inetAddresses) {
                        if (!addr.isLoopbackAddress && addr.address.size == 4) out.add(addr.hostAddress ?: continue)
                    }
                }
            } catch (_: Exception) { }
            return out.distinct().sortedBy { if (it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.")) 0 else 1 }
        }
    }

    /** 启动服务；失败抛异常。 */
    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val info = session.prepareLightweight(SOURCE_URL)
            val html = info.getString("html")
            page = if (html.contains("<head>")) html.replaceFirst("<head>", "<head>$BRIDGE")
            else "$BRIDGE$html"
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress("0.0.0.0", 0))
            serverSocket = ss
            port = ss.localPort
            thread = Thread({ loop(ss) }, "watch-slider-lan").apply { isDaemon = true; start() }
        } catch (e: Exception) {
            running.set(false)
            try { serverSocket?.close() } catch (_: Exception) {}
            throw e
        }
    }

    private fun loop(ss: ServerSocket) {
        try {
            while (running.get()) {
                val s = try { ss.accept() } catch (_: Exception) { break }
                try { handle(s) } catch (_: Exception) { } finally { try { s.close() } catch (_: Exception) {} }
            }
        } catch (_: Exception) { }
    }

    private fun handle(sock: Socket) {
        sock.soTimeout = 8000
        val input = BufferedInputStream(sock.getInputStream())
        val header = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) break
            header.append(b.toChar())
            if (header.endsWith("\r\n\r\n")) break
            if (header.length > 16384) return
        }
        val lines = header.toString().split("\r\n")
        val first = lines.firstOrNull() ?: return
        val parts = first.split(" ")
        val method = parts.getOrNull(0) ?: return
        val path = (parts.getOrNull(1) ?: "/").substringBefore('?')
        val headers = lines.drop(1)
        val length = headers.firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
        val out = sock.getOutputStream()
        if (method == "GET" && (path == "/" || path == "/index.html")) {
            val body = (page ?: "<h3>即将过期，请在手表上重新获取</h3>").toByteArray(StandardCharsets.UTF_8)
            respond(out, 200, "text/html; charset=utf-8", body)
        } else if (method == "POST" && path == "/result") {
            if (length <= 0 || length > 32768) { respond(out, 400, "text/plain; charset=utf-8", "bad request".toByteArray()); return }
            val buf = ByteArray(length)
            var off = 0
            while (off < length) {
                val r = input.read(buf, off, length - off)
                if (r < 0) break
                off += r
            }
            val msg = String(buf, 0, off, StandardCharsets.UTF_8)
            respond(out, 200, "application/json; charset=utf-8", "{\"ok\":true}".toByteArray())
            stop()
            main.post { onMessage(msg) }
        } else {
            respond(out, 404, "text/plain; charset=utf-8", "not found".toByteArray())
        }
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val head = "HTTP/1.1 $code OK\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(StandardCharsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        try { thread?.interrupt() } catch (_: Exception) {}
        thread = null
    }
}