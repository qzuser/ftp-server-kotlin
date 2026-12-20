package com.ftpmgr

import java.io.File

/**
 * Windows 开机自启动（HKCU Run 键）。
 * 关键点：单文件 EXE 每次释放到临时目录，路径会变；自启动必须指向用户实际双击的原始 EXE，
 * 也就是 Launcher 通过 FTP_MANAGER_LAUNCHER 传进来的路径，而不是临时目录里的那份。
 */
object AutoStart {
    private const val RUN_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val VALUE_NAME = "FTP管理器"

    /** 原始启动入口（用户双击的 exe）；开发模式下退回 classpath 首项 */
    fun launcher(): String {
        val env = System.getenv("FTP_MANAGER_LAUNCHER")
        if (!env.isNullOrBlank()) return env
        val prop = System.getProperty("com.ftpmgr.exe")
        if (!prop.isNullOrBlank()) return prop
        val first = System.getProperty("java.class.path")
            ?.split(File.pathSeparator)?.firstOrNull().orEmpty()
        return if (first.isBlank()) "" else File(first).absolutePath
    }

    private fun run(vararg args: String): Pair<Int, String> = try {
        val p = ProcessBuilder(*args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader(Charsets.UTF_8).readText()
        p.waitFor() to out
    } catch (e: Exception) {
        -1 to (e.message ?: "")
    }

    fun isEnabled(): Boolean {
        if (System.getProperty("os.name").lowercase().contains("windows").not()) return false
        val (code, _) = run("reg", "query", RUN_KEY, "/v", VALUE_NAME)
        return code == 0
    }

    fun setEnabled(enable: Boolean): Result<String> {
        if (!System.getProperty("os.name").lowercase().contains("windows"))
            return Result.failure(RuntimeException("仅 Windows 支持开机自启动"))
        val exe = launcher()
        if (enable) {
            if (exe.isBlank() || !File(exe).exists())
                return Result.failure(RuntimeException("找不到原始启动程序，无法设置自启动"))
            val quoted = "\"$exe\""
            val (code, out) = run("reg", "add", RUN_KEY, "/v", VALUE_NAME, "/t", "REG_SZ", "/d", quoted, "/f")
            return if (code == 0) Result.success("已开启开机自启动：$exe")
            else Result.failure(RuntimeException("写入自启动失败：$out"))
        } else {
            val (code, out) = run("reg", "delete", RUN_KEY, "/v", VALUE_NAME, "/f")
            return if (code == 0) Result.success("已关闭开机自启动")
            else Result.failure(RuntimeException("取消自启动失败：$out"))
        }
    }
}
