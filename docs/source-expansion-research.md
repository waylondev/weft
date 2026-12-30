# 源扩容调研：短视频 + 教育类

调研时间：2026-12-30
调研方式：只读探测（curl 打公开接口、抓分享页、读社区已有实现源码），**没有改动任何 provider 代码**。

结论先行：**能真正给电视端带来「内容更丰富」的只有教育类的国家中小学智慧教育平台**；短视频类的西瓜/快手/抖音在无登录、无逆向签名的情况下拿不到列表，也拿不到播放地址，不建议作为第一批。存量里还有两个已写好但没装配的 provider（PeerTube / archive.org），成本最低。

---

## 1. 候选矩阵

| 候选 | 列表/分类 | 搜索 | 播放地址 | 匿名可用 | 结论 |
|---|---|---|---|---|---|
| 国家中小学智慧教育平台 | ✅ 目录树 + 课时列表 | ❌ 无公开搜索 | ⚠️ m3u8 直链内嵌，但 CDN 要 `x-nd-auth` | 目录 ✅ / 播放 ❌ | **第一批候选**，形态要做「教材→单元→课时」 |
| 西瓜视频 | ❌ | ❌ | ⚠️ 分享页内联数据 | ❌ | 暂缓（需签名逆向） |
| 快手 | ⚠️ 仅热榜 | ❌ 需登录态 | ❌ 需 cookie + 签名 | 部分 | 暂缓 |
| 抖音 | ❌ | ❌ | ❌ | ❌ | 不做（历史项目 aiview 已证） |
| PeerTube（仓库已有模块） | ✅ | ✅ | ✅ | ✅ | **最低成本收益**，建议装配 |
| archive.org（仓库已有模块） | ✅ | ✅ | ✅ | ✅ | 可装配，注意首屏延迟与画质 |
| 央视频 / 国家开放大学 / 中国大学MOOC | 未验证 | 未验证 | 未验证 | — | 待验证 |

---

## 2. 实测证据（2026-12-30，匿名请求、无 cookie）

### 2.1 国家中小学智慧教育平台（basic.smartedu.cn）

