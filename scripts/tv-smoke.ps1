<#
.SYNOPSIS
  Weft TV 真机冒烟遍历 + 取证脚本（只做遍历/截图/日志，不判定焦点）。

.DESCRIPTION
  覆盖安装、核对版本、冷启动、按固定方向键遍历首页/内容墙/详情/返回，逐屏截图并导出崩溃日志。
  焦点是否正确以截图青框为准（Compose 根节点的 uiautomator 焦点上报可能误报）。
  搜索 / 播放控制 / 直播 / 面板 / 分页等深度用例按 docs/regression-matrix.md 手动执行。

.PARAMETER Apk
  release 或 debug APK 路径。

.PARAMETER Device
  adb 设备序列号（adb devices -l）。单设备可省略。

.PARAMETER Adb
  adb.exe 路径，默认 C:\weft-test\platform-tools\adb.exe；不存在时回退到 PATH 中的 adb。

.PARAMETER Shots
  截图与日志输出目录，默认 C:\weft-test\shots。

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\scripts\tv-smoke.ps1 -Apk C:\weft-test\weft-0.64.30-347.apk -Device 3453c485
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)] [string]$Apk,
    [string]$Device,
    [string]$Adb = "C:\weft-test\platform-tools\adb.exe",
    [string]$Shots = "C:\weft-test\shots",
    [string]$Package = "dev.waylon.weft.tv"
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $Adb)) { $Adb = "adb" }
if (-not (Test-Path $Apk)) { throw "APK 不存在: $Apk" }
New-Item -ItemType Directory -Force -Path $Shots | Out-Null
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$prefix = "smoke-$stamp"

function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$AdbArgs)
    if ($Device) { & $Adb -s $Device @AdbArgs } else { & $Adb @AdbArgs }
}

function Send-Key {
    param([string]$Key, [int]$WaitMs = 650)
    Invoke-Adb shell input keyevent $Key | Out-Null
    Start-Sleep -Milliseconds $WaitMs
}

function Save-Shot {
    param([string]$Name)
    $remote = "/sdcard/weft-smoke.png"
    Invoke-Adb shell screencap -p $remote | Out-Null
    $local = Join-Path $Shots "$prefix-$Name.png"
    Invoke-Adb pull $remote $local | Out-Null
    Invoke-Adb shell rm $remote | Out-Null
    Write-Host "shot: $local"
}

Write-Host "== devices =="
Invoke-Adb devices -l

$state = "$(Invoke-Adb get-state)".Trim()
if ($LASTEXITCODE -ne 0 -or $state -ne "device") {
    throw "设备未在线（Device='$Device'，state='$state'）。先 adb devices -l 核对，不要在无设备时宣称验收。"
}

Write-Host "== install =="
Invoke-Adb install -r $Apk
if ($LASTEXITCODE -ne 0) { throw "adb install 失败（签名不一致时先卸载旧包，注意会清本地数据）。" }

Write-Host "== version =="
Invoke-Adb shell dumpsys package $Package |
    Select-String -Pattern "versionCode|versionName" |
    Select-Object -First 2

Write-Host "== launch =="
Invoke-Adb shell monkey -p $Package -c android.intent.category.LAUNCHER 1 | Out-Null
Start-Sleep -Seconds 4
Save-Shot "01-launch"

# 首页 -> 内容墙 -> 横向移动 -> 进详情 -> 滚动 -> 返回
Send-Key "KEYCODE_DPAD_DOWN"
Save-Shot "02-home-down"
Send-Key "KEYCODE_DPAD_DOWN"
Send-Key "KEYCODE_DPAD_RIGHT"
Send-Key "KEYCODE_DPAD_RIGHT"
Save-Shot "03-wall-move"
Send-Key "KEYCODE_DPAD_DOWN"
Send-Key "KEYCODE_DPAD_CENTER" -WaitMs 3000
Save-Shot "04-detail"
Send-Key "KEYCODE_DPAD_DOWN" -WaitMs 900
Save-Shot "05-detail-scroll"
Send-Key "KEYCODE_BACK" -WaitMs 1300
Save-Shot "06-back-home"
Send-Key "KEYCODE_BACK" -WaitMs 1300
Save-Shot "07-back-again"

$logPath = Join-Path $Shots "$prefix-logcat.txt"
Invoke-Adb logcat -d -s AndroidRuntime:E Weft:V | Out-File -FilePath $logPath -Encoding utf8
Write-Host "log: $logPath"

$crash = "$(Invoke-Adb logcat -d -s AndroidRuntime:E)"
if ($crash -match "FATAL EXCEPTION") {
    Write-Warning "检测到 FATAL EXCEPTION，见 $logPath"
} else {
    Write-Host "未发现 FATAL EXCEPTION。"
}

Write-Host "完成。请按 docs/regression-matrix.md 人工核对焦点青框，并补做搜索/播放/直播/面板等深度用例。"
