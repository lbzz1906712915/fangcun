package schedule

import (
	"net/http"

	"fangcun-guard/internal/gateway"
)

type TimelineStep struct {
	Time string `json:"time"`
	What string `json:"what"`
}

var timelineSteps = []TimelineStep{
	{Time: "启动时", What: "拉起网关、排班、仓库监听与更新分发，接管或启动 OpenCode、隧道、PostgreSQL 和桥接；仓库只处理本地待提交/推送"},
	{Time: "每 15 秒", What: "聊天事件流与任务通知流写一行 : ping 心跳保活"},
	{Time: "每 30 秒", What: "看门狗探一次后端 /health，连续 3 次失败就杀掉子进程并自动重拉；服务进程退出 3 秒后也会被重拉"},
	{Time: "启动后 45 秒，以后每 30 分钟", What: "App 链路巡检：检查本机接口与局域网/隧道入口 /health，同一异常 6 小时内只报修一次"},
	{Time: "启动后 45 秒，以后每 30 分钟", What: "隧道测速巡检：256KB 探针，8 秒超时，低于 256 KB/s 或不通按断线换节点，换前先把新地址推给子机；5 分钟内已巡过跳过"},
	{Time: "文件事件", What: "仓库目录写入事件防抖 2 秒后触发本地自动提交推送，不扫盘轮询"},
	{Time: "发布更新时", What: "主机把模块索引与版本更新直接推给子机，本机模块随索引立即热更新；子机启动时同步一次作为离线兜底，不轮询更新通道"},
	{Time: "每 2 小时", What: "仓库同步：拉取所有已登记仓库，Agent 仓库有本地改动时自动提交推送，其余仅拉取"},
	{Time: "每天 03:00", What: "记忆精炼：把 OpenCode 会话提炼进长期记忆，核对后删除已提炼的会话（Windows 精简版不自动跑）"},
	{Time: "每天 04:00", What: "夜间固定链：清理 24 小时前的临时文件与更新包 → 确保 OpenCode 与隧道在线 → 隧道测速巡检兜底（近 60 分钟已巡过则跳过） → 88FRP 隧道签到；任何一步失败都不拦后面的步骤"},
	{Time: "按需", What: "POST /api/v1/tunnel/patrol 可随时手动巡检隧道"},
}

func (s *Service) Timeline() []TimelineStep {
	return timelineSteps
}

func (s *Service) handleTimeline(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, map[string]any{"steps": timelineSteps, "count": len(timelineSteps)})
}
