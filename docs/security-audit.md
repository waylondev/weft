# 安全与质量债核查记录

> 基线：372 / 0.64.55（`4fae71b`）之后的安全加固批次。最后更新：2027-01-02。
>
> 本文记录已落地的安全措施、日志/诊断面的只读核查结论，以及**有意后置**的项，避免把"还没做"误当成"漏了"。证据分三级：**真机**（MI 8 SE 覆盖安装实测）、**单测**（JVM 单元测试）、**代码核查**（只读走查，未真机触发）。

## 1. 已落地措施

| 项 | 做法 | 证据 |
|---|---|---|
| 登录会话 / AI Key 本地加密 | `settings.json` 中 `providerSessions`、AI key 等敏感配置经 Android Keystore（AES-GCM，密钥不可导出、IV 随机、128bit tag）加密；旧明文文件首次启动自动加密迁移，解密失败保留原文件并按默认设置启动，不静默覆盖；加密失败降级写明文保证不丢配置 | 真机：覆盖安装后二次冷启动仍为登录态、无解密异常；单测：`SettingsEncryptionTest` 5 例（加密落盘、旧明文迁移、无 cipher 兼容、损坏密文备份、加密失败降级） |
| 云备份 / 设备迁移关闭 | `allowBackup=false`、`fullBackupContent=false`、`dataExtractionRules` 关闭云备份与迁移；卸载或清数据同删 Keystore 密钥与本地数据 | 代码核查（`AndroidManifest.xml`） |
| Release 签名防呆（本地正式包）+ CI 签名有效性校验 | ① 本地存在 `keystore/weft-release.jks` 时，`assembleRelease` 后由 `verifyReleaseSignature` 用 `apksigner verify --print-certs` 比对固定 SHA-256 指纹（`6ad192df…e63f48`，v2+v3），不匹配直接失败；② CI 无正式 keystore，release 有意回退 debug 签名（`38d3edb` 实测指纹 `cd5229…`），CI 只做 apksigner 签名**有效性**校验并打印指纹（找不到 apksigner / 无 APK 判失败），**不比对正式指纹，其 release 产物不可分发、也不能 `-r` 覆盖正式包**；正式发布包只能在持有 jks 的机器（Windows）构建 | 本地 debug + release 实跑通过；CI `38d3edb`（run `53315409694`）全绿，含有效性校验；正式指纹比对以 Windows 出包时 `verifyReleaseSignature` 为准 |
| 离线下载空间预检 + 残片清理 | 写盘前按"总大小 − 已用 < 预留 50MB"拦截并给出中文提示；分片取消或写异常时删除当前分片残文件，前序分片保留 | 单测：`OfflineDownloadsSpaceTest` 4 例；**未在真机构造低空间/中断下载场景** |
| 日志 / 诊断统一脱敏 | 所有诊断事件在进入事件环前过 `DiagRedact`：URL userinfo、query 中的 `token/sessdata/bili_jct/cookie/auth/sign/api_key` 等、`Authorization`/`Cookie` 头、裸凭证键值；刻意保留 bvid、`page`、焦点日志 `key=bili:…` 等排障信息 | 单测：`DiagRedactTest` 9 例（含完整崩溃堆栈中的凭证） |
| 权限最小化 | 仅 `INTERNET`、`ACCESS_NETWORK_STATE`；不申请相机（扫码为应用内展示二维码）、存储、位置、通讯录等；下载写应用私有目录，无需公共存储权限 | 代码核查（`AndroidManifest.xml`） |

## 2. 日志 / 诊断 / 数据出口核查（2027-01-02）

