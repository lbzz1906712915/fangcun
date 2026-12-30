#!/bin/sh
# 构建独立的方寸 Mac App（原生 Go 二进制，无外部运行时）。
# 用法：build-macos.sh [输出目录]，默认 ~/Project/output/fangcun
set -eu
cd "$(dirname "$0")"
ROOT="$(pwd)"
OUT_ROOT="${1:-$HOME/Project/output/fangcun}"
APP="$OUT_ROOT/方寸.app"
VERSION="$(sed -n 's/.*Version[[:space:]]*=[[:space:]]*"\([^"]*\)".*/\1/p' internal/kernel/config.go | head -1)"
[ -n "$VERSION" ] || { echo "读不到版本号" >&2; exit 1; }

GO_BIN="${GO:-$(command -v go || true)}"
if [ -z "$GO_BIN" ] || [ ! -x "$GO_BIN" ]; then
  GO_BIN="$HOME/Project/assets/runtime/go/go/bin/go"
fi

TMP="$HOME/Project/.tmp/fangcun-app-build"
trap 'rm -rf "$TMP"' EXIT
rm -rf "$TMP"
mkdir -p "$TMP" "$OUT_ROOT"
APP_TMP="$TMP/方寸.app"
mkdir -p "$APP_TMP/Contents/MacOS" "$APP_TMP/Contents/Resources/runtime" "$APP_TMP/Contents/Resources/assets"

# 把本机已装运行时一并放进 App 包，首次启动即可用；热更只换二进制，不动这一目录。
for runtime_id in opencode frpc; do
  for runtime_dir in "$HOME/Project/assets/runtime/$runtime_id"/*; do
    [ -d "$runtime_dir" ] || continue
    mkdir -p "$APP_TMP/Contents/Resources/runtime/$runtime_id"
    ditto "$runtime_dir" "$APP_TMP/Contents/Resources/runtime/$runtime_id/${runtime_dir##*/}"
  done
done

echo "构建 go 二进制…"
CGO_ENABLED=1 "$GO_BIN" build -trimpath -ldflags "-s -w" -o "$APP_TMP/Contents/MacOS/fangcun-backend" ./cmd/fangcun-backend

echo "生成图标…"
ICONSET="$TMP/AppIcon.iconset"
mkdir -p "$ICONSET"
SRC="$ROOT/assets/fangcun-1024.png"
for size in 16 32 128 256 512; do
  sips -z "$size" "$size" "$SRC" --out "$ICONSET/icon_${size}x${size}.png" >/dev/null
  double=$((size * 2))
  sips -z "$double" "$double" "$SRC" --out "$ICONSET/icon_${size}x${size}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET" -o "$APP_TMP/Contents/Resources/AppIcon.icns"

sed "s/{{VERSION}}/$VERSION/g" packaging/macos/Info.plist > "$APP_TMP/Contents/Info.plist"
printf 'APPL????' > "$APP_TMP/Contents/PkgInfo"
SIGN_ID="${FANGCUN_SIGN_ID:-Fangcun Local Signing}"
if ! security find-identity -v -p codesigning | grep -q "\"$SIGN_ID\""; then
  echo "找不到代码签名证书：$SIGN_ID（先在本机钥匙串创建，或用 FANGCUN_SIGN_ID 指定）" >&2
  exit 1
fi
codesign --force --sign "$SIGN_ID" "$APP_TMP"

rm -rf "$APP"
mv "$APP_TMP" "$APP"

echo "生成热更新代码包（只含二进制与静态资源，不含 runtime）…"
UPDATE_STAGE="$TMP/update"
mkdir -p "$UPDATE_STAGE/assets"
cp "$APP/Contents/MacOS/fangcun-backend" "$UPDATE_STAGE/fangcun-backend"
cp -R "$APP/Contents/Resources/assets/." "$UPDATE_STAGE/assets/" 2>/dev/null || true
UPDATE_ZIP="$OUT_ROOT/方寸-${VERSION}-update.zip"
rm -f "$UPDATE_ZIP"
(cd "$UPDATE_STAGE" && zip -q -r "$UPDATE_ZIP" fangcun-backend assets)

# 发布到更新通道目录：Mac 主体热更包 + versions.json 条目
DL_ROOT="${FANGCUN_DL_DIR:-$HOME/Project/assets/dl}"
mkdir -p "$DL_ROOT"
LATEST_ZIP="$DL_ROOT/fangcun-backend-macos-latest-update.zip"
VERSIONED_ZIP="$DL_ROOT/fangcun-backend-macos-${VERSION}-update.zip"
cp "$UPDATE_ZIP" "$LATEST_ZIP"
cp "$UPDATE_ZIP" "$VERSIONED_ZIP"
# 更新通道只留当前版本与 latest，上一版起旧包直接删，不在 dl 里堆积
for old in "$DL_ROOT"/fangcun-backend-macos-*-update.zip; do
  [ -f "$old" ] || continue
  case "$old" in "$LATEST_ZIP"|"$VERSIONED_ZIP") ;; *) rm -f "$old" ;; esac
done
SHA="$(shasum -a 256 "$LATEST_ZIP" | awk '{print $1}')"
SIZE="$(stat -f%z "$LATEST_ZIP")"
python3 - "$DL_ROOT/versions.json" "$VERSION" "$SIZE" "$SHA" <<'PY'
import json, pathlib, sys, time
manifest = pathlib.Path(sys.argv[1]); ver, size, sha = sys.argv[2], int(sys.argv[3]), sys.argv[4]
doc = {'schemaVersion': 1, 'items': []}
try:
    doc = json.loads(manifest.read_text(encoding='utf-8'))
except Exception:
    pass
items = [it for it in doc.get('items', []) if not (isinstance(it, dict) and it.get('project') == 'fangcun-backend-macos')]
items.append({
    'project': 'fangcun-backend-macos',
    'name': '方寸后端（macOS）',
    'platform': 'darwin',
    'edition': 'full',
    'versionName': ver,
    'size': size,
    'sha256': sha,
    'url': '/dl/fangcun-backend-macos-latest-update.zip',
    'downloadUrl': f'/dl/fangcun-backend-macos-{ver}-update.zip',
    'publishedAt': time.strftime('%Y-%m-%dT%H:%M:%S%z'),
})
items.sort(key=lambda it: it.get('project') or '')
doc['schemaVersion'] = 1
doc['updated'] = time.strftime('%Y-%m-%dT%H:%M:%S%z')
doc['items'] = items
tmp = manifest.with_name('.versions.json.part')
tmp.write_text(json.dumps(doc, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
tmp.replace(manifest)
PY

# 发布完立即通知本机主机把更新提醒推给子机，不再靠子机轮询版本清单。
PORT="${FANGCUN_PORT:-${GUARD_CONTROL_PORT:-8888}}"
curl -fsS --max-time 10 -X POST "http://127.0.0.1:${PORT}/api/v1/update/published" \
  -H 'Content-Type: application/json' -d '{}' >/dev/null 2>&1 || true

echo "产物：${APP}（版本 ${VERSION}）"
echo "热更包：${UPDATE_ZIP}"
echo "已发布更新通道：${LATEST_ZIP}（project=fangcun-backend-macos，版本 ${VERSION}）"
du -sh "${APP}" "${UPDATE_ZIP}"
