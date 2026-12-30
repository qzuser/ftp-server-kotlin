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
    private val serverSockets = mutableListOf<ServerSocket>()
    private val acceptThreads = mutableListOf<Thread>()
    private val running = AtomicBoolean(false)

    val isRunning: Boolean get() = running.get()

    /** 主端口（config.server.port），用于状态展示与地址列表 */
    val boundPort: Int get() = serverSockets.firstOrNull()?.localPort ?: 0

    /** 当前实际监听的全部端口（主端口在前） */
    val boundPorts: List<Int> get() = serverSockets.map { it.localPort }

    val dualStack: Boolean
        get() = ((serverSockets.firstOrNull()?.localSocketAddress as? InetSocketAddress)?.address) is Inet6Address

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
        serverSockets.add(ss)
        // 多端口：额外端口与主端口行为完全一致（FTP/Web 协议自动识别）
        val extras = config.server.extraPorts
            .filter { it in 1..65535 && it != config.server.port }
            .distinct()
            .take(16)
        val opened = mutableListOf<Int>()
        try {
            for (p in extras) {
                val extra = ServerSocket()
                extra.reuseAddress = true
                extra.bind(InetSocketAddress(bind, p))
                serverSockets.add(extra)
                opened.add(p)
            }
        } catch (e: Exception) {
            // 任一额外端口绑定失败：关掉已开的，整体回退为只监听主端口，不让服务起不来
            for (s in serverSockets.drop(1)) { try { s.close() } catch (_: Exception) {} }
            serverSockets.removeAll(serverSockets.drop(1).toSet())
            onLog("额外端口绑定失败（${e.message}），本次仅监听主端口；已尝试：${opened.joinToString()}")
        }
        running.set(true)
        ftp.prepare(config)
        if (config.server.webEnabled) web.prepare(config) else web.updateConfig(config)
        val portText = serverSockets.joinToString(" / ") { "${it.localPort}" }
        onLog("服务已启动，监听端口 $portText（FTP 与 HTTP${if (config.server.webEnabled) "" else " 关闭"} 共用，每个端口均可进入）")
        for (socket in serverSockets) {
            val t = Thread({
                while (running.get() && !socket.isClosed) {
                    try {
                        val s = socket.accept()
                        s.tcpNoDelay = true
                        Thread({ dispatch(s) }, "gateway-${s.port}").apply { isDaemon = true }.start()
                    } catch (_: IOException) {
                        if (!running.get()) break
                        try { Thread.sleep(50) } catch (_: InterruptedException) { break }
                    } catch (e: Exception) {
                        if (running.get()) onLog("接受连接出错：${e.message}")
                    }
                }
            }, "gateway-accept-${socket.localPort}").apply { isDaemon = true }
            acceptThreads.add(t)
            t.start()
        }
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
        for (s in serverSockets) { try { s.close() } catch (_: Exception) {} }
        serverSockets.clear()
        ftp.stop()
        if (web.isRunning) web.stop()
        for (t in acceptThreads) { try { t.join(800) } catch (_: Exception) {} }
        acceptThreads.clear()
    }
}
