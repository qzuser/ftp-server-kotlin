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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ftpmgr.AppState
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi
import java.io.File

@OptIn(UnstableSaltUiApi::class)
@Composable
fun HistoryPage(state: AppState) {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageHeader(state.section.value.title, state.section.value.subtitle,
            state.darkTheme.value, { state.toggleTheme() },
            actions = {
                AppButton("导出 JSON", { state.exportHistory() })
                AppButton("清空", {
                    state.config.value.history.clear()
                    state.triggerConfig(); state.saveConfig()
                })
            })
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatusPill("上传 ${state.humanBytes(state.config.value.uploadTotal)}", T.c("highlight"))
            StatusPill("下载 ${state.humanBytes(state.config.value.downloadTotal)}", T.c("success"))
            StatusPill("${state.config.value.history.size} 条记录", T.c("subText"))
        }
        if (state.config.value.history.isEmpty()) {
            EmptyHint("暂无传输记录", "上传下载完成后会记录在这里")
        } else {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(state.config.value.history) { rec ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(T.c("surface")).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        StatusPill(if (rec.direction == "upload") "上传" else "下载",
                            if (rec.direction == "upload") T.c("highlight") else T.c("success"))
                        Spacer(Modifier.size(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(rec.file, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = T.c("text"), maxLines = 1)
                            SubText("${rec.time}  ·  ${rec.user}  ·  ${rec.ip}")
                        }
                        Text(state.humanBytes(rec.bytes), fontSize = 13.sp, color = T.c("text"))
                        Spacer(Modifier.size(10.dp))
                        SubText(rec.status)
                    }
                }
            }
        }
    }
}
