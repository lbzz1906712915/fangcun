package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"os"

	"fangcun-guard/internal/feature/envs"
)

// runEnvUpdate 是独立更新进程入口：从 stdin 读 UpdateJob，下载/校验/落盘并输出 JSON 结果。
// 不读写 envs.json，不控制系统服务；守护进程只负责把成功的版本切到状态表，当前进程继续用旧版本直到下次启动。
func runEnvUpdate(args []string) int {
	fs := flag.NewFlagSet("fangcun-backend env-update", flag.ContinueOnError)
	_ = fs.Parse(args)
	var job envs.UpdateJob
	if err := json.NewDecoder(os.Stdin).Decode(&job); err != nil {
		fmt.Fprintln(os.Stderr, "读取更新任务失败:", err)
		return 2
	}
	res := envs.RunUpdateJob(job)
	raw, _ := json.Marshal(res)
	fmt.Println(string(raw))
	if !res.OK {
		return 1
	}
	return 0
}
