package com.ftpmgr

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 轻量 FTP 服务：控制连接 + 被动(PASV/EPSV)/主动(PORT/EPRT)数据连接，虚拟目录隔离，
 * 逐目录权限，多用户认证，上传/下载限速，会话与传输记录回调。纯 JVM 实现，无第三方依赖。
 */
class FtpServer(
    private val onLog: (String) -> Unit,
    private val onTransfer: (TransferRecord) -> Unit,
    private val onSessions: () -> Unit
) {
    @Volatile
    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private var acceptThread: Thread? = null
    private val clients = Collections.synchronizedSet(mutableSetOf<ClientHandler>())
    val sessions = ConcurrentHashMap<String, SessionInfo>()

    @Volatile
    private var cfg: AppConfig = ConfigStore.defaultConfig()

    @Volatile
    private var passivePortRange: IntRange = 60000..60100

    val isRunning: Boolean get() = running.get()
    val boundPort: Int get() = serverSocket?.localPort ?: 0

    /** 绑定到 IPv6 通配地址时 Windows 上默认是双栈（同时接受 IPv4 映射连接） */
    val dualStack: Boolean
        get() = ((serverSocket?.localSocketAddress as? InetSocketAddress)?.address) is Inet6Address

    /** 运行期间把 UI 上改过的新配置对象同步给服务端（用户、限速、被动端口段即时生效） */
    fun updateConfig(config: AppConfig) {
        cfg = config
        val s = config.server
        if (s.passiveStart in 1024..65535 && s.passiveEnd in 1024..65535 && s.passiveStart <= s.passiveEnd) {
            passivePortRange = s.passiveStart..s.passiveEnd
        }
    }

    fun start(config: AppConfig) {
        if (running.get()) return
        updateConfig(config)
        val host = config.server.host.trim()
        // 0.0.0.0 显式绑定 IPv4 通配地址：确保所有 IPv4 网卡（内网）都能连上；
        // 之前的 null 绑定在部分机器上会落到 IPv6 通配 ::，看起来像“没对内网开放”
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
        onLog("FTP 服务已启动，监听 ${config.server.host}:${ss.localPort}")
        acceptThread = Thread({
            while (running.get()) {
                try {
                    val socket = ss.accept()
                    socket.tcpNoDelay = true
                    handleAccepted(socket, socket.getInputStream())
                } catch (_: IOException) {
                    if (!running.get()) break
                    try { Thread.sleep(50) } catch (_: InterruptedException) { break }
                } catch (e: Exception) {
                    if (running.get()) onLog("接受连接出错：${e.message}")
                }
            }
        }, "ftp-accept").apply { isDaemon = true }
        acceptThread?.start()
    }

    /** 由单端口网关接管：只加载配置并标记运行，端口由 GatewayServer 统一监听 */
    fun prepare(config: AppConfig) {
        updateConfig(config)
        running.set(true)
    }

    /** 网关完成协议识别后，把 FTP 连接交进来（input 为已缓冲的输入流） */
    fun handleAccepted(socket: Socket, input: java.io.InputStream) {
        if (!running.get()) { try { socket.close() } catch (_: Exception) {}; return }
        val ip = try { socket.inetAddress?.hostAddress ?: "" } catch (_: Exception) { "" }
        val (total, perIp) = synchronized(clients) {
            clients.size to clients.count { it.remoteIp == ip }
        }
        val maxTotal = cfg.server.maxConnections
        val maxIp = cfg.server.maxPerIp
        if ((maxTotal > 0 && total >= maxTotal) || (maxIp > 0 && perIp >= maxIp)) {
            try {
                socket.getOutputStream().write("421 连接数已达上限，请稍后再试\r\n".toByteArray(Charsets.UTF_8))
                socket.getOutputStream().flush()
            } catch (_: Exception) {}
            try { socket.close() } catch (_: Exception) {}
            onLog("拒绝连接 $ip：连接数已达上限")
            return
        }
        val handler = ClientHandler(socket, input)
        synchronized(clients) { clients.add(handler) }
        Thread({ handler.run() }, "ftp-client-${socket.port}").apply { isDaemon = true }.start()
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        val snapshot = synchronized(clients) { clients.toList() }
        snapshot.forEach { it.close() }
        synchronized(clients) { clients.clear() }
        try { acceptThread?.join(1000) } catch (_: Exception) {}
        acceptThread = null
        sessions.clear()
        onSessions()
        onLog("FTP 服务已停止")
    }

    fun kick(id: String) {
        synchronized(clients) { clients.toList() }.firstOrNull { it.id == id }?.close()
    }

    /** 已启用的用户表 */
    private fun enabledUsers(): Map<String, User> =
        cfg.users.filter { it.enabled }.associateBy { it.name }

    /** 用户实际可用的挂载：自己的挂载 + Everyone 公共挂载（同别名时用户自己的优先） */
    private fun mountsFor(u: User?): List<Mount> {
        if (u == null) return emptyList()
        val own = u.mounts
        val ev = cfg.everyone
        if (!ev.enabled || ev.mounts.isEmpty()) return own
        return own + ev.mounts.filter { m -> own.none { it.alias.equals(m.alias, ignoreCase = true) } }
    }

    private inner class ClientHandler(val socket: Socket, rawInput: java.io.InputStream) {
        val id: String = UUID.randomUUID().toString()
        val remoteIp: String = try { socket.inetAddress?.hostAddress ?: "" } catch (_: Exception) { "" }
        private val input = rawInput.bufferedReader(Charsets.UTF_8)
        private val output = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
        private var user: User? = null
        private var loggedIn = false
        private var cwd = "/"          // 虚拟路径，以 / 开头
        private var pasv: ServerSocket? = null
        private var activeAddr: InetSocketAddress? = null
        private var type = "I"         // A=ASCII, I=Binary
        private var renameFrom: File? = null
        private var renameMount: String? = null
        private var restOffset = 0L
        private var closed = false
        private val port: Int get() = socket.port
        private val since = ConfigStore.now()

        fun run() {
            val info = SessionInfo(id, "-", remoteIp, port, since)
            sessions[id] = info
            onLog("客户端连接：$remoteIp:$port")
            onSessions()
            try {
                reply(220, "FTP 管理器就绪")
                while (!closed && running.get()) {
                    val line = input.readLine() ?: break
                    val space = line.indexOf(' ')
                    val cmd = (if (space < 0) line else line.substring(0, space)).trim().uppercase(Locale.ROOT)
                    val arg = if (space < 0) "" else line.substring(space + 1).trim()
                    if (cmd.isEmpty()) continue
                    try {
                        handle(cmd, arg, info)
                    } catch (e: Exception) {
                        reply(451, "命令执行出错：${e.message}")
                        onLog("命令 $cmd 出错：${e.message}")
                    }
                }
            } catch (_: Exception) {
            } finally {
                close()
            }
        }

        @Synchronized
        fun close() {
            if (closed) return
            closed = true
            closePassive()
            activeAddr = null
            try { socket.close() } catch (_: Exception) {}
            clients.remove(this)
            val had = sessions.remove(id)
            if (had != null) {
                onLog("连接断开：$remoteIp:$port")
                onSessions()
            }
        }

        private fun reply(code: Int, msg: String) {
            try {
                output.write("$code $msg\r\n")
                output.flush()
            } catch (_: Exception) {}
        }

        /** 多行响应：<code>-首行 / 若干行 / <code> 末行 —— FEAT/MLST 必须严格用这种格式 */
        private fun replyMulti(code: Int, head: String, lines: List<String>, tail: String) {
            try {
                val sb = StringBuilder()
                sb.append(code).append('-').append(head).append("\r\n")
                for (l in lines) sb.append(l).append("\r\n")
                sb.append(code).append(' ').append(tail).append("\r\n")
                output.write(sb.toString())
                output.flush()
            } catch (_: Exception) {}
        }

        private fun requireAuth(): Boolean {
            if (user == null || !loggedIn) { reply(530, "请先登录"); return false }
            return true
        }

        private fun has(perm: Char, virtual: String = cwd): Boolean {
            val u = user ?: return false
            val mount = resolveMount(virtual) ?: return false
            return perm in mount.permissions
        }

        private fun userSlotFree(u: User): Boolean {
            if (u.maxSessions <= 0) return true
            val count = sessions.values.count { it.id != id && it.user == u.name }
            return count < u.maxSessions
        }

        private fun handle(cmd: String, arg: String, info: SessionInfo) {
            when (cmd) {
                "USER" -> {
                    val name = arg.trim()
                    // 重新登录：清空上一个身份的状态，避免沿用旧登录态
                    loggedIn = false
                    user = null
                    cwd = "/"
                    renameFrom = null
                    renameMount = null
                    restOffset = 0
                    closePassive()
                    activeAddr = null
                    info.user = "-"
                    val u = enabledUsers()[name]
                    when {
                        u == null -> reply(530, "用户不存在或已禁用")
                        u.name.equals("anonymous", true) || u.passwordHash.isEmpty() -> {
                            if (!userSlotFree(u)) { reply(530, "该用户连接数已达上限"); return }
                            user = u
                            loggedIn = true
                            info.user = u.name
                            reply(230, "登录成功")
                            onLog("用户 ${u.name} 已登录（$remoteIp）")
                            onSessions()
                        }
                        else -> {
                            user = u
                            reply(331, "请输入密码")
                        }
                    }
                }
                "PASS" -> {
                    val u = user
                    if (u == null) { reply(503, "请先发送 USER"); return }
                    if (u.name.equals("anonymous", true) || u.passwordHash.isEmpty()) {
                        if (!loggedIn) {
                            if (!userSlotFree(u)) { reply(530, "该用户连接数已达上限"); return }
                            loggedIn = true
                            info.user = u.name
                            onLog("用户 ${u.name} 已登录（$remoteIp）")
                            onSessions()
                        }
                        reply(230, "登录成功")
                        return
                    }
                    if (Passwords.matches(arg, u.passwordHash)) {
                        if (!userSlotFree(u)) { reply(530, "该用户连接数已达上限"); user = null; return }
                        loggedIn = true
                        info.user = u.name
                        reply(230, "登录成功")
                        onLog("用户 ${u.name} 已登录（$remoteIp）")
                        onSessions()
                    } else {
                        reply(530, "密码错误")
                        user = null
                    }
                }
                "SYST" -> reply(215, "UNIX Type: L8")
                "FEAT" -> replyMulti(211, "扩展功能:", listOf(
                    " UTF8",
                    " MLST type*;size*;modify*;perm*;",
                    " MLSD",
                    " SIZE",
                    " MDTM",
                    " REST STREAM",
                    " TVFS",
                    " EPSV",
                    " EPRT"
                ), "结束")
                "OPTS" -> reply(200, "OK")
                "CLNT" -> reply(200, "OK")
                "TYPE" -> { type = arg.trim().uppercase(Locale.ROOT); reply(200, "类型已设为 $type") }
                "MODE" -> reply(200, "使用流模式")
                "STRU" -> reply(200, "使用文件结构")
                "ALLO" -> reply(202, "无需分配空间")
                "NOOP" -> reply(200, "OK")
                "HELP" -> reply(214, "支持 USER PASS SYST FEAT OPTS TYPE PWD CWD CDUP PASV EPSV PORT EPRT LIST MLSD NLST MLST RETR STOR APPE REST ABOR DELE RMD MKD RNFR RNTO SIZE MDTM QUIT")
                "PWD", "XPWD" -> {
                    if (!requireAuth()) return
                    reply(257, "\"${virtualToDisplay(cwd)}\" 是当前目录")
                }
                "CWD", "XCWD" -> {
                    if (!requireAuth()) return
                    val target = resolveVirtual(arg)
                    if (target == null) { reply(550, "目录不存在"); return }
                    if (target == "/") { cwd = "/"; reply(250, "OK"); return }
                    val real = realForVirtual(target)
                    if (real.isEmpty() || !File(real).isDirectory) { reply(550, "目录不存在"); return }
                    if (!has('e', target)) { reply(550, "无进入权限"); return }
                    cwd = target
                    reply(250, "OK")
                }
                "CDUP", "XCUP" -> {
                    if (!requireAuth()) return
                    if (cwd != "/") cwd = cwd.substringBeforeLast('/', "/").ifEmpty { "/" }
                    reply(200, "OK")
                }
                "PASV" -> {
                    if (!requireAuth()) return
                    enterPassive(false, info)
                }
                "EPSV" -> {
                    if (!requireAuth()) return
                    if (arg.trim().equals("ALL", true)) { reply(200, "OK"); return }
                    enterPassive(true, info)
                }
                "PORT" -> {
                    if (!requireAuth()) return
                    setActive(parsePort(arg))
                }
                "EPRT" -> {
                    if (!requireAuth()) return
                    setActive(parseEprt(arg))
                }
                "LIST", "MLSD", "NLST" -> {
                    if (!requireAuth()) return
                    val raw = parseListArg(arg)
                    val target = if (raw.isBlank()) cwd else resolveVirtual(raw)
                    if (target == null) { reply(550, "目录不存在"); return }
                    // 虚拟根目录只列出该用户被分配的挂载别名，无敏感数据，允许列出
                    if (target != "/" && !has('l', target)) { reply(550, "无列出权限"); return }
                    listData(cmd, target, info)
                }
                "MLST" -> {
                    if (!requireAuth()) return
                    val raw = parseListArg(arg)
                    val target = if (raw.isBlank()) cwd else resolveVirtual(raw)
                    if (target == null) { reply(550, "路径无效"); return }
                    val lines = mutableListOf<String>()
                    if (target == "/") {
                        lines.add(" type=dir;modify=${utcStamp(System.currentTimeMillis())};perm=el; /")
                    } else {
                        val real = realForVirtual(target)
                        val f = if (real.isEmpty()) null else File(real)
                        if (f == null || !f.exists()) { reply(550, "路径不存在"); return }
                        lines.add(" " + mlsdFacts(target.substringAfterLast('/'), f.isDirectory, f.length(), f.lastModified(), resolveMount(target)))
                    }
                    replyMulti(250, "列出以下路径", lines, "结束")
                }
                "RETR" -> {
                    if (!requireAuth()) return
                    val target = resolveVirtual(arg) ?: run { reply(550, "路径无效"); return }
                    if (!has('r', target)) { reply(550, "无下载权限"); return }
                    val f = resolveFile(arg) ?: run { reply(550, "路径无效"); return }
                    if (!f.isFile) { reply(550, "文件不存在"); return }
                    val offset = restOffset
                    restOffset = 0
                    sendFile(f, target, info, offset)
                }
                "STOR", "APPE" -> {
                    if (!requireAuth()) return
                    val target = resolveVirtual(arg) ?: run { reply(550, "路径无效"); return }
                    val need = if (cmd == "APPE") 'a' else 'w'
                    if (!has(need, target)) { reply(550, "无上传权限"); return }
                    if (isMountRoot(target)) { reply(550, "不能写入挂载根目录"); return }
                    val f = resolveFile(arg) ?: run { reply(550, "路径无效"); return }
                    if (f.isDirectory) { reply(550, "目标是目录"); return }
                    val offset = if (cmd == "STOR") restOffset else 0L
                    restOffset = 0
                    receiveFile(f, target, append = cmd == "APPE", offset = offset, info = info)
                }
                "REST" -> {
                    if (!requireAuth()) return
                    val v = arg.trim().toLongOrNull()
                    if (v == null || v < 0) { reply(501, "偏移量无效"); return }
                    restOffset = v
                    reply(350, "从 $v 字节处继续传输")
                }
                "ABOR" -> {
                    restOffset = 0
                    reply(226, "中止成功")
                }
                "DELE" -> {
                    if (!requireAuth()) return
                    val target = resolveVirtual(arg) ?: run { reply(550, "路径无效"); return }
                    if (!has('d', target)) { reply(550, "无删除权限"); return }
                    if (isMountRoot(target)) { reply(550, "不能删除挂载根目录"); return }
                    val f = resolveFile(arg) ?: run { reply(550, "路径无效"); return }
                    if (f.isFile && f.delete()) reply(250, "已删除") else reply(550, "删除失败")
                }
                "RMD", "XRMD" -> {
                    if (!requireAuth()) return
                    val target = resolveVirtual(arg) ?: run { reply(550, "路径无效"); return }
                    if (!has('d', target)) { reply(550, "无删除权限"); return }
                    if (isMountRoot(target)) { reply(550, "不能删除挂载根目录"); return }
                    val f = resolveFile(arg) ?: run { reply(550, "路径无效"); return }
                    if (f.isDirectory && f.delete()) reply(250, "已删除目录") else reply(550, "删除失败")
                }
                "MKD", "XMKD" -> {
                    if (!requireAuth()) return
                    val target = resolveVirtual(arg) ?: run { reply(550, "路径无效"); return }
                    if (target == "/" || isMountRoot(target)) { reply(550, "无效的目录名"); return }
                    if (!has('m', target)) { reply(550, "无建目录权限"); return }
                    val f = resolveFile(arg) ?: run { reply(550, "路径无效"); return }
                    if (f.exists()) { reply(550, "目录已存在"); return }
                    if (f.mkdirs()) reply(257, "\"${virtualToDisplay(target)}\" 已创建") else reply(550, "创建失败")
                }
                "RNFR" -> {
                    if (!requireAuth()) return
                    val target = resolveVirtual(arg) ?: run { reply(550, "路径无效"); return }
                    if (isMountRoot(target)) { reply(550, "不能重命名挂载根目录"); return }
                    if (!has('f', target)) { reply(550, "无重命名权限"); return }
                    val f = resolveFile(arg) ?: run { reply(550, "路径无效"); return }
                    if (!f.exists()) { reply(550, "文件不存在"); return }
                    renameFrom = f
                    renameMount = mountAliasOf(target)
                    reply(350, "等待 RNTO")
                }
                "RNTO" -> {
                    if (!requireAuth()) return
                    val from = renameFrom ?: run { reply(503, "请先发送 RNFR"); return }
                    renameFrom = null
                    val target = resolveVirtual(arg) ?: run { reply(550, "路径无效"); return }
                    if (isMountRoot(target)) { reply(550, "目标无效"); return }
                    if (!has('f', target)) { reply(550, "无重命名权限"); return }
                    if (mountAliasOf(target) != renameMount) { reply(550, "不能跨挂载移动文件"); return }
                    val to = resolveFile(arg) ?: run { reply(550, "路径无效"); return }
                    if (to.exists()) { reply(550, "目标已存在"); return }
                    if (from.renameTo(to)) reply(250, "重命名成功") else reply(550, "重命名失败")
                }
                "SIZE" -> {
                    if (!requireAuth()) return
                    val target = resolveVirtual(arg) ?: run { reply(550, "路径无效"); return }
                    if (!has('r', target)) { reply(550, "无权限"); return }
                    val f = resolveFile(arg)
                    if (f != null && f.isFile) reply(213, f.length().toString()) else reply(550, "文件不存在")
                }
                "MDTM" -> {
                    if (!requireAuth()) return
                    val f = resolveFile(arg)
                    if (f != null && f.exists()) reply(213, utcStamp(f.lastModified())) else reply(550, "文件不存在")
                }
                "QUIT" -> {
                    reply(221, "再见")
                    close()
                }
                else -> reply(502, "不支持的命令 $cmd")
            }
        }

        /** 解析 LIST 的选项参数（如 LIST -a / LIST -la /dir） */
        private fun parseListArg(arg: String): String {
            val tokens = arg.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            return tokens.dropWhile { it.startsWith("-") }.joinToString(" ")
        }

        /** 把客户端路径解析为虚拟路径（绝对或相对 cwd） */
        private fun resolveVirtual(path: String): String? {
            if (path.isBlank() || path == ".") return cwd
            val combined = if (path.startsWith("/")) path else "$cwd/$path"
            val parts = combined.split('/').filter { it.isNotBlank() }.toMutableList()
            val out = mutableListOf<String>()
            for (p in parts) {
                when (p) {
                    ".." -> if (out.isNotEmpty()) out.removeAt(out.lastIndex)
                    "." -> {}
                    else -> out.add(p)
                }
            }
            return "/" + out.joinToString("/")
        }

        private fun isMountRoot(virtual: String): Boolean =
            virtual.split('/').filter { it.isNotBlank() }.size <= 1

        private fun mountAliasOf(virtual: String): String? =
            virtual.split('/').firstOrNull { it.isNotBlank() }?.lowercase(Locale.ROOT)

        /** 虚拟路径转成真实文件（含挂载隔离校验） */
        private fun realForVirtual(virtual: String): String {
            val parts = virtual.split('/').filter { it.isNotBlank() }
            if (parts.isEmpty()) return ""
            val mount = mountsFor(user).firstOrNull { it.alias.equals(parts[0], ignoreCase = true) }
                ?: return ""
            val sub = parts.drop(1).joinToString(File.separator)
            val base = File(mount.path).canonicalFile
            val target = if (sub.isEmpty()) base else File(base, sub)
            val canonical = try { target.canonicalFile } catch (_: Exception) { target }
            // 目录隔离：真实路径必须在挂载根之内
            if (canonical.absolutePath != base.absolutePath &&
                !canonical.absolutePath.startsWith(base.absolutePath + File.separator)) return ""
            return canonical.absolutePath
        }

        private fun resolveMount(virtual: String): Mount? {
            val parts = virtual.split('/').filter { it.isNotBlank() }
            if (parts.isEmpty()) return null
            return mountsFor(user).firstOrNull { it.alias.equals(parts[0], ignoreCase = true) }
        }

        private fun resolveFile(path: String): File? {
            val v = resolveVirtual(path) ?: return null
            val real = realForVirtual(v)
            return if (real.isEmpty()) null else File(real)
        }

        private fun virtualToDisplay(virtual: String): String = virtual

        private fun closePassive() {
            try { pasv?.close() } catch (_: Exception) {}
            pasv = null
        }

        private fun parsePort(arg: String): InetSocketAddress? {
            val nums = arg.trim().split(',').map { it.trim().toIntOrNull() ?: return null }
            if (nums.size != 6 || nums.any { it !in 0..255 }) return null
            val host = "${nums[0]}.${nums[1]}.${nums[2]}.${nums[3]}"
            val p = nums[4] * 256 + nums[5]
            if (p !in 1..65535) return null
            return InetSocketAddress(host, p)
        }

        private fun parseEprt(arg: String): InetSocketAddress? {
            val s = arg.trim()
            if (s.length < 7) return null
            val d = s[0]
            val parts = s.split(d)
            if (parts.size < 5) return null
            val proto = parts[1]
            if (proto != "1" && proto != "2") return null
            val p = parts[3].toIntOrNull() ?: return null
            if (p !in 1..65535) return null
            return InetSocketAddress(parts[2], p)
        }

        private fun setActive(target: InetSocketAddress?) {
            if (target == null) { reply(501, "地址参数无效"); return }
            val host = target.address?.hostAddress
            if (host == null || host != remoteIp) {
                reply(500, "只允许回连控制连接对端地址")
                return
            }
            closePassive()
            activeAddr = target
            reply(200, "已进入主动模式")
        }

        private fun enterPassive(extended: Boolean, info: SessionInfo) {
            try {
                closePassive()
                activeAddr = null
                var chosen: ServerSocket? = null
                for (p in passivePortRange) {
                    try {
                        val s = ServerSocket()
                        s.reuseAddress = true
                        s.bind(InetSocketAddress(null as InetAddress?, p))
                        chosen = s
                        break
                    } catch (_: Exception) {
                        try { chosen?.close() } catch (_: Exception) {}
                        chosen = null
                    }
                }
                if (chosen == null) chosen = ServerSocket(0)
                pasv = chosen
                val p = chosen.localPort
                info.state = "PASSIVE"
                onSessions()
                if (extended) {
                    reply(229, "进入扩展被动模式 (|||$p|)")
                } else {
                    val addr = advertisedIpv4()
                    reply(227, "进入被动模式 (${addr.joinToString(",")},${p shr 8},${p and 0xff})")
                }
            } catch (e: Exception) {
                closePassive()
                reply(550, "进入被动模式失败：${e.message}")
            }
        }

        /** PASV 只能表达 IPv4；IPv6 控制连接请客户端使用 EPSV */
        private fun advertisedIpv4(): ByteArray {
            val publicIp = cfg.server.publicIp.trim()
            if (publicIp.isNotEmpty()) {
                try {
                    val a = InetAddress.getByName(publicIp)
                    if (a is Inet4Address) return a.address
                } catch (_: Exception) {}
            }
            val local = socket.localAddress
            if (local is Inet4Address) return local.address
            return byteArrayOf(127, 0, 0, 1)
        }

        private fun openData(): Socket? {
            val active = activeAddr
            if (active != null) {
                activeAddr = null
                return try {
                    val s = Socket()
                    s.connect(active, 10000)
                    s
                } catch (e: Exception) {
                    reply(425, "无法建立数据连接：${e.message}")
                    null
                }
            }
            val ps = pasv
            if (ps == null) { reply(425, "请先使用 PASV 或 EPSV"); return null }
            return try {
                ps.soTimeout = 30000
                val s = ps.accept()
                closePassive()
                s
            } catch (e: Exception) {
                closePassive()
                reply(425, "无法建立数据连接：${e.message}")
                null
            }
        }

        private fun utcStamp(time: Long): String {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return fmt.format(Date(time))
        }

        private fun mlsdFacts(name: String, isDir: Boolean, size: Long, modified: Long, mount: Mount?): String {
            val p = mount?.permissions ?: ""
            val perm = buildString {
                if (isDir) {
                    if ('e' in p) append('e')
                    if ('l' in p) append('l')
                    if ('m' in p) append('c')
                    if ('d' in p) append('d')
                    if ('f' in p) append('f')
                } else {
                    if ('r' in p) append('r')
                    if ('w' in p) append('w')
                    if ('a' in p) append('a')
                    if ('d' in p) append('d')
                    if ('f' in p) append('f')
                }
            }
            val t = if (isDir) "dir" else "file"
            return "type=$t;size=$size;modify=${utcStamp(modified)};perm=$perm; $name"
        }

        private fun listData(cmd: String, virtual: String, info: SessionInfo) {
            val base: File? = if (virtual == "/") null else {
                val real = realForVirtual(virtual)
                if (real.isEmpty()) null else File(real)
            }
            if (virtual != "/" && (base == null || !base.exists())) { reply(550, "目录不存在"); return }
            reply(150, "开始传输目录列表")
            val socket = openData() ?: return
            info.state = "列目录"; info.file = ""
            onSessions()
            try {
                val out = BufferedOutputStream(socket.getOutputStream())
                val listFmt = SimpleDateFormat("MMM dd HH:mm", Locale.US)
                fun emit(name: String, isDir: Boolean, size: Long, modified: Long, mount: Mount?) {
                    when (cmd) {
                        "NLST" -> out.write((name + "\r\n").toByteArray(Charsets.UTF_8))
                        "MLSD" -> out.write((mlsdFacts(name, isDir, size, modified, mount) + "\r\n").toByteArray(Charsets.UTF_8))
                        else -> {
                            val perm = if (isDir) "drwxr-xr-x" else "-rw-r--r--"
                            val sz = if (isDir) 0 else size
                            out.write(("$perm 1 owner group ${sz.toString().padStart(10)} ${listFmt.format(Date(modified))} $name\r\n").toByteArray(Charsets.UTF_8))
                        }
                    }
                }
                // 虚拟根目录：列出挂载别名
                if (virtual == "/" || base == null) {
                    val mounts = mountsFor(user)
                    for (m in mounts) emit(m.alias, true, 0, System.currentTimeMillis(), m)
                } else if (base.isFile) {
                    val m = resolveMount(virtual)
                    emit(base.name, false, base.length(), base.lastModified(), m)
                } else {
                    val m = resolveMount(virtual)
                    val entries = (base.listFiles() ?: emptyArray()).sortedBy { it.name.lowercase(Locale.ROOT) }
                    for (f in entries) emit(f.name, f.isDirectory, f.length(), f.lastModified(), m)
                }
                out.flush()
                reply(226, "列表传输完成")
                info.state = "在线"
            } catch (e: Exception) {
                reply(426, "列表传输失败：${e.message}")
            } finally {
                try { socket.close() } catch (_: Exception) {}
                onSessions()
            }
        }

        private fun sendFile(file: File, virtual: String, info: SessionInfo, offset: Long) {
            reply(150, "开始传输 ${file.name}")
            val socket = openData() ?: return
            val start = System.currentTimeMillis()
            var bytes = 0L
            info.state = "下载"; info.file = file.name; info.down = 0; info.up = 0; info.speed = 0
            onSessions()
            try {
                val out = BufferedOutputStream(socket.getOutputStream())
                FileInputStream(file).use { fis ->
                    var skip = offset.coerceAtLeast(0)
                    while (skip > 0) {
                        val n = fis.skip(skip)
                        if (n <= 0) break
                        skip -= n
                    }
                    val buf = ByteArray(64 * 1024)
                    val limit = user?.downloadKib?.times(1024) ?: 0
                    var last = System.currentTimeMillis()
                    var window = 0L
                    while (true) {
                        val n = fis.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        bytes += n
                        window += n
                        info.down = bytes
                        // 限速
                        if (limit > 0) {
                            val now = System.currentTimeMillis()
                            val elapsed = now - last
                            if (elapsed >= 1000) {
                                val rate = window * 1000f / elapsed
                                if (rate > limit) {
                                    val needMs = (window * 1000f / limit - elapsed).toLong()
                                    if (needMs > 0) Thread.sleep(needMs)
                                }
                                last = System.currentTimeMillis(); window = 0
                            }
                        }
                    }
                }
                out.flush()
                val secs = ((System.currentTimeMillis() - start) / 1000f).coerceAtLeast(0.001f)
                info.speed = (bytes / secs).toLong()
                reply(226, "传输完成")
                cfg.downloadTotal += bytes
                onTransfer(TransferRecord(ConfigStore.now(), user?.name ?: "-", remoteIp, "download",
                    virtual, bytes, "完成"))
                onLog("下载完成：$virtual，$bytes 字节，用户 ${user?.name ?: "-"}")
            } catch (e: Exception) {
                reply(426, "传输失败：${e.message}")
                cfg.downloadTotal += bytes
                onTransfer(TransferRecord(ConfigStore.now(), user?.name ?: "-", remoteIp, "download",
                    virtual, bytes, "中断"))
                onLog("下载中断：$virtual：${e.message}")
            } finally {
                try { socket.close() } catch (_: Exception) {}
                info.file = ""; info.state = "在线"; info.speed = 0
                onSessions()
            }
        }

        private fun receiveFile(file: File, virtual: String, append: Boolean, offset: Long, info: SessionInfo) {
            reply(150, "接收 ${file.name}")
            val socket = openData() ?: return
            val start = System.currentTimeMillis()
            var bytes = 0L
            info.state = "上传"; info.file = file.name; info.up = 0; info.down = 0; info.speed = 0
            onSessions()
            try {
                file.parentFile?.mkdirs()
                val input = BufferedInputStream(socket.getInputStream())
                val buf = ByteArray(64 * 1024)
                val limit = user?.uploadKib?.times(1024) ?: 0
                var last = System.currentTimeMillis()
                var window = 0L
                fun account(n: Int) {
                    bytes += n
                    window += n
                    info.up = bytes
                    if (limit > 0) {
                        val now = System.currentTimeMillis()
                        val elapsed = now - last
                        if (elapsed >= 1000) {
                            val rate = window * 1000f / elapsed
                            if (rate > limit) {
                                val needMs = (window * 1000f / limit - elapsed).toLong()
                                if (needMs > 0) Thread.sleep(needMs)
                            }
                            last = System.currentTimeMillis(); window = 0
                        }
                    }
                }
                when {
                    append -> FileOutputStream(file, true).use { out ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            account(n)
                        }
                    }
                    offset > 0 -> RandomAccessFile(file, "rw").use { raf ->
                        raf.seek(offset)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            raf.write(buf, 0, n)
                            account(n)
                        }
                        raf.setLength(raf.filePointer)
                    }
                    else -> FileOutputStream(file, false).use { out ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            account(n)
                        }
                    }
                }
                val secs = ((System.currentTimeMillis() - start) / 1000f).coerceAtLeast(0.001f)
                info.speed = (bytes / secs).toLong()
                reply(226, "接收完成")
                cfg.uploadTotal += bytes
                onTransfer(TransferRecord(ConfigStore.now(), user?.name ?: "-", remoteIp, "upload",
                    virtual, bytes, "完成"))
                onLog("上传完成：$virtual，$bytes 字节，用户 ${user?.name ?: "-"}")
            } catch (e: Exception) {
                reply(426, "接收失败：${e.message}")
                cfg.uploadTotal += bytes
                onTransfer(TransferRecord(ConfigStore.now(), user?.name ?: "-", remoteIp, "upload",
                    virtual, bytes, "中断"))
                onLog("上传中断：$virtual：${e.message}")
            } finally {
                try { socket.close() } catch (_: Exception) {}
                info.file = ""; info.state = "在线"; info.speed = 0
                onSessions()
            }
        }
    }
}
