package com.ftpmgr

import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.ActionListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO

/**
 * Windows 右下角系统托盘：关闭窗口时隐藏窗口（任务栏无图标，服务继续运行），
 * 双击图标或菜单“显示窗口”恢复，菜单“退出”才真正停服并退出。
 */
object Tray {
    private var trayIcon: TrayIcon? = null
    private val installed = AtomicBoolean(false)
    var lastError: String = ""

    val supported: Boolean get() = try { SystemTray.isSupported() } catch (_: Exception) { false }

    /** 生成适合托盘的小尺寸不透明图标（Windows 托盘对 16/32 像素 ARGB 支持最好） */
    private fun trayImage(): Image {
        // 直接用代码画蓝色圆底 + 白色 FTP 字样，避免 png 缩放/解码导致托盘图标异常
        val size = 32
        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = java.awt.Color(47, 107, 255)
        g.fillRoundRect(0, 0, size, size, 8, 8)
        g.color = java.awt.Color.WHITE
        g.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 13)
        val fm = g.fontMetrics
        val s = "FTP"
        val x = (size - fm.stringWidth(s)) / 2
        val y = (size - fm.height) / 2 + fm.ascent
        g.drawString(s, x, y)
        g.dispose()
        return out
    }

    fun install(onShow: () -> Unit, onExit: () -> Unit) {
        if (!installed.compareAndSet(false, true) || !supported) {
            lastError = "系统托盘不支持或已安装"
            dumpDiag()
            return
        }
        try {
            val menu = PopupMenu("FTP 管理器")
            val show = MenuItem("显示窗口")
            show.addActionListener(ActionListener { onShow() })
            val exit = MenuItem("退出")
            exit.addActionListener(ActionListener { remove(); onExit() })
            menu.add(show)
            menu.addSeparator()
            menu.add(exit)

            val icon = TrayIcon(trayImage(), "FTP 管理器", menu)
            icon.isImageAutoSize = true
            icon.addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) { if (e.clickCount >= 2) onShow() }
            })
            SystemTray.getSystemTray().add(icon)
            trayIcon = icon
            lastError = ""
            dumpDiag()
        } catch (e: Exception) {
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            installed.set(false)
            dumpDiag()
        }
    }

    /** 写诊断文件，便于确认托盘是否 Install 成功（静态验证用） */
    private fun dumpDiag() {
        try {
            val f = java.io.File(System.getProperty("java.io.tmpdir"), "ftp_tray_diag.txt")
            f.writeText("supported=$supported installed=${installed.get()} error=$lastError time=${ConfigStore.now()}", Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun updateTooltip(text: String) {
        try { trayIcon?.toolTip = text } catch (_: Exception) {}
    }

    fun remove() {
        try { trayIcon?.let { SystemTray.getSystemTray().remove(it) } } catch (_: Exception) {}
        trayIcon = null
        installed.set(false)
    }
}
