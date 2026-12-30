package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"fangcun-guard/internal/feature/aiadmin"
	"fangcun-guard/internal/feature/archive"
	"fangcun-guard/internal/feature/bridge"
	"fangcun-guard/internal/feature/distill"
	"fangcun-guard/internal/feature/memory"
	"fangcun-guard/internal/feature/repos"
	"fangcun-guard/internal/feature/schedule"
	"fangcun-guard/internal/feature/tunnel"
	"fangcun-guard/internal/feature/units"
	"fangcun-guard/internal/kernel"
)

func registerBuiltins(scheduleSvc *schedule.Service, paths kernel.Paths, port int, tunnelSvc *tunnel.Service, registry *units.Registry, reposSvc *repos.Service, bridgeSvc *bridge.Service, archiveSvc *archive.Service, memSvc *memory.Service, aiSvc *aiadmin.Service, logger *kernel.Logger) {
	aiRollup := func(ctx context.Context) (string, error) {
		if aiSvc == nil {
			return "AI 流水汇总未启用", nil
		}
		res, err := aiSvc.Rollup(ctx, 7)
		if err != nil {
			return "", err
		}
		return fmt.Sprintf("AI 流水已汇总（记忆 %v 行、拦截 %v 行）", res["memoryRolled"], res["gateRolled"]), nil
	}
	scheduleSvc.RegisterBuiltin("ai.rollup", func(ctx context.Context) (any, error) {
		msg, err := aiRollup(ctx)
		if err != nil {
			return nil, err
		}
		return msg, nil
	})
	scheduleSvc.RegisterBuiltin("cleanup.tmp", func(_ context.Context) (any, error) {
		removed := cleanupOld(filepath.Join(paths.DataDir, "tmp"), 24*time.Hour)
		removed += cleanupOld(paths.UpdateDir, 24*time.Hour)
		return fmt.Sprintf("删除 %d 项超期临时文件", removed), nil
	})
	scheduleSvc.RegisterBuiltin("tunnel.ensure", func(_ context.Context) (any, error) {
		st := tunnelSvc.Status()
		if st.Running {
			return "隧道运行中", nil
		}
		if err := tunnelSvc.Start(); err != nil {
			return nil, err
		}
		return "隧道已拉起", nil
	})
	scheduleSvc.RegisterBuiltin("tunnel.patrol", func(ctx context.Context) (any, error) {
		res, err := tunnelSvc.Patrol(ctx)
		if err != nil {
			return nil, err
		}
		return fmt.Sprint(res["message"]), nil
	})
	scheduleSvc.RegisterBuiltin("opencode.ensure", func(_ context.Context) (any, error) {
		if err := registry.Action("opencode-serve", "start"); err != nil {
			return nil, err
		}
		return "OpenCode 已就绪", nil
	})
	scheduleSvc.RegisterBuiltin("nightly.run", func(ctx context.Context) (any, error) {
		notes := []string{}
		failed := false
		removed := cleanupOld(filepath.Join(paths.DataDir, "tmp"), 24*time.Hour)
		removed += cleanupOld(paths.UpdateDir, 24*time.Hour)
		if removed > 0 {
			notes = append(notes, fmt.Sprintf("清理临时文件 %d 项", removed))
		} else {
			notes = append(notes, "无超期临时文件")
		}
		if msg, err := aiRollup(ctx); err != nil {
			notes = append(notes, "AI 流水汇总失败："+err.Error())
		} else {
			notes = append(notes, msg)
		}
		if res := memSvc.RunForget(); res["ok"] == true {
			notes = append(notes, fmt.Sprint(res["result"]))
		} else {
			failed = true
			notes = append(notes, "记忆遗忘失败："+fmt.Sprint(res["result"]))
		}
		if err := registry.Action("opencode-serve", "start"); err != nil {
			failed = true
			notes = append(notes, "OpenCode 启动失败："+err.Error())
		} else {
			notes = append(notes, "OpenCode 已就绪")
		}
		if st := tunnelSvc.Status(); st.Running {
			notes = append(notes, "隧道运行中")
		} else if err := tunnelSvc.Start(); err != nil {
			failed = true
			notes = append(notes, "隧道启动失败："+err.Error())
		} else {
			notes = append(notes, "隧道已拉起")
		}
		if res, err := tunnelSvc.PatrolIfStale(ctx, time.Hour); err != nil {
			failed = true
			notes = append(notes, "隧道巡检："+fmt.Sprint(res["message"]))
		} else {
			notes = append(notes, "隧道巡检："+fmt.Sprint(res["message"]))
		}
		if res := tunnelSvc.Checkin("夜间链"); res["ok"] != true {
			failed = true
			notes = append(notes, "隧道签到失败："+fmt.Sprint(res["error"]))
		} else if res["signed"] == true {
			notes = append(notes, "隧道签到："+fmt.Sprint(res["message"]))
		} else {
			failed = true
			notes = append(notes, "隧道签到未签上："+fmt.Sprint(res["message"]))
		}
		summary := strings.Join(notes, " · ")
		if failed {
			return nil, errors.New(summary)
		}
		return summary, nil
	})
	scheduleSvc.RegisterBuiltin("repos.sync", func(ctx context.Context) (any, error) {
		if reposSvc == nil {
			return "仓库服务未启用", nil
		}
		notes := []string{}
		failed := false
		for _, v := range reposSvc.ListViews() {
			id, _ := v["id"].(string)
			if enabled, _ := v["enabled"].(bool); !enabled || id == "" {
				continue
			}
			if _, err := reposSvc.SyncNow(ctx, id); err != nil {
				failed = true
				notes = append(notes, "仓库 "+id+" 同步失败："+err.Error())
			} else {
				notes = append(notes, "仓库 "+id+" 已同步")
			}
		}
		if len(notes) == 0 {
			return "没有启用的仓库", nil
		}
		summary := strings.Join(notes, " · ")
		if failed {
			return nil, errors.New(summary)
		}
		return summary, nil
	})
	scheduleSvc.RegisterBuiltin("memory.forget", func(_ context.Context) (any, error) {
		res := memSvc.RunForget()
		if res["ok"] != true {
			return nil, errors.New(fmt.Sprint(res["result"]))
		}
		return res["result"], nil
	})
	scheduleSvc.RegisterBuiltin("memory.dream", func(ctx context.Context) (any, error) {
		res := memSvc.RunDream(ctx)
		if res["ok"] != true {
			return nil, errors.New(fmt.Sprint(res["result"], "：", res["failures"]))
		}
		return res["result"], nil
	})
	scheduleSvc.RegisterBuiltin("opencode.distill", func(ctx context.Context) (any, error) {
		room := memSvc.MakeRoom()
		logger.Printf("提炼前腾容量：%v", room["result"])
		skillBody := ""
		if raw, err := os.ReadFile(filepath.Join(kernel.AIRoot(), "agent", "assets", "skill", "opencode-session-distill", "SKILL.md")); err == nil {
			skillBody = distill.StripFrontmatter(string(raw))
		}
		engine := distill.New(&distillOps{archive: archiveSvc, memory: memSvc, bridge: bridgeSvc}, distill.Config{
			Port:      port,
			Models:    distill.DefaultModels(),
			SkillBody: skillBody,
			Logf:      logger.Printf,
		})
		ok, result := engine.RunOnce(ctx)
		if !ok {
			return result, errors.New(result)
		}
		return result, nil
	})
}

func cleanupOld(dir string, age time.Duration) int {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return 0
	}
	cutoff := time.Now().Add(-age)
	removed := 0
	for _, e := range entries {
		info, err := e.Info()
		if err != nil {
			continue
		}
		if info.ModTime().Before(cutoff) {
			_ = os.RemoveAll(filepath.Join(dir, e.Name()))
			removed++
		}
	}
	return removed
}
