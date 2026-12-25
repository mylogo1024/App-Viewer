#!/usr/bin/env bash
# 在 Intel macOS runner 上交叉构建 Apple Silicon (arm64) 应用包。
# GitHub 托管的 macOS arm64 runner 容量紧张、经常排队失败；本脚本改用稳定的 Intel runner：
# 先由 build.sh 生成完整 .app 结构（Info.plist / 图标 / Java 8 jar），再用 host jlink
# 配合 arm64 JDK 的 jmods 交叉生成 arm64 运行时，替换掉 x64 运行时与原生 launcher。
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(pwd)"
APP="$ROOT/dist/App Viewer.app"

echo "[1/4] 构建 jar 与基础 .app 结构"
bash build.sh
if [ ! -d "$APP/Contents" ]; then
  echo "jpackage 未生成 App Viewer.app" >&2
  exit 1
fi

echo "[2/4] 下载 Temurin 17 macOS arm64 JDK（获取 arm64 jmods）"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
URL="$(curl -fsSL -H "Accept: application/vnd.github+json" \
  "https://api.github.com/repos/adoptium/temurin17-binaries/releases/latest" \
  | python3 -c '
import sys, json
for a in json.load(sys.stdin).get("assets", []):
    n = a["name"]
    if "jdk_aarch64_mac_hotspot" in n and n.endswith(".tar.gz") and "debugimage" not in n:
        print(a["browser_download_url"])
        break
')"
if [ -z "$URL" ]; then
  echo "未找到 arm64 JDK 下载地址" >&2
  exit 1
fi
curl -fsSL --retry 3 -o "$TMP/jdk-arm64.tar.gz" "$URL"
tar -xzf "$TMP/jdk-arm64.tar.gz" -C "$TMP"
ARM_JMODS="$(find "$TMP" -type d -path '*/Contents/Home/jmods' | head -1)"
if [ ! -d "$ARM_JMODS" ]; then
  echo "解压后未找到 arm64 jmods" >&2
  exit 1
fi

echo "[3/4] 用 host jlink 交叉生成 arm64 运行时"
JLINK="${JAVA_HOME:-$(/usr/libexec/java_home -v 17)}/bin/jlink"
rm -rf "$TMP/runtime"
"$JLINK" --module-path "$ARM_JMODS" \
  --add-modules java.desktop,java.prefs,java.logging,java.xml \
  --strip-debug --no-header-files --no-man-pages --compress=1 \
  --output "$TMP/runtime"

echo "[4/4] 替换 .app 的运行时与 launcher"
rm -rf "$APP/Contents/runtime/Contents/Home"
mkdir -p "$APP/Contents/runtime/Contents"
cp -R "$TMP/runtime" "$APP/Contents/runtime/Contents/Home"
# jpackage 的原生 launcher 依赖该符号链接；改为指向新的 arm64 运行时
mkdir -p "$APP/Contents/runtime/Contents/MacOS"
rm -f "$APP/Contents/runtime/Contents/MacOS/libjli.dylib"
ln -s ../Home/lib/libjli.dylib "$APP/Contents/runtime/Contents/MacOS/libjli.dylib"
# 架构无关的 shell launcher，直接调用内置 arm64 java 启动 jar
cat > "$APP/Contents/MacOS/App Viewer" <<'LAUNCHER'
#!/bin/sh
HERE="$(cd "$(dirname "$0")" && pwd)"
exec "$HERE/../runtime/Contents/Home/bin/java" -Xmx2048m -jar "$HERE/../app/AppViewer.jar" "$@"
LAUNCHER
chmod +x "$APP/Contents/MacOS/App Viewer"
# 内容已替换，清除可能残留的 ad-hoc 签名
rm -rf "$APP/Contents/_CodeSignature"

file "$APP/Contents/runtime/Contents/Home/bin/java" | grep -q arm64 || {
  echo "运行时架构校验失败（期望 arm64）" >&2
  exit 1
}
echo "应用包完成: $APP（arm64 内置运行时，Apple Silicon 原生运行）"
