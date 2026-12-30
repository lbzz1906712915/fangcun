package modules

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"
)

func (m *Manager) install(id string) error {
	manifest, manifestURL, err := m.fetchManifest(id, "")
	if err != nil {
		return err
	}
	if strings.TrimSpace(manifest.Version) == "" {
		return errors.New("manifest 缺少版本号")
	}
	build, _, err := pickBuild(manifest)
	if err != nil {
		return err
	}
	archive, err := m.download(manifest, build, manifestURL, id)
	if err != nil {
		return err
	}
	defer os.Remove(archive)

	staging := filepath.Join(m.opts.ModulesDir, fmt.Sprintf(".staging-%s-%d", id, time.Now().UnixNano()))
	if err := os.MkdirAll(staging, 0o755); err != nil {
		return err
	}
	renamed := false
	defer func() {
		if !renamed {
			_ = os.RemoveAll(staging)
		}
	}()
	if err := extractZipPackage(archive, staging); err != nil {
		return fmt.Errorf("解压模块包失败: %w", err)
	}
	var inner PackageManifest
	if err := readJSON(filepath.Join(staging, "manifest.json"), &inner); err == nil {
		if inner.ID != "" && inner.ID != id {
			return fmt.Errorf("安装包内 manifest id=%q 不一致", inner.ID)
		}
		if inner.Version != "" && inner.Version != manifest.Version {
			return fmt.Errorf("安装包版本 %s 与清单 %s 不一致", inner.Version, manifest.Version)
		}
	}
	entryRel, err := resolveEntry(staging, manifest.Entry)
	if err != nil {
		return err
	}
	for _, rt := range manifest.Runtimes {
		if m.opts.InstallRuntime == nil {
			continue
		}
		if err := m.opts.InstallRuntime(rt); err != nil {
			return fmt.Errorf("安装依赖运行时 %s 失败: %w", rt, err)
		}
	}

	m.mu.Lock()
	prev, hadPrev := m.registry[id]
	m.mu.Unlock()

	m.stopRunning(id)

	target := m.Dir(id)
	restartPrev := func() {
		if !hadPrev {
			return
		}
		m.mu.Lock()
		m.registry[id] = prev
		_ = m.saveRegistryLocked()
		m.mu.Unlock()
		if rerr := m.startPackage(prev); rerr != nil {
			m.logf("模块 %s 恢复旧版本启动失败: %v", id, rerr)
		}
	}
	backup := ""
	if _, err := os.Stat(target); err == nil {
		backup = target + fmt.Sprintf(".old-%d", time.Now().UnixNano())
		if err := renameWithRetry(target, backup, 8*time.Second); err != nil {
			restartPrev()
			return err
		}
	}
	restoreDir := func() {
		_ = removeAllWithRetry(target, 8*time.Second)
		if backup != "" {
			_ = renameWithRetry(backup, target, 8*time.Second)
		}
	}
	if err := renameWithRetry(staging, target, 5*time.Second); err != nil {
		if backup != "" {
			_ = renameWithRetry(backup, target, 8*time.Second)
		}
		restartPrev()
		return err
	}
	renamed = true

	inst := InstalledPackage{
		ID: id, Name: manifest.Name, Version: manifest.Version, Manifest: manifest,
		Entry: entryRel, Dir: target, SizeBytes: dirSize(target),
		SHA256: build.SHA256, InstalledAt: time.Now().Format(time.RFC3339),
	}
	m.mu.Lock()
	m.registry[id] = inst
	err = m.saveRegistryLocked()
	if err != nil {
		if hadPrev {
			m.registry[id] = prev
		} else {
			delete(m.registry, id)
		}
	}
	m.mu.Unlock()
	if err != nil {
		restoreDir()
		if hadPrev {
			if rerr := m.startPackage(prev); rerr != nil {
				return fmt.Errorf("保存模块注册表失败: %w；恢复旧版本失败: %v", err, rerr)
			}
		}
		return err
	}
	if err := m.startPackage(inst); err != nil {
		m.mu.Lock()
		if hadPrev {
			m.registry[id] = prev
		} else {
			delete(m.registry, id)
		}
		_ = m.saveRegistryLocked()
		m.mu.Unlock()
		restoreDir()
		if hadPrev {
			if rerr := m.startPackage(prev); rerr != nil {
				return fmt.Errorf("启动新版本失败: %w；恢复旧版本失败: %v", err, rerr)
			}
		}
		return err
	}
	if backup != "" {
		_ = removeAllWithRetry(backup, 8*time.Second)
	}
	return nil
}

// Windows 上进程刚退出时映像句柄可能晚一点释放，改名/删除稍等重试。
func renameWithRetry(oldPath, newPath string, timeout time.Duration) error {
	deadline := time.Now().Add(timeout)
	for {
		err := os.Rename(oldPath, newPath)
		if err == nil || !os.IsPermission(err) && !strings.Contains(strings.ToLower(err.Error()), "being used") {
			if err == nil || time.Now().After(deadline) {
				return err
			}
		}
		if time.Now().After(deadline) {
			return err
		}
		time.Sleep(200 * time.Millisecond)
	}
}

func removeAllWithRetry(path string, timeout time.Duration) error {
	deadline := time.Now().Add(timeout)
	for {
		err := os.RemoveAll(path)
		if err == nil {
			return nil
		}
		if time.Now().After(deadline) {
			return err
		}
		time.Sleep(200 * time.Millisecond)
	}
}

func (m *Manager) startInstallAsync(id string) {
	m.mu.Lock()
	if m.stopped || m.installing[id] {
		m.mu.Unlock()
		return
	}
	m.installing[id] = true
	delete(m.lastErr, id)
	m.mu.Unlock()
	m.notifyChange(id)
	go func() {
		err := m.install(id)
		m.mu.Lock()
		delete(m.installing, id)
		if m.stopped && err == nil {
			m.mu.Unlock()
			m.stopRunning(id)
			return
		}
		if err != nil {
			m.lastErr[id] = err.Error()
		} else {
			delete(m.lastErr, id)
		}
		m.mu.Unlock()
		if err != nil {
			m.logf("模块 %s 安装或更新失败: %v", id, err)
		} else {
			m.logf("模块 %s 安装或更新完成", id)
		}
		m.notifyChange(id)
	}()
}

func (m *Manager) notifyChange(id string) {
	if m.opts.OnChange != nil {
		m.opts.OnChange(id)
	}
}

func (m *Manager) uninstall(id string) error {
	m.mu.Lock()
	if _, ok := m.registry[id]; !ok {
		m.mu.Unlock()
		return nil
	}
	inst := m.registry[id]
	m.mu.Unlock()

	m.stopRunning(id)
	for _, rt := range inst.Manifest.Runtimes {
		if m.opts.RemoveRuntime == nil {
			continue
		}
		if err := m.opts.RemoveRuntime(rt); err != nil {
			m.logf("模块 %s 卸载运行时 %s 失败: %v", id, rt, err)
		}
	}

	m.mu.Lock()
	delete(m.registry, id)
	delete(m.lastErr, id)
	err := m.saveRegistryLocked()
	m.mu.Unlock()
	if err != nil {
		return err
	}
	if err := removeAllWithRetry(m.Dir(id), 8*time.Second); err != nil {
		return err
	}
	m.logf("模块 %s 已卸载", id)
	return nil
}
