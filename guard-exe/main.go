package main

import (
	"encoding/base64"
	"fmt"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
	"unicode/utf16"
)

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

func runHiddenPowerShell(script string, logPath string) error {
	// 每次用独立文件名：安装器与 run 会并发清理，共用 task-install.ps1 会被对方删掉导致 -File 找不到。
	seq := time.Now().UnixNano()
	ps1 := filepath.Join(appPaths().TmpDir, fmt.Sprintf("task-install-%d-%d.ps1", os.Getpid(), seq))
	if err := os.WriteFile(ps1, append([]byte{0xEF, 0xBB, 0xBF}, []byte(script)...), 0o644); err != nil {
		return err
	}
	var out *os.File
	if logPath != "" {
		out, _ = os.OpenFile(logPath, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
	}
	args := []string{"-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", ps1}
	cmd := exec.Command("powershell.exe", args...)
	if out != nil {
		cmd.Stdout = out
		cmd.Stderr = out
	}
	hideCmd(cmd)
	err := cmd.Run()
	if out != nil {
		_ = out.Close()
	}
	_ = os.Remove(ps1)
	return err
}

func singleQuoted(s string) string {
	return strings.ReplaceAll(s, "'", "''")
}

// cleanupOrphans 清掉上次任务残留的子进程（schtasks /End 只结束主进程，netrelay/opencode/mcp-memory 会留下）。
func cleanupOrphans() {
	if !isWindowsHost {
		return
	}
	p := appPaths()
	script := fmt.Sprintf(`$ErrorActionPreference = 'SilentlyContinue'
$cur = %d
$roots = @('%s', '%s')
Get-CimInstance Win32_Process | ForEach-Object {
    $p = $_
    if ($p.ProcessId -eq $cur -or -not $p.ExecutablePath) { return }
    $hit = $false
    foreach ($r in $roots) {
        if ($p.ExecutablePath.StartsWith($r, [StringComparison]::OrdinalIgnoreCase)) { $hit = $true; break }
    }
    if ($hit) { Stop-Process -Id $p.ProcessId -Force -ErrorAction SilentlyContinue }
}
`, os.Getpid(), singleQuoted(p.DataDir), singleQuoted(p.ProgramDir))
	if err := runPowerShellInline(script, filepath.Join(p.LogsDir, "cleanup.log")); err != nil {
		logf("清理遗留子进程失败: %v", err)
	}
}

func taskScript(exe string, workDir string, action string) string {
	// action: "install" / "uninstall"
	esc := singleQuoted
	if action == "uninstall" {
		return fmt.Sprintf(`$ErrorActionPreference = 'SilentlyContinue'
$TaskName = 'FangcunGuard'
$task = Get-ScheduledTask -TaskName $TaskName
if ($task) {
    Stop-ScheduledTask -TaskName $TaskName
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false
}
Get-Process FangcunGuard -ErrorAction SilentlyContinue | Stop-Process -Force
Write-Output 'uninstalled'
`)
	}
	return fmt.Sprintf(`$ErrorActionPreference = 'Stop'
$TaskName = 'FangcunGuard'
$Exe = '%s'
$WorkDir = '%s'
$old = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
if ($old) { Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue; Start-Sleep -Milliseconds 500 }
$action = New-ScheduledTaskAction -Execute $Exe -Argument 'run' -WorkingDirectory $WorkDir
$trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
$settings = New-ScheduledTaskSettingsSet -Hidden -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit ([TimeSpan]::Zero) -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1)
$principal = New-ScheduledTaskPrincipal -UserId "$env:USERDOMAIN\$env:USERNAME" -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Settings $settings -Principal $principal -Force | Out-Null
Start-ScheduledTask -TaskName $TaskName
Get-ScheduledTask -TaskName $TaskName | Select-Object TaskName,State | Format-List | Out-String | Write-Output
`, esc(exe), esc(workDir))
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

func runPowerShellInline(script, logPath string) error {
	var out *os.File
	if logPath != "" {
		out, _ = os.OpenFile(logPath, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
	}
	cmd := exec.Command("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
		"-EncodedCommand", encodePowerShell(script))
	if out != nil {
		cmd.Stdout = out
		cmd.Stderr = out
	}
	hideCmd(cmd)
	err := cmd.Run()
	if out != nil {
		_ = out.Close()
	}
	return err
}

func startDetachedPowerShell(script string) {
	cmd := exec.Command("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
		"-EncodedCommand", encodePowerShell(script))
	hideCmd(cmd)
	_ = cmd.Start()
}

func shortcutsScript(exe, workDir string) string {
	esc := singleQuoted
	return fmt.Sprintf(`$ErrorActionPreference = 'SilentlyContinue'
$ws = New-Object -ComObject WScript.Shell
$dirs = @([Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('Programs'))
foreach ($d in $dirs) {
    if (-not $d) { continue }
    $lnk = $ws.CreateShortcut((Join-Path $d '方寸守护.lnk'))
    $lnk.TargetPath = '%s'
    $lnk.WorkingDirectory = '%s'
    $lnk.IconLocation = '%s,0'
    $lnk.Description = '方寸守护'
    $lnk.Save()
}
`, esc(exe), esc(workDir), esc(exe))
}

func removeShortcutsScript() string {
	return `$ErrorActionPreference = 'SilentlyContinue'
$ws = New-Object -ComObject WScript.Shell
$dirs = @([Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('Programs'))
foreach ($d in $dirs) {
    if (-not $d) { continue }
    Remove-Item (Join-Path $d '方寸守护.lnk') -Force -ErrorAction SilentlyContinue
}
`
}

func ensureProgramCopy() (string, error) {
	p := appPaths()
	target := filepath.Join(p.ProgramDir, "FangcunGuard.exe")
	_ = os.MkdirAll(p.ProgramDir, 0o755)
	cur := currentExe()
	if strings.EqualFold(filepath.Clean(cur), filepath.Clean(target)) {
		return target, nil
	}
	src, err := os.Open(cur)
	if err != nil {
		return "", err
	}
	defer src.Close()
	tmp := target + ".new"
	dst, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
	if err != nil {
		return "", err
	}
	if _, err := dst.ReadFrom(src); err != nil {
		dst.Close()
		_ = os.Remove(tmp)
		return "", err
	}
	if err := dst.Close(); err != nil {
		_ = os.Remove(tmp)
		return "", err
	}
	// Windows 上正在运行的旧 exe 不能直接覆盖：改名旧文件后再替换。
	// 旧进程被杀后句柄释放可能有延迟，重试几次再报错。
	_ = os.Remove(target + ".old")
	_ = os.Rename(target, target+".old")
	var renameErr error
	for i := 0; i < 20; i++ {
		if renameErr = os.Rename(tmp, target); renameErr == nil {
			return target, nil
		}
		time.Sleep(500 * time.Millisecond)
	}
	_ = os.Remove(tmp)
	return "", renameErr
}

func cmdInstall() int {
	if err := ensureDirs(); err != nil {
		fmt.Fprintln(os.Stderr, "创建目录失败:", err)
		return 1
	}
	if err := writeDefaultConfig(); err != nil {
		fmt.Fprintln(os.Stderr, "写配置失败:", err)
		return 1
	}
	cleanupOrphans()
	exe, err := ensureProgramCopy()
	if err != nil {
		logf("复制程序失败: %v", err)
		fmt.Fprintln(os.Stderr, "复制程序失败:", err)
		return 1
	}
	if err := writeOpencodeConfig(exe); err != nil {
		fmt.Fprintln(os.Stderr, "写 OpenCode 配置失败:", err)
		return 1
	}
	if !isWindowsHost {
		logf("非 Windows 环境跳过计划任务注册（仅开发自检）")
		fmt.Println("installed (non-windows dry run):", exe)
		return 0
	}
	_ = runPowerShellInline(shortcutsScript(exe, appPaths().ProgramDir), filepath.Join(appPaths().LogsDir, "install.log"))
	// 清掉更新/安装留下的旧副本目录和老 exe
	_ = os.Remove(filepath.Join(appPaths().ProgramDir, "FangcunGuard.exe.old"))
	if parent := filepath.Dir(appPaths().ProgramDir); parent != "" {
		if entries, err := os.ReadDir(parent); err == nil {
			curDir := filepath.Clean(filepath.Dir(currentExe()))
			for _, e := range entries {
				if e.IsDir() && strings.HasPrefix(e.Name(), "FangcunGuardSetup") {
					dir := filepath.Join(parent, e.Name())
					if !strings.EqualFold(filepath.Clean(dir), curDir) {
						_ = os.RemoveAll(dir)
					}
				}
			}
		}
	}
	script := taskScript(exe, appPaths().ProgramDir, "install")
	if err := runHiddenPowerShell(script, filepath.Join(appPaths().LogsDir, "install.log")); err != nil {
		logf("注册计划任务失败: %v", err)
		fmt.Fprintln(os.Stderr, "注册计划任务失败:", err)
		return 1
	}
	logf("安装完成，任务 FangcunGuard 已启动: %s", exe)
	// 安装器自己可能正从 FangcunGuardSetupXXX 目录运行，退出后再清掉这些临时安装目录
	parent := filepath.Dir(appPaths().ProgramDir)
	startDetachedPowerShell(fmt.Sprintf(`Start-Sleep -Seconds 4
Get-ChildItem -Path '%s' -Directory -Filter 'FangcunGuardSetup*' -ErrorAction SilentlyContinue | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
Remove-Item -Recurse -Force '%s' -ErrorAction SilentlyContinue
`, singleQuoted(parent), singleQuoted(filepath.Join(appPaths().DataDir, "update"))))
	fmt.Println("installed:", exe)
	return 0
}

// launchUninstall 停服务、删快捷方式，并派一个隐藏 PowerShell 等本进程退出后清掉程序和（可选）数据。
func launchUninstall(purge bool) {
	p := appPaths()
	if !isWindowsHost {
		if purge {
			_ = os.RemoveAll(p.DataDir)
		}
		return
	}
	esc := singleQuoted
	parent := filepath.Dir(p.ProgramDir)
	delData := ""
	if purge {
		delData = fmt.Sprintf("Remove-Item -Recurse -Force '%s' -ErrorAction SilentlyContinue\n", esc(p.DataDir))
	}
	script := fmt.Sprintf(`$ErrorActionPreference = 'SilentlyContinue'
Stop-ScheduledTask -TaskName 'FangcunGuard' -ErrorAction SilentlyContinue
Unregister-ScheduledTask -TaskName 'FangcunGuard' -Confirm:$false -ErrorAction SilentlyContinue
%s$cur = %d
while (Get-Process -Id $cur -ErrorAction SilentlyContinue) { Start-Sleep -Milliseconds 200 }
$roots = @('%s', '%s')
Get-CimInstance Win32_Process | ForEach-Object {
    $p = $_
    if (-not $p.ExecutablePath) { return }
    foreach ($r in $roots) {
        if ($p.ExecutablePath.StartsWith($r, [StringComparison]::OrdinalIgnoreCase)) {
            Stop-Process -Id $p.ProcessId -Force -ErrorAction SilentlyContinue
            break
        }
    }
}
Start-Sleep -Milliseconds 300
Remove-Item -Recurse -Force '%s' -ErrorAction SilentlyContinue
Get-ChildItem -Path '%s' -Filter 'FangcunGuard*' -ErrorAction SilentlyContinue | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
%s`, removeShortcutsScript(), os.Getpid(), esc(p.DataDir), esc(p.ProgramDir),
		esc(p.ProgramDir), esc(parent), delData)
	cmd := exec.Command("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
		"-EncodedCommand", encodePowerShell(script))
	hideCmd(cmd)
	if err := cmd.Start(); err != nil {
		logf("启动卸载清理失败: %v", err)
	}
	logf("已开始卸载（purge=%v）", purge)
}

func cmdUninstall(args []string) int {
	purge := true
	for _, a := range args {
		if a == "--keep-data" {
			purge = false
		}
	}
	launchUninstall(purge)
	fmt.Println("uninstalled")
	return 0
}

func cmdRun() int {
	if err := ensureDirs(); err != nil {
		logf("创建目录失败: %v", err)
		return 1
	}
	_ = writeDefaultConfig()
	_ = writeOpencodeConfig(currentExe())
	loadConfig()
	// 先清掉旧任务遗留的子进程，再绑定端口（否则旧 guard 没退干净时会直接 bind 失败退出）
	cleanupOrphans()
	listenAddr := fmt.Sprintf("0.0.0.0:%d", config().Port)
	srv := &http.Server{Addr: listenAddr, Handler: (&appServer{port: config().Port}).handler()}
	ln, err := net.Listen("tcp", srv.Addr)
	if err != nil {
		logf("监听 %s 失败（可能已有实例在跑）: %v", srv.Addr, err)
		return 0
	}
	logf("FangcunGuard EXE %s 启动 port=%d data=%s", appVersion, config().Port, appPaths().DataDir)
	trayStart()
	eventHub.start()
	if isWindowsHost || os.Getenv("FANGCUN_FRPC_BIN") != "" {
		if err := frpcMgr.start(); err != nil {
			logf("frpc 启动失败: %v", err)
		}
	}
	go func() {
		if err := supervisor.Ensure(); err != nil {
			logf("OpenCode 首次启动失败: %v", err)
		}
	}()
	if err := srv.Serve(ln); err != nil && err != http.ErrServerClosed {
		logf("HTTP 服务退出: %v", err)
		return 1
	}
	return 0
}

func cmdUpdate() int {
	info, err := fetchLatestRelease(true)
	if err != nil {
		logf("检查更新失败: %v", err)
		fmt.Println("检查更新失败:", err)
		return 1
	}
	if compareVersions(appVersion, info.VersionName) >= 0 {
		logf("检查更新：已是最新版本 %s", appVersion)
		fmt.Println("已是最新版本", appVersion)
		return 0
	}
	logf("发现新版本 %s（当前 %s），开始下载", info.VersionName, appVersion)
	if err := downloadAndInstallUpdate(info); err != nil {
		logf("更新失败: %v", err)
		fmt.Println("更新失败:", err)
		return 1
	}
	fmt.Println("更新已开始:", info.VersionName)
	return 0
}

func main() {
	ensureDirs()
	loadConfig()
	args := os.Args[1:]
	if len(args) == 0 {
		// 直接双击下载来的 exe 时按安装处理；安装在 ProgramDir 的 exe 双击直接运行。
		if isWindowsHost {
			target := filepath.Join(appPaths().ProgramDir, "FangcunGuard.exe")
			if !strings.EqualFold(filepath.Clean(currentExe()), filepath.Clean(target)) {
				os.Exit(cmdInstall())
			}
		}
		os.Exit(cmdRun())
	}
	switch args[0] {
	case "install":
		os.Exit(cmdInstall())
	case "uninstall":
		os.Exit(cmdUninstall(args[1:]))
	case "run":
		os.Exit(cmdRun())
	case "update":
		os.Exit(cmdUpdate())
	case "mcp-memory":
		os.Exit(runMCPMemory())
	case "version":
		fmt.Printf("FangcunGuard %s (OpenCode %s embedded)\n", appVersion, opencodeVersion)
	case "opencode":
		runOpencodeCLI(args[1:])
	default:
		printUsage()
		os.Exit(2)
	}
}

func runOpencodeCLI(args []string) {
	if len(args) == 0 {
		fmt.Println("opencode 子命令: versions | use <ver> | rollback")
		return
	}
	switch args[0] {
	case "versions":
		st := readVersionState()
		fmt.Printf("active=%s previous=%s embedded=%s\n", st.Active, st.Previous, opencodeVersion)
		for _, v := range listOpencodeVersions() {
			fmt.Println(v)
		}
	case "use":
		if len(args) < 2 {
			fmt.Println("用法: FangcunGuard.exe opencode use <ver>")
			return
		}
		if err := useOpencodeVersion(args[1]); err != nil {
			fmt.Println("切换失败:", err)
			os.Exit(1)
		}
		fmt.Println("已切换 OpenCode 版本:", args[1])
	case "rollback":
		if err := rollbackOpencodeVersion(); err != nil {
			fmt.Println("回滚失败:", err)
			os.Exit(1)
		}
		st := readVersionState()
		fmt.Println("已回滚 OpenCode 版本:", st.Active)
	default:
		fmt.Println("未知子命令:", args[0])
	}
	_ = time.Second
}
