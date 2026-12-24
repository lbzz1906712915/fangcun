#!/bin/sh
# Windows 包构建入口：转到 build-windows.sh（单 EXE + 更新通道发布）。
set -eu
exec "$(dirname "$0")/build-windows.sh" "$@"
