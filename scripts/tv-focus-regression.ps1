<#
.SYNOPSIS
  Weft TV 焦点 / 播放分层专项真机回归脚本（FOCUS-01/02/13/14、PLAYER-04/05/10/12、LIVE-04）。

.DESCRIPTION
  按固定遥控器按键序列遍历：首页顶部桥 -> 内容墙深滚振荡取证 -> 详情/播放返回恢复 ->
  播放中 OK 暂停即进按钮行 -> 暂停态 RIGHT 移动按钮而非快进 -> 控件态按钮行 UP/DOWN 只在焦点层移动、到边界原地停住不换台，播放键恢复收起控制条后，观看态 UP/DOWN 才换台（双模式 A）。
  每一步逐屏截图，并尝试拉取应用导出的诊断文件与崩溃日志。

  脚本只做 keyevent + screencap + pull + logcat，不做坐标点击（避免不同分辨率误触，
  也绕开 MIUI 对 adb input 点击系统安装弹窗的限制）。焦点是否正确以截图青框为准：
  Compose 根节点的 uiautomator 焦点上报可能误报。

  前置：
    1. 手机已开启「USB 调试」；若 adb install 报 INSTALL_FAILED_USER_RESTRICTED，
       需在手机上手动点「继续安装」，或在开发者选项打开「USB 安装」（可能要求小米账号）。
    2. 建议在一个【多 P 视频 / 有连播队列 / B站直播频道】上验证真实切台与底栏「上一个/下一个」按钮；
       单集视频无队列时，按钮行或隐藏态按 UP/DOWN 只会弹「队列到底 / 已经是第一个」HUD、不切台，
       焦点仍停在按钮行（不回无高亮画面层），且不会拉出按钮行 / 不触发 seek，这是预期。
    3. 完整用例与判定标准见 docs/regression-matrix.md 第 3.2 / 3.5 / 3.6 节。

.PARAMETER Apk
  可选。提供则先覆盖安装（release 与已装包签名一致可 -r 覆盖，保留 B站登录）；
  不提供则假定目标包已安装，直接启动。

.PARAMETER Package
  应用包名。release = dev.waylon.weft.tv（默认）；debug = dev.waylon.weft.tv.debug。
  注意 debug 与 release 是不同包，登录态 / 本地数据不共享。

.PARAMETER Device
  adb 设备序列号（adb devices -l）。单设备可省略。

.PARAMETER Adb
  adb.exe 路径，默认 C:\weft-test\platform-tools\adb.exe；不存在时回退 PATH 中的 adb。

.PARAMETER Shots
  截图 / 诊断 / 日志输出目录，默认 C:\weft-test\shots\focus-<时间戳>。

.EXAMPLE
  # 已安装 349 release，直接跑焦点序列
  powershell -ExecutionPolicy Bypass -File .\scripts\tv-focus-regression.ps1 -Device 3453c485

