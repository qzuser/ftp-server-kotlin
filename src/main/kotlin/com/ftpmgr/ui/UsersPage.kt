package com.ftpmgr.ui
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.background

import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ftpmgr.AppState
import com.ftpmgr.ConfigStore
import com.ftpmgr.Mount
import com.ftpmgr.Passwords
import com.ftpmgr.Perms
import com.ftpmgr.User
import com.moriafly.salt.ui.Card
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi

@OptIn(UnstableSaltUiApi::class)
@Composable
fun UsersPage(state: AppState) {
    var editing by remember { mutableStateOf<Int?>(null) }
    var showDialog by remember { mutableStateOf(false) }
    var showEveryoneDialog by remember { mutableStateOf(false) }
    val cfg = state.config.value

    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageHeader(state.section.value.title, state.section.value.subtitle,
            state.darkTheme.value, { state.toggleTheme() },
            actions = {
                AppButton("一键匿名（只读）", {
                    var anon = cfg.users.firstOrNull { it.name == "anonymous" }
                    if (anon == null) {
                        anon = User(name = "anonymous", enabled = true,
                            mounts = mutableListOf(Mount(
                                alias = ConfigStore.appDir().name.ifEmpty { "共享文件" },
                                path = ConfigStore.appDir().absolutePath,
                                permissions = Perms.READONLY)))
                        cfg.users.add(anon)
                    }
                    anon.enabled = true; anon.passwordHash = ""
                    anon.mounts.forEach { it.permissions = Perms.READONLY }
                    state.triggerConfig(); state.saveConfig(); state.showToast("匿名用户已启用（只读）")
                })
                AppButton("添加用户", {
                    editing = null; showDialog = true
                })
            })

        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), color = T.c("surface")) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(9.dp).clip(CircleShape)
                                .background(if (cfg.everyone.enabled) T.c("highlight") else T.c("subText")))
                            Spacer(Modifier.size(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Everyone · 所有人", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = T.c("text"))
                                SubText(
                                    if (!cfg.everyone.enabled) "公共权限已停用"
                                    else cfg.everyone.mounts.joinToString { "/${it.alias} → ${it.path}（${Perms.text(it.permissions)}）" }
                                        .ifEmpty { "还没有公共目录，点编辑添加" }
                                )
                            }
                            StatusPill(if (cfg.everyone.enabled) "生效中" else "已停用",
                                if (cfg.everyone.enabled) T.c("highlight") else T.c("subText"))
                            Spacer(Modifier.size(8.dp))
                            AppButton("编辑", { showEveryoneDialog = true })
                        }
                    }
                }
            }
            itemsIndexed(cfg.users) { index, u ->
                Card(modifier = Modifier.fillMaxWidth(), color = T.c("surface")) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(9.dp).clip(CircleShape)
                                .background(if (u.enabled) T.c("success") else T.c("subText")))
                            Spacer(Modifier.size(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(u.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = T.c("text"))
                                SubText(u.mounts.joinToString { "/${it.alias} → ${it.path}" }
                                    .ifEmpty { "无共享目录" })
                            }
                            StatusPill(if (u.enabled) "启用" else "禁用",
                                if (u.enabled) T.c("success") else T.c("subText"))
                            Spacer(Modifier.size(8.dp))
                            AppButton("编辑", {
                                editing = index; showDialog = true
                            })
                            Spacer(Modifier.size(6.dp))
                            AppButton(if (u.enabled) "禁用" else "启用", {
                                u.enabled = !u.enabled; state.triggerConfig(); state.saveConfig()
                            })
                            Spacer(Modifier.size(6.dp))
                            AppButton("删除", {
                                cfg.users.removeAt(index); state.triggerConfig(); state.saveConfig()
                            })
                        }
                    }
                }
            }
        }
    }

    if (showDialog) {
        UserDialog(state, editing, onDismiss = { showDialog = false })
    }
    if (showEveryoneDialog) {
        EveryoneDialog(state, onDismiss = { showEveryoneDialog = false })
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
private fun EveryoneDialog(state: AppState, onDismiss: () -> Unit) {
    val cfg = state.config.value
    var enabled by remember { mutableStateOf(cfg.everyone.enabled) }
    val mounts = remember { cfg.everyone.mounts.map { it.copy() }.toMutableList() }
    var mountVersion by remember { mutableStateOf(0) }
    var mountEdit by remember { mutableStateOf<Int?>(null) }
    var showMountDialog by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.fillMaxWidth().height(520.dp), color = T.c("surface")) {
            Column(Modifier.fillMaxWidth().padding(20.dp).verticalScroll(rememberScrollState())) {
                Text("Everyone · 所有人", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = T.c("text"))
                Spacer(Modifier.height(4.dp))
                SubText("这里配置的目录与权限对全部用户生效（含匿名）；与用户自己的目录同别名时，以用户自己的配置为准。")
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CheckBox(enabled) { enabled = !enabled }
                    Spacer(Modifier.size(8.dp))
                    SubText("启用公共权限")
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("公共目录", fontWeight = FontWeight.SemiBold, color = T.c("text"), modifier = Modifier.weight(1f))
                    AppButton("添加目录", { mountEdit = null; showMountDialog = true })
                }
                mountVersion // 触发重组
                mounts.forEachIndexed { i, m ->
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(T.c("bg"))
                        .clickable { mountEdit = i; showMountDialog = true }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("/${m.alias}", fontSize = 13.sp, color = T.c("text"), fontWeight = FontWeight.Medium)
                            SubText("${m.path}  ·  ${Perms.text(m.permissions)}")
                        }
                        AppButton("编辑", { mountEdit = i; showMountDialog = true })
                        Spacer(Modifier.size(6.dp))
                        AppButton("移除", { mounts.removeAt(i); mountVersion++ })
                    }
                }
                if (mounts.isEmpty()) { Spacer(Modifier.height(8.dp)); SubText("暂无公共目录") }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppButton("保存", {
                        cfg.everyone.enabled = enabled
                        cfg.everyone.mounts = mounts.toMutableList()
                        state.triggerConfig(); state.saveConfig(); onDismiss()
                    })
                    AppButton("取消", onDismiss)
                }
            }
        }
    }

    if (showMountDialog) {
        MountDialog(
            existing = mountEdit?.let { mounts.getOrNull(it) },
            onSave = { m ->
                if (mountEdit != null && mountEdit!! < mounts.size) mounts[mountEdit!!] = m else mounts.add(m)
                mountVersion++
                showMountDialog = false
            },
            onDismiss = { showMountDialog = false }
        )
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
private fun UserDialog(state: AppState, editingIndex: Int?, onDismiss: () -> Unit) {
    val cfg = state.config.value
    val existing = editingIndex?.let { cfg.users.getOrNull(it) }
    var name by remember { mutableStateOf(existing?.name ?: nextUserName(cfg.users)) }
    var password by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }
    var download by remember { mutableStateOf((existing?.downloadKib ?: 0).toString()) }
    var upload by remember { mutableStateOf((existing?.uploadKib ?: 0).toString()) }
    var maxSessions by remember { mutableStateOf((existing?.maxSessions ?: 0).toString()) }
    val mounts = remember { (existing?.mounts?.map { it.copy() } ?: mutableListOf(
        Mount(alias = ConfigStore.appDir().name.ifEmpty { "共享文件" },
            path = ConfigStore.appDir().absolutePath, permissions = Perms.READONLY))).toMutableList() }
    var mountVersion by remember { mutableStateOf(0) }
    var mountEdit by remember { mutableStateOf<Int?>(null) }
    var showMountDialog by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.fillMaxWidth().height(560.dp), color = T.c("surface")) {
            Column(Modifier.fillMaxWidth().padding(20.dp).verticalScroll(rememberScrollState())) {
                Text(if (existing == null) "添加用户" else "编辑用户 · ${existing.name}",
                    fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = T.c("text"))
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { FormField(name, { name = it }, "用户名") }
                    Box(Modifier.weight(1f)) { FormField(password,
                        { password = it }, if (existing == null) "密码（匿名留空）" else "密码（留空保留）",
                        password = !showPassword) }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CheckBox(showPassword) { showPassword = !showPassword }
                    Spacer(Modifier.size(8.dp))
                    SubText(if (showPassword) "密码明文显示中" else "显示密码")
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CheckBox(enabled) { enabled = !enabled }
                    Spacer(Modifier.size(8.dp))
                    SubText("启用该用户")
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { FormField(download, { download = it }, "下载限速 KiB/s（0 不限）") }
                    Box(Modifier.weight(1f)) { FormField(upload, { upload = it }, "上传限速 KiB/s（0 不限）") }
                    Box(Modifier.weight(1f)) { FormField(maxSessions, { maxSessions = it }, "连接上限（0 不限）") }
                }
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("共享目录", fontWeight = FontWeight.SemiBold, color = T.c("text"), modifier = Modifier.weight(1f))
                    AppButton("添加目录", {
                        mountEdit = null; showMountDialog = true
                    })
                }
                mountVersion // 触发重组
                mounts.forEachIndexed { i, m ->
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(T.c("bg"))
                        .clickable { mountEdit = i; showMountDialog = true }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("/${m.alias}", fontSize = 13.sp, color = T.c("text"), fontWeight = FontWeight.Medium)
                            SubText("${m.path}  ·  ${Perms.text(m.permissions)}")
                        }
                        AppButton("编辑", { mountEdit = i; showMountDialog = true })
                        Spacer(Modifier.size(6.dp))
                        AppButton("移除", { mounts.removeAt(i); mountVersion++ })
                    }
                }
                if (error.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(error, color = T.c("error"), fontSize = 12.sp)
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppButton("保存用户", {
                        val n = name.trim()
                        if (n.isBlank()) { error = "用户名不能为空"; return@AppButton }
                        if (cfg.users.any { it.name == n && it != existing }) { error = "用户名已存在"; return@AppButton }
                        val dl = download.toIntOrNull()
                        val ul = upload.toIntOrNull()
                        val ms = maxSessions.toIntOrNull()
                        if (dl == null || ul == null || ms == null || dl < 0 || ul < 0 || ms < 0) {
                            error = "限速和连接数必须是非负整数（0 表示不限）"; return@AppButton
                        }
                        val u = User(
                            name = n, enabled = enabled, mounts = mounts,
                            downloadKib = dl, uploadKib = ul, maxSessions = ms,
                            passwordHash = if (password.isNotBlank()) Passwords.hash(password)
                                else (existing?.passwordHash ?: "")
                        )
                        val problem = com.ftpmgr.UserValidator.validate(u)
                        if (problem != null) { error = problem; return@AppButton }
                        if (editingIndex != null) cfg.users[editingIndex] = u else cfg.users.add(u)
                        state.triggerConfig(); state.saveConfig(); onDismiss()
                    })
                    AppButton("取消", onDismiss)
                }
            }
        }
    }

    if (showMountDialog) {
        MountDialog(
            existing = mountEdit?.let { mounts.getOrNull(it) },
            onSave = { m ->
                if (mountEdit != null && mountEdit!! < mounts.size) mounts[mountEdit!!] = m else mounts.add(m)
                mountVersion++
                showMountDialog = false
            },
            onDismiss = { showMountDialog = false }
        )
    }
}

