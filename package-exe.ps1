# 重新打包单文件 EXE：更新 fat jar -> 重建 appimage.zip -> csc 嵌入 Launcher 资源
# 用法：在 ftp-kotlin 目录执行  .\package-exe.ps1
# 注意：覆盖根目录的 FTP管理器-SaltUI.exe 前，先关闭正在运行的旧实例
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

& .\gradlew.bat --offline fatJar
if ($LASTEXITCODE -ne 0) { throw 'fatJar failed' }

$appDir = Join-Path $root 'build\appimage\FTP管理器'
Copy-Item 'build\libs\ftp-manager-fat-1.0.0.jar' (Join-Path $appDir 'app\ftp-manager-fat-1.0.0.jar') -Force

$zip = Join-Path $root 'build\appimage.zip'
if (Test-Path $zip) { Remove-Item $zip -Force }
Add-Type -AssemblyName System.IO.Compression.FileSystem
[System.IO.Compression.ZipFile]::CreateFromDirectory(
    $appDir, $zip, [System.IO.Compression.CompressionLevel]::Optimal, $false)

$csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$out = Join-Path $root 'build\FTP管理器-SaltUI.exe'
& $csc /nologo /target:winexe /optimize+ /out:$out /win32icon:icons\app-icon.ico `
    /resource:build\appimage.zip,appimage.zip `
    /r:System.dll /r:System.Windows.Forms.dll /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll `
    build\Launcher.cs
if ($LASTEXITCODE -ne 0) { throw 'csc failed' }

$target = Join-Path (Split-Path $root -Parent) 'FTP管理器-SaltUI.exe'
Copy-Item $out $target -Force
Write-Host "已生成：$target ($((Get-Item $target).Length) 字节)"
