// Launcher.cs —— FTP管理器-SaltUI 单文件启动器
// 逻辑：从嵌入资源 appimage.zip 解压到 %TEMP%\FTPManagerKotlin-<guid>，
// 设置 FTP_MANAGER_LAUNCHER 指向用户双击的原始 exe（供 appDir/开机自启用），
// 启动内层 FTP管理器.exe（jpackage 启动器），等待退出后清理临时目录。
// 注：多端口监听由 GatewayServer 原生实现（config.server.extraPorts），启动器不再做端口转发。
using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Windows.Forms;

static class Launcher
{
    [STAThread]
    static int Main()
    {
        try
        {
            string ownExe = Assembly.GetExecutingAssembly().Location;

            using (Stream stream = Assembly.GetExecutingAssembly().GetManifestResourceStream("appimage.zip"))
            {
                if (stream == null)
                {
                    MessageBox.Show("Embedded app image not found.", "FTP管理器",
                        MessageBoxButtons.OK, MessageBoxIcon.Error);
                    return 1;
                }

                string dir = Path.Combine(Path.GetTempPath(), "FTPManagerKotlin-" + Guid.NewGuid().ToString("N"));
                Directory.CreateDirectory(dir);
                using (ZipArchive archive = new ZipArchive(stream, ZipArchiveMode.Read))
                {
                    foreach (ZipArchiveEntry entry in archive.Entries)
                    {
                        if (string.IsNullOrEmpty(entry.Name)) continue;
                        string target = Path.Combine(dir,
                            entry.FullName.Replace('/', Path.DirectorySeparatorChar));
                        string parent = Path.GetDirectoryName(target);
                        if (!string.IsNullOrEmpty(parent)) Directory.CreateDirectory(parent);
                        entry.ExtractToFile(target, true);
                    }
                }

                string appExe = Path.Combine(dir, "FTP管理器.exe");
                if (!File.Exists(appExe))
                {
                    MessageBox.Show("FTP管理器.exe missing in image.", "FTP管理器",
                        MessageBoxButtons.OK, MessageBoxIcon.Error);
                    return 1;
                }

                ProcessStartInfo psi = new ProcessStartInfo();
                psi.FileName = appExe;
                psi.WorkingDirectory = dir;
                psi.UseShellExecute = false;
                // 用户实际双击的原始 exe 路径：appDir() 默认共享目录与开机自启动都指向这里
                psi.EnvironmentVariables["FTP_MANAGER_LAUNCHER"] = ownExe;
                psi.EnvironmentVariables["FTP_MANAGER_EXE"] = appExe;

                using (Process proc = Process.Start(psi))
                {
                    proc.WaitForExit();
                    int exit = proc.ExitCode;
                    try { Directory.Delete(dir, true); } catch { }
                    return exit;
                }
            }
        }
        catch (Exception ex)
        {
            MessageBox.Show(ex.ToString(), "FTP管理器", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
    }
}
