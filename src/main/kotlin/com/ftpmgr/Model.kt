package com.ftpmgr

import kotlinx.serialization.Serializable

/** 目录权限：e 进入, l 列出, r 下载, w 上传/覆盖, a 追加, d 删除, f 重命名, m 建目录, T 改时间, M 改属性 */
object Perms {
    const val ALL = "elradfmwMT"
    const val READONLY = "elr"
    val LABELS = linkedMapOf(
        'e' to "进入目录", 'l' to "列出文件", 'r' to "下载", 'w' to "上传/覆盖",
        'a' to "追加", 'd' to "删除", 'f' to "重命名", 'm' to "新建目录",
        'T' to "修改时间", 'M' to "修改属性"
    )
    fun text(value: String): String = when {
        value == READONLY -> "只读（浏览、下载）"
        value.toSet() == ALL.toSet() -> "全部权限"
        else -> LABELS.filterKeys { it in value }.values.joinToString("、").ifEmpty { "无权限" }
    }
}

@Serializable
data class Mount(
    var alias: String = "共享文件",
    var path: String = "",
    var permissions: String = Perms.READONLY
)

@Serializable
data class User(
    var name: String = "user1",
    var enabled: Boolean = true,
    var passwordHash: String = "",
    var downloadKib: Int = 0,
    var uploadKib: Int = 0,
    var maxSessions: Int = 0,
    var mounts: MutableList<Mount> = mutableListOf()
)

@Serializable
data class ServerSettings(
    var host: String = "0.0.0.0",
    var port: Int = 80,
    /** 额外监听端口：与主端口同样支持 FTP/Web 协议识别，每个端口都能完整进入 */
    var extraPorts: MutableList<Int> = mutableListOf(),
    var webEnabled: Boolean = true,
    var maxConnections: Int = 100,
    var maxPerIp: Int = 10,
    var passiveStart: Int = 60000,
    var passiveEnd: Int = 60100,
    var publicIp: String = "",
    var refreshMs: Int = 1000
)

@Serializable
data class TransferRecord(
    val time: String,
    val user: String,
    val ip: String,
    val direction: String, // upload / download
    val file: String,
    val bytes: Long,
    val status: String
)

/**
 * “Everyone / 所有人”公共权限：这些挂载会应用到全部用户（含匿名）。
 * 与用户自己的挂载同别名时，以用户自己的挂载为准。
 */
@Serializable
data class EveryoneAccess(
    var enabled: Boolean = true,
    var mounts: MutableList<Mount> = mutableListOf()
)

@Serializable
data class AppConfig(
    var version: Int = 2,
    var server: ServerSettings = ServerSettings(),
    var users: MutableList<User> = mutableListOf(),
    var everyone: EveryoneAccess = EveryoneAccess(),
    var history: MutableList<TransferRecord> = mutableListOf(),
    var uploadTotal: Long = 0,
    var downloadTotal: Long = 0,
    var darkTheme: Boolean = false
)

/** 正在进行的连接快照 */
data class SessionInfo(
    val id: String,
    var user: String,
    val ip: String,
    val port: Int,
    val since: String,
    var state: String = "在线",
    var speed: Long = 0,
    var up: Long = 0,
    var down: Long = 0,
    var file: String = ""
)

/** 对应原项目 validate_user：用户名、密码、限速、挂载别名/路径/权限与重叠校验 */
object UserValidator {
    fun validate(u: User): String? {
        val name = u.name.trim()
        if (name.isEmpty()) return "请输入有效用户名"
        if (name.equals("anonymous", ignoreCase = true) && name != "anonymous")
            return "匿名用户名必须为 anonymous"
        if (name.any { it == '\r' || it == '\n' || it.code == 0 }) return "用户名包含非法字符"
        if (name != "anonymous" && u.passwordHash.isEmpty()) return "新用户必须设置密码"
        if (u.downloadKib < 0 || u.uploadKib < 0 || u.maxSessions < 0) return "限速和连接数必须为非负整数"
        if (u.mounts.isEmpty()) return "请至少添加一个共享目录"
        val aliases = HashSet<String>()
        val roots = mutableListOf<String>()
        for (m in u.mounts) {
            val alias = m.alias
            if (alias.isBlank() || alias == "." || alias == ".." ||
                alias.any { it == '/' || it == '\\' || it == ':' || it == '\r' || it == '\n' || it.code == 0 })
                return "目录别名不能为空、重复或包含路径分隔符"
            if (!aliases.add(alias.lowercase())) return "目录别名不能重复：$alias"
            val root = try { java.io.File(m.path).canonicalFile } catch (_: Exception) { java.io.File(m.path) }
            if (!root.isDirectory) return "目录不存在或不可共享：${root.absolutePath}"
            if (root.name.startsWith(".ftp-server-", ignoreCase = true)) return "该目录受保护，不能共享"
            if (roots.any { within(root.absolutePath, it) || within(it, root.absolutePath) })
                return "同一用户的目录不能重复或互相包含"
            roots.add(root.absolutePath)
            if (m.permissions.any { it !in Perms.ALL }) return "目录包含未知权限"
            m.path = root.absolutePath
        }
        return null
    }

    private fun within(path: String, root: String): Boolean =
        path == root || path.startsWith(root + java.io.File.separator)
}
