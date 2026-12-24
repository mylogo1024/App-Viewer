#!/usr/bin/env bash
# 使用纯 JDK 编译出可直接运行的 dist/AppViewer.jar（macOS / Linux）
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(pwd)"
BUILD="$ROOT/build"
CLASSES="$BUILD/classes"
DIST="$ROOT/dist"

echo "[1/5] 清理构建目录"
rm -rf "$CLASSES" "$DIST"
mkdir -p "$CLASSES" "$DIST" "$BUILD"

echo "[2/5] 收集源码"
find "$ROOT/src/main/java" -name '*.java' -type f > "$BUILD/sources.txt"
if [ ! -s "$BUILD/sources.txt" ]; then
  echo "未找到 Java 源码" >&2
  exit 1
fi

echo "[3/5] 编译（目标 Java 8 字节码，兼容更高版本 JDK）"
FLAGS=()
if javac --help 2>&1 | grep -q -- '--release'; then
  FLAGS=(--release 8)
else
  FLAGS=(-source 8 -target 8)
fi
javac -encoding UTF-8 -nowarn -Xlint:none "${FLAGS[@]}" -d "$CLASSES" @"$BUILD/sources.txt"

printf 'Manifest-Version: 1.0\nMain-Class: com.macapkinfo.Main\nCreated-By: AppViewer\n' > "$BUILD/MANIFEST.MF"

echo "[4/5] 打包 JAR"
jar cfm "$DIST/AppViewer.jar" "$BUILD/MANIFEST.MF" -C "$CLASSES" .
echo "构建完成: $DIST/AppViewer.jar"

echo "[5/5] 生成自带 Java 运行时的应用包（无需用户安装 Java）"
if [ "$(uname -s)" = "Darwin" ]; then
  APP="$DIST/App Viewer.app"
  APP_BIN="$APP/Contents/MacOS/App Viewer"
  APP_NAME=(--name "App Viewer")
else
  APP="$DIST/AppViewer"
  APP_BIN="$APP/bin/AppViewer"
  APP_NAME=(--name AppViewer)
fi
rm -rf "$BUILD/appinput" "$APP"
mkdir -p "$BUILD/appinput"
cp "$DIST/AppViewer.jar" "$BUILD/appinput/"
# 用 jlink 生成精简运行时（去调试信息 + 常量字符串共享），比 jpackage 默认运行时小约 14 MB，
# 且压缩包体积基本不变；失败时退回 jpackage 默认运行时。
RUNTIME="$BUILD/runtime-min"
RUNTIME_OPT=(--add-modules java.desktop,java.prefs,java.logging,java.xml)
if command -v jlink >/dev/null 2>&1; then
  rm -rf "$RUNTIME"
  if jlink --add-modules java.desktop,java.prefs,java.logging,java.xml \
      --strip-debug --no-header-files --no-man-pages --compress=1 \
      --output "$RUNTIME" >/dev/null 2>&1; then
    RUNTIME_OPT=(--runtime-image "$RUNTIME")
  else
    rm -rf "$RUNTIME"
  fi
fi
if command -v jpackage >/dev/null 2>&1; then
  if jpackage --type app-image "${APP_NAME[@]}" --dest "$DIST" \
      --input "$BUILD/appinput" --main-jar AppViewer.jar --main-class com.macapkinfo.Main \
      --app-version 1.0.2 "${RUNTIME_OPT[@]}" \
      --java-options -Xmx2048m >/dev/null 2>&1; then
    if "$APP_BIN" --version >/dev/null 2>&1; then
      echo "应用包完成: ${APP}（$(du -sh "$APP" | cut -f1)，双击运行，已内置 Java，无需安装）"
    else
      echo "警告: 应用包已生成但自检失败，可改用 run.sh 启动。"
    fi
  else
    echo "警告: jpackage 打包失败，已跳过应用包；jar 仍可配合 run.sh 使用。"
  fi
else
  echo "未找到 jpackage（JDK 14+ 自带），跳过应用包；可用 run.sh 自动准备 Java 后运行。"
fi
echo "运行: java -jar \"$DIST/AppViewer.jar\" /path/to/app.apk"
echo "或直接双击: $APP"
