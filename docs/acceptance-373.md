# Weft 373 / 0.64.56 安全与质量债加固 · 真机验收报告

> 验收时间：2027-01-02（云主机全量单测 / 完整 R8 构建，MI 8 SE 真机覆盖安装回归）
> 设备：MI 8 SE（sirius，Android 10 / API 29，横屏逻辑 2244×1080，density 440），adb 序列号 `3453c485`
> 包：`versionCode=373` / `versionName=0.64.56`，完整 R8 release，签名证书 SHA-256 `6ad192df4ac074c93f52c0fbe22376eca2a85bc07e0a447d87633da062e63f48`（与 347–372 同证书，可 `-r` 保数据覆盖）
> 最终 APK：`3,103,555` B，SHA-256 `e903992043021b4df160c94007b395c18c843f21cee7daf6cff8f4871f3946c2`
> CDN：https://aka.doubaocdn.com/s/ZZCp23uCDx
> 关联：`CHANGELOG.md` 373 条目、`docs/security-audit.md`、`docs/regression-matrix.md` §7.18、`docs/acceptance-372.md`

---

## 0. 最终结论（先看这里）

- 🟢 **登录凭据加密迁移真机通过**：372 明文 `settings.json`（含 B站 SESSDATA、AI Key、订阅 URL）覆盖安装 373 后首次启动自动加密；`force-stop` 二次冷启动仍为「干饭人王老五 / B站账号」登录态，logcat 无 `WeftStore` 解密失败、无 `FATAL EXCEPTION`；收藏 / 缓存 / 订阅数据保留。
- 🟢 **主链无回归**：首页内容流、「我的」（登录态 / 收藏 0 / 缓存 2·242MB）、详情动作条（继续播放 / 收藏 / 点赞 / 评论 / 合集 / 缓存）、合集入口、相关推荐均正常。
- 🟢 **全量单测 659 tests / 95 suites / 0 failures / 0 errors / 0 skipped**；完整 R8 `assembleRelease` 成功，`lintVitalRelease` 通过，签名指纹防呆校验通过。
- 🟡 **下载空间预检 / 分片残片清理**：仅 4 个 JVM 单测覆盖，未在真机制造低存储或下载中断（保护设备上 242MB 缓存，不主动删数据）。
- 🟡 **崩溃堆栈落盘脱敏**：`DiagRedactTest` 9 例（含完整堆栈中带凭证 URL）+ 代码走查；未主动制造崩溃去写 `crash-*.txt`。
- ⚪ **CI 签名校验**：`ci.yml` 步骤已配置，本地用 debug + release APK 实跑 `apksigner` 通过；GitHub Actions 首次实跑结果以远端为准。
- ⚪ **延续未验**：物理遥控器 / 85 寸电视 / overscan / 低端盒（发布前最高证据缺口，本轮为 MI 8 SE 横屏 + adb 深链 / DPAD）；B站云端收藏写操作未做（保护默认收藏夹 5 个真实收藏）；明文「按来源应用层授权」随订阅多地址 / 自建库线落地，本版不做。
- **用户数据保护**：本轮仅覆盖安装、冷启动与深链只读导航、截图 / logcat；未点收藏 / 点赞 / 缓存 / 删除 / 登录登出，未发任何 B站云端写请求。

---

## 1. 背景与改动范围

372 合集交付后，按用户「安全和质量债无论什么时候都要做，但不要把摊子铺太开；TVBox / 自建库 / 其他新源等内容源扩充整体后置」的要求，本版只做安全 / 质量债，**无新功能、无 UI 改版**。372 release 点 `4fae71b` 之后共 3 个提交（已 push `origin/main`）：

| 提交 | 主题 |
| --- | --- |
| `faf10c0` | chore(security)：CI apksigner 校验、release 证书指纹防呆、下载空间预检 + 残片清理、隐私措辞校准 |
| `5084951` | feat(security)：`settings.json` 登录凭据 / AI Key 用 Android Keystore AES-GCM 加密，旧明文自动迁移 |
| `8f44d86` | fix(security)：崩溃堆栈落盘前统一脱敏，新增 `docs/security-audit.md` 并更新隐私文档 |

架构约束：加密只作用于 `settings.json`（含凭证）；`favorites.json` / `history.json` 保持明文（不含凭证，且是本地统一层事实源）。加密接口 `SettingsCipher` 位于 `core:store` commonMain，Android 实现 `AndroidSettingsCipher` 位于 app 模块，core 不依赖 Android Keystore；无 `providerId` 分支。

---

## 2. 各项措施与证据分级

### 2.1 登录凭据 / AI Key 加密（`5084951`）

