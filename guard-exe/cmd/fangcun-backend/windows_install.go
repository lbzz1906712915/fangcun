//go:build windows

package main

import (
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"

	"fangcun-guard/internal/embedded"
	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/platform"
)

const taskName = "FangcunGuard"

func programDir() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_PROGRAM_DIR")); v != "" {
		return v
	}
	local := strings.TrimSpace(os.Getenv("LOCALAPPDATA"))
	if local == "" {
		home, _ := os.UserHomeDir()
		local = filepath.Join(home, "AppData", "Local")
	}
	return filepath.Join(local, "Programs", "FangcunGuard")
}

func currentExe() string {
	exe, err := os.Executable()
	if err != nil {
		return ""
	}
	if real, err := filepath.EvalSymlinks(exe); err == nil {
		return real
	}
	return exe
}

func samePath(a, b string) bool {
	ca, _ := filepath.Abs(a)
	cb, _ := filepath.Abs(b)
	return strings.EqualFold(filepath.Clean(ca), filepath.Clean(cb))
}

func installLog(msg string) {
	p := kernel.DefaultPaths()
	_ = os.MkdirAll(p.LogsDir, 0o755)
	if f, err := os.OpenFile(filepath.Join(p.LogsDir, "install.log"), os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644); err == nil {
		_, _ = fmt.Fprintf(f, "%s %s\n", time.Now().Format("2006-01-02 15:04:05"), msg)
		_ = f.Close()
	}
}

// windowsEarlyInstall 处理 Windows 的安装入口：用户双击下载下来的 EXE，或旧版更新器以
// `install` 参数拉起新包时，先安装到 ProgramDir 再退出，让进程从安装位置常驻。
func windowsEarlyInstall(args []string) (bool, int) {
	if len(args) > 0 && args[0] == "install" {
		return true, cmdInstallWindows()
	}
	if len(args) == 0 {
		target := filepath.Join(programDir(), "FangcunGuard.exe")
		if !samePath(currentExe(), target) {
			return true, cmdInstallWindows()
		}
	}
	return false, 0
}

func cmdInstallWindows() int {
	p := kernel.DefaultPaths()
	if err := p.Ensure(); err != nil {
		return 1
	}
	if err := embedded.Extract(); err != nil {
		installLog("准备内嵌资源失败: " + err.Error())
	}
	dir := programDir()
	_ = os.MkdirAll(dir, 0o755)
	target := filepath.Join(dir, "FangcunGuard.exe")
	cur := currentExe()
	esc := platform.SingleQuoted
	// 先停旧任务与安装目录里正在运行的旧进程（不杀当前安装器自己）。
	stopScript := fmt.Sprintf(`$ErrorActionPreference = 'SilentlyContinue'
Stop-ScheduledTask -TaskName 'FangcunGuard'
$cur = %d
$roots = @('%s', '%s')
Get-CimInstance Win32_Process | ForEach-Object {
    $proc = $_
    if ($proc.ProcessId -eq $cur -or -not $proc.ExecutablePath) { return }
    foreach ($root in $roots) {
        if ($proc.ExecutablePath.StartsWith($root, [StringComparison]::OrdinalIgnoreCase)) {
            Stop-Process -Id $proc.ProcessId -Force -ErrorAction SilentlyContinue
            break
        }
    }
}
Start-Sleep -Milliseconds 500
`, os.Getpid(), esc(dir), esc(p.DataDir))
	if err := platform.RunPowerShellHidden(stopScript); err != nil {
		installLog("停止旧进程失败: " + err.Error())
	}
	if !samePath(cur, target) {
		if err := copySelfWithRetry(cur, target); err != nil {
			installLog("复制程序失败: " + err.Error())
			return 1
		}
	}
	// 清理旧副本和更新目录。
	_ = os.Remove(target + ".old")
	_ = os.RemoveAll(p.UpdateDir)
	_ = os.RemoveAll(filepath.Join(p.DataDir, "tmp"))

	// 桌面与开始菜单快捷方式（与旧版同名，覆盖即可）。
	shortcutScript := fmt.Sprintf(`$ErrorActionPreference = 'SilentlyContinue'
$ws = New-Object -ComObject WScript.Shell
$dirs = @([Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('Programs'))
foreach ($d in $dirs) {
    if (-not $d) { continue }
    $old = Join-Path $d '方寸守护.lnk'
    if (Test-Path $old) { Remove-Item $old -Force -ErrorAction SilentlyContinue }
    $lnk = $ws.CreateShortcut((Join-Path $d '方寸.lnk'))
    $lnk.TargetPath = '%s'
    $lnk.WorkingDirectory = '%s'
    $lnk.IconLocation = '%s,0'
    $lnk.Description = '方寸'
    $lnk.Save()
}
`, esc(target), esc(dir), esc(target))
	_ = platform.RunPowerShellHidden(shortcutScript)

	taskScript := fmt.Sprintf(`$ErrorActionPreference = 'Stop'
$TaskName = 'FangcunGuard'
$Exe = '%s'
$WorkDir = '%s'
$old = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
if ($old) {
    Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    Start-Sleep -Milliseconds 300
}
$action = New-ScheduledTaskAction -Execute $Exe -Argument 'run' -WorkingDirectory $WorkDir
$trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
$settings = New-ScheduledTaskSettingsSet -Hidden -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit ([TimeSpan]::Zero) -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1)
$principal = New-ScheduledTaskPrincipal -UserId "$env:USERDOMAIN\$env:USERNAME" -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Settings $settings -Principal $principal -Force | Out-Null
Start-ScheduledTask -TaskName $TaskName
`, esc(target), esc(dir))
	if err := platform.RunPowerShellHidden(taskScript); err != nil {
		installLog("注册计划任务失败: " + err.Error())
		return 1
	}
	installLog("安装完成: " + target)
	// 安装器如果是从 update 目录运行的，退出后让新进程清掉临时更新目录。
	if !samePath(cur, target) && strings.Contains(strings.ToLower(cur), strings.ToLower(p.UpdateDir)) {
		parent := filepath.Dir(cur)
		platform.StartPowerShellDetached(fmt.Sprintf("Start-Sleep -Seconds 3\nRemove-Item -Recurse -Force '%s' -ErrorAction SilentlyContinue\n", esc(parent)))
	}
	return 0
}