社区实现（[hantang/smartedu-dl-go](https://github.com/hantang/smartedu-dl-go)）里现在的接口已经是 `ndrs` 目录，不是网上老文章写的 `ndrv2`：

| 接口 | 结果 |
|---|---|
| `https://s-file-2.ykt.cbern.com.cn/zxx/ndrs/national_lesson/teachingmaterials/version/data_version.json` | **200**，435 B，返回 1000 条/分片的 `part_*.json` 清单 |
| `https://s-file-1.ykt.cbern.com.cn/zxx/ndrs/tags/tch_material_tag.json` | **200**，565 KB，教材标签树（学段/学科/版本） |
| `https://s-file-2.ykt.cbern.com.cn/zxx/ndrs/tags/national_lesson_tag.json` | **200**，807 KB，课程标签树（`zxxxd`/`zxxnj` 等维度） |
| `https://s-file-2.ykt.cbern.com.cn/zxx/ndrs/national_lesson/teachingmaterials/part_100.json` | **200**，1.8 MB，1000 条教材条目，带标题、封面、tag_list |
| `https://s-file-1.ykt.cbern.com.cn/zxx/s_course/v1/x_class_hour_activity/{activityId}/resources.json` | **200**，8 KB，单课时资源包 |
| `https://s-file-1.ykt.cbern.com.cn/zxx/s_course/v2/activity_sets/{setId}/fulls.json` | **200**，41 KB，一个课程包 32 个课时 + 时长 + 位图 |

课时资源里视频直链是**直接写在 JSON 里**的，多档位可选（实测样例「中学序曲（第一课时）」）：

```
https://r1-ndr.ykt.cbern.com.cn/edu_product/esp/assets/{resourceId}.t/zh-CN/{ts}/videos/{hash}-1920x1080-....m3u8
https://r1-ndr.ykt.cbern.com.cn/edu_product/esp/assets/{resourceId}.t/zh-CN/{ts}/videos/{hash}-1280x720-....m3u8
```

`video_extend.files[]` 里每档都带 `quality`、`width/height`、`duration`、`tech_info_key`（`href`、`href-m3u8`、`href-720p-m3u8`…），正好映射成 `PlaybackCandidate(height, container=HLS)`。

**卡点**：CDN 返回 403，响应头里明确写了允许的自定义头：

```
access-control-allow-headers: Accept, Content-Type, Authorization, sdp-app-id, Accept-Language, Range, x-nd-auth
```

试过空值、随机串、假 JWT 全部 403。也就是说**目录和结构匿名可取，播放地址必须带有效 `x-nd-auth`**（平台登录态换来的，有时效）。这不是「顺手就能播」，要么做平台账号登录，要么只做「列目录 + 交给浏览器打开」。

### 2.2 西瓜视频

`https://m.ixigua.com/douyin/share/video/{vid}` 匿名抓取 **200 / 65 KB**，页面里确实有 `window._ROUTER_DATA`，但：

```json
{"status_code": 0, "item_list": []}
```

`item_list` 是空的——详情数据不再走匿名 SSR 下发，得带 cookie / `a_bogus` 类签名（社区项目 [cv-cat/XiguaApis](https://github.com/cv-cat/XiguaApis) 就是专门做这套逆向的）。没有任何公开的 feed / 分区 / 搜索 HTTP 接口。

### 2.3 快手

`https://www.kuaishou.com/graphql` 匿名可通，但能力面很窄：

| operationName | 匿名结果 |
|---|---|
| `visionHotRank` | **200**，正常返回热搜词列表（不是视频） |
| `visionSearchPhoto` | `{"result":2, "error_msg":null}` — 未登录错误码 |

历史项目 aiview（`aiview-cli/internal/platform/kuaishou/`，2026-12 归档）也只做了热榜 / 搜索 / 用户信息三件，**没有 playurl**。所以快手在 weft 里连「能播」这一关都过不了。

> 补充：`/tmp/aiview` 里的六个平台实现（bilibili/douyin/kuaishou/weibo/xiaohongshu/zhihu）都是元数据或搜索客户端，**没有一个是可播放的视频源**。这条历史线索到此为止，不必再翻。

---

## 3. 建议的接入顺序

### 第一批（低成本，先做）

**PeerTube**：模块已在 `provider/peertube/`，只是没在 `di/AppModule.kt` 里装配。公开实例（blender.peertube.tv 等）有 `/api/v1/videos` 分页、`/api/v1/search/videos`、缩略图与 mp4/hls 直链，**匿名、无签名、无 region 限制**。唯一要做的是挑几个稳定实例 + 允许用户自填实例地址，避免单实例挂掉就整源空。

**archive.org**：模块也在，`advancedsearch.php` + `metadata/{id}` 都能匿名。之前不装配的理由是「检索常十几秒、画质多为 480p」，这条今天依然成立——建议**只保留「按集合浏览」不做关键词全站检索**，把首屏 P95 压下来再考虑打开。

### 第二批（新写，需要决策）

**国家中小学智慧教育平台**，这是唯一能真正让内容厚度上一个台阶的源，但它是**有层级目录的源**，和现在「首页分区 → 卡片墙」的形态不是一回事：

- 形态 A（推荐）：新写 `provider/smartedu`，用 `catalog()` 给「学段/学科/年级」三档，`section(key)` 直接吃 `part_*.json` 里已经带的教材/课程条目，卡片点进去是 `detail()` 里的**课时列表**（`episodes`），每集 resolve 到对应 m3u8。这样**不用改任何 UI**，目录树压进 `section key`（例如 `lesson:小学语文:三年级上`）。
- 形态 B：真做三层目录页，需要新接口（`ChapterTreeProvider`），动 `ProviderHub` 和首页导航，成本明显更高，且与「首页就是分区墙」的现有设计冲突。
- 播放必须解决 `x-nd-auth`：见于 `SMARTEDU_TOKEN` 一类的登录态换取。**这意味着要么开一个「教育平台账号登录」，要么这条源只能到「详情页 + 复制链接」为止。**

---

## 4. 明确不建议做的

- **抖音 / 西瓜 / 快手做推荐流**：三个都要签名逆向 + cookie，风控频繁变更，维护成本会盖过收益，而且和产品定位（电视端稳定播放）冲突。
- **给不可播放的源放「假入口」**：违反现有「无能力源不放假入口」的口径。
- **跨源融合搜索**：已定不做。
- **为「丰富」而接入需要登录墙的源**：现有原则是开箱即用、不设墙。

---

## 5. 需要拍板的三件事

1. 教育源做「形态 A（压进分区）」还是「形态 B（新增目录页接口）」？我建议 A。
2. 是否接受为教育平台做一个「平台账号登录」（只用于换 `x-nd-auth`，不做云端同步）？不接受的话，这条源只能到「详情 + 外链」。
3. 第一批是否直接就是「装配 PeerTube + 收窄 archive」？这两个不需要任何新代码结构，风险最低。

## 6. 复现方式

```bash
# 教育平台目录（匿名可用）
curl -s "https://s-file-2.ykt.cbern.com.cn/zxx/ndrs/national_lesson/teachingmaterials/version/data_version.json"
curl -s "https://s-file-1.ykt.cbern.com.cn/zxx/s_course/v2/activity_sets/3f9ced7c-f6d7-4e86-b325-38ac946afc1b/fulls.json"

# 教育平台视频直链（会 403，验证 x-nd-auth 卡点）
curl -sI "https://r1-ndr.ykt.cbern.com.cn/edu_product/esp/assets/{resourceId}.t/zh-CN/{ts}/videos/{hash}-1280x720-....m3u8"

# 快手匿名能力面
curl -s -H "Content-Type: application/json" -H "Referer: https://www.kuaishou.com/" \
  -d '{"operationName":"visionHotRank","variables":{"page":"home"},"query":"query visionHotRank($page: String) { visionHotRank(page: $page) { result items { id name } } }"}' \
  https://www.kuaishou.com/graphql
```

## 7. 参考实现

- [hantang/smartedu-dl-go](https://github.com/hantang/smartedu-dl-go) — 接口清单、`x-nd-auth`/`SMARTEDU_TOKEN` 处理最完整
- [lyhiving/zxx_edu_cn_downloader](https://github.com/lyhiving/zxx_edu_cn_downloader) — `fulls.json` / `resources.json` 用法最早一批
- [cjhdevact/FlyEduDownloader](https://github.com/cjhdevact/FlyEduDownloader) — 403/401 语义说明（403=资源被删或禁取，401=登录信息过期）
- [cv-cat/XiguaApis](https://github.com/cv-cat/XiguaApis) — 西瓜签名逆向现状，用于评估「不做」的成本
- 本地归档 aiview（`archive-before-delete/aiview-20261217.bundle`）— 快手/抖音客户端实现参考
