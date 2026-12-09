#!/usr/bin/env bash
# macOS 双击运行（可在 Finder 中双击，或作为"打开方式"目标）
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
exec bash "$SCRIPT_DIR/run.sh" "$@"
