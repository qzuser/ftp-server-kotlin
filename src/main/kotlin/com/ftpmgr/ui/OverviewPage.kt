package com.ftpmgr.ui
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.background

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ftpmgr.AppState
import com.ftpmgr.Perms
import com.moriafly.salt.ui.Card
import com.moriafly.salt.ui.Icon
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi

@OptIn(UnstableSaltUiApi::class)
@Composable
fun OverviewPage(state: AppState) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        PageHeader(
            state.section.value.title, state.section.value.subtitle,
            state.darkTheme.value, { state.toggleTheme() },
            actions = {
                StatusPill(
                    if (state.running.value) "服务运行中" else "服务已停止",
                    if (state.running.value) T.c("success") else T.c("subText")
                )
                CircleIconButton(Icons.Outlined.Refresh, "刷新地址", { state.refreshAddresses() })
            }
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            MetricCard("服务状态", if (state.running.value) "运行中" else "已停止",
                if (state.running.value) "端口 ${state.boundPort.value}" else "点击下方启动服务",
                if (state.running.value) Icons.Outlined.CheckCircle else Icons.Outlined.CloudOff,
                if (state.running.value) T.c("success") else T.c("subText"), Modifier.weight(1f))
            MetricCard("在线连接", "${state.sessions.size}", "当前活动会话",
                Icons.Outlined.CheckCircle, T.c("highlight"), Modifier.weight(1f))
            MetricCard("累计下载", state.humanBytes(state.config.value.downloadTotal), "历史传输总量",
                Icons.Outlined.CheckCircle, T.c("warning"), Modifier.weight(1f))
        }

        SectionCard("服务控制", "启动后局域网设备可通过下方地址连接（FTP 与 HTTP Web 界面同时启动）") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppButton(if (state.running.value) "停止服务" else "启动服务",
                    { if (state.running.value) state.stop() else state.start() })
                AppButton("重启服务", { state.restart() }, enabled = state.running.value)
            }
        Spacer(Modifier.height(10.dp))
        SubText(state.statusText.value)
        SubText(state.summaryText.value)
        }

        SectionCard("本机连接地址", "双击地址即可复制 · 对方在 WiFi 就用 WLAN 那行，网线就用“以太网”那行（两边要同网段）") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.addresses.forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(T.c("bg")).clickable { state.copyToClipboard(row.endpoint) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(row.adapter, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = T.c("text"))
                            SubText("${row.family} · ${row.ip}")
                            SubText("FTP：${row.endpoint}")
                            if (row.webEndpoint.isNotBlank()) {
                                SubText("Web：${row.webEndpoint}")
                            }
                        }
                        StatusPill(row.status, when (row.status) {
                            "可连接", "本机访问" -> T.c("success")
                            "未覆盖" -> T.c("subText")
                            "链路本地" -> T.c("warning")
                            else -> T.c("warning")
                        })
                        Spacer(Modifier.size(8.dp))
                        Icon(Icons.Outlined.ContentCopy, "复制", Modifier.size(16.dp), tint = T.c("subText"))
                    }
                }
                if (state.addresses.isEmpty()) SubText("未读取到网卡地址")
            }
        }

        SectionCard("用户概览", "共 ${state.config.value.users.size} 个账号") {
            state.config.value.users.take(5).forEach { u ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape)
                        .background(if (u.enabled) T.c("success") else T.c("subText")))
                    Spacer(Modifier.size(10.dp))
                    Text(u.name, Modifier.weight(1f), fontSize = 13.sp, color = T.c("text"))
                    SubText(u.mounts.joinToString { "/${it.alias}" })
                }
            }
        }
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
private fun MetricCard(
    label: String, value: String, detail: String, icon: ImageVector, tone: Color, modifier: Modifier
) {
    Card(modifier = modifier.height(120.dp), color = T.c("surface")) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, Modifier.size(16.dp), tint = tone)
                SubText(label)
            }
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = tone, maxLines = 1)
            SubText(detail)
        }
    }
}
