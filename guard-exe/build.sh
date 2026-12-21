#!/bin/sh
# 在 Mac 上交叉编译 Windows 单 EXE 并发布到 assets/dl/FangcunGuard.exe
set -eu
cd "$(dirname "$0")"
GO=/Users/mac/Project/assets/runtime/go/go/bin/go
OUT=/Users/mac/Project/.tmp/FangcunGuard.exe
GOOS=windows GOARCH=amd64 CGO_ENABLED=0 "$GO" build -ldflags '-H=windowsgui -s -w' -o "$OUT" .
cp "$OUT" /Users/mac/Project/assets/dl/FangcunGuard.exe
ls -lh /Users/mac/Project/assets/dl/FangcunGuard.exe
