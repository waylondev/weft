# 源扩容调研：全量验证结论

调研时间：2026-12-30（末次更新：2026-12-30 晚）
方法：只读探测——匿名 curl 打公开接口（无 cookie、无登录）、抓页面内联数据、读社区已有实现源码。
判定标准：① 免登录能否取到列表；② 能否取到可播的直链；③ 画质是否够电视（≥720p 横屏）；④ 接口是否稳定、有文档；⑤ 普通用户能不能零门槛用起来。

## 一句话结论

**"免登录 + 1080p 横屏 + 有列表 + 能播 + 普通用户零门槛"，五条同时满足的源，中文侧只有 B站一家。**
教育类看上去最该接（国家中小学智慧教育平台、中国大学MOOC、学堂在线……），实测全部卡在同一件事上：**播放地址要按请求现算的 HMAC 签名或登录态**，普通电视用户拿不到，装个 App 不该先教人扒 localStorage——所以整类放弃。
GitHub 上的"多源方案"也不是直连官方 API，而是三条生态路径（采集接口 / 订阅配置 / 自建聚合服务），其中前两条**仓库已经用 `provider/subscription` 覆盖**。

## 验证矩阵（均为本机匿名实测）

| 候选 | 列表/目录 | 播放直链 | 免登录 | 画质 | 结论 |
|---|---|---|---|---|---|
| B站（已接） | ✅ | ✅ | ✅ | 1080p | 已有；本次补「校园学习 208」二级分区 |
| AcFun（已接） | ✅ | ✅ | ✅ | 720/1080p | 已有 |
| 订阅源 CMS v10 / TVBox（已接） | ✅ | ✅（第三方采集站） | ✅ | 由采集站决定 | 已有；教育/纪录片类目靠它补 |
| PeerTube（仓库已有） | ✅ | ✅ | ✅ | 480p 上下 | **保留**，开关控制、默认开，用户可关 |
| archive.org（仓库已有） | ✅ | ✅ | ✅ | 480p + 首屏十几秒 | **保留**，同上 |
| 国家中小学智慧教育平台 | ✅ 200 | ❌ 403（`x-nd-auth` 逐请求 HMAC） | 目录免登录 | 1080p HLS | **不做**：普通用户拿不到凭据 |
| 好大学在线 cnmooc | ❌ 503 | ❌ | — | — | 站点本身不可用 |
| 优课联盟 uooc | ⚠️ 页面 200 | ❌ 页面内 0 条 m3u8/mp4 | 部分 | — | 不做 |
| 智慧树 | ⚠️ 页面 200 | ❌ 0 条直链 | 部分 | — | 不做 |
| 中国大学MOOC | ❌ `code:-1010`（要 POST+csrf） | ❌ 阿里云点播 token | ❌ | 1080p | 不做 |
| 学堂在线 | ❌ `error_code:60002`（要签名） | ❌ | ❌ | — | 不做 |
| 网易公开课 | ⚠️ 页面 200 | ❌ `/api/v1/video/list`、`/api/course/list` 全 404 | 部分 | 480/720p | 不做 |
| CCTV / 央视网 `api.cntv.cn` | ❌ `1002 data empty` / `1100 拒绝访问` | ❌ 直播 `ack:no` | 部分 | — | 参数与签名不明，不做 |
| 1905 电影网 | ❌ 403（含 API） | ❌ | ❌ | — | 不做 |
| 搜狐视频 API | ❌ 404 | ❌ | ❌ | — | 不做 |
| 好看视频 / 微博视频 / 优酷 | ❌ 需签名或 302 | ❌ | ❌ | — | 不做 |
| 芒果TV / 咪咕 / 腾讯 / 爱奇艺 | ❌ 登录 + DRM | ❌ | ❌ | 1080p+ | 不做（DRM） |
| 西瓜视频 | ❌ `item_list:[]` | ❌ | ❌ | 竖屏 | 不做 |
| 快手 | ⚠️ 仅热搜词 | ❌ `result:2` 未登录 | 部分 | 竖屏 | 不做 |
| 抖音 | ❌ | ❌ | ❌ | 竖屏 | 不做 |
| iptv-org 公开直播源 | ✅ 158 条中国频道 | ⚠️ 抽样 18 条活 7 条（39%） | ✅ | 720p~1080p | 由播单方式承载；CETV 教育频道本机 503/302 |
| Odysee / LBRY | — | — | — | — | 本机 503（出口不可达），国内无可用性 |
| Invidious / Piped（YouTube 镜像） | — | — | — | — | 本机 503，国内无可用性 |
| Wikimedia Commons | — | — | — | — | 本机 503；内容以短片为主 |
| Jellyfin / Emby（自建媒体库） | ✅ REST 公开 | ✅ 直出 | ✅ 自己的服务器 | 由片库决定 | **唯一值得新增的选项**，见下文 |

> 说明：`200` 的首页（凤凰、好看、芒果等）只是 SPA 壳，没有接口证据，一律不认。

## 为什么教育类整类不做

### 智慧教育平台：卡在 `x-nd-auth`，而且不是静态 token

