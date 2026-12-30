# FTP 管理器（Kotlin 版）

基于 Kotlin + Compose Multiplatform + SaltUI 的多用户 FTP 管理器，纯 JVM 实现，无第三方 FTP 库依赖。

## 核心特性

- **单端口复用**：FTP 与 HTTP Web 文件中心共用同一端口（默认 80），网关按协议自动识别，局域网设备直接访问
- **多端口监听**：除主端口外可配置额外端口（如 2121、8021），每个端口的 FTP 与 Web 行为完全一致，都能完整进入；设置页直接填写，或改 `config.json` 的 `server.extraPorts`
- **网页新建文件 / 在线编辑**：Web 文件中心工具栏「＋ 新建文件」填文件名+内容直接落盘；每个文件行有「编辑」按钮在线改内容（走 `/api/upload`，权限位与上传一致）
- **FTP 服务**：USER/PASS、PASV/EPSV 被动、PORT/EPRT 主动、LIST/MLSD/NLST、RETR/STOR/APPE/REST、DELE/RMD/MKD/RNFR/RNTO/SIZE/MDTM；虚拟目录隔离、逐目录 10 种权限、多用户、上传下载限速、会话与传输记录
- **HTTP Web 文件中心**：浏览器直接进文件界面，未登录默认用 Everyone 公共权限；登录后按账号权限上传/下载/预览/改名/删除/建目录；点文件名弹出内容预览（文本/图片）
- **Everyone 公共权限**：配置对所有人生效的目录与权限，与用户自身挂载同别名时用户优先
- **系统托盘**：关闭窗口（×）隐藏到右下角托盘（服务继续运行），双击恢复，右键“显示窗口/退出”，只有托盘退出才真正停服；原生 Unicode 菜单，中文不乱码
- **开机自启动**：写入 HKCU Run 键，指向用户实际双击的原始 EXE（单文件释放到临时目录也不会失效）
- **局域网开放**：监听 0.0.0.0，总览页列出所有网卡的 FTP/Web 地址，本机地址每 10 秒自动刷新

## 快速开始

1. 从 Releases 下载单文件 `FTP管理器-SaltUI.exe`，双击运行。
2. 程序启动即自动开启服务并监听 `80` 端口（FTP 与 Web 共用）。
3. 浏览器打开 `http://<本机内网IP>:80/` 直接进入文件界面；未登录默认使用 Everyone 公共权限。
4. FTP 客户端连接 `ftp://<本机内网IP>:80`，可用匿名账号（只读）或在界面里创建的用户。
5. 关闭窗口会隐藏到右下角系统托盘，服务继续运行；双击托盘图标恢复，右键“退出”才真正关闭。

局域网地址可以从程序“总览”页复制（会列出所有网卡的 FTP/Web 地址）。首次使用建议在“用户与目录”里确认 Everyone 的共享目录与权限。

## 目录结构

```
src/main/kotlin/com/ftpmgr/
  Main.kt / AppState.kt      应用入口与全局状态
  FtpServer.kt               FTP 协议服务
  WebServer.kt               HTTP Web 文件中心
  GatewayServer.kt           协议识别网关（主端口 + 多端口监听）
  NativeTray.kt / Tray.kt    系统托盘（原生 Unicode / AWT 备用）
  AutoStart.kt               开机自启动
  ConfigStore.kt / Model.kt  配置持久化与数据模型
  ui/                        SaltUI 界面各页面
launcher/Launcher.cs         单文件 EXE 的 C# 启动器源码
src/main/resources/
  web/index.html             Web 文件中心前端
  app-icon.png / .ico        应用图标
package-exe.ps1              单文件 EXE 打包脚本
```

## 构建与运行

```powershell
# 开发运行
.\gradlew.bat run

# 协议自检（登录/列表/上传/下载/续传/权限隔离/EPSV/PORT/重启/Web API）
.\gradlew.bat selftest

# 打包单文件 EXE
.\package-exe.ps1
```

配置保存在 `%APPDATA%\FTP管理器\config.json`；默认共享目录为 EXE 所在目录。

## 多端口说明

设置页「监听设置」里新增了「多端口」输入框（逗号分隔，最多 16 个，不能与主端口重复）。
保存并重启服务后，每个端口都由网关同协议识别：FTP 客户端连 `ftp://IP:2121`、浏览器开
`http://IP:2121/` 均可正常进入；任一额外端口绑定失败时自动回退为只监听主端口，不影响启动。
自检脚本 `gradlew selftest` 覆盖了多端口场景（额外端口 FTP 问候/登录/下载 + HTTP 首页/列表）。

## 技术要点

- Kotlin 2.4.20 + Compose 1.12.2 + SaltUI 3.0.0，JVM Target 21
- JNA（Windows 原生 API）实现托盘图标与 Unicode 右键菜单，规避 AWT PopupMenu 中文乱码
- 服务端预渲染 Web 首页（内联身份与根目录数据），刷新无空壳闪烁
- 单文件 EXE：C# Launcher 内嵌 appimage.zip，运行时释放到临时目录，退出清理
- 启动器通过 `FTP_MANAGER_LAUNCHER` 环境变量把"用户实际双击的 exe 路径"传给主程序（默认共享目录与开机自启动用）

## 编码注意事项

Windows + PowerShell 5.1 默认 ANSI(GB2312) 编码，用 `Invoke-RestMethod` 发含中文的 JSON 时必须显式转 UTF-8 字节，否则中文会变成 `???`。详见知识库条目。
