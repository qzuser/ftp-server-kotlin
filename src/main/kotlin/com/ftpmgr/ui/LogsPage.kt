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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ftpmgr.AppState
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi

@OptIn(UnstableSaltUiApi::class)
@Composable
fun LogsPage(state: AppState) {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageHeader(state.section.value.title, state.section.value.subtitle,
            state.darkTheme.value, { state.toggleTheme() },
            actions = {
                AppButton("清空日志", { state.logs.clear() })
            })
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(T.c("surface")).padding(14.dp)) {
            SelectionContainer {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    state.logs.forEach { line ->
                        Text(line, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                            color = T.c("text"))
                        Spacer(Modifier.height(3.dp))
                    }
                    if (state.logs.isEmpty()) SubText("暂无日志")
                }
            }
        }
    }
}
