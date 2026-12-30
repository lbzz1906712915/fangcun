#!/bin/sh
# 在 Mac 上交叉编译 Windows 极简单 EXE（只含精简后端与只读密钥，OpenCode/frpc/Git 走环境通道按需下载），并发布到更新通道。
# 用法：build-windows.sh [--no-publish]
set -eu
cd "$(dirname "$0")"
ROOT="$(pwd)"

GO_BIN="${GO:-$(command -v go || true)}"
if [ -z "$GO_BIN" ] || [ ! -x "$GO_BIN" ]; then
  GO_BIN="$HOME/Project/assets/runtime/go/go/bin/go"
fi

PUBLISH=1
for arg in "$@"; do
  case "$arg" in
    --no-publish) PUBLISH=0 ;;
    *) echo "未知参数: $arg" >&2; exit 2 ;;
  esac
done

DL_DIR="${FANGCUN_DL_DIR:-$HOME/Project/assets/dl}"
TMP_DIR="${TMP_DIR:-$HOME/Project/.tmp}"
OUT="${OUT:-$TMP_DIR/FangcunGuard.exe}"
mkdir -p "$DL_DIR" "$TMP_DIR"

# 版本号：Windows 端独立于 Mac 后端版本往上走，旧版 3.1.2 才能经更新通道升到新包。
VERSION="${VERSION:-}"
if [ -z "$VERSION" ]; then
  VERSION="$(python3 - "$DL_DIR/versions.json" <<'PY'
import json, pathlib, sys
p = pathlib.Path(sys.argv[1])
cur = ""
try:
    doc = json.loads(p.read_text(encoding="utf-8"))
    for it in doc.get("items", []):
        if isinstance(it, dict) and it.get("project") == "fangcun-guard-windows":
            cur = str(it.get("versionName") or "")
except Exception:
    pass
base = (3, 2, 0)
if cur:
    parts = []
    for x in cur.split("."):
        try:
            parts.append(int(x))
        except Exception:
            parts.append(0)
    while len(parts) < 3:
        parts.append(0)
    cur_t = tuple(parts[:3])
    if cur_t >= base:
        base = (cur_t[0], cur_t[1], cur_t[2] + 1)
print("%d.%d.%d" % base)
PY
)"
fi

# 准备内嵌资产。
ASSETS="$ROOT/internal/embedded/assets"
mkdir -p "$ASSETS"
cleanup() {
  rm -f "$ASSETS/agent-deploy-key" "$ASSETS/frp-account.json"
}
trap cleanup EXIT
AGENT_KEY="${FANGCUN_AGENT_KEY:-$HOME/Project/assets/state/agent-submachine-key}"
[ -f "$AGENT_KEY" ] || { echo "缺少子机只读密钥: $AGENT_KEY" >&2; exit 1; }
FRP_ACCOUNT="${FANGCUN_FRP_ACCOUNT:-$HOME/Project/assets/state/88frp-account.json}"
[ -f "$FRP_ACCOUNT" ] || { echo "缺少 88FRP 面板账号: $FRP_ACCOUNT" >&2; exit 1; }
cp "$AGENT_KEY" "$ASSETS/agent-deploy-key"
cp "$FRP_ACCOUNT" "$ASSETS/frp-account.json"
[ -f "$ROOT/assets/fangcun.ico" ] || cp "$ROOT/assets/fangcun.ico" "$ASSETS/fangcun.ico"

# 图标唯一源 assets/fangcun.ico：每次构建重生成 EXE 资源并同步托盘/内嵌副本，避免 EXE 图标停在旧图。
cp "$ROOT/assets/fangcun.ico" "$ROOT/internal/platform/tray_icon.ico"
cp "$ROOT/assets/fangcun.ico" "$ROOT/internal/embedded/assets/fangcun.ico"
"$GO_BIN" tool rsrc -ico "$ROOT/assets/fangcun.ico" -arch amd64 -o "$ROOT/cmd/fangcun-backend/rsrc_windows_amd64.syso"

echo "构建 Windows EXE v$VERSION …"
GOOS=windows GOARCH=amd64 CGO_ENABLED=0 "$GO_BIN" build -trimpath \
  -ldflags "-H=windowsgui -s -w -X fangcun-guard/internal/kernel.Version=$VERSION" \
  -o "$OUT" ./cmd/fangcun-backend
ls -lh "$OUT"

if [ "$PUBLISH" = "0" ]; then
  echo "未发布（--no-publish）：$OUT"
  exit 0
fi

cp "$OUT" "$DL_DIR/FangcunGuard.exe"
python3 - "$DL_DIR/versions.json" "$DL_DIR/FangcunGuard.exe" "$VERSION" <<'PY'
import hashlib, json, pathlib, sys, time
manifest = pathlib.Path(sys.argv[1])
exe = pathlib.Path(sys.argv[2])
ver = sys.argv[3]
raw = exe.read_bytes()
doc = {"schemaVersion": 1, "items": []}
try:
    doc = json.loads(manifest.read_text(encoding="utf-8"))
except Exception:
    pass
items = [it for it in doc.get("items", []) if not (isinstance(it, dict) and it.get("project") == "fangcun-guard-windows")]
entry = {
    "project": "fangcun-guard-windows",
    "name": "方寸（Windows）",
    "platform": "windows",
    "edition": "exe",
    "versionName": ver,
    "opencodeVersion": "2.6.6",
    "size": len(raw),
    "sha256": hashlib.sha256(raw).hexdigest(),
    "url": "/dl/FangcunGuard.exe",
    "publishedAt": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
}
items.append(entry)
items.sort(key=lambda it: str(it.get("project") or ""))
doc["schemaVersion"] = doc.get("schemaVersion", 1)
doc["updated"] = time.strftime("%Y-%m-%dT%H:%M:%S%z")
doc["items"] = items
tmp = manifest.with_name(".versions.json.part")
tmp.write_text(json.dumps(doc, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
tmp.replace(manifest)
PY
# 发布完立即通知本机主机把更新提醒推给子机，不再靠子机轮询版本清单。
PORT="${FANGCUN_PORT:-${GUARD_CONTROL_PORT:-8888}}"
curl -fsS --max-time 10 -X POST "http://127.0.0.1:${PORT}/api/v1/update/published" \
  -H 'Content-Type: application/json' -d '{}' >/dev/null 2>&1 || true

echo "产物：$OUT"
echo "已发布更新通道：$DL_DIR/FangcunGuard.exe（project=fangcun-guard-windows，版本 $VERSION）"
