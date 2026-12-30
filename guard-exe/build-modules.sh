#!/bin/sh
# 构建并发布 12 个独立模块包：每个包单独交叉编译 macOS arm64 与 Windows amd64，
# 连同 manifest.json 打成 zip，写入 ~/Project/assets/dl/modules/<id>/ 与 index.json。
# 用法：build-modules.sh [包 id ...]（不带参数构建全部）
set -eu
cd "$(dirname "$0")"
ROOT="$(pwd)"

GO_BIN="${GO:-$(command -v go || true)}"
if [ -z "$GO_BIN" ] || [ ! -x "$GO_BIN" ]; then
  GO_BIN="$HOME/Project/assets/runtime/go/go/bin/go"
fi
DL_ROOT="${FANGCUN_DL_DIR:-$HOME/Project/assets/dl}"
TMP="$HOME/Project/.tmp/modules-build"
rm -rf "$TMP"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP" "$DL_ROOT/modules"

if [ "$#" -gt 0 ]; then
  WANT="$*"
else
  WANT="stocks manju search content h5 portal browser assetgraph modeling model3d files mac env"
fi

for id in $WANT; do
  case "$id" in
    stocks|manju|search|content|h5|portal|browser|assetgraph|modeling|model3d|files|mac|env) ;;
    *) echo "未知模块包: $id" >&2; exit 2 ;;
  esac
  echo "构建模块包 $id …"
  mkdir -p "$TMP/$id/bin-darwin" "$TMP/$id/bin-windows" "$DL_ROOT/modules/$id"
  CGO_ENABLED=0 GOOS=darwin GOARCH=arm64 "$GO_BIN" build -trimpath -ldflags "-s -w" \
    -o "$TMP/$id/bin-darwin/$id" "./cmd/modules/$id"
  if [ "$id" != "model3d" ] && [ "$id" != "mac" ]; then
    CGO_ENABLED=0 GOOS=windows GOARCH=amd64 "$GO_BIN" build -trimpath -ldflags "-s -w" \
      -o "$TMP/$id/bin-windows/$id.exe" "./cmd/modules/$id"
  fi
  if [ "$id" = "model3d" ]; then
    swiftc -O -parse-as-library "$ROOT/internal/feature/model3d/worker/main.swift" \
      -o "$TMP/$id/bin-darwin/model3d-worker"
  fi
done

python3 - "$DL_ROOT" "$TMP" "$WANT" <<'PY'
import hashlib, json, os, pathlib, shutil, subprocess, sys, time, zipfile

dl = pathlib.Path(sys.argv[1])
tmp = pathlib.Path(sys.argv[2])
want = sys.argv[3].split()

META = {
    "stocks": {"name": "行情", "description": "A股实时报价", "prefixes": ["/api/v1/stocks"]},
    "manju": {"name": "漫剧", "description": "红果漫剧搜索与追更", "prefixes": ["/api/v1/manju"]},
    "search": {"name": "联网搜索", "description": "联网搜索、抓取正文与统一检索", "prefixes": ["/api/v1/search", "/v1/search", "/api/v1/websearch"]},
    "content": {"name": "内容读取", "description": "组件库、接口文档与项目目录的读取接口", "prefixes": ["/v1/components", "/v1/api-doc", "/v1/catalog"]},
    "h5": {"name": "H5 扩展", "description": "H5 扩展工具资源与页面托管", "prefixes": ["/api/v1/h5", "/h5"]},
    "portal": {"name": "网页入口", "description": "各 App 的网页版入口", "prefixes": ["/hetu"]},
    "browser": {"name": "浏览器数据", "description": "浏览器书签与下载台账", "prefixes": ["/api/v1/browser"]},
    "assetgraph": {"name": "AI 资产", "description": "知识、能力、接口与运行全景图", "prefixes": ["/api/v1/asset-graph"]},
    "modeling": {"name": "3D 建模", "description": "Blender 建模与改模型", "prefixes": ["/api/v1/modeling"], "runtimes": ["blender"]},
    "model3d": {"name": "照片重建", "description": "多角度照片重建三维模型", "prefixes": ["/api/v1/model3d"], "platforms": ["darwin"]},
    "files": {"name": "文件", "description": "电脑文件浏览、上传、下载与压缩", "prefixes": ["/api/v1/files", "/api/v1/browser/download"]},
    "mac": {"name": "Mac 管理", "description": "Mac 进程、音量与系统读数", "prefixes": ["/api/v1/mac"], "platforms": ["darwin"]},
    "env": {"name": "环境", "description": "受管运行时的检查、安装与更新", "prefixes": ["/api/v1/envs"]},
}
VERSION = os.environ.get("MODULE_VERSION", "1.0.0")

