package com.ftpmgr

import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ConfigStore {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    /** 配置存在 %APPDATA%\FTP管理器\config.json；不可写时退回系统临时目录 */
    fun path(): File {
        val appdata = System.getenv("APPDATA")
        val dir = if (!appdata.isNullOrBlank()) File(appdata, "FTP管理器") else
            File(System.getProperty("java.io.tmpdir"), "ftp-manager")
        return try {
            if (!dir.exists()) dir.mkdirs()
            File(dir, "config.json")
        } catch (_: Exception) {
            val fallback = File(System.getProperty("java.io.tmpdir"), "ftp-manager")
            fallback.mkdirs()
            File(fallback, "config.json")
        }
    }

    /** exe 所在目录（默认共享目录）——优先用 launcher 传入的用户实际双击的 exe 路径 */
    fun appDir(): File {
        val launcher = System.getenv("FTP_MANAGER_LAUNCHER")
        if (!launcher.isNullOrBlank()) return File(launcher).parentFile
        val exe = System.getProperty("com.ftpmgr.exe")
        if (!exe.isNullOrBlank()) return File(exe).parentFile
        val location = ConfigStore::class.java.protectionDomain?.codeSource?.location
        if (location != null) {
            val f = File(location.toURI())
            if (f.extension.equals("jar", ignoreCase = true) || f.extension.equals("exe", ignoreCase = true))
                return f.parentFile
        }
        return File(System.getProperty("user.dir"))
    }

    fun defaultConfig(): AppConfig {
        val dir = appDir()
        val alias = dir.name.replace(Regex("[/\\\\:\\r\\n\\u0000]"), "_").ifEmpty { "共享文件" }
        val mount = Mount(alias = alias, path = dir.absolutePath, permissions = Perms.READONLY)
        val anon = User(
            name = "anonymous", enabled = true,
            mounts = mutableListOf(mount)
        )
        // 默认 Everyone 公共权限：未登录的 Web 访客也能只读浏览默认共享目录
        val everyone = EveryoneAccess(enabled = true, mounts = mutableListOf(mount.copy()))
        return AppConfig(users = mutableListOf(anon), everyone = everyone)
    }

    fun load(): AppConfig {
        val p = path()
        if (!p.exists()) {
            val cfg = defaultConfig()
            save(cfg)
            return cfg
        }
        return try {
            val text = p.readText(Charsets.UTF_8)
            val cfg = json.decodeFromString<AppConfig>(text)
            if (cfg.version < 2) {
                // 旧配置升级：Everyone 默认沿用匿名用户的共享目录与权限（只读）
                if (cfg.everyone.mounts.isEmpty()) {
                    val anon = cfg.users.firstOrNull { it.name.equals("anonymous", ignoreCase = true) }
                    cfg.everyone.mounts = (anon?.mounts ?: emptyList()).map { it.copy() }.toMutableList()
                }
                cfg.everyone.enabled = true
                cfg.version = 2
                save(cfg)
            }
            // 默认端口从 2121 改为 80：仅在用户从未改过（仍是旧默认 2121）时升级，手动改过则保留
            if (text.contains("\"port\": 2121") && !text.contains("\"port\": 80")) {
                cfg.server.port = 80
                save(cfg)
            }
            cfg
        } catch (_: Exception) {
            defaultConfig()
        }
    }

    fun save(cfg: AppConfig): Boolean = try {
        val p = path()
        p.parentFile?.mkdirs()
        val tmp = File(p.absolutePath + ".tmp")
        tmp.writeText(json.encodeToString(AppConfig.serializer(), cfg), Charsets.UTF_8)
        if (p.exists()) p.delete()
        tmp.renameTo(p)
        true
    } catch (_: Exception) { false }

    fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())

    fun randomPassword(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val rnd = SecureRandom()
        return (1..12).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
    }
}

/** PBKDF2-like 迭代 SHA-256 加盐摘要（格式 salt$digest，无需第三方依赖） */
object Passwords {
    fun hash(password: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.toHex()
        val digest = derive(password, salt)
        return "$salt\$$digest"
    }

    fun matches(password: String, encoded: String): Boolean {
        if (encoded.isEmpty()) return false
        val parts = encoded.split("$", limit = 2)
        if (parts.size != 2) return false
        return constantEquals(derive(password, parts[0]), parts[1])
    }

    private fun derive(password: String, saltHex: String): String {
        val salt = saltHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        var data = salt + password.toByteArray(Charsets.UTF_8)
        repeat(20000) {
            val md = MessageDigest.getInstance("SHA-256")
            data = md.digest(data)
        }
        return data.toHex()
    }

    private fun constantEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
