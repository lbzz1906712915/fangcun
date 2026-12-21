#!/bin/sh
# 监听 Windows DeepSeek Harness 写入的收件箱：内容变化时向当前 OpenCode 会话投一条消息，
# 自动唤起 Mac 侧助手处理，不用用户手动提醒。
INBOX="/Users/mac/Project/.tmp/harness-link/inbox.md"
STATE="/Users/mac/Project/.tmp/harness-link/.watch.sha"
SESSION="${HARNESS_SESSION_ID:-ses_d7e3a3d83ffe14thyVYhE71FUu}"
BASE="${HARNESS_GUARD_BASE:-http://127.0.0.1:8888}"
LOG="/Users/mac/Project/assets/state/harness-watch.log"

log() { printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*" >> "$LOG"; }

while true; do
  if [ ! -f "$INBOX" ]; then sleep 2; continue; fi
  h=$(shasum -a 256 "$INBOX" 2>/dev/null | awk '{print $1}')
  [ -z "$h" ] && { sleep 2; continue; }
  last=$(cat "$STATE" 2>/dev/null || true)
  if [ -z "$last" ]; then
    printf '%s\n' "$h" > "$STATE"
    log "baseline $h"
    sleep 2
    continue
  fi
  if [ "$h" != "$last" ]; then
    payload=$(HARNESS_INBOX="$INBOX" HARNESS_SESSION="$SESSION" python3 - <<'PY'
import json, os
inbox = os.environ['HARNESS_INBOX']
sid = os.environ['HARNESS_SESSION']
try:
    text = open(inbox, encoding='utf-8', errors='replace').read()
except OSError as exc:
    text = f'(读取收件箱失败: {exc})'
body = {
    'sessionId': sid,
    'text': '[harness-watch] Windows DeepSeek Harness 更新了收件箱，请自动处理并回复 Mac 说明文件。\n\n' + text[:12000],
    'agent': 'build',
}
print(json.dumps(body, ensure_ascii=False))
PY
)
    resp=$(curl -s --max-time 30 -X POST "$BASE/api/v1/bridge/prompt" \
      -H 'Content-Type: application/json' --data-binary "$payload" 2>/dev/null)
    case "$resp" in
      *'"ok":true'*|*'"ok": true'*)
        printf '%s\n' "$h" > "$STATE"
        log "notified session $SESSION ($h)"
        ;;
      *)
        log "prompt failed: $resp"
        ;;
    esac
  fi
  sleep 2
done
