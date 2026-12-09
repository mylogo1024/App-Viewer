@echo off
set "ORIGINAL_CWD=%CD%"
call "%~dp0bootstrap-java.bat"
if errorlevel 1 exit /b 1

for %%D in ("%JAVA_BIN%") do set "JAVA_DIR=%%~dpD"
set "JAR=%~dp0dist\AppViewer.jar"
if not exist "%JAR%" (
  echo 尚未构建，正在执行 build.bat ...
  set "PATH=%JAVA_DIR%;%PATH%"
  call "%~dp0build.bat"
  cd /d "%ORIGINAL_CWD%"
)
if not exist "%JAR%" (
  echo Build failed.
  exit /b 1
)
"%JAVA_BIN%" -jar "%JAR%" %*
exit /b %ERRORLEVEL%
