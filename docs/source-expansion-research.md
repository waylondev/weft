# 源扩容调研：全量验证结论

调研时间：2026-12-30
方法：只读探测——匿名 curl 打公开接口（无 cookie、无登录）、抓页面内联数据、读社区已有实现源码。**没有改任何 provider 代码。**
判定标准：① 免登录能否取到列表；② 能否取到可播的直链；③ 画质是否够电视（≥720p 横屏）；④ 接口是否稳定、有文档。

## 一句话结论

**免登录 + 1080p 横屏 + 有列表 + 能播，四个条件同时满足的源，目前只有国家中小学智慧教育平台（且播放地址还差一个 `x-nd-auth`）。** 其余全部卡在登录墙、DRM、签名风控或画质上。

## 验证矩阵（均为 2026-12-30 实测）

| 候选 | 列表/目录 | 播放直链 | 免登录 | 画质 | 结论 |
|---|---|---|---|---|---|
| 国家中小学智慧教育平台 | ✅ 200 | ⚠️ 403（需 `x-nd-auth`） | 目录免登录 | 1080p HLS | **唯一值得接** |
| B站（已接） | ✅ | ✅ | ✅ | 1080p | 已有 |
| AcFun（已接） | ✅ | ✅ | ✅ | 720/1080p | 已有 |
| CCTV / 央视网 `api.cntv.cn` | ❌ `1002 data empty` / `1100 拒绝访问` | ❌ 直播 `ack:no` | 部分 | — | 参数与签名不明，不做 |
| 1905 电影网 | ❌ 403（含 API） | ❌ | ❌ | — | 不做 |
| 中国大学MOOC | ❌ `code:-1010`（要 POST+csrf） | ❌ 阿里云点播 token | ❌ | 1080p | 不做 |
| 学堂在线 | ❌ `error_code:60002`（要签名） | ❌ | ❌ | — | 不做 |
| 网易公开课 | ⚠️ 302 跳转，页面 200 | 未见公开 JSON | 部分 | 480/720p | 不做 |
| 搜狐视频 API | ❌ 404 | ❌ | ❌ | — | 不做 |
| 好看视频 / 微博视频 / 优酷 | ❌ 需签名或 302 | ❌ | ❌ | — | 不做 |
| 芒果TV / 咪咕 / 腾讯 / 爱奇艺 | ❌ 登录 + DRM | ❌ | ❌ | 1080p+ | 不做（DRM） |
| 西瓜视频 | ❌ `item_list:[]` | ❌ | ❌ | 竖屏 | 不做 |
| 快手 | ⚠️ 仅热搜词 | ❌ `result:2` 未登录 | 部分 | 竖屏 | 不做 |
| 抖音 | ❌ | ❌ | ❌ | 竖屏 | 不做 |
| PeerTube（仓库已有） | ✅ | ✅ | ✅ | **480p 上下** | 砍掉（画质） |
| archive.org（仓库已有） | ✅ | ✅ | ✅ | **480p + 首屏十几秒** | 砍掉 |
| iptv-org 公开直播源 | ✅ 158 条中国频道 | ⚠️ 抽样 18 条活 7 条（39%） | ✅ | 720p~1080p | 可选，做「直播」独立入口才接 |
| Vimeo / Dailymotion / YouTube | — | — | — | — | 本机网络 503，且国内电视场景无意义 |

> 说明：`200` 的首页（凤凰、好看、芒果等）只是 SPA 壳，没有接口证据，一律不认。

## 唯一候选：国家中小学智慧教育平台

### 接口（匿名 200，实测字节数）

