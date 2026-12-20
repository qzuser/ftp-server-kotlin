package com.ftpmgr

import java.io.BufferedInputStream
import java.io.IOException
import java.io.PushbackInputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 单端口网关：FTP 与 HTTP 共用同一个监听端口（config.server.port）。
 * FTP 是服务端先说话（客户端等待 220 问候），HTTP 是客户端先发请求：
 * 连接进来后先等一小会儿——对端先发数据就当 HTTP，没发就当 FTP。
 */
class GatewayServer(
    private val ftp: FtpServer,
    private val web: WebServer,
    private val onLog: (String) -> Unit
) {
    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private var acceptThread: Thread? = null

    val isRunning: Boolean get() = running.get()
    val boundPort: Int get() = serverSocket?.localPort ?: 0
    val dualStack: Boolean
        get() = ((serverSocket?.localSocketAddress as? InetSocketAddress)?.address) is Inet6Address

    fun start(config: AppConfig) {
        if (running.get()) return
        val host = config.server.host.trim()
        val bind: InetAddress? = when (host) {
            "", "0.0.0.0", "*" -> InetAddress.getByName("0.0.0.0")
            "::" -> InetAddress.getByName("::")
            else -> InetAddress.getByName(host)
        }
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(bind, config.server.port))
        serverSocket = ss
        running.set(true)
        ftp.prepare(config)
        if (config.server.webEnabled) web.prepare(config) else web.updateConfig(config)
        onLog("服务已启动，端口 ${ss.localPort}（FTP 与 HTTP${if (config.server.webEnabled) "" else " 关闭"} 共用）")
        acceptThread = Thread({
            while (running.get()) {
                try {
                    val socket = ss.accept()
                    socket.tcpNoDelay = true
                    Thread({ dispatch(socket) }, "gateway-${socket.port}").apply { isDaemon = true }.start()
                } catch (_: IOException) {
                    if (!running.get()) break
                    try { Thread.sleep(50) } catch (_: InterruptedException) { break }
                } catch (e: Exception) {
                    if (running.get()) onLog("接受连接出错：${e.message}")
                }
            }
        }, "gateway-accept").apply { isDaemon = true }
        acceptThread?.start()
    }

    private fun dispatch(socket: Socket) {
        try {
            val buffered = BufferedInputStream(socket.getInputStream())
            // 短暂等待看对端是否先发数据：HTTP 客户端会立刻发请求行（毫秒级），
            // FTP 客户端会静默等服务端 220。用 150ms 足够区分，同时避免 FTP 连接卡顿。
            socket.soTimeout = 150
            var first = -1
            try {
                first = buffered.read()
            } catch (_: SocketTimeoutException) {
                first = -1
            }
            socket.soTimeout = 0
            if (first >= 0) {
                if (!web.isRunning) { try { socket.close() } catch (_: Exception) {}; return }
                val pin = PushbackInputStream(buffered, 1)
                pin.unread(first)
                web.handleAccepted(socket, pin)
            } else {
                ftp.handleAccepted(socket, buffered)
            }
        } catch (_: Exception) {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        ftp.stop()
        if (web.isRunning) web.stop()
        try { acceptThread?.join(800) } catch (_: Exception) {}
        acceptThread = null
    }
}
