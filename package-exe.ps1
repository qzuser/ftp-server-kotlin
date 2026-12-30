# 重新打包单文件 EXE：gradle fatJar -> 复用现成 app-image（换 fat jar）-> 组装 appimage.zip -> csc 嵌入启动器
# 用法：在仓库目录执行  .\package-exe.ps1 [-BaseImage <app-image 目录 | FTP管理器-SaltUI.exe>]
# 注意：覆盖上级目录的 FTP管理器-SaltUI.exe 前，先关闭正在运行的旧实例
# 说明：Kotlin 源码改动全部打进 fat jar（web/index.html 资源 + class），
#       app-image 里的 runtime / jpackage 启动器 / cfg 与源码无关，可直接复用，
#       因此不需要每次跑 jpackage（那一步还要联网下 WiX，常被网络卡死）。
param(
    [string]$BaseImage = ""
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

if (-not $env:JAVA_HOME) { $env:JAVA_HOME = 'D:\Java\jdk-21' }

Write-Host '[1/5] gradle fatJar ...'
& .\gradlew.bat fatJar
if ($LASTEXITCODE -ne 0) { throw 'fatJar failed' }
$fatJar = Join-Path $root 'build\libs\ftp-manager-fat-1.0.0.jar'

Add-Type -AssemblyName System.IO.Compression.FileSystem

# ---------- 定位基础 app-image ----------
$jpAppDir = $null
if ($BaseImage -ne "" -and (Test-Path $BaseImage)) {
    if ((Get-Item $BaseImage).PSIsContainer) { $jpAppDir = $BaseImage }
    else {
        # 从单文件 exe 里抽出嵌入的 appimage.zip
        Write-Host "从 exe 提取 app-image：$BaseImage"
        $asm = [System.Reflection.Assembly]::LoadFile((Resolve-Path $BaseImage))
        $stream = $asm.GetManifestResourceStream('appimage.zip')
        if ($null -eq $stream) { throw 'exe 里没有 appimage.zip 资源' }
        $extractDir = Join-Path $root 'build\baseimage'
        if (Test-Path $extractDir) { Remove-Item $extractDir -Recurse -Force }
        $za = New-Object System.IO.Compression.ZipArchive($stream, [System.IO.Compression.ZipArchiveMode]::Read)
        [System.IO.Compression.ZipFileExtensions]::ExtractToDirectory($za, $extractDir)
        $za.Dispose(); $stream.Close()
        $jpAppDir = $extractDir
    }
}
if ($null -eq $jpAppDir) {
    # 默认：最近修改过的释放目录（正在运行或残留在 %TEMP%）
    $cand = Get-ChildItem "$env:LOCALAPPDATA\Temp\FTPManagerKotlin-*" -Directory -ErrorAction SilentlyContinue |
        Where-Object { Test-Path (Join-Path $_.FullName 'app\FTP管理器.cfg') } |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($cand) { $jpAppDir = $cand.FullName }
}
if ($null -eq $jpAppDir -or -not (Test-Path (Join-Path $jpAppDir 'app'))) {
    throw '找不到基础 app-image（用 -BaseImage 指定目录或旧版 exe）'
}
Write-Host "基础 app-image：$jpAppDir"

Write-Host '[2/5] 更新 fat jar ...'
Copy-Item $fatJar (Join-Path $jpAppDir 'app\ftp-manager-fat-1.0.0.jar') -Force

Write-Host '[3/5] 打包 appimage.zip ...'
$zip = Join-Path $root 'build\appimage.zip'
if (Test-Path $zip) { Remove-Item $zip -Force }
[System.IO.Compression.ZipFile]::CreateFromDirectory(
    $jpAppDir, $zip, [System.IO.Compression.CompressionLevel]::Optimal, $false)

Write-Host '[4/5] csc 编译单文件启动器 ...'
$csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$out = Join-Path $root 'build\FTP管理器-SaltUI.exe'
& $csc /nologo /target:winexe /optimize+ /out:$out /win32icon:icons\app-icon.ico `
    /resource:build\appimage.zip,appimage.zip `
    /r:System.dll /r:System.Windows.Forms.dll /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll `
    launcher\Launcher.cs
if ($LASTEXITCODE -ne 0) { throw 'csc failed' }

Write-Host '[5/5] 部署到上级目录 ...'
$target = Join-Path (Split-Path $root -Parent) 'FTP管理器-SaltUI.exe'
Copy-Item $out $target -Force
Write-Host "已生成：$target ($((Get-Item $target).Length) 字节)"