func copySelfWithRetry(src, target string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	tmp := target + ".new"
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		_ = out.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	_ = os.Remove(target + ".old")
	_ = os.Rename(target, target+".old")
	var renameErr error
	for i := 0; i < 20; i++ {
		if renameErr = os.Rename(tmp, target); renameErr == nil {
			_ = os.Remove(target + ".old")
			return nil
		}
		time.Sleep(500 * time.Millisecond)
	}
	_ = os.Remove(tmp)
	return renameErr
}

func windowsUninstall(args []string) int {
	purge := true
	for _, a := range args {
		if a == "--keep-data" {
			purge = false
		}
	}
	p := kernel.DefaultPaths()
	dir := programDir()
	esc := platform.SingleQuoted
	delData := ""
	if purge {
		delData = fmt.Sprintf("Remove-Item -Recurse -Force '%s' -ErrorAction SilentlyContinue\n", esc(p.DataDir))
	}
	script := fmt.Sprintf(`$ErrorActionPreference = 'SilentlyContinue'
Stop-ScheduledTask -TaskName 'FangcunGuard'
Unregister-ScheduledTask -TaskName 'FangcunGuard' -Confirm:$false
$cur = %d
while (Get-Process -Id $cur -ErrorAction SilentlyContinue) { Start-Sleep -Milliseconds 200 }
$roots = @('%s', '%s')
Get-CimInstance Win32_Process | ForEach-Object {
    $proc = $_
    if (-not $proc.ExecutablePath) { return }
    foreach ($root in $roots) {
        if ($proc.ExecutablePath.StartsWith($root, [StringComparison]::OrdinalIgnoreCase)) {
            Stop-Process -Id $proc.ProcessId -Force -ErrorAction SilentlyContinue
            break
        }
    }
}
$ws = New-Object -ComObject WScript.Shell
$dirs = @([Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('Programs'))
foreach ($d in $dirs) {
    if ($d) {
        Remove-Item (Join-Path $d '方寸.lnk') -Force -ErrorAction SilentlyContinue
        Remove-Item (Join-Path $d '方寸守护.lnk') -Force -ErrorAction SilentlyContinue
    }
}
Start-Sleep -Milliseconds 300
Remove-Item -Recurse -Force '%s' -ErrorAction SilentlyContinue
%s`, os.Getpid(), esc(dir), esc(p.DataDir), esc(dir), delData)
	platform.StartPowerShellDetached(script)
	fmt.Println("uninstalled")
	return 0
}

var _ = exec.Command
