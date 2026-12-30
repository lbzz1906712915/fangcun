package envs

import (
	"errors"
	"strings"
)

// RuntimeUnits exposes installed env packages as kind=runtime units for the
// shared /api/v1/units contract consumed by AI资产 dashboard.
func (s *Service) RuntimeUnits() []map[string]any {
	items := s.store.List()
	out := make([]map[string]any, 0, len(items))
	for _, rt := range items {
		if s.gateRuntime(rt.ID) != nil {
			continue
		}
		status := rt.Current
		_, resolvedVer, ok := s.Resolve(rt.ID)
		if !ok {
			status = "missing"
		} else if resolvedVer != "" {
			status = resolvedVer
		}
		view := s.view(rt)
		path, _ := view["resolvedBin"].(string)
		out = append(out, map[string]any{
			"id": rt.ID, "kind": "runtime", "name": rt.Name, "owner": "system",
			"status": status, "healthy": ok, "version": rt.Current, "targetVersion": rt.TargetVersion,
			"channel": defaultStr(rt.Channel, "stable"), "provider": defaultStr(rt.Provider, "manual"),
			"description": rt.Description, "changelog": rt.Changelog,
			"path": path, "bin": rt.Bin,
			"actions":   []string{"check", "update", "rollback", "channel"},
			"dependsOn": []string{}, "rollbackTo": previousVersion(rt),
		})
	}
	return out
}

func defaultStr(v, def string) string {
	if strings.TrimSpace(v) == "" {
		return def
	}
	return v
}

func previousVersion(rt Runtime) any {
	if rt.Previous == "" {
		return nil
	}
	return rt.Previous
}

// RuntimeAct routes runtime unit actions to the env package implementation.
func (s *Service) RuntimeAct(id, action string, body map[string]any) (map[string]any, bool, error) {
	rt, ok := s.store.Get(id)
	if !ok {
		return nil, false, nil
	}
	if err := s.gateRuntime(id); err != nil {
		return nil, true, err
	}
	switch action {
	case "check":
		info := s.checkInfo(rt)
		res := map[string]any{
			"ok": true, "id": id, "current": rt.Current, "channel": defaultStr(rt.Channel, "stable"),
			"latest": info["latestVersion"], "latestVersion": info["latestVersion"],
			"updateAvailable": info["updateAvailable"], "note": info["message"],
			"checkedAt": info["checkedAt"],
		}
		if info["message"] == "" {
			res["note"] = "已是最新"
		}
		return res, true, nil
	case "update":
		version := ""
		if body != nil {
			if v, ok := body["version"].(string); ok {
				version = v
			}
		}
		res, _, err := s.Update(id, version)
		if err != nil {
			return nil, true, err
		}
		if res == nil {
			res = map[string]any{}
		}
		res["id"] = id
		res["ok"] = true
		return res, true, nil
	case "rollback":
		res, err := s.Rollback(id)
		if err != nil {
			return nil, true, err
		}
		res["id"] = id
		res["ok"] = true
		return res, true, nil
	case "channel":
		ch := ""
		if body != nil {
			if v, ok := body["channel"].(string); ok {
				ch = strings.ToLower(strings.TrimSpace(v))
			}
		}
		if ch != "stable" && ch != "pinned" {
			return nil, true, errors.New("channel 只支持 stable 或 pinned")
		}
		rt.Channel = ch
		if err := s.store.Upsert(rt); err != nil {
			return nil, true, err
		}
		return map[string]any{"ok": true, "id": id, "channel": ch}, true, nil
	default:
		return nil, true, errors.New("runtime 不支持 " + action + "；可用：check, update, rollback, channel")
	}
}
