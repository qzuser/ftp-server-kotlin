package com.ftpmgr

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import java.net.InetAddress
import java.net.NetworkInterface
import javax.swing.SwingUtilities

/** 全局应用状态，Composable 通过 remember { AppState() } 持有 */
class AppState {
    val config = mutableStateOf(ConfigStore.load())
    val running = mutableStateOf(false)
    val boundPort = mutableStateOf(0)
    val webRunning = mutableStateOf(false)
    val webBoundPort = mutableStateOf(0)
    val darkTheme = mutableStateOf(config.value.darkTheme)
    val statusText = mutableStateOf("服务已停止")
    val summaryText = mutableStateOf("在线连接 0  |  当前速率 0 B/s")
    val toast = mutableStateOf<String?>(null)
    val logs = mutableStateListOf<String>()
    val sessions = mutableStateListOf<SessionInfo>()
    val addresses = mutableStateListOf<AddrRow>()
    val section = mutableStateOf(Section.OVERVIEW)
    private val server = FtpServer(
        onLog = { addLog(it) },
        onTransfer = { rec -> onEdt { handleTransfer(rec) } },
        onSessions = { refreshSessions() }
    )
    private val web = WebServer(
        onLog = { addLog(it) },
        onTransfer = { rec -> onEdt { handleTransfer(rec) } }
    )
    private val gateway = GatewayServer(server, web, onLog = { addLog(it) })

    enum class Section(val title: String, val subtitle: String) {
        OVERVIEW("总览", "服务状态与连接地址"),
        SESSIONS("实时连接", "当前在线会话与传输"),
        USERS("用户与目录", "账号、权限与共享目录"),
        HISTORY("传输记录", "上传下载历史"),
        SETTINGS("服务设置", "监听、端口与限速"),
        LOGS("运行日志", "服务事件记录")
    }

    data class AddrRow(val adapter: String, val family: String, val ip: String, val endpoint: String,
                       val webEndpoint: String, val status: String)

    init {
        addLog("FTP 管理器已就绪")
        refreshAddresses()
        // 启动即自动开启服务（有可用账号时），打开窗口就能连接端口
        if (config.value.users.any { it.enabled }) start()
        // 原项目每 10 秒自动刷新本机网卡地址（网卡/网络切换后地址会变）
        Thread({
            while (true) {
                try { Thread.sleep(10000) } catch (_: InterruptedException) { break }
                try { refreshAddresses() } catch (_: Exception) {}
            }
        }, "address-refresh").apply { isDaemon = true }.start()
    }