- **做法**：`AndroidKeyStore` + `AES/GCM/NoPadding`，别名 `weft_settings_aes_gcm_v1`，密钥不可导出；每次加密随机 12B IV，GCM 128bit tag，输出 `Base64(IV||密文+tag)`，带 `WEFTENC1:` 前缀。`WeftStore` 仅对 `FILE_SETTINGS` 加密；启动读到无前缀的旧明文 JSON 时正常解析并在首次写盘时加密回写（一次性迁移）。解密失败（含 cipher 缺失但文件是密文）把原文件 `atomicMove` 为 `settings.json.unreadable-<时间戳>-<随机>` 保留现场，按默认设置启动，不崩溃、不静默覆盖；加密异常 `runCatching` 降级写明文，保证配置不丢、下次启动再迁移。
- **证据**：
  - 🟢 单测 `SettingsEncryptionTest` 5 例：加密落盘不含明文且跨实例读回、旧明文首次加载读回并加密、无 cipher 时保持明文、损坏密文被备份且不崩并可继续写、加密失败降级明文不丢写。
  - 🟢 真机（MI 8 SE，sec2 fast 包 `weft-0.64.55-372-sec2.apk` 首次覆盖安装）：logcat 仅见 keystore 首次生成密钥的一次性 `del USRPKEY/USRSKEY/...` 系统记录（keystore 进程、应用 uid），无 `WeftStore` 失败；`am force-stop` 后二次冷启动首页刷新正常、「我的」仍显示登录账号，证明密钥持久化且跨进程解密成功。
  - 🟢 真机（373 完整 R8 包覆盖安装）：见 §3，登录态与数据保留再次回归。
  - ⚪ 损坏密文备份、加密失败降级两条异常路径仅单测，未在真机手动破坏 `settings.json`（避免影响真实登录与订阅）。

### 2.2 CI 签名校验 + 发布指纹防呆（`faf10c0`）

- **做法**：`app/android-tv/build.gradle.kts` 末尾新增 `expectedReleaseCertSha256=6ad192df…e63f48`；仅当正式 `keystore/weft-release.jks` 存在时给 `assembleRelease` 挂 `doLast { verifyReleaseSignature() }`，用 JDK `ProcessBuilder` 调 `apksigner verify --print-certs` 解析 `SHA-256 digest` 比对，不匹配即构建失败；SDK 路径按 `ANDROID_HOME/ANDROID_SDK_ROOT` → `local.properties` 的 `sdk.dir` → 常见目录解析，apksigner 按 OS 选 `.bat`、build-tools 取版本号最高。`.github/workflows/ci.yml` 在 assemble 后新增 "Verify APK signatures (apksigner)" 步骤，找不到 apksigner 或没有任何 APK 均 `::error::` 退出。
- **证据**：🟢 本地用现有 debug + release APK 实跑通过（debug 证书 `58284bf5…` v2；release 正式证书 `6ad192df…` v2+v3）；373 `assembleRelease` 日志末尾打印 `✅ verifyReleaseSignature: android-tv-release.apk 正式证书指纹匹配 6ad192df…`。⚪ GitHub Actions 远端实跑结果以本次 push 后的 CI 为准（CI 无正式 keystore，release 回退 debug 签名，校验步骤只验证签名有效与证书打印，指纹防呆仅在本地有正式 keystore 时触发）。

### 2.3 离线下载空间预检 + 残片清理（`faf10c0`）

- **做法**：`OfflineDownloads` 新增 `RESERVE_BYTES=50MB` 与纯函数 `hasEnoughSpace(usableBytes, requiredBytes, reserveBytes)`（`requiredBytes<=0` 不拦截）；`download()` 在 probe 得到总大小后、写盘前预检，不足时标记 `FAILED` 并给中文提示后返回；分片取消或 `fetch` 抛异常时删除当前 `part$index.mp4` 残文件，前序已完成分片保留。
- **证据**：🟢 单测 `OfflineDownloadsSpaceTest` 4 例（空间充足放行、不足拦截、预留边界、`required<=0` 不拦截）。⚪ 未在真机制造低存储 / 下载中杀进程（设备有 242MB 缓存，不主动删除或中断真实下载）；真机下载 / 缓存主链在 366–372 已验，本版未改下载成功路径。

### 2.4 日志 / 诊断脱敏补全（`8f44d86`）

