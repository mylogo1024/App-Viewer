param([Parameter(Mandatory = $true)][string]$Root)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

function Say([string]$message) {
    [Console]::Error.WriteLine($message)
}

function Test-Java([string]$path) {
    if ([string]::IsNullOrWhiteSpace($path)) { return $false }
    try {
        & $path -version 2>$null | Out-Null
        return $LASTEXITCODE -eq 0
    } catch {
        return $false
    }
}

$Root = ($Root -replace '"', '').TrimEnd('\')
$arch = if ($env:PROCESSOR_ARCHITECTURE -eq 'ARM64') { 'aarch64' } else { 'x64' }
$dest = Join-Path $Root ("runtime\windows-" + $arch)
if (-not (Test-Path -LiteralPath $dest)) {
    New-Item -ItemType Directory -Path $dest -Force | Out-Null
}

$java = Get-ChildItem -LiteralPath $dest -Recurse -Filter 'java.exe' -File -ErrorAction SilentlyContinue |
        Select-Object -First 1
if ($null -ne $java) {
    if (Test-Java $java.FullName) {
        Write-Output $java.FullName
        exit 0
    }
    Say "已下载的 Java 不可用，将重新下载：$($java.FullName)"
    Remove-Item -LiteralPath $dest -Recurse -Force -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Path $dest -Force | Out-Null
}

$installed = Get-Command java.exe -ErrorAction SilentlyContinue
if ($null -ne $installed -and (Test-Java $installed.Source)) {
    Write-Output $installed.Source
    exit 0
}

$url = "https://api.adoptium.net/v3/binary/latest/17/ga/windows/$arch/jdk/hotspot/normal/eclipse"
$zip = Join-Path $dest 'jdk-download.zip'
Say "未检测到 Java，正在从 Adoptium 官方源下载 JDK 17（windows/$arch）..."
Say "下载地址: $url"
Say "保存位置: $dest"

if (Test-Path -LiteralPath $zip) {
    Remove-Item -LiteralPath $zip -Force -ErrorAction SilentlyContinue
}
try {
    Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
} catch {
    Say "Java 下载失败，请检查网络后重试：$($_.Exception.Message)"
    exit 1
}

try {
    Expand-Archive -LiteralPath $zip -DestinationPath $dest -Force
} catch {
    Say "Java 解压失败：$($_.Exception.Message)"
    exit 1
}
Remove-Item -LiteralPath $zip -Force -ErrorAction SilentlyContinue

$java = Get-ChildItem -LiteralPath $dest -Recurse -Filter 'java.exe' -File -ErrorAction SilentlyContinue |
        Select-Object -First 1
if ($null -eq $java) {
    Say '下载完成但未找到 bin\java.exe。'
    exit 1
}
if (-not (Test-Java $java.FullName)) {
    Say '下载到的 Java 无法运行。'
    exit 1
}
Say "Java 已就绪: $($java.FullName)"
Write-Output $java.FullName