| 接口 | 结果 |
|---|---|
| `s-file-2.ykt.cbern.com.cn/zxx/ndrs/national_lesson/teachingmaterials/version/data_version.json` | 200 / 435 B，返回 `part_*.json` 分片清单 |
| `s-file-1.ykt.cbern.com.cn/zxx/ndrs/tags/tch_material_tag.json` | 200 / 565 KB，教材标签树 |
| `s-file-2.ykt.cbern.com.cn/zxx/ndrs/tags/national_lesson_tag.json` | 200 / 807 KB，课程标签树 |
| `s-file-2.ykt.cbern.com.cn/zxx/ndrs/national_lesson/teachingmaterials/part_100.json` | 200 / 1.8 MB，1000 条教材条目 |
| `s-file-1.ykt.cbern.com.cn/zxx/s_course/v1/x_class_hour_activity/{id}/resources.json` | 200 / 8 KB，单课时资源包 |
| `s-file-1.ykt.cbern.com.cn/zxx/s_course/v2/activity_sets/{id}/fulls.json` | 200 / 41 KB，课程包 32 课时 |

老文章写的 `ndrv2` 已改成 `ndrs`。

### 画质（实测样例：中学序曲·第一课时）

| quality | 分辨率 | 时长 | key |
|---|---|---|---|
| 4 | 1920×1080 | 1216 s | `href-m3u8` / `href` |
| 3 | 1280×720 | 1216 s | `href-720p-m3u8` |
| 2 | 852×480 | 1216 s | `href-480p-m3u8` |
| 1 | 640×360 | 1216 s | `href-360p-m3u8` |

直链写在 `video_extend.files[]` 里，天生对应 `PlaybackCandidate(height, HLS)`。

### 卡点：`x-nd-auth`

CDN 响应头列出允许的自定义头：`sdp-app-id`、`x-nd-auth`。四个域名（r1/r2/r3-ndr、c1）全部 403，空值 / 随机串 / 假 JWT 无效。`Range` 在允许头里，说明支持拖动。

结论：**登录态换 token 才有播放地址**。这是这条源唯一未解决的问题，也是唯一值得继续投入的点。

## 可选：iptv-org 公开直播

`https://iptv-org.github.io/iptv/countries/cn.m3u` 200 / 34 KB / 158 条中国频道。抽样 18 条：7 条可用（HLS 200，含 1080p/720p），CCTV 主频道本机 503（出口限制或源失效）。**稳定性靠不住，只有真要做「电视直播」这个独立入口时才值得碰**，且需要持续验活。

## 明确不做

- 短视频三兄弟（抖音/西瓜/快手）：竖屏低码率 + 签名风控，投 85 寸必糊。
- 长视频平台（腾讯/爱奇艺/优酷/芒果/咪咕）：DRM。
- PeerTube / archive.org：画质与延迟已由实践否决。
- 为不全的源放「假入口」。

## 待拍板

1. 教育源是否按「形态 A（压进分区：`catalog()` 给学段/学科/年级，`section(key)` 给课时，`episodes` 出分集）」来做？
2. 是否开「教育平台账号登录」只用于换 `x-nd-auth`（不做云端同步、不设墙）？不做就只到「详情 + 外链」。
3. 直播要不要？要就单独立口，别混进点播首页。

## 参考实现（都是社区逆向，无官方文档）

- [happycola233/tchMaterial-parser](https://github.com/happycola233/tchMaterial-parser) 8.3k ★，2026-12-28 — 接口整理最活跃
- [hantang/smartedu-dl-go](https://github.com/hantang/smartedu-dl-go) — `internal/dl/resources.go` 列了全部端点 + `SMARTEDU_TOKEN` 处理
- [alterem/knowledge-grab](https://github.com/alterem/knowledge-grab) 569 ★ — 目录树 → 课时取数链路
- [52beijixing/smartedu-download](https://github.com/52beijixing/smartedu-download) 886 ★ — 旧版接口（路径已过时）
- [cv-cat/XiguaApis](https://github.com/cv-cat/XiguaApis)、[CharlesPikachu/videodl](https://github.com/CharlesPikachu/videodl) 3.5k ★ — 短视频逆向现状，用来确认「不做」的成本
