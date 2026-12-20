#!/bin/sh
# 在容器里编译引擎（只需 /usr/bin/clang-14）。
# 产物：engine/mematol ← 静态 aarch64 ELF，随后重新生成 MemPayload.java。
set -e
cd "$(dirname "$0")"
/usr/bin/clang-14 -static -O2 -o mematol memory_tool.c
printf 'built %s bytes\n' "$(stat -c %s mematol)"