- **无 `android.util.Log` 直调**：全仓 main 源码未发现直接 `Log.d/i/w/e`，日志统一走 `Diag` 或 `println`。
- **`System.out/err` 分流**：`LogTee` 把 Provider / core 层的 `println` 织入事件环，最终经 `Diag.log` 脱敏；`core:store` 仅有的 4 处 `println` 是本地 JSON/加密/IO 异常 message（不含会话值），同样被脱敏。
- **三个诊断出口共用同一份已脱敏事件环**：屏幕报告 `Diag.report()`、文件导出 `Diag.export()`（写入应用私有外部目录 `diag/`）、局域网诊断端口 `DiagServer`（8388，`/`、`/report.txt`、`/log.txt` 均读事件环；HTML 已做 `& <` 转义）。
- **崩溃文件**：`CrashCatcher` 把完整堆栈写入 `filesDir/crash/crash-*.txt`，该目录**只写不读**（无 UI、导出或 HTTP 出口）；本次补上写入前 `DiagRedact.redact`，避免异常 message 中带凭证 URL 时原文落盘。崩溃摘要另走已脱敏的 `Diag.noteError`。
- **诊断端口开关**：`DiagGate` 在 release 包默认关闭（`BuildConfig.DEBUG` 为默认值），仅用户在「设置 · 诊断」手动开启才监听；端口只读、不接受写操作。**已知残余风险**：手动开启后同一局域网内任意设备可无鉴权读取诊断页（含设备型号、本机 IP、正在看的标题与已脱敏日志）；不开则无网络暴露面。当前不引入端口 token，避免电视端额外输入负担，后续如加鉴权应做成"扫码/一次性口令"而非固定密码。
- **本地使用记录（analytics）**：`AnalyticsBridge` 为白名单只读订阅，仅记录屏幕路由、视频 id/标题、收藏与历史计数、非敏感偏好（清晰度/弹幕/倍速等）、源开关与搜索词；**不读取** `providerSessions`、AI API Key、订阅/播单 URL。事件只写 `filesDir/analytics/events.jsonl`，无网络代码、无上报，可关闭/清空/导出。搜索词属于使用记录的设计内数据（非凭证）。
- **外部深链**：`DeepLink` 只把 `dest` 解析为内部导航（home/search/mine/detail/play/collection/settings 等），未知 key 兜底回首页；不加载任意外部 URL、不读写文件、不执行命令。外部应用可唤起导航到指定视频，属预期的远程排障/验收能力。
- **8388 端口与导出文件均不包含** settings 密文、会话 Cookie、API Key；导出的是文本诊断，不是 `settings.json` 本身。

## 3. 有意后置（不是遗漏）

- **明文 HTTP 的应用层按源授权**：当前系统层 `usesCleartextTraffic=true`（全局），内置源（B站、PeerTube、Internet Archive 等）接口与封面均为 HTTPS，B站还会把 `http://` 封面升级为 HTTPS。全局开关无法直接关闭，因为用户自填的订阅 / CMS / IPTV / 局域网 Jellyfin 会下发任意 CDN 播放域名，静态 `networkSecurityConfig` 白名单无法覆盖运行时域名。
  - 正确方向是**按请求所属 Provider / 来源做应用层授权**，统一覆盖四个网络出口：`core/network/HttpTransport`、播放 `media3-datasource-okhttp`（`StreamingClient`/`PlayerEngine`）、图片 `coil-network-okhttp`、离线下载 `OfflineDownloads` 的 `HttpURLConnection`。
  - 该能力与「订阅多地址 / 自建库（Jellyfin）」同一条功能线落地，且必须在有真实 `http://` 订阅 / IPTV / 局域网源时做真机验收；在此之前 `docs/privacy.md` 已如实告知全局明文开关与风险，建议只添加信任的 `http://` 地址。
- **订阅多地址 / TVBox、Jellyfin 自建库、其他新源（教育类动态 HMAC、西瓜/快手逆向等）、UP 全部投稿与 UP 合集聚合页**：均属内容源扩充或受上游接口限制项，按用户决策整体后置，不与安全债混在同一批次铺开。

## 4. 发布前仍建议补的验证

- 373 升版时在 MI 8 SE 回归：加密迁移后登录/收藏/下载/合集无回归（加密迁移已在 372 安全包验过，升版包再走一遍覆盖安装）。
- 离线下载低空间拦截、分片中断残片清理目前仅单测，真机可在低存储（< 50MB 预留）与下载中杀进程场景各验一次。
- CI 签名步骤已在 `38d3edb` 实跑通过，但仅校验签名有效性；CI 无正式 keystore、release 为 debug 签名，正式指纹 `6ad192…` 只在 Windows 本地出包时强制，发布前需确认 Windows 包指纹与 373 一致（`verifyReleaseSignature` 会自动拦截）。
- 85 寸大屏、物理遥控器、overscan、低端盒仍是发布前最高证据缺口，与安全债无关。
