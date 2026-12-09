#!/usr/bin/env bash
# 由 run.sh source 使用：确保 JAVA_BIN 指向可用的 Java 8+。
# 系统没有 Java 时，从 Adoptium 官方源下载 JDK 到本目录 runtime/，后续直接复用。
# 注意：本脚本使用 return，必须由 run.sh 以 source 方式加载。

if [ -n "${JAVA_BIN:-}" ] && "$JAVA_BIN" -version >/dev/null 2>&1; then
  return 0
fi

JAVA_BIN=""
if command -v java >/dev/null 2>&1; then
  candidate="$(command -v java)"
  if "$candidate" -version >/dev/null 2>&1; then
    JAVA_BIN="$candidate"
    return 0
  fi
fi

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OS_NAME="$(uname -s | tr '[:upper:]' '[:lower:]')"
ARCH_NAME="$(uname -m | tr '[:upper:]' '[:lower:]')"
case "$OS_NAME" in
  darwin*) ADOPT_OS="mac" ;;
  linux*)  ADOPT_OS="linux" ;;
  *)
    echo "不支持自动下载 Java 的系统: $OS_NAME" >&2
    return 1
    ;;
esac
case "$ARCH_NAME" in
  arm64|aarch64) ADOPT_ARCH="aarch64" ;;
  x86_64|amd64)  ADOPT_ARCH="x64" ;;
  *)
    echo "不支持自动下载 Java 的架构: $ARCH_NAME" >&2
    return 1
    ;;
esac

DEST="$ROOT/runtime/$ADOPT_OS-$ADOPT_ARCH"
mkdir -p "$DEST" || return 1
JAVA_BIN="$(find "$DEST" -type f -path '*/bin/java' 2>/dev/null | head -n 1)"
if [ -n "$JAVA_BIN" ]; then
  chmod +x "$JAVA_BIN" 2>/dev/null || true
  if "$JAVA_BIN" -version >/dev/null 2>&1; then
    return 0
  fi
  echo "已下载的 Java 不可用，将重新下载: $JAVA_BIN" >&2
  rm -rf "$DEST" 2>/dev/null || true
  mkdir -p "$DEST" || return 1
  JAVA_BIN=""
fi

URL="https://api.adoptium.net/v3/binary/latest/17/ga/$ADOPT_OS/$ADOPT_ARCH/jdk/hotspot/normal/eclipse"
ARCHIVE="$DEST/jdk-download.tar.gz"
echo "未检测到 Java，正在从 Adoptium 官方源下载 JDK 17（$ADOPT_OS/$ADOPT_ARCH）..."
echo "下载地址: $URL"
echo "保存位置: $DEST"

rm -f "$ARCHIVE" 2>/dev/null || true
if command -v curl >/dev/null 2>&1; then
  curl -fL --retry 3 --connect-timeout 15 -o "$ARCHIVE" "$URL" || {
    echo "Java 下载失败，请检查网络后重试。" >&2
    rm -rf "$DEST" 2>/dev/null || true
    mkdir -p "$DEST" 2>/dev/null || true
    return 1
  }
elif command -v wget >/dev/null 2>&1; then
  wget -O "$ARCHIVE" "$URL" || {
    echo "Java 下载失败，请检查网络后重试。" >&2
    rm -rf "$DEST" 2>/dev/null || true
    mkdir -p "$DEST" 2>/dev/null || true
    return 1
  }
else
  echo "系统没有 curl / wget，无法自动下载 Java。" >&2
  return 1
fi

if command -v tar >/dev/null 2>&1; then
  tar -xzf "$ARCHIVE" -C "$DEST" || {
    echo "Java 解压失败。" >&2
    rm -rf "$DEST" 2>/dev/null || true
    mkdir -p "$DEST" 2>/dev/null || true
    return 1
  }
else
  echo "系统没有 tar，无法解压 Java。" >&2
  return 1
fi
rm -f "$ARCHIVE" 2>/dev/null || true

JAVA_BIN="$(find "$DEST" -type f -path '*/bin/java' 2>/dev/null | head -n 1)"
if [ -z "$JAVA_BIN" ]; then
  echo "下载完成但未找到 bin/java。" >&2
  rm -rf "$DEST" 2>/dev/null || true
  mkdir -p "$DEST" 2>/dev/null || true
  return 1
fi
chmod +x "$JAVA_BIN" 2>/dev/null || true
if ! "$JAVA_BIN" -version >/dev/null 2>&1; then
  echo "下载到的 Java 无法运行。" >&2
  rm -rf "$DEST" 2>/dev/null || true
  mkdir -p "$DEST" 2>/dev/null || true
  JAVA_BIN=""
  return 1
fi

echo "Java 已就绪: $JAVA_BIN"
return 0