.EXAMPLE
  # 先覆盖安装再跑（MIUI 若弹安装确认，需在手机手动点「继续安装」）
  powershell -ExecutionPolicy Bypass -File .\scripts\tv-focus-regression.ps1 `
    -Apk C:\weft-test\weft-0.64.32-349.apk -Device 3453c485
#>
[CmdletBinding()]
param(
    [string]$Apk,
    [string]$Device,
    [string]$Adb = "C:\weft-test\platform-tools\adb.exe",
    [string]$Shots,
    [string]$Package = "dev.waylon.weft.tv"
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $Adb)) { $Adb = "adb" }
if (-not $Shots) { $Shots = "C:\weft-test\shots\focus-$(Get-Date -Format yyyyMMdd-HHmmss)" }
New-Item -ItemType Directory -Force -Path $Shots | Out-Null
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$prefix = "focus-$stamp"

function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$AdbArgs)
    if ($Device) { & $Adb -s $Device @AdbArgs } else { & $Adb @AdbArgs }
}

# 发一个遥控器键并等待界面稳定。
function Send-Key {
    param([Parameter(Mandatory = $true)][string]$Key, [int]$WaitMs = 750)
    Invoke-Adb -- shell input keyevent $Key | Out-Null
    Start-Sleep -Milliseconds $WaitMs
}

function Save-Shot {
    param([Parameter(Mandatory = $true)][string]$Name)
    $remote = "/sdcard/weft-focus.png"
    Invoke-Adb -- shell screencap -p $remote | Out-Null
    $local = Join-Path $Shots "$prefix-$Name.png"
    Invoke-Adb -- pull $remote $local | Out-Null
    Invoke-Adb -- shell rm $remote | Out-Null
    Write-Host ("  shot  {0}" -f $local)
}

# 一个带预期说明的步骤：打印动作 -> 发键 -> 截图。
function Step {
    param(
        [Parameter(Mandatory = $true)][string]$Title,
        [string]$Key,
        [int]$WaitMs = 750,
        [string]$Shot
    )
    Write-Host ""
    Write-Host ("== {0}" -f $Title) -ForegroundColor Cyan
    if ($Key) { Send-Key -Key $Key -WaitMs $WaitMs }
    if ($Shot) { Save-Shot -Name $Shot }
}

Write-Host "== devices =="
Invoke-Adb -- devices -l
$state = "$(Invoke-Adb -- get-state)".Trim()
if ($LASTEXITCODE -ne 0 -or $state -ne "device") {
    throw "设备未在线（Device='$Device'，state='$state'）。先 adb devices -l 核对，不要在无设备时宣称验收。"
}

if ($Apk) {
    if (-not (Test-Path $Apk)) { throw "APK 不存在: $Apk" }
    Write-Host "== install =="
    $installOut = (& $Adb @(if ($Device) { @("-s", $Device) } else { @() }) install -r $Apk 2>&1 | Out-String)
    Write-Host $installOut
    if ($installOut -match "USER_RESTRICTED|INSTALL_CANCELED|canceled by user") {
        throw "安装被系统拦截（MIUI USB 安装限制）。请在手机上手动点「继续安装」，或在开发者选项开启「USB 安装」后重试；脚本不会绕过系统授权。"
    }
    if ($installOut -notmatch "Success") {
        throw "adb install 失败，见上方输出（签名不一致时需先卸载旧包，会清本地数据 / 登录态）。"
    }
}

Write-Host "== version =="
$verLines = Invoke-Adb -- shell dumpsys package $Package |
    Select-String -Pattern "versionCode|versionName" |
    Select-Object -First 2 |
    ForEach-Object { $_.Line.Trim() }
$verLines | ForEach-Object { Write-Host $_ }
$verOne = ($verLines -join "；")

Write-Host "== cold launch =="
Invoke-Adb -- shell am force-stop $Package | Out-Null
Invoke-Adb -- shell monkey -p $Package -c android.intent.category.LAUNCHER 1 | Out-Null
Start-Sleep -Seconds 4
Save-Shot "00-launch"

# ---------- A. 首页顶部桥：源行 -> 分区 chip -> 首卡 ----------
Step -Title "A1 首页按 DOWN（源行/分区行方向）" -Key "KEYCODE_DPAD_DOWN" -Shot "01-down1"
Step -Title "A2 再按 DOWN（应落到分区行或首卡；记录当前焦点层）" -Key "KEYCODE_DPAD_DOWN" -Shot "02-down2"

# ---------- B. 深滚振荡取证：连续 DOWN，每 3 行截图 ----------
Write-Host ""
Write-Host "== B 内容墙连续 DOWN 深滚（FOCUS-13：不得相邻卡振荡 / 焦点行应稳定） ==" -ForegroundColor Cyan
for ($i = 1; $i -le 12; $i++) {
    Send-Key "KEYCODE_DPAD_DOWN" -WaitMs 720
    if ($i % 3 -eq 0) { Save-Shot ("03-deep-{0}" -f $i) }
}

# ---------- C. 进详情 -> 返回 -> DOWN，验恢复不吞键 ----------
Step -Title "C1 深滚后 CENTER 进详情" -Key "KEYCODE_DPAD_CENTER" -WaitMs 3200 -Shot "04-detail"
Step -Title "C2 BACK 回首页（FOCUS-01/02：焦点应恢复原卡或分区行）" -Key "KEYCODE_BACK" -WaitMs 1700 -Shot "05-back-home"
Step -Title "C3 返回后立即 DOWN 两次（不得无反应 / 不得被恢复点吞键）" -Key "KEYCODE_DPAD_DOWN" -WaitMs 850
Send-Key "KEYCODE_DPAD_DOWN" -WaitMs 850
Save-Shot "06-down-after-back"

# ---------- D. 播放暂停即进按钮行 + 暂停态 RIGHT 移动按钮 ----------
Step -Title "D1 CENTER 进详情（若焦点已在卡片）" -Key "KEYCODE_DPAD_CENTER" -WaitMs 3000 -Shot "07-detail-before-play"
Step -Title "D2 详情主按钮 CENTER 起播（若焦点不在播放按钮，人工用方向键移到播放后再继续）" -Key "KEYCODE_DPAD_CENTER" -WaitMs 4500 -Shot "08-player-playing"
Step -Title "D3 播放中 OK 暂停：应立即出现控制条且播放/暂停按钮有选中青框（FOCUS-14）" -Key "KEYCODE_DPAD_CENTER" -WaitMs 1200 -Shot "09-paused-bar"
Step -Title "D4 暂停态 RIGHT 两次：焦点应在清晰度/倍速等按钮间移动，进度条不应快进" -Key "KEYCODE_DPAD_RIGHT" -WaitMs 700
Send-Key "KEYCODE_DPAD_RIGHT" -WaitMs 700
Save-Shot "10-paused-right"
Step -Title "D5 控件态按钮行 DOWN：已到最底排，必须原地停住、不换台、不收起、焦点框仍在当前按钮（双模式 A，FOCUS-05/14）" -Key "KEYCODE_DPAD_DOWN" -WaitMs 900 -Shot "11-paused-down"

# ---------- E. 播放键恢复 -> 立即回观看态（控制条收起）-> 观看态 UP/DOWN 换台 ----------
# 双模式 A：D3 暂停后焦点在按钮行，D4 RIGHT 移到右侧按钮，D5 DOWN 在按钮行原地停住（不换台）。
# 恢复播放前连按 LEFT 回到最左播放键再 CENTER（onBar=true 且 index=0 -> ClickControl）；
# 351 起在播放键恢复会立即收起控制条回观看态，随后 UP/DOWN 才是换台。控件态若要换台，
# 用行内显式「上一个/下一个」按钮（需真实队列，按队首/队尾门控出现）。
Write-Host ""
Write-Host "== E 回播放键恢复播放，等控制条自动隐藏，再验隐藏态换台（FOCUS-04/05/14、PLAYER-10/12） ==" -ForegroundColor Cyan
for ($i = 0; $i -lt 8; $i++) { Send-Key "KEYCODE_DPAD_LEFT" -WaitMs 180 }
Step -Title "E0 在播放键上 CENTER 恢复播放（控制条随后在播放中自动隐藏）" -Key "KEYCODE_DPAD_CENTER" -WaitMs 1200
Start-Sleep -Seconds 6
Save-Shot "12-controls-hidden"
Step -Title "E1 控制条隐藏时 DOWN（有队列=下一个；无队列=到底 HUD，不弹按钮行/不 seek）" -Key "KEYCODE_DPAD_DOWN" -WaitMs 700 -Shot "13-hidden-down"
Step -Title "E2 控制条隐藏时 UP（有队列=上一个；无队列=第一个 HUD）" -Key "KEYCODE_DPAD_UP" -WaitMs 700 -Shot "14-hidden-up"

# ---------- F. 退出 ----------
Step -Title "F1 BACK 退出播放" -Key "KEYCODE_BACK" -WaitMs 1600
Step -Title "F2 BACK 退出详情" -Key "KEYCODE_BACK" -WaitMs 1600 -Shot "15-back-home-final"

# ---------- G. 诊断文件 + 崩溃日志 ----------
Write-Host ""
Write-Host "== G 拉取诊断文件（需先在应用内「诊断」页点过「导出到文件」） ==" -ForegroundColor Cyan
$diagDir = Join-Path $Shots "diag"
New-Item -ItemType Directory -Force -Path $diagDir | Out-Null
$diagRemote = "/sdcard/Android/data/$Package/files/diag/"
$pull = Invoke-Adb -- pull $diagRemote $diagDir 2>&1 | Out-String
Write-Host $pull
if ($pull -notmatch "pulled|files? pulled") {
    Write-Warning "未拉到诊断文件：请在手机「设置 -> 诊断」点「导出到文件」后重跑本步，或手动 adb pull $diagRemote"
}

$logPath = Join-Path $Shots "$prefix-logcat.txt"
Invoke-Adb -- logcat -d -s AndroidRuntime:E Weft:V | Out-File -FilePath $logPath -Encoding utf8
$crash = "$(Invoke-Adb -- logcat -d -s AndroidRuntime:E)"
if ($crash -match "FATAL EXCEPTION") {
    Write-Warning "检测到 FATAL EXCEPTION，见 $logPath"
} else {
    Write-Host "未发现 FATAL EXCEPTION。"
}

Write-Host ""
Write-Host "== 人工判定清单（对照 docs/regression-matrix.md） ==" -ForegroundColor Green
@(
    "FOCUS-13  03-deep-*：深滚逐行下移、焦点行稳定，无相邻卡振荡/横跳、无半张卡选中。",
    "FOCUS-01/02 05/06：详情返回后焦点恢复原卡或分区行；紧接着 DOWN 立即响应，不吞键、不需再按 BACK。",
    "FOCUS-14  09-paused-bar：OK 暂停瞬间控制条常显且有按钮选中青框；10-paused-right 的 RIGHT 是移动按钮而非快进（进度位置不变）。",
    "FOCUS-04/05/14 09~14：暂停即进按钮行且青框可见；RIGHT 移按钮不 seek；控件态按钮行 DOWN/UP 只在焦点层移动、到边界原地停住，不换台、不丢焦、不回无框画面层；播放键恢复后控制条立即收起回观看态，观看态 UP/DOWN 换台（有队列）且不弹按钮行；控件态换台走显式上/下一个按钮。",
    "PLAYER-12 13/14：切换视频后播放、快进、底部按钮、弹幕仍可用，不出现切换后快进失效。",
    "LIVE-04  若在直播频道：上下换台、频道焦点闭环；直播无进度条/倍速，左右给不支持提示。",
    "COMMON-08 全程无崩溃、无黑屏、无焦点消失到屏幕外；BACK 层级符合预期。"
) | ForEach-Object { Write-Host "  [ ] $_" }

Write-Host ""
# ---------- H. 生成可勾选回归登记表（每次改动一轮，人工核对后回填矩阵） ----------
$report = Join-Path $Shots "回归登记.md"
$fatals = if ($crash -match "FATAL EXCEPTION") { "**发现 FATAL EXCEPTION，见同目录 logcat**" } else { "未发现 FATAL EXCEPTION" }
$md = @"
# weft 焦点 / 播放专项回归登记

- 时间：$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')
- 设备：$Device
- 包：$Package
- 版本：$verOne
- 截图 / 日志目录：$Shots
- 崩溃检测：$fatals

> 用法：逐张查看截图中的青色焦点框（Compose 的 uiautomator 焦点上报可能误报，以青框为准），
> 在「结果」列勾选，并把结论回填到 `docs/regression-matrix.md` 第 7 节执行记录。
> 脚本只做按键 / 截图 / 日志采集，不自动判定焦点对错；任何 ☐失败 都要附截图与复现按键序列。

| 用例 | 对应截图 | 预期 | 结果 | 备注 / 复现 |
|---|---|---|---|---|
| FOCUS-13 深滚稳定 | 03-deep-* | 逐行下移、焦点行稳定，无相邻卡振荡 / 横跳 / 半张卡选中 | ☐通过 ☐失败 | |
| FOCUS-01/02 返回恢复 | 05-back-home、06-down-after-back | 返回恢复原卡或分区行；紧接着 DOWN 立即响应，不吞键、不需再按 BACK | ☐通过 ☐失败 | |
| FOCUS-14 暂停即进按钮行 | 09-paused-bar、10-paused-right | OK 暂停瞬间控制条常显且播放钮有青框；RIGHT 是移动按钮而非快进（进度不变） | ☐通过 ☐失败 | |
| FOCUS-04/05/14 双模式：控件态不换台、观看态换台 | 11-paused-down、12-controls-hidden、13/14 | 按钮行 DOWN/UP 原地/焦点层移动、不换台不丢焦；播放键恢复后条立即收起；观看态 UP/DOWN 换台（有队列）、不弹按钮行；显式上/下一个按钮可换台 | ☐通过 ☐失败 ☐无队列 | |
| PLAYER-12 切视频后可用 | 13-hidden-down、14-hidden-up | 切换后播放、快进、底部按钮、弹幕仍可用，不出现切换后快进失效 | ☐通过 ☐失败 ☐无队列 | |
| LIVE-04 直播（如适用） | 全程 | 上下换台、频道焦点闭环；直播无进度条 / 倍速，左右给不支持提示 | ☐通过 ☐失败 ☐不适用 | |
| COMMON-08 无崩溃 / 黑屏 / 出屏 | 全程 + logcat | 无 FATAL、无黑屏、焦点不消失到屏幕外；BACK 层级符合预期 | ☐通过 ☐失败 | |

## 未验 / 遗留（禁止记通过）

- TV 85 寸 / 真实遥控器 / overscan / 低端盒（FOCUS-12）：手机不可替代，需 TV 真机。
- B站登录态云端收藏默认夹双写、点赞按钮（DETAIL-04）：需手机扫码登录后补测；本地收藏已可验。
- 订阅 JSON / TVBox 真实端到端 SUB-08：需用户提供可用订阅 URL，当前仅 JVM 固定样例。
- 多 P / 连播队列：单集无队列时按钮行 / 隐藏态 UP/DOWN 仅出「到底 / 第一个」HUD 属预期；真实切台、底栏「上一个/下一个」按钮、切集后快进与底部按钮可用性（PLAYER-10/12、FOCUS-11）需真实多 P / 队列 / 直播频道视频验证。
- 搜索返回恢复与中文输入（SEARCH-09）、A站 / PeerTube 切换、我的 / 下载 / 历史 / 设置：本焦点脚本不覆盖，按矩阵源×场景表另跑。
"@
Set-Content -Path $report -Value $md -Encoding utf8
Write-Host ("回归登记表：{0}" -f $report) -ForegroundColor Green

Write-Host ""
Write-Host ("截图 / 日志 / 诊断目录：{0}" -f $Shots) -ForegroundColor Green
Write-Host "完成。请逐张查看青框，填写《回归登记.md》，并把结果登记到 docs/regression-matrix.md 第 7 节。"
