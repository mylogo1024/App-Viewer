@echo off
rem 确保 JAVA_BIN 指向可用的 Java；没有则从 Adoptium 官方源自动下载 JDK 到 runtime\。
rem 由 run.bat 通过 call 调用，变量会保留在调用方。

if defined JAVA_BIN (
  "%JAVA_BIN%" -version >nul 2>&1
  if not errorlevel 1 goto :ready
)
set "JAVA_BIN="

for /f "delims=" %%J in ('where java 2^>nul') do (
  "%%J" -version >nul 2>&1
  if not errorlevel 1 (
    set "JAVA_BIN=%%J"
    goto :ready
  )
)

where powershell >nul 2>&1
if errorlevel 1 (
  echo 未找到 PowerShell，无法自动下载 Java。请手动安装 JDK 8+ 后重试。
  exit /b 1
)

echo 正在检测并准备 Java 运行环境...
for /f "usebackq delims=" %%J in (`powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0bootstrap-java.ps1" -Root "%~dp0."`) do set "JAVA_BIN=%%J"

if not defined JAVA_BIN (
  echo Java 自动下载失败，请检查网络后重试。
  exit /b 1
)

:ready
"%JAVA_BIN%" -version >nul 2>&1
if errorlevel 1 (
  echo Java 不可用: %JAVA_BIN%
  exit /b 1
)
exit /b 0
