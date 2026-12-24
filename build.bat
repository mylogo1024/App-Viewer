@echo off
rem 使用纯 JDK 编译出可直接运行的 dist\AppViewer.jar（Windows）
setlocal
cd /d "%~dp0"

echo [1/5] Clean build directories
if exist build\classes rmdir /s /q build\classes
if not exist build mkdir build
mkdir build\classes
if not exist dist mkdir dist
del /q dist\AppViewer.jar 2>nul

echo [2/5] Collect sources
dir /s /b src\main\java\*.java > build\sources.txt

echo [3/5] Compile (Java 8 bytecode)
javac -encoding UTF-8 -nowarn -Xlint:none --release 8 -d build\classes @build\sources.txt
if errorlevel 1 javac -encoding UTF-8 -nowarn -Xlint:none -source 8 -target 8 -d build\classes @build\sources.txt
if errorlevel 1 goto fail

> build\MANIFEST.MF echo Manifest-Version: 1.0
>> build\MANIFEST.MF echo Main-Class: com.macapkinfo.Main
>> build\MANIFEST.MF echo Created-By: AppViewer

echo [4/5] Package JAR
jar cfm dist\AppViewer.jar build\MANIFEST.MF -C build\classes .
if errorlevel 1 goto fail
echo Build OK: dist\AppViewer.jar

echo [5/5] Build self-contained app (bundled Java runtime)
where jpackage >nul 2>&1
if errorlevel 1 (
  echo jpackage not found ^(JDK 14+ ships it^), skip app image. Use run.bat to auto-download Java.
  goto done
)
if exist build\appinput rmdir /s /q build\appinput
mkdir build\appinput
copy /y dist\AppViewer.jar build\appinput\ >nul
if exist "dist\App Viewer" rmdir /s /q "dist\App Viewer"
rem Prefer a slim jlink runtime (strips debug info), falls back to jpackage default.
if exist build\runtime-min rmdir /s /q build\runtime-min
set "RUNTIME_OK="
where jlink >nul 2>&1
if not errorlevel 1 (
  jlink --add-modules java.desktop,java.prefs,java.logging,java.xml --strip-debug --no-header-files --no-man-pages --compress=1 --output build\runtime-min >nul 2>&1
  if exist build\runtime-min\bin\java.exe set "RUNTIME_OK=1"
)
if defined RUNTIME_OK (
  jpackage --type app-image --name "App Viewer" --dest dist --input build\appinput --main-jar AppViewer.jar --main-class com.macapkinfo.Main --app-version 1.0.2 --runtime-image build\runtime-min --java-options -Xmx2048m
) else (
  jpackage --type app-image --name "App Viewer" --dest dist --input build\appinput --main-jar AppViewer.jar --main-class com.macapkinfo.Main --app-version 1.0.2 --add-modules java.desktop,java.prefs,java.logging,java.xml --java-options -Xmx2048m
)
if errorlevel 1 (
  echo WARNING: jpackage failed, app image skipped. The jar still works via run.bat.
  goto done
)
if exist "dist\App Viewer\App Viewer.exe" echo App OK: "dist\App Viewer\App Viewer.exe" ^(no Java needed^)
:done
echo Run: java -jar dist\AppViewer.jar C:\path\to\app.apk
goto :eof

:fail
echo BUILD FAILED
exit /b 1