    /** Compose 状态只能在 UI 线程（AWT EDT）上修改，后台网络线程统一转投过去 */
    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) {
            try { block() } catch (_: Exception) {}
        } else {
            SwingUtilities.invokeLater { try { block() } catch (_: Exception) {} }
        }
    }

    private fun handleTransfer(rec: TransferRecord) {
        val c = config.value
        c.history = (listOf(rec) + c.history).take(1000).toMutableList()
        config.value = c.copy()
        server.updateConfig(config.value)
        web.updateConfig(config.value)
        ConfigStore.save(config.value)
        updateSummary()
    }

    fun addLog(line: String) {
        val text = "${ConfigStore.now().substring(11)}  $line"
        onEdt {
            logs.add(text)
            while (logs.size > 300) logs.removeAt(0)
        }
    }

    fun showToast(msg: String) { toast.value = msg }
    fun clearToast() { toast.value = null }

    fun navigate(s: Section) { section.value = s }

    fun toggleTheme() {
        darkTheme.value = !darkTheme.value
        config.value.darkTheme = darkTheme.value
        ConfigStore.save(config.value)
    }

    fun start() {
        if (gateway.isRunning) return
        try {
            val c = config.value
            if (c.users.none { it.enabled }) { showToast("请先启用至少一个用户"); return }
            gateway.start(c)
            running.value = true
            boundPort.value = gateway.boundPort
            val portText = gateway.boundPorts.joinToString(" / ")
            webRunning.value = c.server.webEnabled
            webBoundPort.value = if (c.server.webEnabled) gateway.boundPort else 0
            statusText.value = "服务运行中  端口 $portText（FTP${if (c.server.webEnabled) " + Web" else ""} 共用）"
            addLog("服务启动成功，监听端口：$portText")
            showToast("服务已启动")
        } catch (e: Exception) {
            running.value = false
            boundPort.value = 0
            statusText.value = "启动失败：${e.message}"
            showToast("启动失败：${e.message}")
            addLog("启动失败：${e.message}")
        }
        refreshAddresses()
    }

    fun stop() {
        gateway.stop()
        webRunning.value = false
        webBoundPort.value = 0
        running.value = false
        boundPort.value = 0
        statusText.value = "服务已停止"
        showToast("服务已停止")
        refreshAddresses()
    }

    /** 关闭窗口时静默停服 */
    fun shutdown() {
        try { gateway.stop() } catch (_: Exception) {}
        webRunning.value = false
        webBoundPort.value = 0
        running.value = false
        boundPort.value = 0
    }

    fun restart() {
        if (gateway.isRunning) stop()
        start()
    }

    fun kick(id: String) { server.kick(id) }

    fun saveConfig() {
        server.updateConfig(config.value)
        web.updateConfig(config.value)
        ConfigStore.save(config.value)
        showToast("设置已保存")
    }

    fun triggerConfig() {
        config.value = config.value.copy()
        server.updateConfig(config.value)
        web.updateConfig(config.value)
    }

    fun refreshSessions() {
        val snapshot = server.sessions.values.sortedBy { it.since }
        onEdt {
            sessions.clear()
            sessions.addAll(snapshot)
            updateSummary()
        }
    }

    /** 状态条：在线连接 / 在线 IP / 当前速率 / 累计上传下载（对应原项目 summary） */
    private fun updateSummary() {
        val snap = server.sessions.values.toList()
        val onlineIps = snap.map { it.ip }.toSet().size
        val speed = snap.sumOf { it.speed }
        val c = config.value
        summaryText.value = "在线连接 ${snap.size}  |  在线 IP $onlineIps  |  " +
            "当前速率 ${humanBytes(speed)}/s  |  " +
            "累计上传 ${humanBytes(c.uploadTotal)}  |  累计下载 ${humanBytes(c.downloadTotal)}"
    }

    fun refreshAddresses() {
        val port = if (running.value) boundPort.value else config.value.server.port
        val webOn = config.value.server.webEnabled
        val host = config.value.server.host.trim()
        val rows = mutableListOf<AddrRow>()
        try {
            val seen = mutableSetOf<String>()
            for (iface in NetworkInterface.getNetworkInterfaces()) {
                for (addr in iface.inetAddresses) {
                    if (addr.isLoopbackAddress && addr.hostAddress != "127.0.0.1" && addr.hostAddress != "::1") continue
                    val rawHost = addr.hostAddress
                    val ip = rawHost.split("%")[0]
                    val family = if (addr is java.net.Inet4Address) "IPv4" else "IPv6"
                    val key = "${iface.displayName}|$rawHost"
                    if (!seen.add(key)) continue
                    // IPv6 链路本地地址必须带 %scope 才能连接；URL 里 % 需编码为 %25
                    val urlHost = if (family == "IPv6" && rawHost.contains("%")) rawHost.replace("%", "%25") else ip
                    val endpoint = if (family == "IPv6") "ftp://[$urlHost]:$port" else "ftp://$ip:$port"
                    val linkLocal = addr.isLinkLocalAddress
                    val dual = gateway.dualStack
                    val covered = (host == "0.0.0.0" && family == "IPv4") ||
                        (host == "::" && family == "IPv6") ||
                        (dual && (host == "0.0.0.0" || host == "::")) ||
                        host == ip
                    val webEndpoint = if (!webOn || !covered) "" else
                        if (family == "IPv6") "http://[$urlHost]:$port" else "http://$ip:$port"
                    val status = when {
                        !covered -> "未覆盖"
                        addr.isLoopbackAddress -> "本机访问"
                        linkLocal -> "链路本地"
                        else -> "可连接"
                    }
                    rows.add(AddrRow(iface.displayName ?: "-", family, ip, endpoint, webEndpoint, status))
                }
            }
        } catch (e: Exception) {
            addLog("读取网卡地址失败：${e.message}")
        }
        onEdt {
            addresses.clear()
            addresses.addAll(rows)
        }
    }

    fun copyToClipboard(text: String) {
        try {
            val cb = java.awt.Toolkit.getDefaultToolkit().systemClipboard
            cb.setContents(java.awt.datatransfer.StringSelection(text), null)
            showToast("已复制：$text")
        } catch (e: Exception) {
            showToast("复制失败：${e.message}")
        }
    }

    fun exportHistory() {
        try {
            val chooser = javax.swing.JFileChooser()
            chooser.dialogTitle = "导出传输记录"
            chooser.selectedFile = java.io.File("传输记录.json")
            val result = chooser.showSaveDialog(null)
            if (result == javax.swing.JFileChooser.APPROVE_OPTION) {
                val cfg = config.value
                val json = kotlinx.serialization.json.Json { prettyPrint = true }
                    .encodeToString(kotlinx.serialization.builtins.ListSerializer(
                        com.ftpmgr.TransferRecord.serializer()), cfg.history)
                chooser.selectedFile.writeText(json, Charsets.UTF_8)
                showToast("已导出 ${cfg.history.size} 条记录")
            }
        } catch (e: Exception) {
            showToast("导出失败：${e.message}")
        }
    }

    fun humanBytes(value: Long): String {
        var v = value.toDouble()
        for (u in listOf("B", "KiB", "MiB", "GiB", "TiB")) {
            if (v < 1024 || u == "TiB") return "%.1f %s".format(v, u)
            v /= 1024
        }
        return "$v B"
    }
}
