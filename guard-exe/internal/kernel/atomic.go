package kernel

import (
	"encoding/json"
	"os"
	"path/filepath"
)

func WriteJSONAtomic(path string, v any, perm os.FileMode) error {
	raw, err := json.MarshalIndent(v, "", "  ")
	if err != nil {
		return err
	}
	raw = append(raw, '\n')
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, raw, perm); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

// MigrateLegacyStateFiles 把旧 assets/state 下的状态文件搬到 FANGCUN_STATE_DIR 指定的新目录。
// 模块子进程启动时主程序会注入 FANGCUN_STATE_DIR，老数据还留在原处，不搬就会出现列表为空、按 id 删改报找不到。
func MigrateLegacyStateFiles(targetDir, legacyDir string, names ...string) {
	targetAbs, err := filepath.Abs(targetDir)
	if err != nil {
		return
	}
	legacyAbs, err := filepath.Abs(legacyDir)
	if err != nil || targetAbs == legacyAbs {
		return
	}
	for _, name := range names {
		dst := filepath.Join(targetDir, name)
		if _, err := os.Stat(dst); err == nil {
			continue
		}
		raw, err := os.ReadFile(filepath.Join(legacyDir, name))
		if err != nil {
			continue
		}
		if err := os.MkdirAll(targetDir, 0o755); err != nil {
			continue
		}
		tmp := dst + ".tmp"
		if err := os.WriteFile(tmp, raw, 0o600); err != nil {
			continue
		}
		if err := os.Rename(tmp, dst); err != nil {
			_ = os.Remove(tmp)
		}
	}
}

func ReadJSON(path string, v any) error {
	raw, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	return json.Unmarshal(raw, v)
}