- 目录与课时接口全匿名 200：`s-file-*.ykt.cbern.com.cn/zxx/ndrs/...`（老文章的 `ndrv2` 已改成 `ndrs`），1080p/720p/480p/360p 四档 HLS 直链就明文写在 `video_extend.files[]` 里。
- 但 CDN 四域名（`r1/r2/r3-ndr`、`c1`）对 m3u8 一律 403，允许头只认 `sdp-app-id`、`x-nd-auth`。
- 社区实现（[happycola233/tchMaterial-parser](https://github.com/happycola233/tchMaterial-parser) 的 `auth.py`）写明：`mac = Base64(HMAC-SHA256(mac_key, "{nonce}\n{METHOD}\n{path?query}\n{host}\n"))`，`nonce` 是服务器时间 + 8 位随机、绑定 URL 与 host、几秒过期。`mac_key` 来自浏览器 localStorage 里 `ND_UC_AUTH-*` 的 JSON。
- 占位头兜底（`MAC id="0",nonce="0",mac="0"`）实测课时与教材仍 403 → 这条 CDN 属于严格批，伪造过不去。

**结论**：这不是"加个登录按钮"能解决的，是要让用户在电视上开浏览器控制台抠三个字段。产品上是不可接受的入口，放弃。

### 其他教育平台

MOOC / 学堂在线 / 优课联盟 / 智慧树 / 网易公开课 / 好大学在线：要么接口要签名（`-1010`、`60002`），要么页面内根本没有直链（服务端渲染的分集播放器），要么站点本身 503。没有一个能匿名拿到可播地址。

## GitHub 上还有哪些"视频源方案"

| 路径 | 代表项目 | 本质 | 我们的状态 |
|---|---|---|---|
| 采集接口聚合 | [j4Uq/TVBoxOSC](https://github.com/j4Uq/TVBoxOSC) 18k★ | 第三方 CMS v10 采集站，`ac=videolist` / `ac=detail` | **已实现**：`provider:subscription` 支持 CMS v10 |
| 订阅配置 | [LibreSpark/LibreTV](https://github.com/LibreSpark/LibreTV) 28k★、[hafrey1/LunaTV-config](https://github.com/hafrey1/LunaTV-config) 4.8k★ | 一份 JSON 列出多个 `sites[].api`，Actions 每日验活 | **已实现**：`provider:subscription` 支持 TVBox/LibreTV JSON |
| 自建聚合服务 | [mtvpls/MoonTVPlus](https://github.com/mtvpls/MoonTVPlus) 4k★ | 自己跑一个服务端，客户端只连它 | 不做：要用户自建服务器，超出电视 App 边界 |
| 自建媒体库 | [jellyfin/jellyfin](https://github.com/jellyfin/jellyfin) 40k★ | 用户自己的片库，REST 全公开、直出播放 | **待评估**：唯一"零签名、零登录墙、画质由用户自己保证"的候选 |

**没有任何一个开源项目直连平台官方 API**——国内视频平台的播放地址要么签名、要么 DRM、要么登录态，社区方案一律绕过第三方采集站。这也是为什么"订阅源"是这块唯一可持续的形状：地址交给用户填，我们不内置、不逆向。

## 合法性与可用性边界

- 不做签名逆向、不做 DRM 绕过、不内置任何采集站地址（用户自填、可随时换）。
- `PeerTube` / `archive.org` 画质一般，但**只提供能力、开不开由用户决定**，默认开、开关可关。
- 短视频三兄弟（抖音/西瓜/快手）：竖屏低码率 + 签名风控，投 85 寸必糊，不做。
- 长视频平台（腾讯/爱奇艺/优酷/芒果/咪咕）：DRM，不做。

## 结论与后续

1. **中文内容靠 B站吃满**：一级分区已有知识 36 / 科技 188 / 纪录片 177；本次新增二级分区「校园学习」208（公开课、四六级、考研、竞赛）。
   `ranking/v2` 对二级 rid 回 -400，改走老版 `ranking/region?rid=208&day=3`——**真分区榜，不是拿关键词搜索冒充分区**。
2. **教育/纪录片类目靠订阅源补**：用户贴一个带这些类目的采集接口即可，零内置。
3. **画质一般的源保留开关**，不替用户做"砍掉"的决定。
4. 待评估：是否接 `provider:jellyfin`（自建媒体库），这是目前唯一还没试过、且不违反上述边界的源形态。

## 参考实现（都是社区逆向，无官方文档）

- [happycola233/tchMaterial-parser](https://github.com/happycola233/tchMaterial-parser) 8.3k★ — 智慧教育平台接口整理最活跃，`auth.py` 是 HMAC 签名的一手证据
- [hantang/smartedu-dl-go](https://github.com/hantang/smartedu-dl-go) — `internal/dl/resources.go` 列了全部端点 + `SMARTEDU_TOKEN` 处理
- [alterem/knowledge-grab](https://github.com/alterem/knowledge-grab) 569★ — 目录树 → 课时取数链路
- [cv-cat/XiguaApis](https://github.com/cv-cat/XiguaApis)、[CharlesPikachu/videodl](https://github.com/CharlesPikachu/videodl) 3.5k★ — 短视频逆向现状，用来确认"不做"的成本