@OptIn(UnstableSaltUiApi::class)
@Composable
private fun MountDialog(existing: Mount?, onSave: (Mount) -> Unit, onDismiss: () -> Unit) {
    var alias by remember { mutableStateOf(existing?.alias ?: "共享文件") }
    var path by remember { mutableStateOf(existing?.path ?: ConfigStore.appDir().absolutePath) }
    val selected = remember { (existing?.permissions ?: Perms.READONLY).toList().toMutableSet() }
    var version by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.fillMaxWidth().height(460.dp), color = T.c("surface")) {
            Column(Modifier.fillMaxWidth().padding(20.dp).verticalScroll(rememberScrollState())) {
                Text("共享目录与权限", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = T.c("text"))
                Spacer(Modifier.height(14.dp))
                FormField(alias, { alias = it }, "FTP 目录别名（如 /资料）")
                Spacer(Modifier.height(10.dp))
                FormField(path, { path = it }, "本地目录路径")
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("权限", fontWeight = FontWeight.SemiBold, color = T.c("text"), modifier = Modifier.weight(1f))
                    AppButton("只读", onClick = { selected.clear(); selected.addAll(Perms.READONLY.toList()); version++ })
                    Spacer(Modifier.size(6.dp))
                    AppButton("全部", onClick = { selected.clear(); selected.addAll(Perms.ALL.toList()); version++ })
                }
                Spacer(Modifier.height(10.dp))
                version
                Perms.LABELS.entries.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        pair.forEach { (key, label) ->
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                CheckBox(key in selected) {
                                    if (key in selected) selected.remove(key) else selected.add(key)
                                    version++
                                    Unit
                                }
                                Spacer(Modifier.size(8.dp))
                                SubText(label)
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                if (error.isNotBlank()) { Spacer(Modifier.height(6.dp)); Text(error, color = T.c("error"), fontSize = 12.sp) }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppButton("确定", {
                        if (alias.isBlank()) { error = "别名不能为空"; return@AppButton }
                        if (!java.io.File(path).isDirectory) { error = "本地目录不存在"; return@AppButton }
                        val permOrder = Perms.ALL.filter { it in selected }
                        onSave(Mount(alias.trim(), path.trim(), permOrder))
                    })
                    AppButton("取消", onDismiss)
                }
            }
        }
    }
}

private fun nextUserName(users: List<User>): String {
    var i = 1
    while (users.any { it.name == "user$i" }) i++
    return "user$i"
}
