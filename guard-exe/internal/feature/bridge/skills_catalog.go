package bridge

import (
	"encoding/json"
	"fmt"
	"net/http"
	"time"
)

// SkillCatalog 读出 OpenCode 的技能目录（GET /api/skill）；返回 entries 数组。
func (s *Service) SkillCatalog() ([]map[string]any, error) {
	_ = s.ensureReady()
	code, raw, err := s.call(http.MethodGet, "/skill", nil, 15*time.Second)
	if err != nil {
		return nil, err
	}
	if code != http.StatusOK {
		return nil, fmt.Errorf("OpenCode /skill HTTP %d", code)
	}
	var doc map[string]any
	if err := json.Unmarshal(raw, &doc); err != nil {
		return nil, err
	}
	var list []any
	if data, ok := doc["data"].([]any); ok {
		list = data
	} else if arr, ok := unwrapData(raw).([]any); ok {
		list = arr
	}
	out := make([]map[string]any, 0, len(list))
	for _, item := range list {
		if m, ok := item.(map[string]any); ok {
			out = append(out, m)
		}
	}
	return out, nil
}
