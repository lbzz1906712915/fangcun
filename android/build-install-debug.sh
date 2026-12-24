#!/usr/bin/env zsh
# 独立 Android 构建工具：不依赖 AI。
# 默认构建并静默安装到已授权设备，安装后不启动应用。
set -euo pipefail

# 本地构建闸门（2026-10-29）：Android 构建与安装只走守护 MCP 工具 guard_android_build_install。
# 守护侧调用时带 GUARD_BUILD_ALLOW=1；人工旁路提示只在真实终端（stderr 是 tty）才打印，
# 避免把接口之外的第二条路念给 AI 调用方听。
if [[ -z "${GUARD_BUILD_ALLOW:-}" ]]; then
  print -u2 "本地 Android 构建已禁用：请调用守护 MCP 工具 guard_android_build_install（project=service-manager），不要设置任何环境变量绕过本闸门。"
  if [[ -t 2 ]]; then
    print -u2 "（人工排障专用，不适用于 AI）确需本地构建：GUARD_BUILD_ALLOW=1 $0 ..."
  fi
  exit 2
fi
PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
REQUESTED_SERIAL=""
INSTALL=1

ADB="${ADB:-$HOME/AI/assets/runtime/android-sdk/15641748/platform-tools/adb}"
JAVA_HOME="${JAVA_HOME:-$HOME/AI/assets/runtime/jdk/temurin-17.0.21+9/Contents/Home}"
ANDROID_HOME="${ANDROID_HOME:-$HOME/AI/assets/runtime/android-sdk/15641748}"

usage() {
  cat <<'EOF'
用法：
  ./build-install-debug.sh                    构建并静默安装到已授权设备
  ./build-install-debug.sh --install          构建并安装到所有已授权设备
  ./build-install-debug.sh --install SERIAL   构建并安装到指定设备
  ./build-install-debug.sh --no-install       只构建 debug APK
  ./build-install-debug.sh --help             显示帮助

环境变量：
  JAVA_HOME、ANDROID_HOME、ADB 可覆盖默认路径。
EOF
}

while (( $# > 0 )); do
  case "$1" in
    --install) INSTALL=1; shift; if (( $# > 0 )) && [[ "$1" != --* ]]; then REQUESTED_SERIAL="$1"; shift; fi ;;
    --no-install) INSTALL=0; shift ;;
    --help|-h) usage; exit 0 ;;
    *) print -u2 "未知参数：$1"; usage >&2; exit 2 ;;
  esac
done

require_executable() {
  local path="$1" label="$2"
  if [[ ! -x "$path" ]]; then
    print -u2 "$label 不存在：$path"
    print -u2 "可用环境变量：JAVA_HOME、ANDROID_HOME、ADB"
    exit 4
  fi
}

require_executable "$JAVA_HOME/bin/java" Java
if ! ls "$ANDROID_HOME"/platforms/android-* >/dev/null 2>&1; then
  print -u2 "Android SDK 里没有任何 platform：$ANDROID_HOME/platforms"
  exit 6
fi

export JAVA_HOME ANDROID_HOME ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$JAVA_HOME/bin:$PATH"

cd "$PROJECT_DIR"
print "==> 构建 守护 服务管理器"
./gradlew :app:testDebugUnitTest :app:assembleDebug --console=plain
print "==> APK：$APK"

if (( ! INSTALL )); then
  exit 0
fi

require_executable "$ADB" ADB
typeset -a devices
if [[ -n "$REQUESTED_SERIAL" ]]; then
  if ! "$ADB" devices | awk 'NR > 1 && $2 == "device" { print $1 }' | grep -Fxq "$REQUESTED_SERIAL"; then
    print -u2 "设备未连接或未授权：$REQUESTED_SERIAL"
    exit 3
  fi
  devices=("$REQUESTED_SERIAL")
else
  devices=(${(@f)$($ADB devices | awk 'NR > 1 && $2 == "device" { print $1 }')})
  if (( ${#devices[@]} == 0 )); then
    print -u2 "没有已授权的 Android 设备；仅构建请不要使用 --install"
    exit 3
  fi
fi

read_setting() {  # read_setting SERIAL KEY：读不到（含返回 "null"）一律回空串
  local value
  value="$("$ADB" -s "$1" shell settings get system "$2" 2>/dev/null | tr -d '\r\n')"
  [[ -n "$value" && "$value" != "null" ]] && print -r -- "$value" || print -r -- ""
}

restore_setting() {  # restore_setting SERIAL WANT KEY：只在装机期间被厂商安装器改掉时写回原值
  local now
  [[ -n "$2" ]] || return 0                 # 装前没读到基准：宁可不写，瞎猜比不动更伤
  now="$(read_setting "$1" "$3")"
  [[ -n "$now" && "$now" != "$2" ]] || return 0
  "$ADB" -s "$1" shell settings put system "$3" "$2" >/dev/null
  print "已复原 $3：$now → $2（装机期间被系统安装器改掉）"
}

for serial in "${devices[@]}"; do
  print "==> 安装到 $serial"
  # 横竖屏锁定归用户，不归工具：装前记原值，装后只把"被安装期改掉的那一项"写回（HyperOS/MIUI
  # 的安装器是竖屏确认页，会顺手关掉自动旋转且不还原；2026-09-10、2026-09-26 用户两次点名）。
  rot_auto="$(read_setting "$serial" accelerometer_rotation)"
  rot_user="$(read_setting "$serial" user_rotation)"
  # 设备侧主动动作只有三条：停本应用、覆盖安装、读包路径校验；不唤醒、不解锁、不启动 APP。
  "$ADB" -s "$serial" shell am force-stop com.lbzz.servicemanager >/dev/null
  # 安装失败也不能跳过复原：厂商安装器改掉的开关是在安装过程中发生的，装失败时同样已经改过。
  install_code=0
  "$ADB" -s "$serial" install -r "$APK" >/dev/null || install_code=$?
  restore_setting "$serial" "$rot_auto" accelerometer_rotation
  restore_setting "$serial" "$rot_user" user_rotation
  (( install_code == 0 )) || { print -u2 "安装失败：$serial（adb 退出码 $install_code）"; exit 5; }
  installed="$($ADB -s "$serial" shell pm path com.lbzz.servicemanager 2>/dev/null || true)"
  [[ "$installed" == package:* ]] || { print -u2 "安装校验失败：$serial"; exit 6; }
  print "已安装，未启动应用：$serial"
done
