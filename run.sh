#!/usr/bin/env bash
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
# 没有 Java 时自动从官方源下载 JDK 到 runtime/，后续启动直接复用。
source "$SCRIPT_DIR/bootstrap-java.sh" || exit 1
JAR="$SCRIPT_DIR/dist/AppViewer.jar"
if [ ! -f "$JAR" ]; then
  echo "尚未构建，正在执行 build.sh ..."
  PATH="$(dirname "$JAVA_BIN"):$PATH" bash "$SCRIPT_DIR/build.sh" || exit 1
fi
exec "$JAVA_BIN" -jar "$JAR" "$@"
