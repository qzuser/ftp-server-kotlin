package com.ftpmgr

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.ftpmgr.ui.AppRoot
import com.moriafly.salt.ui.SaltConfigs
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.UnstableSaltUiApi
import com.moriafly.salt.ui.window.DesktopCaptionBar
import com.moriafly.salt.ui.window.SaltWindow
import com.moriafly.salt.ui.window.SaltWindowBackgroundType
import com.moriafly.salt.ui.window.SaltWindowProperties

/** 通过标题找到底层 AWT 窗口，供关闭按钮/托盘隐藏与恢复窗口 */
private fun findAppWindow(): java.awt.Frame? =
    java.awt.Frame.getFrames().firstOrNull { it.title.contains("FTP 管理器") }

@OptIn(ExperimentalComposeUiApi::class, UnstableSaltUiApi::class)
fun main() {
    // 让配置/默认共享目录以 exe 所在目录为基准
    val exe = System.getProperty("com.ftpmgr.exe")
    if (exe.isNullOrBlank()) {
        System.setProperty("com.ftpmgr.exe", System.getProperty("java.class.path")
            .split(java.io.File.pathSeparator).firstOrNull() ?: "")
    }
    application {
        val state = remember { AppState() }
        val appIcon = painterResource("app-icon.png")
        val windowState = rememberWindowState(
            size = DpSize(1280.dp, 820.dp),
            position = WindowPosition.Aligned(Alignment.Center)
        )
        SaltTheme(configs = SaltConfigs.default(isDarkTheme = state.darkTheme.value)) {
            SaltWindow(
                onCloseRequest = {
                    // 托盘图标就绪时才最小化到托盘；否则真退出，避免窗口消失却无托盘可恢复
                    if (NativeTray.isInstalled) {
                        findAppWindow()?.isVisible = false
                        state.addLog("窗口已隐藏到系统托盘，双击托盘图标恢复，右键退出才关闭服务")
                    } else {
                        NativeTray.remove()
                        state.shutdown(); exitApplication()
                    }
                },
                state = windowState,
                title = "FTP 管理器 · 多用户共享中心",
                icon = appIcon,
                resizable = true,
                properties = SaltWindowProperties.default(
                    captionButtonIsDarkTheme = state.darkTheme.value,
                    backgroundType = when {
                        SaltWindowBackgroundType.Mica.isSupported() -> SaltWindowBackgroundType.Mica
                        SaltWindowBackgroundType.Vibrancy.isSupported() -> SaltWindowBackgroundType.Vibrancy
                        else -> SaltWindowBackgroundType.None
                    },
                    backgroundIsDarkTheme = state.darkTheme.value
                )
            ) {
                LaunchedEffect(Unit) {
                    NativeTray.install(
                        onShow = { findAppWindow()?.isVisible = true },
                        onExit = { state.shutdown(); exitApplication() }
                    )
                }
                LaunchedEffect(state.running.value, state.statusText.value) {
                    NativeTray.updateTooltip(
                        if (state.running.value) "FTP 管理器 · 运行中\n${state.statusText.value}"
                        else "FTP 管理器 · 已停止"
                    )
                }

                androidx.compose.runtime.DisposableEffect(Unit) {
                    onDispose { NativeTray.remove() }
                }
                AppRoot(state)
                DesktopCaptionBar {}
                com.moriafly.salt.ui.window.CaptionBarHitTest()
            }
        }
    }
}
