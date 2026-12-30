package com.ftpmgr

import java.io.File
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

/** 无界面自检：启动 FTP 服务，验证登录/列目录/下载/上传/续传/权限隔离/主动被动模式/重启 */
object HeadlessCheck {
    private class WebClient(private val port: Int) {
        private val http: HttpClient = HttpClient.newBuilder()
            .cookieHandler(CookieManager(null, CookiePolicy.ACCEPT_ALL))
            .connectTimeout(Duration.ofSeconds(5))
            .build()

        fun get(path: String, range: String? = null): HttpResponse<String> {
            val b = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                .timeout(Duration.ofSeconds(10)).GET()
            if (range != null) b.header("Range", range)
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString())
        }

        fun post(path: String, body: String = "", contentType: String = "application/json"): HttpResponse<String> {
            val b = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body))
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString())
        }
    }

    private class FtpClient(port: Int) : AutoCloseable {
        val socket = Socket("127.0.0.1", port).apply { soTimeout = 8000 }
        private val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
        private val writer = java.io.OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
        val greeting: String = readReply().lastOrNull() ?: ""

        fun send(line: String): List<String> {
            writer.write(line + "\r\n")
            writer.flush()
            return readReply()
        }

        fun cmd(line: String): String = send(line).lastOrNull() ?: ""

        fun readReply(): List<String> {
            val out = mutableListOf<String>()
            val first = reader.readLine() ?: return out
            out.add(first)
            if (first.length >= 4 && first[3] == '-') {
                val end = first.substring(0, 3) + " "
                while (true) {
                    val l = reader.readLine() ?: break
                    out.add(l)
                    if (l.startsWith(end)) break
                }
            }
            return out
        }

        fun pasv(): Int {
            val r = cmd("PASV")
            require(r.startsWith("227")) { "PASV 失败: $r" }
            val nums = Regex("\\(([^)]+)\\)").find(r)!!.groupValues[1].split(",").map { it.trim().toInt() }
            require(nums.size == 6) { "PASV 响应不是 IPv4: $r" }
            return nums[4] * 256 + nums[5]
        }

        fun epsv(): Int {
            val r = cmd("EPSV")
            require(r.startsWith("229")) { "EPSV 失败: $r" }
            return Regex("\\(\\|\\|\\|(\\d+)\\|").find(r)!!.groupValues[1].toInt()
        }

        override fun close() {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun download(client: FtpClient, cmdLine: String): ByteArray {
        val dataPort = client.pasv()
        Socket("127.0.0.1", dataPort).use { ds ->
            ds.soTimeout = 8000
            val resp = client.cmd(cmdLine)
            require(resp.startsWith("150")) { "$cmdLine 未返回 150: $resp" }
            val bytes = ds.getInputStream().readBytes()
            val done = client.readReply().lastOrNull() ?: ""
            require(done.startsWith("226")) { "$cmdLine 未返回 226: $done" }
            return bytes
        }
    }

    private fun upload(client: FtpClient, cmdLine: String, data: ByteArray) {
        val dataPort = client.pasv()
        Socket("127.0.0.1", dataPort).use { ds ->
            ds.soTimeout = 8000
            val resp = client.cmd(cmdLine)
            require(resp.startsWith("150")) { "$cmdLine 未返回 150: $resp" }
            ds.getOutputStream().write(data)
            ds.getOutputStream().flush()
            ds.close()
            val done = client.readReply().lastOrNull() ?: ""
            require(done.startsWith("226")) { "$cmdLine 未返回 226: $done" }
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        System.setProperty("com.ftpmgr.exe", File(System.getProperty("user.dir"), "test.exe").absolutePath)
        val cfg = ConfigStore.defaultConfig()
        cfg.server.port = 0 // 随机端口
        cfg.server.passiveStart = 50000
        cfg.server.passiveEnd = 50100
        val root = File(System.getProperty("java.io.tmpdir"), "ftpcheck-" + UUID.randomUUID().toString().take(8))
        root.mkdirs()
        File(root, "hello.txt").writeText("hello ftp", Charsets.UTF_8)
        cfg.users[0].mounts[0].path = root.absolutePath
        cfg.users[0].mounts[0].alias = "share"
        cfg.users[0].mounts[0].permissions = Perms.READONLY
        // Everyone 公共目录（只读），以及写用户自己的同名挂载（用于验证同名时用户自己的优先）
        val pubRoot = File(root.parentFile, root.name + "-public")
        pubRoot.mkdirs()
        File(pubRoot, "pub.txt").writeText("public file", Charsets.UTF_8)
        val ownPub = File(root.parentFile, root.name + "-ownpublic")
        ownPub.mkdirs()
        File(ownPub, "own.txt").writeText("own file", Charsets.UTF_8)
        cfg.everyone = EveryoneAccess(
            enabled = true,
            mounts = mutableListOf(Mount(alias = "public", path = pubRoot.absolutePath, permissions = Perms.READONLY))
        )
        cfg.users.add(User(
            name = "writer",
            enabled = true,
            passwordHash = Passwords.hash("pw123"),
            mounts = mutableListOf(
                Mount(alias = "share", path = root.absolutePath, permissions = Perms.ALL),
                Mount(alias = "public", path = ownPub.absolutePath, permissions = Perms.READONLY)
            ),
            maxSessions = 1
        ))

        val logs = mutableListOf<String>()
        val transfers = mutableListOf<TransferRecord>()
        val server = FtpServer(
            onLog = { logs.add(it) },
            onTransfer = { transfers.add(it) },
            onSessions = {}
        )
        server.start(cfg)
        Thread.sleep(200)
        val port = server.boundPort
        require(port > 0) { "端口无效 $port" }

        try {
            // ---------- 匿名只读 ----------
            FtpClient(port).use { c ->
                println("greeting=${c.greeting}")
                require(c.greeting.startsWith("220")) { "无欢迎消息: ${c.greeting}" }
                require(c.cmd("USER anonymous").startsWith("230")) { "匿名登录失败" }

                // FEAT 必须严格多行（211- 开头 / 211 结尾），否则后续命令响应会错位
                val feat = c.send("FEAT")
                println("feat=$feat")
                require(feat.size >= 4) { "FEAT 不是多行响应: $feat" }
                require(feat.first().startsWith("211-")) { "FEAT 首行格式错误: ${feat.first()}" }
                require(feat.last().startsWith("211 ")) { "FEAT 末行格式错误: ${feat.last()}" }
                require(feat.any { it.trim() == "UTF8" }) { "FEAT 未声明 UTF8" }
                val pwd = c.cmd("PWD")
                require(pwd.startsWith("257")) { "FEAT 之后 PWD 响应错位: $pwd" }

                require(c.cmd("CWD /").startsWith("250")) { "CWD / 失败" }
                require(c.cmd("CWD /share").startsWith("250")) { "CWD /share 失败" }
                require(c.cmd("PWD").contains("/share")) { "PWD 未进入 /share" }

                // Everyone 公共目录：匿名也能进入并下载，且保持只读
                require(c.cmd("CWD /public").startsWith("250")) { "Everyone 公共目录对匿名不可见" }
                val pubData = download(c, "RETR /public/pub.txt")
                require(String(pubData, Charsets.UTF_8) == "public file") { "Everyone 公共目录下载失败" }
                require(c.cmd("STOR /public/blocked.txt").startsWith("550")) { "Everyone 只读目录竟然可上传" }
                require(c.cmd("CWD /share").startsWith("250")) { "CWD /share 失败" }

                // LIST（含 -a 选项）与 MLSD/NLST
                val list = String(download(c, "LIST"), Charsets.UTF_8)
                require(list.contains("hello.txt")) { "LIST 未列出文件: $list" }
                val listA = String(download(c, "LIST -a"), Charsets.UTF_8)
                require(listA.contains("hello.txt")) { "LIST -a 未列出文件: $listA" }
                val mlsd = String(download(c, "MLSD"), Charsets.UTF_8)
                require(mlsd.contains("type=file;") && mlsd.contains(" hello.txt")) { "MLSD 格式错误: $mlsd" }
                val nlst = String(download(c, "NLST"), Charsets.UTF_8)
                require(nlst.contains("hello.txt")) { "NLST 未列出文件: $nlst" }

                // 下载 + REST 断点续传
                val data = download(c, "RETR /share/hello.txt")
                require(String(data, Charsets.UTF_8) == "hello ftp") { "下载内容错误: $data" }
                require(c.cmd("REST 3").startsWith("350")) { "REST 失败" }
                val tail = download(c, "RETR /share/hello.txt")
                require(String(tail, Charsets.UTF_8) == "lo ftp") { "续传内容错误: $tail" }
                require(c.cmd("SIZE /share/hello.txt") == "213 9") { "SIZE 错误" }
                require(c.cmd("MDTM /share/hello.txt").matches(Regex("213 \\d{14}"))) { "MDTM 错误" }
                val mlst = c.send("MLST /share/hello.txt")
                require(mlst.first().startsWith("250-") && mlst.last().startsWith("250 ")) { "MLST 格式错误: $mlst" }

                // 只读权限：STOR 应被拒；挂载根不能删除
                val stor = c.cmd("STOR /share/blocked.txt")
                require(stor.startsWith("550")) { "只读用户竟然可上传: $stor" }
                require(c.cmd("DELE /share").startsWith("550")) { "挂载根竟然可删除" }
                require(c.cmd("QUIT").startsWith("221")) { "QUIT 失败" }
            }

            // ---------- 匿名 EPSV ----------
            FtpClient(port).use { c ->
                require(c.cmd("USER anonymous").startsWith("230"))
                val p = c.epsv()
                Socket("127.0.0.1", p).use { ds ->
                    val resp = c.cmd("NLST /share")
                    require(resp.startsWith("150")) { "EPSV NLST 未返回 150: $resp" }
                    val listing = ds.getInputStream().bufferedReader(Charsets.UTF_8).readText()
                    require(listing.contains("hello.txt")) { "EPSV 列表错误: $listing" }
                    require(c.readReply().lastOrNull()?.startsWith("226") == true) { "EPSV NLST 未返回 226" }
                }
            }

            // ---------- 写用户：登录、上传、追加、续传、改名、建删目录 ----------
            FtpClient(port).use { c ->
                require(c.cmd("USER writer").startsWith("331")) { "写用户 USER 未返回 331" }
                require(c.cmd("PASS pw123").startsWith("230")) { "写用户登录失败" }
                // Everyone 与用户自己的同名挂载冲突时，以用户自己的为准
                require(c.cmd("CWD /public").startsWith("250")) { "写用户 CWD /public 失败" }
                val ownList = String(download(c, "LIST"), Charsets.UTF_8)
                require(ownList.contains("own.txt") && !ownList.contains("pub.txt")) { "同名挂载未以用户自己的为准: $ownList" }
                require(c.cmd("CWD /share").startsWith("250")) { "写用户 CWD /share 失败" }
                val payload = ByteArray(200 * 1024) { (it * 31 + 7).toByte() }
                upload(c, "STOR /share/upload.bin", payload)
                require(File(root, "upload.bin").readBytes().contentEquals(payload)) { "上传内容不一致" }
                upload(c, "APPE /share/upload.bin", "tail".toByteArray())
                require(File(root, "upload.bin").readBytes().contentEquals(payload + "tail".toByteArray())) { "追加内容不一致" }
                // REST + STOR 续传：从偏移处补传剩余数据
                val expect = payload.copyOf()
                "XYZ".toByteArray().copyInto(expect, 10)
                require(c.cmd("REST 10").startsWith("350"))
                upload(c, "STOR /share/upload.bin", expect.copyOfRange(10, expect.size))
                require(File(root, "upload.bin").readBytes().contentEquals(expect)) { "续传覆盖不一致" }
                // 下载回来校验
                val back = download(c, "RETR /share/upload.bin")
                require(back.contentEquals(expect)) { "下载回读不一致" }
                // 改名
                require(c.cmd("RNFR /share/upload.bin").startsWith("350")) { "RNFR 失败" }
                require(c.cmd("RNTO /share/renamed.bin").startsWith("250")) { "RNTO 失败" }
                require(File(root, "renamed.bin").exists() && !File(root, "upload.bin").exists()) { "改名未生效" }
                // 目录
                require(c.cmd("MKD /share/sub").startsWith("257")) { "MKD 失败" }
                require(c.cmd("CWD /share/sub").startsWith("250")) { "CWD 子目录失败" }
                require(c.cmd("CDUP").startsWith("200")) { "CDUP 失败" }
                require(c.cmd("RMD /share/sub").startsWith("250")) { "RMD 失败" }
                require(c.cmd("DELE /share/renamed.bin").startsWith("250")) { "DELE 失败" }
                // 第二个会话：用户连接数上限 1
                FtpClient(port).use { c2 ->
                    require(c2.cmd("USER writer").startsWith("331"))
                    require(c2.cmd("PASS pw123").startsWith("530")) { "maxSessions 未生效" }
                }
                require(c.cmd("QUIT").startsWith("221"))
            }

            // ---------- 主动模式 PORT ----------
            FtpClient(port).use { c ->
                require(c.cmd("USER anonymous").startsWith("230"))
                val ss = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
                val p = ss.localPort
                val portArg = "127,0,0,1,${p shr 8},${p and 0xff}"
                require(c.cmd("PORT $portArg").startsWith("200")) { "PORT 失败" }
                val resp = c.cmd("NLST /share")
                require(resp.startsWith("150")) { "PORT NLST 未返回 150: $resp" }
                ss.soTimeout = 8000
                val ds = ss.accept()
                val listing = ds.getInputStream().bufferedReader(Charsets.UTF_8).readText()
                ds.close()
                ss.close()
                require(listing.contains("hello.txt")) { "PORT 列表错误: $listing" }
                require(c.readReply().lastOrNull()?.startsWith("226") == true) { "PORT NLST 未返回 226" }
                require(c.cmd("QUIT").startsWith("221"))
            }

            // ---------- 错误密码 ----------
            FtpClient(port).use { c ->
                require(c.cmd("USER writer").startsWith("331"))
                require(c.cmd("PASS wrong").startsWith("530")) { "错误密码竟然登录成功" }
            }

            // ---------- HTTP Web 界面 ----------
            run {
                val webCfg = cfg.copy(server = cfg.server.copy(port = 0))
                val web = WebServer(onLog = { logs.add(it) }, onTransfer = { transfers.add(it) })
                web.start(webCfg)
                Thread.sleep(150)
                val wp = web.boundPort
                require(wp > 0) { "Web 端口无效" }
                try {
                    val anon = WebClient(wp)
                    val index = anon.get("/")
                    require(index.statusCode() == 200 && index.body().contains("Web 文件中心")) { "Web 首页异常: ${index.statusCode()}" }
                    // 未登录：默认 Everyone 公共权限，直接可用；用户自己的目录需要登录
                    val guestMe = anon.get("/api/me")
                    require(guestMe.statusCode() == 200 && guestMe.body().contains("\"guest\":true")) { "游客 /api/me 异常: ${guestMe.body()}" }
                    val guestRoot = anon.get("/api/list?path=/")
                    require(guestRoot.statusCode() == 200 && guestRoot.body().contains("\"public\"") && !guestRoot.body().contains("\"share\"")) {
                        "游客根目录应只有 Everyone 挂载: ${guestRoot.body()}"
                    }
                    require(anon.get("/api/list?path=/share").statusCode() == 403) { "未登录竟然能看到用户目录" }
                    val pubList = anon.get("/api/list?path=/public")
                    require(pubList.statusCode() == 200 && pubList.body().contains("pub.txt")) { "Web 未应用 Everyone 公共目录: ${pubList.body()}" }
                    val pubDl = anon.get("/api/download?path=/public/pub.txt")
                    require(pubDl.statusCode() == 200 && pubDl.body() == "public file") { "游客 Everyone 下载失败: ${pubDl.statusCode()} ${pubDl.body()}" }
                    require(anon.post("/api/upload?path=/public&name=x.txt", "x", "application/octet-stream").statusCode() == 403) { "Everyone 只读目录竟然可上传" }

                    require(anon.post("/api/login", "{\"user\":\"anonymous\",\"password\":\"\"}").statusCode() == 200) { "Web 匿名登录失败" }
                    val me = anon.get("/api/me")
                    require(me.statusCode() == 200 && me.body().contains("anonymous")) { "Web /api/me 异常: ${me.body()}" }
                    val rootList = anon.get("/api/list?path=/")
                    require(rootList.statusCode() == 200 && rootList.body().contains("\"share\"") && rootList.body().contains("\"public\"")) { "Web 根目录未列出挂载: ${rootList.body()}" }
                    val dl = anon.get("/api/download?path=/share/hello.txt")
                    require(dl.statusCode() == 200 && dl.body() == "hello ftp") { "Web 下载内容错误: ${dl.statusCode()} ${dl.body()}" }
                    val preview = anon.get("/api/preview?path=/share/hello.txt")
                    require(preview.statusCode() == 200 && preview.body().contains("hello ftp")) { "Web 预览失败: ${preview.statusCode()} ${preview.body()}" }
                    val previewGuest = WebClient(wp).get("/api/preview?path=/share/hello.txt")
                    require(previewGuest.statusCode() == 403) { "未登录竟然能预览用户目录" }
                    val range = anon.get("/api/download?path=/share/hello.txt", range = "bytes=6-")
                    require(range.statusCode() == 206 && range.body() == "ftp") { "Web Range 下载错误: ${range.statusCode()} ${range.body()}" }
                    val blocked = anon.post("/api/upload?path=/share&name=web_blocked.txt", "x", "application/octet-stream")
                    require(blocked.statusCode() == 403) { "只读用户竟然能 Web 上传: ${blocked.statusCode()}" }

                    val writer = WebClient(wp)
                    require(writer.post("/api/login", "{\"user\":\"writer\",\"password\":\"pw123\"}").statusCode() == 200) { "Web 写用户登录失败" }
                    val up = writer.post("/api/upload?path=/share&name=web.txt", "web upload", "application/octet-stream")
                    require(up.statusCode() == 200) { "Web 上传失败: ${up.statusCode()} ${up.body()}" }
                    require(File(root, "web.txt").readText() == "web upload") { "Web 上传内容不一致" }
                    require(writer.get("/api/list?path=/share").body().contains("web.txt")) { "Web 上传后列表未出现文件" }
                    require(writer.post("/api/mkdir?path=/share/webdir").statusCode() == 200 && File(root, "webdir").isDirectory) { "Web 新建目录失败" }
                    require(writer.post("/api/rename?from=/share/web.txt&to=/share/web2.txt").statusCode() == 200 && File(root, "web2.txt").exists()) { "Web 改名失败" }
                    require(writer.post("/api/delete?path=/share/web2.txt").statusCode() == 200 && !File(root, "web2.txt").exists()) { "Web 删除失败" }
                    require(writer.post("/api/delete?path=/share/webdir").statusCode() == 200) { "Web 删除目录失败" }
                    require(writer.post("/api/delete?path=/share").statusCode() == 403) { "Web 竟然能删除挂载根" }

                    val bad = WebClient(wp)
                    require(bad.post("/api/login", "{\"user\":\"writer\",\"password\":\"wrong\"}").statusCode() == 401) { "Web 错误密码竟然登录成功" }
                } finally {
                    web.stop()
                }
                require(!web.isRunning) { "Web 停止失败" }
            }

            // ---------- 单端口网关：FTP 与 HTTP 共用同一个端口 ----------
            run {
                val gwCfg = cfg.copy(server = cfg.server.copy(port = 0, webEnabled = true))
                val gwFtp = FtpServer(onLog = { logs.add(it) }, onTransfer = { transfers.add(it) }, onSessions = {})
                val gwWeb = WebServer(onLog = { logs.add(it) }, onTransfer = { transfers.add(it) })
                val gw = GatewayServer(gwFtp, gwWeb, onLog = { logs.add(it) })
                gw.start(gwCfg)
                Thread.sleep(150)
                val gp = gw.boundPort
                require(gp > 0) { "网关端口无效" }
                try {
                    // 同一端口：FTP 客户端（等服务端问候），验证问候延迟足够低
                    val t0 = System.currentTimeMillis()
                    FtpClient(gp).use { c ->
                        val greetMs = System.currentTimeMillis() - t0
                        require(c.greeting.startsWith("220")) { "单端口 FTP 问候失败: ${c.greeting}" }
                        require(greetMs < 500) { "FTP 问候太慢（${greetMs}ms），网关协议识别延迟过高" }
                        require(c.cmd("USER anonymous").startsWith("230")) { "单端口 FTP 登录失败" }
                        require(String(download(c, "RETR /share/hello.txt"), Charsets.UTF_8) == "hello ftp") { "单端口 FTP 下载失败" }
                        require(c.cmd("QUIT").startsWith("221"))
                    }
                    // 同一端口：HTTP 客户端（先发请求）
                    val wc = WebClient(gp)
                    val idx = wc.get("/")
                    require(idx.statusCode() == 200 && idx.body().contains("Web 文件中心")) { "单端口 HTTP 首页失败: ${idx.statusCode()}" }
                    val me = wc.get("/api/me")
                    require(me.statusCode() == 200 && me.body().contains("\"guest\":true")) { "单端口 HTTP 游客身份异常: ${me.body()}" }
                    val pub = wc.get("/api/list?path=/public")
                    require(pub.statusCode() == 200 && pub.body().contains("pub.txt")) { "单端口 HTTP Everyone 列表失败: ${pub.body()}" }
                    require(wc.post("/api/login", "{\"user\":\"writer\",\"password\":\"pw123\"}").statusCode() == 200) { "单端口 HTTP 登录失败" }
                    val share = wc.get("/api/list?path=/share")
                    require(share.statusCode() == 200 && share.body().contains("hello.txt")) { "单端口 HTTP 登录后列表失败" }
                } finally {
                    gw.stop()
                }
                require(!gw.isRunning) { "网关停止失败" }
            }

            // ---------- 多端口监听：每个额外端口都能 FTP / HTTP 进入 ----------
            run {
                val r = java.security.SecureRandom()
                fun freePort(): Int {
                    val s = java.net.ServerSocket(0)
                    val p = s.localPort
                    s.close()
                    return p
                }
                val p1 = freePort(); val p2 = freePort()
                val mpCfg = cfg.copy(server = cfg.server.copy(
                    port = 0, webEnabled = true,
                    extraPorts = mutableListOf(p1, p2, p1, 0, 99999)))
                val mpFtp = FtpServer(onLog = { logs.add(it) }, onTransfer = { transfers.add(it) }, onSessions = {})
                val mpWeb = WebServer(onLog = { logs.add(it) }, onTransfer = { transfers.add(it) })
                val mp = GatewayServer(mpFtp, mpWeb, onLog = { logs.add(it) })
                mp.start(mpCfg)
                Thread.sleep(150)
                require(mp.boundPorts.size == 3) { "多端口监听数量不对: ${mp.boundPorts}" }
                require(mp.boundPorts[0] != 0 && p1 in mp.boundPorts && p2 in mp.boundPorts) { "额外端口未生效: ${mp.boundPorts}" }
                try {
                    for (p in listOf(p1, p2)) {
                        FtpClient(p).use { c ->
                            require(c.greeting.startsWith("220")) { "多端口 FTP 问候失败(端口 $p): ${c.greeting}" }
                            require(c.cmd("USER anonymous").startsWith("230")) { "多端口 FTP 登录失败(端口 $p)" }
                            require(String(download(c, "RETR /share/hello.txt"), Charsets.UTF_8) == "hello ftp") { "多端口 FTP 下载失败(端口 $p)" }
                        }
                        val w = WebClient(p)
                        val idx = w.get("/")
                        require(idx.statusCode() == 200 && idx.body().contains("Web 文件中心")) { "多端口 HTTP 首页失败(端口 $p)" }
                        require(w.get("/api/list?path=/public").body().contains("pub.txt")) { "多端口 HTTP 列表失败(端口 $p)" }
                    }
                    // 非法端口(0/99999/重复)应被过滤，不影响服务
                } finally {
                    mp.stop()
                }
                require(!mp.isRunning) { "多端口网关停止失败" }
            }

            // ---------- Everyone 停用后公共目录立即不可见，用户自己的目录不受影响 ----------
            cfg.everyone.enabled = false
            FtpClient(port).use { c ->
                require(c.cmd("USER anonymous").startsWith("230"))
                require(c.cmd("CWD /public").startsWith("550")) { "Everyone 停用后仍可进入公共目录" }
                require(c.cmd("CWD /share").startsWith("250")) { "停用 Everyone 不应影响用户自己的目录" }
            }
            cfg.everyone.enabled = true

            // ---------- 停止 / 重启后仍可连接 ----------
            server.stop()
            require(!server.isRunning) { "stop 后仍在运行" }
            Thread.sleep(100)
            server.start(cfg)
            Thread.sleep(200)
            FtpClient(server.boundPort).use { c ->
                require(c.greeting.startsWith("220")) { "重启后无法连接" }
            }
            server.stop()

            println("SELFTEST_OK logs=${logs.size} transfers=${transfers.size} port=$port")
        } finally {
            try { server.stop() } catch (_: Exception) {}
            root.deleteRecursively()
            pubRoot.deleteRecursively()
            ownPub.deleteRecursively()
        }
    }
}
