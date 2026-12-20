package com.ftpmgr.ui
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.background

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.ui.graphics.vector.ImageVector
import com.ftpmgr.AppState
import com.moriafly.salt.ui.Card
import com.moriafly.salt.ui.Icon
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi
import kotlinx.coroutines.delay

@OptIn(UnstableSaltUiApi::class)
@Composable
fun AppRoot(state: AppState) {
    state.toast.value?.let { msg ->
        LaunchedEffect(msg) {
            delay(2400)
            state.clearToast()
        }
    }
    Row(Modifier.fillMaxSize().background(T.c("bg"))) {
        Sidebar(state)
        Column(Modifier.weight(1f)) {
            Crossfade(targetState = state.section.value, animationSpec = tween(180), label = "page") { section ->
                when (section) {
                    AppState.Section.OVERVIEW -> OverviewPage(state)
                    AppState.Section.SESSIONS -> SessionsPage(state)
                    AppState.Section.USERS -> UsersPage(state)
                    AppState.Section.HISTORY -> HistoryPage(state)
                    AppState.Section.SETTINGS -> SettingsPage(state)
                    AppState.Section.LOGS -> LogsPage(state)
                }
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        state.toast.value?.let { msg ->
            Box(Modifier.padding(bottom = 28.dp).clip(RoundedCornerShape(50))
                .background(T.c("popup")).padding(horizontal = 20.dp, vertical = 11.dp)) {
                Text(msg, style = SaltTheme.textStyles.main, color = T.c("text"))
            }
        }
    }
}

private val sectionIcons: Map<AppState.Section, ImageVector> = mapOf(
    AppState.Section.OVERVIEW to Icons.Outlined.Article,
    AppState.Section.SESSIONS to Icons.Outlined.Cloud,
    AppState.Section.USERS to Icons.Outlined.People,
    AppState.Section.HISTORY to Icons.Outlined.History,
    AppState.Section.SETTINGS to Icons.Outlined.Settings,
    AppState.Section.LOGS to Icons.Outlined.Terminal
)

@OptIn(UnstableSaltUiApi::class)
@Composable
private fun Sidebar(state: AppState) {
    Column(Modifier.width(224.dp).fillMaxHeight().background(T.c("surface"))
        .padding(14.dp)) {
        // Brand
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
                .background(T.c("highlight").copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Folder, null, Modifier.size(20.dp), tint = T.c("highlight"))
            }
            Column(Modifier.weight(1f)) {
                Text("FTP 管理器", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = T.c("text"))
                SidebarSubText("多用户共享中心")
            }
        }
        Spacer(Modifier.height(6.dp))
        Divider()
        Spacer(Modifier.height(12.dp))
        SidebarSubText("工作台")
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(AppState.Section.entries) { section ->
                NavRow(section, state.section.value == section) { state.navigate(section) }
            }
        }
        // Status card
        Card(modifier = Modifier.fillMaxWidth().padding(top = 10.dp), color = T.c("bg")) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape)
                        .background(if (state.running.value) T.c("success") else T.c("subText")))
                    Text(if (state.running.value) "服务运行中" else "服务已停止",
                        style = SaltTheme.textStyles.sub,
                        color = if (state.running.value) T.c("success") else T.c("subText"))
                }
                SubText("在线 ${state.sessions.size}  ·  ${state.config.value.users.size} 个用户")
            }
        }
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
private fun NavRow(section: AppState.Section, active: Boolean, onClick: () -> Unit) {
    val bg = if (active) T.c("highlight").copy(alpha = 0.13f) else Color.Transparent
    val fg = if (active) T.c("highlight") else T.c("text")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(bg)
        .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(sectionIcons[section]!!, section.title, Modifier.size(18.dp), tint = fg)
        Text(section.title, Modifier.weight(1f), color = fg,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
private fun SidebarSubText(text: String) {
    Text(text, style = SaltTheme.textStyles.sub, color = T.c("subText"),
        fontSize = 12.sp)
}
