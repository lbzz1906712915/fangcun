//go:build windows

package platform

import (
	"encoding/base64"
	"os/exec"
	"path/filepath"
	"strings"
	"unicode/utf16"
)

// SingleQuoted 转义 PowerShell 单引号字符串里的内容。
func SingleQuoted(s string) string {
	return strings.ReplaceAll(s, "'", "''")
}

func encodePowerShell(script string) string {
	u16 := utf16.Encode([]rune(script))
	b := make([]byte, len(u16)*2)
	for i, v := range u16 {
		b[i*2] = byte(v)
		b[i*2+1] = byte(v >> 8)
	}
	return base64.StdEncoding.EncodeToString(b)
}

func powershellCommand(script string) *exec.Cmd {
	cmd := exec.Command("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
		"-EncodedCommand", encodePowerShell(script))
	HideConsole(cmd)
	return cmd
}

// RunPowerShellHidden 同步执行一段 PowerShell，子进程不弹窗。
func RunPowerShellHidden(script string) error {
	return powershellCommand(script).Run()
}

// StartPowerShellDetached 后台执行一段 PowerShell，不等待结束；子进程独立于父进程存在。
func StartPowerShellDetached(script string) {
	cmd := powershellCommand(script)
	_ = cmd.Start()
}

const scheduledTaskName = "FangcunGuard"

func autostartScript(exe, workDir string, enabled bool) string {
	esc := SingleQuoted
	if !enabled {
		return `$ErrorActionPreference = 'SilentlyContinue'
Stop-ScheduledTask -TaskName 'FangcunGuard'
Unregister-ScheduledTask -TaskName 'FangcunGuard' -Confirm:$false
`
	}
	if workDir == "" {
		workDir = filepath.Dir(exe)
	}
	return `$ErrorActionPreference = 'Stop'
$TaskName = 'FangcunGuard'
$Exe = '` + esc(exe) + `'
$WorkDir = '` + esc(workDir) + `'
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
`
}

func SetAutostart(enabled bool, exe string) error {
	if enabled && exe == "" {
		return exec.ErrNotFound
	}
	return RunPowerShellHidden(autostartScript(exe, "", enabled))
}

func AutostartStatus(exe string) (bool, string) {
	cmd := exec.Command("schtasks", "/Query", "/TN", scheduledTaskName)
	HideConsole(cmd)
	if err := cmd.Run(); err != nil {
		return false, "未开启开机自启"
	}
	return true, "已登记计划任务 FangcunGuard"
}