- **做法**：`DiagRedact` 在 `Diag.log` 入事件环前统一处理 URL userinfo、query 中 `access_token/refresh_token/id_token/token/sessdata/bili_jct/sid/cookie/authorization/auth/secret/password/passwd/pwd/sign/signature/ticket/jwt/api_key/apikey/appkey/key` 等敏感参数、`Authorization` / `Cookie` 头、裸凭证键值；刻意保留 bvid、`page` 与焦点日志 `key=bili:…`（避免误伤排障信息）。`LogTee` 把 `System.out/err` 织入同一事件环；屏幕报告 `Diag.report()`、文件导出 `Diag.export()`、8388 端口 `DiagServer`（`/`、`/report.txt`、`/log.txt`）都读同一份已脱敏事件环，HTML 做 `& <` 转义。本版补齐的旁路：`CrashCatcher` 写 `filesDir/crash/crash-*.txt` 完整堆栈前也过 `DiagRedact`（该目录只写不读、为应用私有，不被导出 / 8388 暴露，但异常 message 可能携带含凭证 URL）。
- **出口只读核查（代码走查，详见 `docs/security-audit.md` §2）**：
  - 全仓 main 源码无 `android.util.Log` 直调，日志统一走 `Diag` 或 `println`；core 层仅 `WeftStore` 4 处本地 JSON / 加密 / IO 异常 `println`，经 `LogTee` 脱敏。
  - `DiagGate` 在 release 包默认关闭 8388 端口（默认值 `BuildConfig.DEBUG`），仅用户在「设置 · 诊断」手动开启才监听；端口只读、无写操作。已知残余风险：手动开启后同局域网设备可无鉴权读取诊断页（含设备型号 / 本机 IP / 正在看的标题与已脱敏日志），不开则无网络暴露面；当前不引入端口 token 以避免电视端输入负担。
  - 本地使用记录 `AnalyticsBridge` 为白名单只读订阅，仅记录屏幕路由、视频 id / 标题、收藏 / 历史计数、非敏感偏好、源开关与搜索词，**不读** `providerSessions`、AI Key、订阅 / 播单 URL；事件只写本机 `events.jsonl`、无网络上报。
  - 外部深链 `DeepLink` 只解析为内部导航（home/search/mine/detail/play/collection/settings 等），未知 key 兜底回首页，不加载任意外部 URL、不读写文件、不执行命令。
- **证据**：🟢 `DiagRedactTest` 9 例（敏感 query 且保留 bvid/page、URL userinfo、Bearer、多对 Cookie、裸凭证、不误伤焦点 `key=`、中文日志不变、幂等、完整崩溃堆栈中的凭证）。⚪ 未主动制造崩溃验证 `crash-*.txt` 落盘内容；该路径为一行纯函数接线 + 单测覆盖。

### 2.5 备份、权限与隐私文档

- `allowBackup=false`、`fullBackupContent=false`、`dataExtractionRules` 关闭云备份与设备迁移；仅申请 `INTERNET`、`ACCESS_NETWORK_STATE`，无相机 / 存储 / 位置等权限（扫码为应用内展示二维码）。`docs/privacy.md` 更新：凭证已 Keystore 加密与旧明文迁移、诊断 / 崩溃落盘与导出均脱敏、如实说明全局明文流量开关与「按源应用层授权随订阅 / 自建库落地」的后置决策。

---

## 3. 真机回归（MI 8 SE，373 完整 R8 包覆盖安装）