def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()

index_path = dl / "modules" / "index.json"
index = {"schemaVersion": 1, "packages": []}
if index_path.exists():
    try:
        index = json.loads(index_path.read_text(encoding="utf-8"))
    except Exception:
        pass
by_id = {p.get("id"): p for p in index.get("packages", []) if isinstance(p, dict)}

for pid in want:
    meta = META[pid]
    inner = {
        "schemaVersion": 1,
        "id": pid,
        "name": meta["name"],
        "description": meta["description"],
        "version": VERSION,
        "entry": pid,
        "args": [],
        "routePrefixes": meta["prefixes"],
        "healthPath": "/health",
    }
    if meta.get("runtimes"):
        inner["runtimes"] = meta["runtimes"]
    if meta.get("platforms"):
        inner["platforms"] = meta["platforms"]
    out_dir = dl / "modules" / pid
    out_dir.mkdir(parents=True, exist_ok=True)
    builds = {}
    targets = [("darwin-arm64", tmp / pid / "bin-darwin")]
    if pid != "model3d" and pid != "mac":
        targets.append(("windows-amd64", tmp / pid / "bin-windows"))
    for key, srcdir in targets:
        stage = tmp / pid / f"zip-{key}"
        if stage.exists():
            shutil.rmtree(stage)
        stage.mkdir(parents=True)
        (stage / "manifest.json").write_text(json.dumps(inner, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        for item in srcdir.iterdir():
            shutil.copy2(item, stage / item.name)
        zip_name = f"{pid}-{key}.zip"
        zip_path = out_dir / zip_name
        if zip_path.exists():
            zip_path.unlink()
        with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
            for item in sorted(stage.iterdir()):
                arc = item.name
                zi = zipfile.ZipInfo(arc, date_time=(2026, 1, 1, 0, 0, 0))
                zi.external_attr = (0o755 if item.name in (pid, "model3d-worker") else 0o644) << 16
                zi.compress_type = zipfile.ZIP_DEFLATED
                with open(item, "rb") as f:
                    zf.writestr(zi, f.read())
        builds[key] = {
            "url": f"/dl/modules/{pid}/{zip_name}",
            "size": zip_path.stat().st_size,
            "sha256": sha256(zip_path),
        }
    manifest = dict(inner)
    manifest["builds"] = builds
    manifest_path = out_dir / "manifest.json"
    manifest_txt = json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
    tmp_manifest = out_dir / ".manifest.json.part"
    tmp_manifest.write_text(manifest_txt, encoding="utf-8")
    tmp_manifest.replace(manifest_path)
    by_id[pid] = manifest
    print(f"  {pid} {VERSION}: " + ", ".join(f"{k} {v['size']}B" for k, v in builds.items()))

index["schemaVersion"] = 1
index["updated"] = time.strftime("%Y-%m-%dT%H:%M:%S%z")
index["packages"] = [by_id[k] for k in sorted(by_id)]
tmp_index = index_path.with_name(".index.json.part")
tmp_index.write_text(json.dumps(index, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
tmp_index.replace(index_path)
PY

# 发布完立即通知本机主机分发索引，主机与子机都不再定时轮询通道。
PORT="${FANGCUN_PORT:-${GUARD_CONTROL_PORT:-8888}}"
curl -fsS --max-time 10 -X POST "http://127.0.0.1:${PORT}/api/v1/modules/published" \
  -H 'Content-Type: application/json' -d '{}' >/dev/null 2>&1 || true

echo "已发布模块通道：$DL_ROOT/modules"
