#!/bin/sh
# 构建独立的方寸 Mac App（原生 Go 二进制，无外部运行时）。
# 用法：build-macos.sh [输出目录]，默认 ~/Project/output/fangcun
set -eu
cd "$(dirname "$0")"
ROOT="$(pwd)"
OUT_ROOT="${1:-$HOME/Project/output/fangcun}"
APP="$OUT_ROOT/方寸.app"
VERSION="$(sed -n 's/.*Version     = "\([^"]*\)".*/\1/p' internal/kernel/config.go | head -1)"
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
if command -v codesign >/dev/null 2>&1; then
  codesign --force --sign - "$APP_TMP" >/dev/null 2>&1 || true
fi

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

echo "产物：${APP}（版本 ${VERSION}）"
echo "热更包：${UPDATE_ZIP}"
du -sh "${APP}" "${UPDATE_ZIP}"
