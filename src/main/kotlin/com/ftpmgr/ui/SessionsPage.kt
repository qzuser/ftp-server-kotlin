package com.ftpmgr.ui
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.background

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ftpmgr.AppState
import com.moriafly.salt.ui.Icon
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi

@OptIn(UnstableSaltUiApi::class)
@Composable
fun SessionsPage(state: AppState) {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageHeader(state.section.value.title, state.section.value.subtitle,
            state.darkTheme.value, { state.toggleTheme() },
            actions = {
                StatusPill("${state.sessions.size} 个在线", T.c("highlight"))
                AppButton("断开全部", { state.sessions.toList().forEach { state.kick(it.id) } },
                    enabled = state.sessions.isNotEmpty())
            })
        if (state.sessions.isEmpty()) {
            EmptyHint("暂无在线连接", "启动服务并用 FTP 客户端连接后，会话会显示在这里")
        } else {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.sessions) { s ->
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(T.c("surface")).padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(34.dp).clip(CircleShape)
                                .background(T.c("highlight").copy(alpha = 0.13f)),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Person, null, Modifier.size(18.dp), tint = T.c("highlight"))
                            }
                            Spacer(Modifier.size(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(s.user, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = T.c("text"))
                                    StatusPill(s.state, if (s.file.isNotBlank()) T.c("highlight") else T.c("success"))
                                }
                                Spacer(Modifier.height(4.dp))
                                SubText("${s.ip}:${s.port}  ·  连接于 ${s.since}")
                                SubText("↑ ${state.humanBytes(s.up)}  ↓ ${state.humanBytes(s.down)}" +
                                    if (s.speed > 0) "  ·  ${state.humanBytes(s.speed)}/s" else "")
                                if (s.file.isNotBlank()) SubText("正在传输：${s.file}  ·  ${state.humanBytes(s.down + s.up)}")
                            }
                            AppButton("断开", { state.kick(s.id) })
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
fun EmptyHint(title: String, desc: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 80.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = T.c("text"))
            SubText(desc)
        }
    }
}
