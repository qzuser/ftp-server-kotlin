package com.ftpmgr.ui
import androidx.compose.foundation.layout.ColumnScope

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ftpmgr.AppState

@OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)
@Composable
fun SettingsPage(state: AppState) {
    val s = state.config.value.server
    var host by remember { mutableStateOf(s.host) }
    var port by remember { mutableStateOf(s.port.toString()) }
    var extraPorts by remember { mutableStateOf(s.extraPorts.joinToString(",")) }
    var webEnabled by remember { mutableStateOf(s.webEnabled) }
    var maxConn by remember { mutableStateOf(s.maxConnections.toString()) }
    var maxIp by remember { mutableStateOf(s.maxPerIp.toString()) }
    var pStart by remember { mutableStateOf(s.passiveStart.toString()) }
    var pEnd by remember { mutableStateOf(s.passiveEnd.toString()) }
    var publicIp by remember { mutableStateOf(s.publicIp) }
    var refresh by remember { mutableStateOf(s.refreshMs.toString()) }
    var autoStart by remember { mutableStateOf(com.ftpmgr.AutoStart.isEnabled()) }
    var err by remember { mutableStateOf("") }

    // 校验并把表单写回配置；返回是否成功
    val applyForm: () -> Boolean = {
        val p = port.toIntOrNull()
        val ps = pStart.toIntOrNull()
        val pe = pEnd.toIntOrNull()
        val rawExtra = extraPorts.split(",", "，", " ", ";", "；")
            .map { it.trim() }.filter { it.isNotEmpty() }
        val extras = rawExtra.mapNotNull { it.toIntOrNull() }
        when {
            host.isBlank() || p == null || p !in 1..65535 -> {
                err = "监听地址或端口无效"; false
            }
            rawExtra.any { it.toIntOrNull() == null } -> {
                err = "多端口里包含无效数字"; false
            }
            extras.any { it !in 1..65535 } -> {
                err = "多端口必须在 1..65535 之间"; false
            }
            extras.any { it == p } -> {
                err = "多端口不能与主端口重复"; false
            }
            ps == null || pe == null || ps < 1024 || pe > 65535 || ps > pe -> {
                err = "被动端口范围无效"; false
            }
            p in ps..pe -> {
                err = "FTP 监听端口不能位于被动端口范围内"; false
            }
            (maxConn.toIntOrNull() ?: 100) < 2 || (maxIp.toIntOrNull() ?: 10) < 1 -> {
                err = "总连接数至少 2，单 IP 至少 1"; false
            }
            extras.distinct().size > 16 -> {
                err = "多端口最多 16 个"; false
            }
            else -> {
            s.host = host.trim(); s.port = p
            s.extraPorts = extras.distinct().toMutableList()
            s.webEnabled = webEnabled
            s.maxConnections = maxConn.toIntOrNull() ?: 100
            s.maxPerIp = maxIp.toIntOrNull() ?: 10
            s.passiveStart = ps; s.passiveEnd = pe
            s.publicIp = publicIp.trim()
            s.refreshMs = (refresh.toIntOrNull() ?: 1000).coerceIn(500, 60000)
            err = ""
            true
        }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageHeader(state.section.value.title, state.section.value.subtitle,
            state.darkTheme.value, { state.toggleTheme() })

        SectionCard("监听设置", "0.0.0.0 表示监听全部 IPv4 网卡") {
            val localOnly = host.trim() in listOf("127.0.0.1", "localhost", "::1")
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                CheckBox(checked = !localOnly) {
                    host = if (localOnly) "0.0.0.0" else "127.0.0.1"
                }
                Spacer(Modifier.width(8.dp))
                SubText(if (localOnly) "当前仅本机可连（127.0.0.1）；勾选“对内网开放”允许局域网设备连接"
                    else "已对内网开放：监听全部网卡（0.0.0.0），局域网设备可用本机内网 IP 连接")
            }
            Spacer(Modifier.height(10.dp))
            FormField(host, { host = it }, "监听地址（高级：可填指定网卡 IP）")
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f)) { FormField(port, { port = it }, "FTP 端口") }
                Box(Modifier.weight(1f)) { FormField(publicIp, { publicIp = it }, "NAT 公网地址（可留空）") }
            }
            Spacer(Modifier.height(10.dp))
            FormField(extraPorts, { extraPorts = it }, "多端口（可选，逗号分隔，如 2121,8021；每个端口 FTP/Web 都能进入）")
        }

        SectionCard("HTTP Web 界面", "与 FTP 共用所有监听端口：浏览器打开 http://<本机内网IP>:$port 即可；未登录默认用 Everyone 公共权限") {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                CheckBox(webEnabled) { webEnabled = !webEnabled }
                Spacer(Modifier.width(8.dp))
                SubText(if (webEnabled) "已启用：与 FTP 共用端口 ${port.ifBlank { "2121" }}（不用单独开 Web 端口）"
                    else "已停用 Web 界面（仅保留 FTP 服务）")
            }
        }

        SectionCard("连接限制", "0 表示不限；pyftpdlib 风格的被动传输需预留连接数") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f)) { FormField(maxConn, { maxConn = it }, "总连接上限") }
                Box(Modifier.weight(1f)) { FormField(maxIp, { maxIp = it }, "单 IP 连接上限") }
                Box(Modifier.weight(1f)) { FormField(refresh, { refresh = it }, "刷新间隔（毫秒）") }
            }
        }

        SectionCard("被动模式端口范围", "跨路由器连接时需要放行这段端口") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f)) { FormField(pStart, { pStart = it }, "起始端口") }
                Box(Modifier.weight(1f)) { FormField(pEnd, { pEnd = it }, "结束端口") }
            }
        }

        SectionCard("开机与后台", "开机自启动 + 关闭窗口最小化到右下角托盘，服务继续运行") {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                CheckBox(autoStart) {
                    val want = !autoStart
                    com.ftpmgr.AutoStart.setEnabled(want).fold(
                        onSuccess = { msg -> autoStart = want; state.showToast(msg) },
                        onFailure = { e -> state.showToast(e.message ?: "设置失败") }
                    )
                }
                Spacer(Modifier.width(8.dp))
                SubText(if (autoStart) "已开启开机自启动（登录 Windows 后自动运行并启动服务）"
                    else "未开启开机自启动")
            }
            Spacer(Modifier.height(8.dp))
            SubText("关闭窗口会最小化到系统托盘（右下角），双击托盘图标恢复；托盘菜单“退出”才真正停止服务。")
        }

        if (err.isNotBlank()) com.moriafly.salt.ui.Text(err, color = T.c("error"))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppButton("保存设置", {
                if (applyForm()) {
                    state.triggerConfig(); state.saveConfig(); state.refreshAddresses()
                }
            })
            AppButton("保存并重启服务", {
                if (applyForm()) {
                    if (state.running.value) state.stop()
                    state.triggerConfig(); state.saveConfig(); state.start()
                }
            })
        }

        Spacer(Modifier.height(8.dp))
        SubText("配置位置：${com.ftpmgr.ConfigStore.path().absolutePath}")
        SubText("FTP 为明文协议，请在可信网络使用。")
    }
}
