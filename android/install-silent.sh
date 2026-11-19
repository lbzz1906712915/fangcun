#!/bin/zsh
set -euo pipefail

APK="${1:-$(cd "$(dirname "$0")" && pwd)/app/build/outputs/apk/debug/app-debug.apk}"
ADB="${ADB:-$HOME/AI/assets/runtime/android-sdk/15641748/platform-tools/adb}"
PACKAGE="com.lbzz.servicemanager"

if [[ ! -f "$APK" ]]; then
  echo "APK 不存在：$APK" >&2
  exit 1
fi

DEVICES=(${(@f)$($ADB devices | awk '$2 == "device" {print $1}')})
if (( ${#DEVICES[@]} == 0 )); then
  echo "没有已授权的 Android 设备" >&2
  exit 2
fi

for serial in "${DEVICES[@]}"; do
  echo "===== $serial ====="
  # 先关闭可能已打开的旧实例；只覆盖安装，禁止启动命令和系统设置写入。
  "$ADB" -s "$serial" shell am force-stop "$PACKAGE"
  "$ADB" -s "$serial" install -r "$APK"
  installed="$($ADB -s "$serial" shell pm path "$PACKAGE" 2>/dev/null || true)"
  if [[ "$installed" != package:* ]]; then
    echo "安装校验失败：$serial" >&2
    exit 3
  fi
  echo "安装成功，未启动 APP"
done
