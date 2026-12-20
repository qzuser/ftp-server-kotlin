# FTP 管理器（Kotlin 版）

基于 Kotlin + Compose Multiplatform + SaltUI 的多用户 FTP 管理器，纯 JVM 实现，无第三方 FTP 库依赖。

## 核心特性

- **单端口复用**：FTP 与 HTTP Web 文件中心共用同一端口（默认 80），网关按协议自动识别，局域网设备直接访问
- **FTP 服务**：USER/PASS、PASV/EPSV 被动、PORT/EPRT 主动、LIST/MLSD/NLST、RETR/STOR/APPE/REST、DELE/RMD/MKD/RNFR/RNTO/SIZE/MDTM；虚拟目录隔离、逐目录 10 种权限、多用户、上传下载限速、会话与传输记录
- **HTTP Web 文件中心**：浏览器直接进文件界面，未登录默认用 Everyone 公共权限；登录后按账号权限上传/下载/预览/改名/删除/建目录；点文件名弹出内容预览（文本/图片）
- **Everyone 公共权限**：配置对所有人生效的目录与权限，与用户自身挂载同别名时用户优先
- **系统托盘**：关闭窗口（×）隐藏到右下角托盘（服务继续运行），双击恢复，右键“显示窗口/退出”，只有托盘退出才真正停服；原生 Unicode 菜单，中文不乱码
- **开机自启动**：写入 HKCU Run 键，指向用户实际双击的原始 EXE（单文件释放到临时目录也不会失效）
- **局域网开放**：监听 0.0.0.0，总览页列出所有网卡的 FTP/Web 地址，本机地址每 10 秒自动刷新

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

## 技术要点

- Kotlin 2.4.20 + Compose 1.12.2 + SaltUI 3.0.0，JVM Target 21
- JNA（Windows 原生 API）实现托盘图标与 Unicode 右键菜单，规避 AWT PopupMenu 中文乱码
- 服务端预渲染 Web 首页（内联身份与根目录数据），刷新无空壳闪烁
- 单文件 EXE：C# Launcher 内嵌 appimage.zip，运行时释放到临时目录，退出清理

## 编码注意事项

Windows + PowerShell 5.1 默认 ANSI(GB2312) 编码，用 `Invoke-RestMethod` 发含中文的 JSON 时必须显式转 UTF-8 字节，否则中文会变成 `???`。详见知识库条目。
