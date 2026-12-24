#!/bin/sh
# 在 Mac 上交叉编译 Windows 单 EXE（内嵌 OpenCode、frpc、Agent 仓库），并发布到更新通道。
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
  rm -f "$ASSETS/opencode.exe.gz" "$ASSETS/frpc.exe.gz" "$ASSETS/agent.tar.gz"
}
trap cleanup EXIT
[ -f "$ROOT/assets/opencode.exe.gz" ] || { echo "缺少 assets/opencode.exe.gz" >&2; exit 1; }
[ -f "$ROOT/assets/frpc.exe.gz" ] || { echo "缺少 assets/frpc.exe.gz" >&2; exit 1; }
cp "$ROOT/assets/opencode.exe.gz" "$ASSETS/opencode.exe.gz"
cp "$ROOT/assets/frpc.exe.gz" "$ASSETS/frpc.exe.gz"
AGENT_REPO="${AGENT_REPO:-$HOME/Project/agent}"
if [ ! -d "$AGENT_REPO" ]; then
  echo "找不到 Agent 仓库: $AGENT_REPO" >&2
  exit 1
fi
tar -czf "$ASSETS/agent.tar.gz" --exclude=.git -C "$AGENT_REPO" .
[ -f "$ASSETS/fangcun.ico" ] || cp "$ROOT/assets/fangcun.ico" "$ASSETS/fangcun.ico"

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
    "name": "方寸守护 EXE（Windows）",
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
echo "产物：$OUT"
echo "已发布更新通道：$DL_DIR/FangcunGuard.exe（project=fangcun-guard-windows，版本 $VERSION）"
