package com.ftpmgr

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 内嵌 HTTP Web 文件中心：浏览器里用与 FTP 相同的账号、目录挂载和权限浏览/下载/上传/改名/删除文件。
 * 纯 JVM 实现（ServerSocket 手写精简 HTTP/1.1），不依赖额外模块；与 FTP 服务共用同一份 AppConfig。
 */
class WebServer(
    private val onLog: (String) -> Unit,
    private val onTransfer: (TransferRecord) -> Unit
) {
    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private var acceptThread: Thread? = null

    @Volatile
    private var cfg: AppConfig = ConfigStore.defaultConfig()

    private val sessions = ConcurrentHashMap<String, WebSession>()

    private class WebSession(val user: String, val since: Long) {
        @Volatile var lastSeen: Long = since
    }

    private class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: InputStream,
        val contentLength: Long,
        val remoteIp: String
    )

    val isRunning: Boolean get() = running.get()
    val boundPort: Int get() = serverSocket?.localPort ?: 0
    val dualStack: Boolean
        get() = ((serverSocket?.localSocketAddress as? InetSocketAddress)?.address) is Inet6Address

    fun updateConfig(config: AppConfig) { cfg = config }

    fun start(config: AppConfig) {
        if (running.get()) return
        updateConfig(config)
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
        onLog("HTTP Web 界面已启动：监听 ${ss.localPort} 端口")
        acceptThread = Thread({
            while (running.get()) {
                try {
                    val s = ss.accept()
                    s.tcpNoDelay = true
                    handleAccepted(s, BufferedInputStream(s.getInputStream()))
                } catch (_: IOException) {
                    if (!running.get()) break
                    try { Thread.sleep(50) } catch (_: InterruptedException) { break }
                } catch (e: Exception) {
                    if (running.get()) onLog("Web 接受连接出错：${e.message}")
                }
            }
        }, "web-accept").apply { isDaemon = true }
        acceptThread?.start()
    }

    /** 由单端口网关接管：只加载配置并标记运行，端口由 GatewayServer 统一监听 */
    fun prepare(config: AppConfig) {
        updateConfig(config)
        running.set(true)
    }

    /** 网关完成协议识别后，把 HTTP 连接交进来（input 已包含识别时预读的字节） */
    fun handleAccepted(socket: Socket, input: InputStream) {
        if (!running.get()) { try { socket.close() } catch (_: Exception) {}; return }
        Thread({ handleConnection(socket, input) }, "web-client-${socket.port}").apply { isDaemon = true }.start()
    }

    fun stop() {
        val was = running.getAndSet(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        sessions.clear()
        try { acceptThread?.join(800) } catch (_: Exception) {}
        acceptThread = null
        if (was) onLog("HTTP Web 界面已停止")
    }

    // ---------------------------------------------------------------- HTTP 基础

    private fun handleConnection(socket: Socket, rawInput: InputStream) {
        try {
            socket.soTimeout = 30000
            val remoteIp = try { socket.inetAddress?.hostAddress ?: "" } catch (_: Exception) { "" }
            val out = BufferedOutputStream(socket.getOutputStream())
            val req = readRequest(rawInput, remoteIp) ?: return
            route(req, out)
            out.flush()
        } catch (_: Exception) {
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun readRequest(input: InputStream, remoteIp: String): Request? {
        val header = ByteArrayOutputStream()
        var b0 = -1; var b1 = -1; var b2 = -1; var b3 = -1
        while (true) {
            val b = input.read()
            if (b < 0) return null
            header.write(b)
            b0 = b1; b1 = b2; b2 = b3; b3 = b
            if (b0 == 13 && b1 == 10 && b2 == 13 && b3 == 10) break
            if (header.size() > 64 * 1024) return null
        }
        val text = header.toString("ISO-8859-1")
        val lines = text.split("\r\n")
        val requestLine = lines.firstOrNull() ?: return null
        val parts = requestLine.split(" ")
        if (parts.size < 2) return null
        val method = parts[0].uppercase(Locale.ROOT)
        val target = parts[1]
        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val l = lines[i]
            if (l.isEmpty()) continue
            val idx = l.indexOf(':')
            if (idx > 0) headers[l.substring(0, idx).trim().lowercase(Locale.ROOT)] = l.substring(idx + 1).trim()
        }
        val qIdx = target.indexOf('?')
        val rawPath = if (qIdx < 0) target else target.substring(0, qIdx)
        val queryStr = if (qIdx < 0) "" else target.substring(qIdx + 1)
        val path = decode(rawPath)
        val query = HashMap<String, String>()
        for (pair in queryStr.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = if (eq < 0) pair else pair.substring(0, eq)
            val v = if (eq < 0) "" else pair.substring(eq + 1)
            query[decode(k)] = decode(v)
        }
        val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
        return Request(method, path, query, headers, input, contentLength, remoteIp)
    }

    /** 与 URLDecoder 不同：不把 '+' 当空格（文件名里可能有加号） */
    private fun decode(s: String): String = try {
        URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    } catch (_: Exception) { s }

    private fun reason(code: Int): String = when (code) {
        200 -> "OK"
        204 -> "No Content"
        206 -> "Partial Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        416 -> "Range Not Satisfiable"
        500 -> "Internal Server Error"
        else -> "OK"
    }

    private fun respond(out: OutputStream, code: Int, contentType: String, body: ByteArray,
                        extraHeaders: List<Pair<String, String>> = emptyList()) {
        val head = StringBuilder()
        head.append("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n")
        head.append("Content-Type: ").append(contentType).append("\r\n")
        head.append("Content-Length: ").append(body.size).append("\r\n")
        head.append("Cache-Control: no-store\r\n")
        head.append("X-Content-Type-Options: nosniff\r\n")
        head.append("Connection: close\r\n")
        for ((k, v) in extraHeaders) head.append(k).append(": ").append(v).append("\r\n")
        head.append("\r\n")
        out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }

    private fun respondJson(out: OutputStream, code: Int, obj: kotlinx.serialization.json.JsonObject,
                            extraHeaders: List<Pair<String, String>> = emptyList()) {
        respond(out, code, "application/json; charset=utf-8", obj.toString().toByteArray(Charsets.UTF_8), extraHeaders)
    }

    private fun jsonError(out: OutputStream, code: Int, msg: String, login: Boolean = false) {
        respondJson(out, code, buildJsonObject {
            put("error", msg)
            if (login) put("login", true)
        })
    }

    private fun readBody(req: Request): ByteArray {
        if (req.contentLength < 0) return ByteArray(0)
        if (req.contentLength > 4L * 1024 * 1024) throw IllegalArgumentException("请求体过大")
        val buf = ByteArray(req.contentLength.toInt())
        var off = 0
        while (off < buf.size) {
            val n = req.body.read(buf, off, buf.size - off)
            if (n < 0) break
            off += n
        }
        return if (off == buf.size) buf else buf.copyOf(off)
    }

    // ---------------------------------------------------------------- 路由

    private val indexHtml: ByteArray by lazy {
        WebServer::class.java.getResourceAsStream("/web/index.html")?.use { it.readBytes() }
            ?: "<h1>Web UI 资源缺失</h1>".toByteArray(Charsets.UTF_8)
    }

    /** 首页服务端预渲染：把身份和根目录列表内联，避免刷新时先闪一下空壳页面 */
    private fun serveIndex(req: Request, out: OutputStream) {
        val u = currentUser(req)
        val meObj = buildJsonObject {
            put("user", u?.name ?: "")
            put("guest", u == null)
            put("anonymous", u != null && (u.name.equals("anonymous", true) || u.passwordHash.isEmpty()))
        }
        // 复用 list 的数据构造逻辑（游客只有 Everyone 挂载）
        val listObj = buildRootListJson(u)
        val inject = "<script>window.__BOOT__=" +
            buildJsonObject { put("me", meObj); put("list", listObj) }.toString() + ";</script>"
        val html = String(indexHtml, Charsets.UTF_8)
        val patched = if (html.contains("</head>")) html.replace("</head>", "$inject</head>") else inject + html
        respond(out, 200, "text/html; charset=utf-8", patched.toByteArray(Charsets.UTF_8))
    }

    /** 构造根目录列表 JSON（与 apiList 的 "/" 分支一致） */
    private fun buildRootListJson(u: User?): kotlinx.serialization.json.JsonObject {
        val mounts = mountsFor(u)
        return buildJsonObject {
            put("path", "/")
            put("perms", "el")
            put("entries", buildJsonArray {
                for (m in mounts) add(buildJsonObject {
                    put("name", m.alias)
                    put("dir", true)
                    put("size", 0L)
                    put("mtime", System.currentTimeMillis())
                })
            })
        }
    }

    private fun route(req: Request, out: OutputStream) {
        try {
            when {
                req.path == "/" && req.method == "GET" ->
                    serveIndex(req, out)
                req.path == "/favicon.ico" -> respond(out, 204, "image/x-icon", ByteArray(0))
                req.path == "/api/login" && req.method == "POST" -> apiLogin(req, out)
                req.path == "/api/logout" && req.method == "POST" -> apiLogout(req, out)
                req.path == "/api/me" && req.method == "GET" -> apiMe(req, out)
                req.path == "/api/list" && req.method == "GET" -> apiList(req, out)
                req.path == "/api/download" && req.method == "GET" -> apiDownload(req, out)
                req.path == "/api/preview" && req.method == "GET" -> apiPreview(req, out)
                req.path == "/api/upload" && req.method == "POST" -> apiUpload(req, out)
                req.path == "/api/mkdir" && req.method == "POST" -> apiMkdir(req, out)
                req.path == "/api/delete" && req.method == "POST" -> apiDelete(req, out)
                req.path == "/api/rename" && req.method == "POST" -> apiRename(req, out)
                req.path.startsWith("/api/") -> jsonError(out, 404, "接口不存在")
                else -> jsonError(out, 404, "未找到")
            }
        } catch (e: Exception) {
            try { jsonError(out, 500, "服务器错误：${e.message}") } catch (_: Exception) {}
        }
    }

    // ---------------------------------------------------------------- 会话

    private fun tokenOf(req: Request): String? {
        val cookie = req.headers["cookie"] ?: return null
        return cookie.split(';').map { it.trim() }.firstOrNull { it.startsWith("ftpweb=") }?.substringAfter('=')
    }

    private fun currentSession(req: Request): WebSession? {
        val token = tokenOf(req) ?: return null
        val s = sessions[token] ?: return null
        val now = System.currentTimeMillis()
        if (now - s.lastSeen > SESSION_TTL_MS) {
            sessions.remove(token)
            return null
        }
        s.lastSeen = now
        return s
    }

    /** 已登录用户；未登录返回 null —— 游客默认使用 Everyone 公共权限 */
    private fun currentUser(req: Request): User? {
        val s = currentSession(req) ?: return null
        return cfg.users.firstOrNull { it.name == s.user && it.enabled }
    }

    private fun apiLogin(req: Request, out: OutputStream) {
        val body = readBody(req).toString(Charsets.UTF_8)
        val obj = try { Json.parseToJsonElement(body).jsonObject } catch (_: Exception) {
            jsonError(out, 400, "请求格式错误"); return
        }
        val name = obj["user"]?.jsonPrimitive?.contentOrNull?.trim() ?: ""
        val pass = obj["password"]?.jsonPrimitive?.contentOrNull ?: ""
        val u = cfg.users.firstOrNull { it.name == name && it.enabled }
        if (u == null) { jsonError(out, 401, "用户不存在或已禁用"); return }
        val ok = u.name.equals("anonymous", true) || u.passwordHash.isEmpty() || Passwords.matches(pass, u.passwordHash)
        if (!ok) { jsonError(out, 401, "密码错误"); return }
        val now = System.currentTimeMillis()
        sessions.entries.removeIf { now - it.value.lastSeen > SESSION_TTL_MS }
        val token = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "")
        sessions[token] = WebSession(u.name, now)
        onLog("Web 登录：${u.name}（${req.remoteIp}）")
        respondJson(out, 200, buildJsonObject { put("ok", true); put("user", u.name) },
            listOf("Set-Cookie" to "ftpweb=$token; Path=/; HttpOnly; SameSite=Lax"))
    }

    private fun apiLogout(req: Request, out: OutputStream) {
        tokenOf(req)?.let { sessions.remove(it) }
        respondJson(out, 200, buildJsonObject { put("ok", true) },
            listOf("Set-Cookie" to "ftpweb=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax"))
    }

    private fun apiMe(req: Request, out: OutputStream) {
        val u = currentUser(req)
        val mounts = mountsFor(u)
        respondJson(out, 200, buildJsonObject {
            put("user", u?.name ?: "")
            put("guest", u == null)
            put("anonymous", u != null && (u.name.equals("anonymous", true) || u.passwordHash.isEmpty()))
            put("mounts", buildJsonArray {
                for (m in mounts) add(buildJsonObject {
                    put("alias", m.alias)
                    put("permissions", m.permissions)
                    put("label", Perms.text(m.permissions))
                })
            })
        })
    }

    // ---------------------------------------------------------------- 文件 API

    private fun apiList(req: Request, out: OutputStream) {
        val u = currentUser(req)
        val path = normalize(req.query["path"] ?: "/")
        if (path == "/") {
            val mounts = mountsFor(u)
            respondJson(out, 200, buildJsonObject {
                put("path", "/")
                put("perms", "el")
                put("entries", buildJsonArray {
                    for (m in mounts) add(buildJsonObject {
                        put("name", m.alias)
                        put("dir", true)
                        put("size", 0L)
                        put("mtime", System.currentTimeMillis())
                    })
                })
            })
            return
        }
        val mount = resolveMount(u, path)
        if (mount == null) {
            if (u == null) jsonError(out, 403, "该目录需要登录后访问", login = true)
            else jsonError(out, 404, "目录不存在")
            return
        }
        if ('l' !in mount.permissions) {
            jsonError(out, 403, if (u == null) "无列出权限（登录后可使用账号权限）" else "无列出权限", login = u == null)
            return
        }
        val real = realForVirtual(u, path)
        if (real == null) { jsonError(out, 404, "目录不存在"); return }
        val dir = File(real)
        if (!dir.isDirectory) { jsonError(out, 404, "目录不存在"); return }
        val list = (dir.listFiles() ?: emptyArray())
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) }))
        respondJson(out, 200, buildJsonObject {
            put("path", path)
            put("perms", mount.permissions)
            put("entries", buildJsonArray {
                for (f in list) add(buildJsonObject {
                    put("name", f.name)
                    put("dir", f.isDirectory)
                    put("size", f.length())
                    put("mtime", f.lastModified())
                })
            })
        })
    }

    private fun apiDownload(req: Request, out: OutputStream) {
        val u = currentUser(req)
        val path = normalize(req.query["path"] ?: "")
        val mount = resolveMount(u, path)
        if (mount == null) {
            if (u == null) jsonError(out, 403, "需要登录后访问", login = true)
            else jsonError(out, 404, "文件不存在")
            return
        }
        if ('r' !in mount.permissions) {
            jsonError(out, 403, if (u == null) "无下载权限（登录后可使用账号权限）" else "无下载权限", login = u == null)
            return
        }
        val real = realForVirtual(u, path)
        if (real == null) { jsonError(out, 404, "文件不存在"); return }
        val f = File(real)
        if (!f.isFile) { jsonError(out, 404, "文件不存在"); return }
        val total = f.length()
        var start = 0L
        var end = total - 1
        var partial = false
        val range = req.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.substring(6).substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val a = spec.substring(0, dash).toLongOrNull()
                val b = spec.substring(dash + 1).toLongOrNull()
                when {
                    a != null -> { start = a; if (b != null) end = minOf(b, total - 1) }
                    b != null -> { start = maxOf(0L, total - b); end = total - 1 }
                }
                if (total == 0L || start > end || start >= total || start < 0) {
                    respond(out, 416, "text/plain; charset=utf-8", "Range Not Satisfiable".toByteArray(Charsets.UTF_8),
                        listOf("Content-Range" to "bytes */$total"))
                    return
                }
                partial = true
            }
        }
        val length = if (total == 0L) 0L else end - start + 1
        val encodedName = URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")
        val head = StringBuilder()
        head.append("HTTP/1.1 ").append(if (partial) "206 Partial Content" else "200 OK").append("\r\n")
        head.append("Content-Type: application/octet-stream\r\n")
        head.append("Content-Length: ").append(length).append("\r\n")
        head.append("Content-Disposition: attachment; filename*=UTF-8''").append(encodedName).append("\r\n")
        if (partial) head.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(total).append("\r\n")
        head.append("Accept-Ranges: bytes\r\n")
        head.append("Cache-Control: no-store\r\n")
        head.append("X-Content-Type-Options: nosniff\r\n")
        head.append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
        var sent = 0L
        if (length > 0) {
            FileInputStream(f).use { fis ->
                var skipped = 0L
                while (skipped < start) {
                    val n = fis.skip(start - skipped)
                    if (n <= 0) break
                    skipped += n
                }
                val buf = ByteArray(64 * 1024)
                var remaining = length
                while (remaining > 0) {
                    val n = fis.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n < 0) break
                    out.write(buf, 0, n)
                    remaining -= n
                    sent += n
                }
            }
        }
        out.flush()
        cfg.downloadTotal += sent
        val uname = u?.name ?: "everyone"
        onTransfer(TransferRecord(ConfigStore.now(), uname, req.remoteIp, "download", path, sent,
            if (sent == length) "完成" else "中断"))
        onLog("Web 下载：$path，$sent 字节，用户 $uname")
    }

    /** 文件内容预览：文本返回 UTF-8 内容，图片返回 data URL；限制大小避免卡顿 */
    private fun apiPreview(req: Request, out: OutputStream) {
        val u = currentUser(req)
        val path = normalize(req.query["path"] ?: "")
        val mount = resolveMount(u, path)
        if (mount == null) {
            if (u == null) jsonError(out, 403, "需要登录后访问", login = true)
            else jsonError(out, 404, "文件不存在")
            return
        }
        if ('r' !in mount.permissions) {
            jsonError(out, 403, if (u == null) "无读取权限（登录后可使用账号权限）" else "无读取权限", login = u == null)
            return
        }
        val real = realForVirtual(u, path)
        if (real == null) { jsonError(out, 404, "文件不存在"); return }
        val f = File(real)
        if (!f.isFile) { jsonError(out, 404, "文件不存在"); return }
        val maxPreview = 2L * 1024 * 1024
        if (f.length() > maxPreview) {
            jsonError(out, 413, "文件太大（${f.length() / 1024} KiB），无法在线预览，请下载查看")
            return
        }
        val name = f.name
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val imageExts = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "ico")
        val textExts = setOf("txt", "log", "md", "json", "xml", "html", "htm", "css", "js", "kt", "java", "py", "c", "cpp", "h", "cs", "go", "rs", "sh", "bat", "ps1", "yml", "yaml", "ini", "conf", "csv", "sql", "properties", "gitignore", "gradle", "kts")
        val bytes = f.readBytes()
        val isImage = ext in imageExts
        val isText = ext in textExts || name.startsWith(".") || bytes.isProbablyText()
        val obj = buildJsonObject {
            put("name", name)
            put("size", bytes.size.toLong())
            put("mime", when {
                isImage -> "image/" + if (ext == "jpg") "jpeg" else ext
                isText -> "text/plain"
                else -> "application/octet-stream"
            })
            when {
                isImage -> put("data", "data:${when (ext) { "jpg" -> "image/jpeg"; "svg" -> "image/svg+xml"; else -> "image/$ext" }};base64," +
                    java.util.Base64.getEncoder().encodeToString(bytes))
                isText -> put("text", String(bytes, Charsets.UTF_8))
                else -> put("text", "[二进制文件，无法在线预览]\n可用下载查看（${bytes.size} 字节）")
            }
        }
        respondJson(out, 200, obj)
    }

    private fun ByteArray.isProbablyText(): Boolean {
        if (isEmpty()) return true
        val sample = if (size > 8192) copyOf(8192) else this
        var bad = 0
        for (b in sample) {
            val v = b.toInt() and 0xff
            if (v == 0) return false
            if (v < 9 || (v in 14..31)) bad++
        }
        return bad * 100 / sample.size < 2
    }

    private fun apiUpload(req: Request, out: OutputStream) {
        val u = currentUser(req)
        val uname = u?.name ?: "everyone"
        val dirPath = normalize(req.query["path"] ?: "/")
        val name = req.query["name"] ?: ""
        if (!validName(name)) { jsonError(out, 400, "文件名无效"); return }
        val mount = resolveMount(u, dirPath)
        if (mount == null) {
            if (u == null) jsonError(out, 403, "需要登录后使用其他权限", login = true)
            else jsonError(out, 404, "目录不存在")
            return
        }
        if ('w' !in mount.permissions) {
            jsonError(out, 403, if (u == null) "无上传权限（登录后可使用账号权限）" else "无上传权限", login = u == null)
            return
        }
        val dirReal = realForVirtual(u, dirPath)
        if (dirReal == null) { jsonError(out, 404, "目录不存在"); return }
        val dir = File(dirReal)
        if (!dir.isDirectory) { jsonError(out, 404, "目录不存在"); return }
        if (req.contentLength < 0) { jsonError(out, 400, "缺少 Content-Length"); return }
        if (req.contentLength > 4L * 1024 * 1024 * 1024) { jsonError(out, 413, "文件过大"); return }
        val target = File(dir, name).canonicalFile
        val base = File(mount.path).canonicalFile
        if (target.absolutePath != base.absolutePath && !target.absolutePath.startsWith(base.absolutePath + File.separator)) {
            jsonError(out, 403, "路径无效"); return
        }
        if (target.isDirectory) { jsonError(out, 409, "目标是目录"); return }
        var bytes = 0L
        try {
            FileOutputStream(target, false).use { fos ->
                val buf = ByteArray(64 * 1024)
                var remaining = req.contentLength
                while (remaining > 0) {
                    val n = req.body.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n < 0) break
                    fos.write(buf, 0, n)
                    remaining -= n
                    bytes += n
                }
            }
        } catch (e: Exception) {
            cfg.uploadTotal += bytes
            onTransfer(TransferRecord(ConfigStore.now(), uname, req.remoteIp, "upload",
                normalize(dirPath.trimEnd('/') + "/" + name), bytes, "中断"))
            throw e
        }
        val virtual = normalize(dirPath.trimEnd('/') + "/" + name)
        cfg.uploadTotal += bytes
        onTransfer(TransferRecord(ConfigStore.now(), uname, req.remoteIp, "upload", virtual, bytes, "完成"))
        onLog("Web 上传：$virtual，$bytes 字节，用户 $uname")
        respondJson(out, 200, buildJsonObject { put("ok", true); put("bytes", bytes); put("path", virtual) })
    }

    private fun apiMkdir(req: Request, out: OutputStream) {
        val u = currentUser(req)
        val path = normalize(req.query["path"] ?: "")
        if (path == "/" || isMountRoot(path)) { jsonError(out, 400, "无效的目录名"); return }
        val mount = resolveMount(u, path)
        if (mount == null) {
            if (u == null) jsonError(out, 403, "需要登录后使用其他权限", login = true)
            else jsonError(out, 404, "目录不存在")
            return
        }
        if ('m' !in mount.permissions) {
            jsonError(out, 403, if (u == null) "无建目录权限（登录后可使用账号权限）" else "无建目录权限", login = u == null)
            return
        }
        val real = realForVirtual(u, path)
        if (real == null) { jsonError(out, 400, "路径无效"); return }
        val f = File(real)
        if (f.exists()) { jsonError(out, 409, "已存在同名文件或目录"); return }
        if (!f.mkdirs()) { jsonError(out, 500, "创建失败"); return }
        respondJson(out, 200, buildJsonObject { put("ok", true); put("path", path) })
    }

    private fun apiDelete(req: Request, out: OutputStream) {
        val u = currentUser(req)
        val path = normalize(req.query["path"] ?: "")
        if (path == "/" || isMountRoot(path)) { jsonError(out, 403, "不能删除挂载根目录"); return }
        val mount = resolveMount(u, path)
        if (mount == null) {
            if (u == null) jsonError(out, 403, "需要登录后使用其他权限", login = true)
            else jsonError(out, 404, "不存在")
            return
        }
        if ('d' !in mount.permissions) {
            jsonError(out, 403, if (u == null) "无删除权限（登录后可使用账号权限）" else "无删除权限", login = u == null)
            return
        }
        val real = realForVirtual(u, path)
        if (real == null) { jsonError(out, 404, "不存在"); return }
        val f = File(real)
        if (!f.exists()) { jsonError(out, 404, "不存在"); return }
        if (f.isDirectory) {
            if (!f.delete()) { jsonError(out, 409, "目录非空"); return }
        } else {
            if (!f.delete()) { jsonError(out, 500, "删除失败"); return }
        }
        respondJson(out, 200, buildJsonObject { put("ok", true) })
    }

    private fun apiRename(req: Request, out: OutputStream) {
        val u = currentUser(req)
        val from = normalize(req.query["from"] ?: "")
        val to = normalize(req.query["to"] ?: "")
        if (from == "/" || to == "/" || isMountRoot(from) || isMountRoot(to)) { jsonError(out, 400, "路径无效"); return }
        val mf = resolveMount(u, from)
        if (mf == null) {
            if (u == null) jsonError(out, 403, "需要登录后使用其他权限", login = true) else jsonError(out, 404, "不存在")
            return
        }
        val mt = resolveMount(u, to)
        if (mt == null || mt.alias != mf.alias) {
            if (u == null && mt == null) jsonError(out, 403, "需要登录后使用其他权限", login = true)
            else jsonError(out, 400, "不能跨目录移动")
            return
        }
        if ('f' !in mf.permissions) {
            jsonError(out, 403, if (u == null) "无重命名权限（登录后可使用账号权限）" else "无重命名权限", login = u == null)
            return
        }
        val rf = realForVirtual(u, from)
        val rt = realForVirtual(u, to)
        if (rf == null) { jsonError(out, 404, "不存在"); return }
        if (rt == null) { jsonError(out, 400, "路径无效"); return }
        val ff = File(rf)
        val ft = File(rt)
        if (!ff.exists()) { jsonError(out, 404, "不存在"); return }
        if (ft.exists()) { jsonError(out, 409, "目标已存在"); return }
        if (!ff.renameTo(ft)) { jsonError(out, 500, "重命名失败"); return }
        respondJson(out, 200, buildJsonObject { put("ok", true) })
    }

    // ---------------------------------------------------------------- 路径 / 权限

    private fun validName(name: String): Boolean {
        if (name.isBlank() || name == "." || name == "..") return false
        if (name.contains('/') || name.contains('\\') || name.contains(':')) return false
        if (name.any { it.code < 32 }) return false
        return true
    }

    private fun normalize(path: String): String {
        val combined = if (path.startsWith("/")) path else "/$path"
        val out = ArrayList<String>()
        for (p in combined.split('/')) {
            when (p) {
                "", "." -> {}
                ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                else -> out.add(p)
            }
        }
        return "/" + out.joinToString("/")
    }

    private fun isMountRoot(virtual: String): Boolean =
        virtual.split('/').filter { it.isNotBlank() }.size <= 1

    /** 用户可用挂载：自己的 + Everyone 公共挂载（同别名时用户自己的优先）；游客(u=null)只有 Everyone */
    private fun mountsFor(u: User?): List<Mount> {
        val own = u?.mounts ?: emptyList()
        val ev = cfg.everyone
        if (!ev.enabled || ev.mounts.isEmpty()) return own
        return own + ev.mounts.filter { m -> own.none { it.alias.equals(m.alias, ignoreCase = true) } }
    }

    private fun resolveMount(u: User?, virtual: String): Mount? {
        val parts = virtual.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        return mountsFor(u).firstOrNull { it.alias.equals(parts[0], ignoreCase = true) }
    }

    private fun realForVirtual(u: User?, virtual: String): String? {
        val parts = virtual.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        val mount = mountsFor(u).firstOrNull { it.alias.equals(parts[0], ignoreCase = true) } ?: return null
        val sub = parts.drop(1).joinToString(File.separator)
        val base = try { File(mount.path).canonicalFile } catch (_: Exception) { File(mount.path) }
        val target = if (sub.isEmpty()) base else File(base, sub)
        val canonical = try { target.canonicalFile } catch (_: Exception) { target }
        if (canonical.absolutePath != base.absolutePath &&
            !canonical.absolutePath.startsWith(base.absolutePath + File.separator)) return null
        return canonical.absolutePath
    }

    companion object {
        private const val SESSION_TTL_MS = 12L * 60 * 60 * 1000
    }
}
