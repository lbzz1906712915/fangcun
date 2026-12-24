package main

import (
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/feature/units"
	"fangcun-guard/internal/kernel"
)

const postgresPort = 5432

// newPostgresService 托管 PostgreSQL：首次启动用受管环境里的 initdb 建数据目录，
// 之后以前台 postgres 进程运行，端口健康由 ProcService 的 TCP 探测判断。
func newPostgresService(paths kernel.Paths, envsSvc *envs.Service, logger *kernel.Logger) *units.ProcService {
	dataDir := filepath.Join(paths.DataDir, "postgres", "data")
	return units.NewProcService(units.ProcSpec{
		ID: "postgresql", Name: "PostgreSQL 数据库", Port: postgresPort,
		LogPath:      filepath.Join(paths.LogsDir, "postgresql.log"),
		PIDFile:      filepath.Join(paths.StateDir, "proc", "postgresql.pid"),
		RestartDelay: 3 * time.Second, Logger: logger,
		Command: func() (string, []string, []string, string, error) {
			exe, _, ok := envsSvc.Resolve("postgresql")
			if !ok {
				return "", nil, nil, "", errors.New("PostgreSQL 环境包尚未安装，请在环境管理中下载安装")
			}
			if err := ensurePostgresInit(exe, dataDir); err != nil {
				return "", nil, nil, "", err
			}
			args := []string{"-D", dataDir, "-p", strconv.Itoa(postgresPort), "-c", "listen_addresses=127.0.0.1"}
			return exe, args, nil, filepath.Dir(dataDir), nil
		},
	})
}

func ensurePostgresInit(postgresExe, dataDir string) error {
	if _, err := os.Stat(filepath.Join(dataDir, "PG_VERSION")); err == nil {
		return nil
	}
	initdb := filepath.Join(filepath.Dir(postgresExe), "initdb")
	if _, err := os.Stat(initdb); err != nil {
		return fmt.Errorf("找不到 initdb: %w", err)
	}
	if err := os.MkdirAll(filepath.Dir(dataDir), 0o755); err != nil {
		return err
	}
	cmd := exec.Command(initdb, "-D", dataDir, "-U", "postgres", "--auth=trust", "--encoding=UTF8", "--locale=C")
	if out, err := cmd.CombinedOutput(); err != nil {
		return fmt.Errorf("初始化 PostgreSQL 数据目录失败: %v: %s", err, strings.TrimSpace(string(out)))
	}
	return nil
}