> 截图与 UI dump：Windows 验收机 `C:\weft-test\shots373\`（PNG + 同名 `.xml`，二进制不入库）。
> 深链：`adb shell am start -n dev.waylon.weft.tv/.MainActivity --es dest "<home|mine|detail:<bvid>|...>"`。

### 3.1 装机与版本 🟢

- `adb install -r` Success；`dumpsys package dev.waylon.weft.tv` 确认 `versionCode=373 / versionName=0.64.56`，同证书覆盖，本地收藏 / 缓存 / 历史 / 订阅 / B站登录态保留。
- 设备 APK SHA-256 与构建产物一致（`e9039920…f3946c2`，3,103,555 B）。

### 3.2 R8 正式包下登录凭据解密成功 🟢（本版最关键回归）

- 373 为**完整 R8 混淆包**（非 `-PweftFastRelease=true` 跳收缩包）。覆盖安装后冷启动，「我的」仍显示「干饭人王老五 / B站账号」，收藏 0、缓存 2·242MB；`logcat` 无 `WeftStore` 解密失败，也无 `FATAL EXCEPTION` / `ClassNotFoundException` / `NoClassDefFoundError` / `SerializationException`。
- 证明 Keystore AES-GCM 解密、`WEFTENC1:` 前缀一次性迁移，以及既有 kotlinx.serialization 设置模型在 R8 收缩 / 混淆后均正常（本版加密只作用于 `settings.json`，未改序列化数据模型）。
- 二次冷启动登录保持在 sec2 fast 包（`weft-0.64.55-372-sec2.apk`）已用 `force-stop` 验证；本 R8 包完成首次覆盖安装冷启动 + 首页 / 我的 / 详情 / 合集热切换，登录态稳定。

### 3.3 主链与合集无回归 🟢（截图 `C:\weft-test\shots373\`，`s01`–`s04`）

- `s01_home.png`：首页 B站源 + 推荐分区内容墙，封面 / 时长 / 播放量 / 标题 / UP / 年月日正常。
- `s02_mine.png`：「我的」登录态、我的库、收藏·0、缓存·2 242MB 正常。
- `s03_detail.png`：详情 `BV1cv1ZzeER8`（播放 138.7 万 / 弹幕 5818 / 点赞 18.1 万 / 2026-12-29），动作条「继续播放 / 收藏 / 点赞 / 评论 / 合集 / 缓存」齐全，相关推荐横滑正常。
- `s04_collection.png`：合集 `collection:bili:335692980_457642` 顶部返回 + 标题「合集」，4 列网格、首卡薄荷色焦点描边、分集标题 / 年月日 / 播放量 / 时长正常；R8 下合集页与焦点无回归。

### 3.4 未真机触发项（证据分级，⚪ / 🟡）

- ⚪ **下载低空间拦截 / 分片中断残片清理**：仅 `OfflineDownloadsSpaceTest` 4 例；未在真机制造低存储或下载中断（保护设备上 242MB 缓存，不主动删除 / 中断真实下载）。
- ⚪ **崩溃堆栈落盘脱敏**：`DiagRedactTest` 9 例 + 代码走查；未主动制造崩溃去写 `crash-*.txt`。
- ⚪ **损坏 `settings.json` 备份 / 加密失败降级明文**：仅 `SettingsEncryptionTest` 单测；未在真机手动破坏真实设置文件（避免影响登录与订阅）。
- ⚪ **CI 签名校验 Actions 实跑**：本地 `apksigner` 对 debug / release 包实跑通过、构建期指纹防呆通过；GitHub Actions 远端结果以本次 push 后的 CI 运行为准（CI 无正式 keystore，release 回退 debug 签名，校验步骤验证签名有效）。
- ⚪ **物理遥控器 / 85 寸 / overscan / 低端盒**：本轮为 MI 8 SE 横屏 + adb 深链 / DPAD keyevent，仍是发布前最高证据缺口；MIUI 拦截屏幕 `input tap`，未做触摸点击。

---

## 4. 测试与构建

- 全量 `./gradlew allTests :app:android-tv:testDebugUnitTest`：**95 suites / 659 tests / 0 failures / 0 errors / 0 skipped**（`jvmTest` 354 + `testDebugUnitTest` 305；16 个有测试模块；较 372 的 649 / 93 净增 10 tests / 2 suites：`SettingsEncryptionTest` 5、`OfflineDownloadsSpaceTest` 4、`DiagRedactTest` +1，新增测试类 2 个）。
- `:app:android-tv:assembleRelease`（完整 R8，未跳收缩）BUILD SUCCESSFUL，`lintVitalRelease` 通过；`verifyReleaseSignature` 打印正式证书指纹匹配 `6ad192df…e63f48`。
- APK 3,103,555 B，SHA-256 `e903992043021b4df160c94007b395c18c843f21cee7daf6cff8f4871f3946c2`；`apksigner verify` 签名方案 v2 + v3，证书与 347–372 一致。
- 备注：本版未升 `versionCode` 之外的任何版本号；`versionCode=373 / versionName=0.64.56`。

---

## 5. 后置范围（用户 2027-01-02 明确，勿主动铺开）

- **明文 HTTP 按来源应用层授权**：当前系统层 `usesCleartextTraffic=true`（全局），内置源均 HTTPS；正确方向是按请求所属 Provider / 来源授权，统一覆盖 `core/network/HttpTransport`、播放 `media3-datasource-okhttp`、图片 `coil-network-okhttp`、离线下载 `OfflineDownloads` 的 `HttpURLConnection` 四个出口；与订阅多地址 / Jellyfin 自建库同线落地，且需真实 `http://` 订阅 / IPTV / 局域网源真机验收。
- **内容源扩充整体后置**：TVBox / 订阅多地址整条线、Jellyfin 自建库、其他新源（教育类动态 HMAC、西瓜 / 快手逆向）。
- **B站作者能力**：UP 全部投稿（wbi + 风控，登录态专项验证通过前不做，禁止搜索冒充投稿）、UP 合集聚合页（接口可用但默认不做入口）。
- 不做备份恢复、弹幕屏蔽词等边缘功能；竖屏不做旋转 / 重力方向大改。
- 85 寸大屏 / 物理遥控器 / overscan / 低端盒子仍是发布前最高证据缺口（手机 adb 不能替代）。

---

## 6. 数据安全

本轮仅 `adb install -r` 覆盖安装、`am start` 深链、截图与 `logcat` 只读抓取；未点击收藏 / 点赞 / 缓存 / 删除，未登录 / 登出，未调用任何 B站云端写接口。验收后设备本地收藏（0）、缓存（2 条 / 242MB）、订阅（3 条）、观看历史与 B站登录态保持验收前状态；云端默认收藏夹 5 个真实收藏未触碰。
