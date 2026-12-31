# Weft 分页与加载真实性矩阵

> 实测时间：2026-12-29 初测，2026-12-30 复核（含 wbi 签名复测），2026-12-30 晚补测 A站频道流 `query/match` 与 B站登录态对照。环境：云主机出口，桌面 Chrome UA、未登录、无账号 cookie（仅公开指纹参数）；登录态对照使用真机扫码 Cookie（见第 6 节）。
> 代码主线：`main`（以 GitHub 远端为准，见 `AGENTS.md` §2）。
> 总原则：**服务端给页码 / 游标才翻页；固定榜单、一次性清单第一页给全，不做本地切片、不伪造下一页、不重复加载凑数。**

---

## 1. B 站（provider/bilibili）

### 1.1 真分页（服务端按页返回，App 一页一页接）

| 模块 | 端点 | 分页参数 | 实测 | App 行为 |
|---|---|---|---|---|
| 首页推荐 | `x/web-interface/wbi/index/top/feed/rcmd` | `fresh_idx`（游标，0 起）+ `ps` | `ps=16`，`fresh_idx=0/1` 各 16 条且零交集；需 wbi 签名 | `paged=true`，游标递增，整页重复即停 |
| 综合热门 | `x/web-interface/popular` | `pn`（页码）+ `ps` | `ps=16`，`pn=1/2` 各 16 条、首条不同；第三方脚本常用上限约 50 | `paged=true`，`pn` 递增；仅第 1 页用整榜结果兜底 |
| 正在直播 | 首屏 `xlive/web-interface/v1/index/getList?platform=web`（精选）；第 2 页起 `room/v1/room/get_user_recommend` | 翻页 `page` + `page_size`（首屏精选后从 `page=2` 接续，跳过 recommend 第 1 页避免与精选重复） | 2026-12-30 补测：`get_user_recommend?page=1/2&page_size=20` 各 20 条且**零重叠**，`code=0`；首屏 `getList` 的 `room_list` 11 条 + `recommend_room_list` 5 条。跨接口少量重复由全局 id 去重兜底 | `paged=true`；首屏精选 + 页码续页，整页零新增即停 |
| 搜索 | `x/web-interface/wbi/search/type`（失败回退无签名老 URL） | `page`（页码） | `page=1/2` 各约 20 条，基本无重复；排序 `order`：`totalrank` 综合 / `click` 最多播放 / `pubdate` 最新发布 / `dm` 最多弹幕 / `stow` 最多收藏 | `paged=true`，排序与筛选随源记忆 |

### 1.2 固定清单（无页码，第一页返回全部，不做本地切片）

| 模块 | 端点 | 分页口径 | 实测条数 | App 行为 |
|---|---|---|---|---|
| 排行榜（全站 + 18 个题材分区） | `x/web-interface/ranking/v2?rid=<rid>&type=all` | **无页码**；`pn`、`ps` 均被忽略，`pn=1/2` 首条完全相同 | 整榜约 90–100 条：`rid=0` 全站 100、`1` 动画 93、`181` 影视 91、`4` 游戏 96、`36` 知识 94；`ps=20/100` 返回一致 | `rankAll(rid)` 一次取全量（缓存 10 分钟），`nextPage=null`，网格自然滚动到底；到底统一文案「已经到底了」（不显示条数，2026-12-30 产品口径） |
| 入站必刷 | `x/web-interface/popular/precious` | **忽略 `page` / `page_size`**，`page=1/2` 首条相同 | 固定全集约 98 条 | `preciousAll()` 一次取全量，`nextPage=null`；到底统一文案「已经到底了」 |
| 详情页相关推荐（横条） | `x/web-interface/archive/related?bvid=<bvid>` | **无分页游标，也不识别 `limit`**：一次返回该视频相关数组（实测约 40 条），`page` 无效 | 响应是**数组**而非 `data.list`；可能含当前视频自己（Provider 剔除）；`code!=0`（如 `-412` 风控）由 `BiliApi` 降级为空 | `relatedPage()` 诚实单批、`nextPage=null`，横条不触底加载、不按页截断；首屏失败整块隐藏，不影响详情主体。真分页的相关推荐仅 PeerTube，见 §2.5.2 |

排行榜 `rid` 映射（`BiliProvider.specs`）：

| rid | 分区 | rid | 分区 |
|---|---|---|---|
| 0 | 全站排行 | 119 | 鬼畜排行 |
| 1 | 动画排行 | 129 | 舞蹈排行 |
| 181 | 影视排行 | 155 | 时尚排行 |
| 4 | 游戏排行 | 211 | 美食排行 |
| 36 | 知识排行 | 217 | 动物圈排行 |
| 188 | 科技排行 | 223 | 汽车排行 |
| 177 | 纪录片排行 | 234 | 运动排行 |
| 3 | 音乐排行 | 5 | 娱乐排行 |
| 160 | 生活排行 | 23 | 电影排行 |
| 168 | 国创排行 | | |

> 番剧 `rid=13` 走独立 bangumi 接口，且产品已决定不做番剧入口，故不在表内。

### 1.3 已确认不可用 / 不接入

- `x/web-interface/dynamic/region?rid=&pn=&ps=`（旧分区动态流）：`rid=1/4/36`、`pn=1/2` 均 `code=-404 啥都木有`；2026-12-30 加 wbi 签名、改 `/x/web-interface/wbi/dynamic/region` 前缀仍 404，接口已失效，**不接入、不硬凑**。
- `x/web-interface/newlist`（分区最新投稿）：**无 wbi 签名时 `code=0` 但 `archives` 为空；加 wbi 后能取 20 条，但页码不可用**——`sort=pubdate` 连续 `pn=1..4` 的新增数为 `20 / 1 / 0 / 1`，第 2 页起几乎全是第一页重复（实时最新流在顶部插入新稿，页码窗口错位）。不能当分页流，不接入翻页；登录态是否恢复待真机扫码后复测，未验证前不写分页。
- `x/web-interface/popular` 不支持按分区过滤：带 `rid=1` 仍返回全站热门 16 条，不能充当「分区热门」。
- 空关键词 + `tids` 的分区浏览：Web 搜索返回 `code=-400`，搜索只能按关键词检索（可带 `tids` 做分区内关键词搜索），不能当无关键词的分区流。

### 1.4 直播（`live:<roomId>`，`BiliLive.kt` / `BiliApi.liveRooms|liveStream`）

直播是独立实体与取流链路，**不走视频的 `bvid|cid` 与 `archive/related`**。

- 房间列表：首屏精选 `xlive/web-interface/v1/index/getList?platform=web`（不分页，2026-12-31 未登录实测 `code=0`、`room_list` 两层结构解析出 110 个房间）；翻页 `room/v1/room/get_user_recommend?page=&page_size=20`（见 §1.1，零重叠）。
- 取流：`xlive/web-room/v2/index/getRoomPlayInfo?room_id=<room>&protocol=0,1&format=0,1,2&codec=0,1&qn=10000&platform=web&ptype=8`。
  - 2026-12-31 未登录、机房 IP 实测（房间 `30571508`，`live_status=1`）：`code=0`，但 `playurl.accept_quality / accept_description / current_qn` 均为 `null`，载荷里只有 **`qn=250` 一档**；返回的 6 个 stream variant 是同一清晰度下的 `http_stream/flv`、`http_hls/ts|fmp4` × `avc/hevc` 多封装/编码，**不是多清晰度**。`BiliLiveParser` 按 `fmp4-HLS > ts-HLS > flv`、`avc` 优先只挑一路，因此 `PlaybackSpec.candidates` 只有单档。
  - 要多清晰度需登录 `SESSDATA` 并按 `qn`（10000 原画 / 400 蓝光 / 250 超清 / 150 高清 / 80 流畅，部分档位需大会员）逐档请求；当前未接登录态取流，**清晰度切换无多档可选**。
  - 未开播：`live_status != 1`（`2` 为轮播）解析为 `BiliLiveResult.Offline`，对用户显示「主播当前未开播」，与可重试的网络错误分开。
- 直播弹幕：**与视频弹幕是两套协议，当前只实现了视频弹幕**。视频走 `x/v2/dm/web/seg.so?type=1&oid=<cid>`（protobuf 分段，见 `BiliApi.danmakuSliced`）；直播需先 `xlive/web-room/v1/index/getDanmuInfo?id=<roomId>&type=0` 用 `token` + `host_list`（wss 主机/端口）换长连接，再走 WebSocket 认证、心跳、收弹幕。2026-12-31 机房 IP 实测 `getDanmuInfo` 返回 `code=-352`（与 `second/getList` 同类 IP 风控），**该网络下未拿到 token/host，需家用网络或登录态复测，不能据此判定接口不可用**。
- 直播相关推荐：不存在「相关视频」语义，`archive/related?bvid=` 对 `live:` id 无效；直播页的「相似直播」应是推荐房间（另一实体，复用 `get_user_recommend`），**不混进视频相关横条、不用搜索伪装**。当前详情对直播的 related 首屏失败/空即整块隐藏，不硬凑（行为合理）；后续可在能力层声明直播不支持 related，省掉一次注定失败的请求。
- 播放控制现状（2026-12-31 代码核对，均为公共播放层逻辑，**无 `providerId` 分支**，Playlist 的 M3U 直播同样适用）：
  - 已按 `PlaybackSpec.isLive` 处理：起播从直播边缘（`startMs=0`，不续播旧进度）；`saveProgress/markFinished` 直接返回（不写历史、不记看完）；不加载连播队列；隐藏底部进度细线；`BottomBar` 进度条在 `live=true` 时 `seekable=false`，**触屏点拖已禁用**；顶栏显示「直播」标；结束遮罩文案为「直播已结束 / 重新连接」，重连会重新 `resolve`（直播地址一次性）。
  - **残留缺口（待修，按播放能力门控而非按源）**：
    1. 倍速：`PlayerOsd.slots` 无条件加入 `Speed`，`PlayerController` 起播套用记忆倍速、面板与长按手势直接 `exo.setPlaybackSpeed`，全程不判 `isLive`。无 DVR 回看窗口的普通直播变速会追直播/卡顿，且点播留下的 `1.5x` 会被带到直播。应在「不支持回看」的直播隐藏倍速并强制 `1.0x`（将来支持时由能力打开）。
    2. 遥控器左右快进/快退：触屏进度已禁拖，但 `PlayerScreen.onSeekBy/onSeekTo → PlayerController.seekTo/seekBy` 未判 `isLive`，按键仍会 `seekTo` 直播窗口内不确定位置。应在控制器统一收口，使遥控/手势/触屏所有输入一致。
    3. 清晰度：单候选/单视频轨时按钮仍常驻，面板只有「自动/一档」，属无效入口；应按候选数与解码器真实视频轨数门控，只有多档才显示。
    4. 弹幕开关：`danmakuSupported` 当前是**源级**判定（`hub.provider(providerId) is DanmakuProvider`），不区分点播/直播；B 站源实现了视频弹幕，于是直播也显示「弹幕 开/关」，但 `BiliProvider.danmaku("live:<roomId>")` 走 `cid` 解析必然为空，是假入口。应把弹幕能力细化到 media 级（如 `DanmakuProvider.supports(mediaId)`，默认 `true`；B 站对尚未实现直播弹幕的 `live:` 返回 `false`），将来接入 wss 直播弹幕后对直播返回 `true`，OSD 与面板零改动。

### 1.5 作者投稿与合集（2026-12-31 机房 IP、匿名、桌面 UA 实测；探针 `/home/user/weft-dist/probe_author_collection.py`）

> 「看作者其他视频 / 合集」导航能力的端点摸底，**截至本次尚未接入**。接入必须走可选 Provider 能力接口（仿 `RelatedProvider`，见 §4 架构口径），公共列表/分页/焦点/四态复用现有内核，**不得按 providerId 写 UI 分支**；无能力的源不显示入口。

- 视频详情 `x/web-interface/view?bvid=<bvid>`（匿名 `code=0`）：`data.owner.mid` / `data.owner.name` 是 UP 主；`data.ugc_season` 是该视频所属**合集**（样本 `BV1cv1ZzeER8`：`id=457642`、`title=历史年度混剪`、`ep_count=14`、`sections[].episodes[]`）。注意现行 `BiliApi` 只把 `owner.name` 解析进 `MediaDetail.author`，**未存 `mid`**，接入需补解析（`MediaDetail` 增加可空 `authorId` 或由能力接口内部反查）。
- 合集归档 `x/polymer/web-space/seasons_archives_list?mid=<mid>&season_id=<sid>&page_num=<n>&page_size=20&sort_reverse=false`（匿名 `code=0`）：`data.archives[]` 与视频列表同构（`bvid/title/pic/owner/stat/duration`），按 `page_num` 真分页，`data.page.total` 给总数；样本首页 14 条 = 合集总数。
- UP 的合集列表 `x/polymer/web-space/seasons_series_list?mid=<mid>&page_num=1&page_size=20`（匿名 `code=0`）：`data.items_lists.seasons_list[].meta` 含 `season_id/name/total`，可做「该 UP 的全部合集」入口；样本返回 10 个合集。
- UP 全部投稿 `x/space/wbi/arc/search?mid=<mid>&pn=<n>&ps=20&order=pubdate&platform=web`（需 wbi 签名，沿用搜索的 mixin 算法）：**机房出口 IP 匿名直接 HTTP 412 风控 HTML（非 JSON）**；同次 `x/web-interface/nav` 为 `code=-101`（未登录）。与直播弹幕 `getDanmuInfo=-352`、搜索软风控 `v_voucher` 同类，属出口 IP 风控，**不能据此判定接口不可用**；需在用户家用网络、必要时登录 `SESSDATA` 后复测（扫码登录是可选增强，登录态下 space 接口通常可用）。复测通过前不把「UP 全部投稿」作为承诺能力；**不得用 `search/type?keyword=<UP名>` 冒充作者投稿**（同名/召回不准，违反「不搜索伪装」）。
- 产品分档：**第一档 B 站合集**（`ugc_season` + 归档 + 合集列表，匿名稳定、有 total、可真分页，且天然是同系列连续观看）；**第二档 UP 全部投稿**（依赖 space 风控，家宽/登录复测后再定，仅登录可用时按可选能力门控、未登录隐藏）。不做粉丝/关注/私信/动态等社交功能，不做跨源「同一作者」自动匹配。

---

## 2. A 站（provider/acfun）

### 2.1 真分页

| 模块 | 端点 | 分页参数 | 实测 | App 行为 |
|---|---|---|---|---|
| 视频搜索 | `rest/pc-direct/search/video` | **`pCursor`（从 1 起）** + `pageSize=30`；`sortType=1`、`channelId=0`、`type=video` | `pCursor=1/2/3` 各 30 条且相邻零重叠；`totalNum=600`；响应里的 `pageNum=20` 是**总页数**，不是当前页 | `AcFunParser.parseSearch` 解析 `totalNum/pageSize` 得总页数，`search(query,page)` 用 `pCursor=page`，有下一页才 `nextPage=page+1`；到底文案「已经到底了」 |
| 频道视频流 | `POST rest/pc-direct/channel/resource/query/match` | 表单 `sortField=rankScore&channelId=<cid>&page=<n>`，`page` 从 1 起，每页 30；`sortField` 还支持 `createTime/viewCount/danmakuCount` 等 | 2026-12-30 晚复测：匿名可用、无需 cookie；`feed[]` 每页 30（部分频道 28/29），`total` 数千~1 万（部分封顶 10000）；`page=1/2` 首条不同、零重叠；越界页（如 `page=9999`）回 `result=21`、`feed=[]`；作者在 `user.name`，子分区在 `channel.name`，时长为毫秒 `durationMillis` | `AcFunParser.parseChannelFeed` 解析；**本页非空即给 `nextPage=page+1`**（每页实际 28/29/30 波动，游戏首页稳定 28；旧“满 30 才给下一页”会把 28 条首页误判到底，2026-12-30 修复并加 `AcFunProviderPagingTest`），空 feed / `result=21` 或跨页零新增即停；不依赖封顶的 `total=10000` 判页数 |
| 弹幕 | `rest/pc-direct/new-danmaku/list`（POST） | `pcursor`（从 1 起），`no_more` 表示到底，`count≤200` | 已接入 | 游标透传，`no_more` 或整页零新增即停 |

> **修复记录**：旧代码搜索用 `pageNo=1`，该参数被服务端忽略，永远返回第一页，表现为「A 站搜索不能翻页」。真实参数是 `pCursor`。A 站搜索前端走 BigPipe（`quickViewId=video-list`），同样使用 `pCursor/sortType/channelId/type/keyword`，可作旁证。
>
> **修复记录（2026-12-30 真机复核）**：频道流曾用“本页条数 ≥ 30”推断下一页，但服务端每页在 28/29/30 间波动、游戏频道首页稳定 28，导致首页即 `nextPage=null`、VM 永久判底（真机表现为“A 站所有分区只有固定一屏、不能翻页”）。改为“非空即给下一个真实页码，越界空页 / 整页重复由 VM 终止”；搜索在缺总页数时同样改为非空即续，不再要求满 30。

### 2.2 固定清单（无分页）

| 模块 | 端点 | 实测 | App 行为 |
|---|---|---|---|
| 热榜（cid=0） | `rest/pc-direct/rank/channel?channelId=0&rankPeriod=DAY\|WEEK&rankLimit=30` | 根级扁平 `rankList`；`rankLimit=30` 时每榜 30 条（不传默认约 10）；`MONTH` 不支持；`page/pageNo/startPage` 均无效 | 热榜把 `DAY + WEEK` 去重后第一页一次给完，`nextPage=null`，不做分页、不重复请求 |

> 视频频道（cid 非 0）已改用 2.1 的 `query/match` 真分页，不再走排行榜；排行榜只服务没有频道流的热榜。

A 站现行一级频道 `channelId`（名称以 `query/match` 的 `channelInfo.name` 为准；旧菜单名是已合并的子频道或旧分类）：

| cid | 官方频道名 | cid | 官方频道名 |
|---|---|---|---|
| 0 | 热榜（固定榜） | 58 | 音乐 |
| 60 | 娱乐（子频道含 206 搞笑） | 69 | 体育 |
| 68 | 影视（子频道含 193 电影杂谈） | 70 | 科技 |
| 59 | 游戏 | 123 | 舞蹈·偶像 |
| 1 | 动画 | 125 | 鱼塘 |
| 201 | 生活 | | |

`63` 是「文章」频道：`rank/channel` 返回的 30 条全是 `contentType=3` 文章，`query/match` 仅 4 篇文章；Weft 只做视频，**不放入分区菜单**。

### 2.3 已废弃的旧路径（勿再试）

- 老频道片段接口 `GET /v/list{cid}/index.htm?quickViewId=listwrapper&ajaxpipe=1&page=N`：期望返回 JSON 包裹的 HTML 片段（`/*<!-- fetch-stream -->*/` 尾标、`.list-content-item`），**2026-12-30 实测已失效**——桌面 UA + `X-Requested-With` + 先访问频道页拿 cookie，`page=1/2` 仍返回完整 `<!DOCTYPE html>` 且内容相同、`pageNum=1`。
- 空关键词 + `channelId` 调 `search/video` 会报 `result=21`，且 `channelId` 参数被完全忽略（`channelId=0` 与 `=60` 同关键词首条相同），搜索不能当频道流。
- `/v/list60` 等频道页是 SSR 壳，首屏 30 条在 `__INITIAL_STATE__.channel.list.feed`，但翻页走的是 2.1 的 `query/match`，不是 HTML 分页。
- App 域名 `api-new.app.acfun.cn` 可能另有签名接口；PC 端 `query/match` 已满足分页，无需再碰签名。

> 产品口径（2026-12-30 晚更新，当日真机复核修正）：A 站 **10 个视频频道 + 搜索**都是真分页（每页约 30，实测 28/29/30 波动），可滚动加载；**热榜**是固定日/周榜、一次给完，到底统一「已经到底了」，不显示条数、不做本地切片、不伪造下一页。文章频道 63 不接入。

---

## 2.5 PeerTube（provider/peertube，默认实例 tilvids.com）

> 2026-12-31 实测，云主机出口、桌面 UA、匿名。默认实例国内可达；分类/列表走具体实例，搜索走联邦索引 `sepiasearch.org`，两者数据源不同：搜索结果的 `host` 取自视频 `url` 字段，详情/播放回各实例。

### 2.5.1 首页分区、分页与搜索排序

| 模块 | 端点 | 参数 | 实测 | App 行为 |
|---|---|---|---|---|
| 热门 | `https://<host>/api/v1/videos` | `sort=-trending&count=20&start=0&nsfw=false&isLive=false` | `start=0/20` 各 20 条、id 不同；`total` 可判底 | 首页「热门」分区，真分页 |
| 内容分类 | 同上 | 追加 **`categoryOneOf=<id>`**（不是 `category=<id>`） | 旧 `category=` 被静默忽略、仍返回全量；`categoryOneOf` 才真过滤。16 个实测非空分类（id：中文）：15 科技、13 教育、10 娱乐、7 游戏、12 教程、11 新闻时政、6 旅行、1 音乐、2 电影、9 喜剧、3 交通工具、18 美食、4 艺术、5 体育、8 人物、14 公益 | 分类表为内置实测静态表（`PeerTubeProvider.CATEGORIES`，与 B/A 分区表同性质）；分类 id 是实例枚举，换 host 需重测；小分类一次给完，空分类走统一空态，不造假 |
| 搜索 | `https://sepiasearch.org/api/v1/search/videos` | `search=<q>&count=20&start=<n>&nsfw=false&isLive=false` | 真分页，`total` 随词变化；`start=0/20` 不同 id | 单源搜索；`nextPage` 按本页是否满 `COUNT` 给 |
| 搜索排序 | 同上追加 `sort=` | 综合不传；最新 `-createdAt`；最多播放 `-views` | 2026-12-31 实测：`-createdAt` 日期严格降序（2026-12-08→06-19），`-views` 播放量严格降序（52→6）；**无弹幕排序参数** | `FilterableSearch.supportedSorts = {综合, 最新, 最多播放}`，UI 不露出「最多弹幕」；`Danmaku` 若被传入 fail-closed 抛 `Unsupported`，不静默降级成综合 |

### 2.5.2 相关推荐与已知受限端点

- 官方 `/api/v1/videos/{uuid}/recommendations`、`/api/v1/channels`、`/api/v1/video-tags`、`/api/v1/video-categories` 在 tilvids / framatube / peertube.tv 均返回空 body 或 400（响应头含 `X-SSO-WAT`，疑为 SSO/网关拦截），**不做动态分类、不伪装官方推荐**。
- 作者/频道与播放列表（2026-12-31 tilvids.com 匿名复测）：标准协议 `GET /api/v1/channels/{id|name}/videos?count=2`、`GET /api/v1/videos/{uuid}/playlists` 均 **HTTP 400 空 body**（与上条同受 `X-SSO-WAT` 网关限制）；`/api/v1/videos` 能正常返回 `channel.id/name`，但频道视频与视频播放列表在当前默认实例不可用，**不接入、不硬凑**；换无网关限制的实例或登录后再复测。
- 相关推荐兜底：取当前视频**同分类热门流**（`sort=-trending&categoryOneOf=<当前视频分类>`）并排除自己，明确是「同分类热门」而非官方推荐；拿不到分类（无法构造推荐）时返回空页、整块隐藏，不留空白骨架。
- **相关推荐真分页（2026-12-31 实测）**：复用同分类流的 `start` 偏移与 `total`。以分类 15（科技）为例，`count=14&start=0` 与 `start=14` 各 14 条、**零重叠**，`total=1936` 两页一致；单跳约 4–6s（国外实例偏慢，走独立相关推荐超时预算，不阻塞详情主体）。`PeerTubeProvider.relatedPage` 固定每页 14，`start=(page-1)*14`，按 `start+count<total` 判底（缺 `total` 时退回「本页原始条数满员」）；过滤自己 / 直播不回退 `start`，避免重叠或丢条。详情页横条触底自动加载（公共 `LazyListState.loadMoreNearEnd` + `RailPagedFooter`），翻页失败保留已加载卡片、尾部给「重试」；仅首屏失败整块隐藏。
- 视频 id 编码为 `host|uuid`；详情/播放走 `https://<host>/api/v1/videos/<uuid>`；播放地址优先 HLS（progressive 常只有 “Audio only” 一条）。

---

## 2.6 我的播单（provider/playlist，M3U）

> 2026-12-31 实测 `https://iptv-org.github.io/iptv/countries/cn.m3u`：167 个频道。

- 播单是**容器型源**：一个 M3U 地址 = 一个容器卡，`genres=emptyList()`，摘要「共 N 个频道」；不把频道平铺成首页视频卡。
- 频道分组取 `group-title`：`Undefined`/空/`Unknown` 归并为「未分组」；分号复合组（如 `Animation;Kids`）取首段；常见英文组映射中文（General→综合、News→新闻、Movies→电影、Sports→体育、Education→教育、Kids→少儿、Music→音乐、Entertainment→娱乐、Documentary→纪录片、Lifestyle→生活、Business→财经、Religious→宗教、Culture→文化 等）。
- 详情页 `ChannelBrowser`：分组 chip 横滑 + 频道网格（单元宽约 208dp、高 58dp），焦点链闭环；`channelValue="<playlistId>#<index>"`，按第一个 `#` 拆分；M3U 缓存 10 分钟。
- 播放页上下键在该播单频道队列换台（复用直播队列）；仅 `isLive && episodes.size>1` 时显示频道浏览器。
- 需用户自备 M3U 地址，**默认关闭**，添加成功后自动启用；不内置任何第三方社区订阅地址。

### 2.7 Internet Archive（provider/archive）

> 代码能力核实（2026-12-31）。当前网络访问 archive.org 持续超时，**本轮未取得稳定在线实测**；下列分页 / 端点以 `ArchiveProvider`、`ArchiveApi` 实现为准，需在可访问 archive.org 的网络复测。默认关闭，在「源管理」手动开启；免 key、免登录。

- 能力：`FEED` + `SEARCH`；无独立分区翻页、无相关推荐、无评论、无登录。
- 首页 `home()`：固定 3 个分区（`featured` 经典长片、`cartoon` 老动画、`noir` 黑色电影），每区用 `advancedsearch` 取第一页 `rows=18`，**固定清单、首页不翻页**；某区请求失败则该区不出现（`runCatching` 降级为空）。
- 搜索 `search(page)`：限定 `mediatype:movies`，`rows=24`，`nextPage = 本页满 24 条 ? page+1 : null`，是**服务端页码真分页**（advancedsearch 的 `page` 参数）。
- 详情 `detail`：`metadata` 取标题 / 年份 / 作者 / 简介 / 封面，`files` 取可播放文件；`episodes` 只有一条「正片 · N 个清晰度」，这里的 N 是 MP4 候选数，不是分集。
- 播放 `resolve`：从 `files` 筛 MP4 并按 `QualityPolicy` 选清晰度；没有可播放 MP4 抛 `NotFound`。
- 已知限制：国内网络可用性差，超时统一走公共错误态与重试，不影响其他源。

### 2.8 订阅源（provider/subscription，CMS / TVBox JSON）

> 代码能力核实（2026-12-31）。**不内置、不分发任何采集地址或内容**，地址由用户自备，因此没有固定上游可做在线实测，分页行为随订阅内的 CMS 站点而变。默认关闭，添加地址成功后自动启用。

- 能力：`FEED` + `SEARCH`；无相关推荐、无评论、无登录。
- 一个启用的订阅 = 首页一个类别（`catalog()` 只读本地配置、不发请求，慢地址不拖首屏）；`home()` 为空，内容走 `section(key, page)`。
- 分区 / 列表 `sectionPage`：把该订阅展开成若干 CMS 站点（CMS 直连；TVBox JSON 先拉配置，12s 超时、缓存 30 分钟），按站点顺序聚合，凑够 `PAGE_SIZE=24` 即停；`nextPage = 聚合结果满 24 条 ? page+1 : null`，页码透传给各 CMS 站点的 `list(page)`。这是**跨站点聚合凑页**，不是单一上游的稳定游标；某站点 6s 超时即跳过，不拖垮整页。
- 搜索 `search(query, page)`：跨所有启用订阅的站点聚合（每站点 `SEARCH_TIMEOUT=4s`），按 `站点|vodId` 去重，最多 `MAX_SEARCH_ITEMS=40`，**只取一页、不返回 nextPage**（搜索不做深翻，避免几十个站点逐页请求）。
- 详情 / 播放：`detail` 拉 CMS 线路与分集；`resolve` 取指定集（默认第 1 集）的最终地址，按 URL 后缀识别 HLS（`.m3u8`）/ DASH（`.mpd`）/ 渐进式，**不猜、不拼、不代转码**；无线路抛 `Unsupported`。

### 2.9 Weft 演示源（provider/demo）

> 内置本地源，无网络 API，用于「装完就能播」和播放链路回归（三种容器 + 多候选降级）。

- 能力：`FEED` + `SEARCH` + `SUBTITLE`；无相关推荐 / 评论 / 登录。
- 首页 `home()`：本地 `DemoCatalog` 分两组（精选演示、格式与降级验证），**固定清单、无分页**。
- 搜索：本地内存按标题 / 简介过滤，**无分页**（不返回 nextPage）。
- 详情 / 播放：候选地址与字幕均为内置测试流；`resolve` 按 `QualityPolicy` 与容器降级选择。

---

## 3. 统一的到底与失败表现

- 所有列表（固定榜单、入站必刷、真分页流）到底统一显示 **`已经到底了`**，不显示「共 N 条」等条数（2026-12-30 产品口径：用户不关心总数，只要知道没有更多）。
- 续页整页都是已见 id（零新增）时立即停止并给到底提示，不把同一批重复拼上去。
- 加载失败：底部弱提示 + 轻量重试，**不占用排序 / 筛选行、不弹模态对话框**；失败不吞掉已加载内容。
- 触发方式：遥控器 / 滚动接近网格末端自动续页，不摆放「加载更多」按钮。

### 3.1 搜索切排序后「条数变少」是服务端召回差异，不是分页/排序 bug（2026-12-30 真机日志）

- B站搜索结果集由「关键词热度 × 排序维度」共同决定，不同 `order` 返回的 `numResults/numPages` 可差很多。客户端**不能**把综合排序结果混进其他排序（违背排序语义），也不应伪造一致条数。
- 实测（登录态，`WeftAuth` 日志）：
  - 高频词 `music`：综合 / 最新发布(`pubdate`) / 最多弹幕(`dm`) / 最多播放(`click`) 均 `numResults=1000、numPages=50`，结果按对应维度严格降序（最多播放为千万级播放量降序）。
  - 突发长尾词「追梦结束14年勇士生涯」：综合 `numResults=1000/numPages=50`；最多播放(`click`) 服务端仅给 `numResults=10、numPages=1`，实际 6 条且播放量严格降序，`p=2` 为空后到底；其他排序维度条数又不同。
- 2026-12-30 用真实热点长句「B站跨晚终极预告来了」做 wbi 独立对照（同登录态、官方端点、与 App 相同请求），进一步定位为**词长 / 精确匹配**：
  - 整句：综合 20 条/页、标称 `numResults=1000/numPages=50`；`click/pubdate/dm` 三个排序**均仅 10 条、`numResults=10、numPages=1`**，`p=2` 为空。
  - 缩短为核心词「B站跨晚 / 跨晚 / 终极预告 / 跨年晚会」后，三个排序立即恢复 20 条、`1000/50`；高频词 `周杰伦 / 三体 / music` 同样全部充足，且播放量 / 弹幕降序、最新投稿时间序均正确。
  - 补 `buvid3/buvid4` 设备指纹、匿名 / 登录对照、补全网页端参数（`platform=pc&version=2&web_location=...&search_source=normal_search` 等）结果均不变；`code=0`、无 `-412/-352/v_voucher`，排除风控、设备指纹、登录态与参数缺失。
  - 综合的 `numResults=1000` 是 B站对搜索的**标称封顶值**，不代表真实有 1000 条相关视频：该长句综合深翻 `p1–p6` 每页 20 条，`p3` 重复 1 条、`p6` 重复 7 条（开始重复），重复 id 由全局去重过滤、不展示重复卡片。
- 结论：各排序「条数不匹配」是 B站对该关键词在该排序下可召回视频少，属正常；UI 不显示总数，到底统一「已经到底了」。
- **产品决策（2026-12-30 用户拍板，方案 B：保持现状）**：不把综合结果混入排序（会打乱播放量 / 时间 / 弹幕顺序，等同假排序），不客户端自动缩短 / 改写关键词（可能偏离用户意图），也不新增「结果较少」提示模块。排序结果少即服务端该词下可排序结果少，诚实到底；与 B站官方网页 / 客户端行为一致。热搜词多为完整标题式长句，点热搜直接搜整句最易触发，改搜短词即恢复。
- **判底不使用「本页不足 pageSize」**：A站频道每页在 28/29/30 波动（游戏首页稳定 28），不满页是常态，用满页判底会把正常首页误判到底（见 2.1）。统一为「本页非空即给下一页；空页 / 整页 id 零新增 / 上游明确终止才停」。即使响应带 `numPages=1`，仍可能多探一次 `p=2`，拿到空页即停——这是兼容页数波动与字段不可靠而保留的一次无害探测，不产生重复内容、不跳顶。

#### 3.1.1 2026-12-31 高频词对照与 `v_voucher` 软风控（未登录、机房 IP、wbi 签名、`page=1`）

- 高频词 `linux`、`教程` 下，综合 / `click` 最多播放 / `pubdate` 最新 / `dm` 最多弹幕**正常时均为 `code=0、numResults=1000、numPages=50、result=20`**，且排序严格生效：`linux` 最多播放首条为 819 万播放的黑马 Linux 教程、`教程` 最多弹幕首条为 290 万弹幕的日语课；`pubdate` 为最新投稿（播放/弹幕多为 0）。与上一节长尾词「仅 6/10 条」对照，进一步确认条数差异来自**关键词在该排序维度的可召回集合**，不是 `order` 参数错误，也不是分页截断。
- 连续请求中会**间歇**出现 `code=0、message=OK` 但 `data` 只有 `{"v_voucher":"voucher_..."}`、没有 `result/numResults` 的响应（本次 `教程` 综合、`linux` `dm` 各一次，间隔数秒重试即恢复 20 条）。这是 B 站的人机验证/软风控，**与排序维度、关键词都无关**，未登录 + 机房 IP + 高频连续请求时更易出现。
- 客户端现状：`BiliApi.parseVideoList` 已识别 `data.v_voucher` 并抛 `ProviderError.RateLimited`，`search()` 按 `SEARCH_MAX_ATTEMPTS` 退避重试；重试耗尽走公共错误态（可重试、不显示「没有内容」、不卸已有内容）。
- 残余边界（待修）：当 `data.result` 缺失且**没有** `v_voucher` 时，`parseVideoList` 末尾仍 `return emptyList()`，会被当成「真的没搜到」的成功空页。建议把「首页 `result` 字段缺失，或 `numResults` 缺失/与空数组矛盾」与「`result=[]` 且 `numResults=0/numPages=0` 的真空」分开：前者按可重试上游异常处理，后者才显示空态，避免任何「先闪没有内容、一两秒后又出结果」。

### 3.2 评论：只读浏览，不显示总数与「N 条回复」（2026-12-30 定稿）

- 电视端评论定位为次级只读入口（参考云视听小电视 / YouTube TV：无电视端发评、无评论点赞写入，实时互动由弹幕承担）。
- 仅「热门 / 最新」两档，切换回顶并重置游标；分页沿用游标 + 去重，三态到底文案：真到底「已经到底了」、热门精选结束「热门评论就这些，切到「最新」看更多」、最新暂时受限「暂时只加载到这些」。
- 不显示「共 N 条」：风控 / 未登录时服务端 `total` 与实际可加载数严重不符，显示会误导。
- 不显示「N 条回复」：本期不支持展开子回复，该文案会成为点了没反应的死元素；评论点赞数仅作热度统计（图标 + 数字），不是可点按钮。**视频详情页的视频点赞、收藏按钮保留**，不受评论只读影响。

---

## 4. 后续开发硬规则

1. 新增列表、搜索、分区前，先查本矩阵；矩阵没有的，查 GitHub 上仍在维护的公开实现，再用真实请求实测分页参数，**不猜、不试错式堆参数**。
2. 服务端一次性返回的固定清单（榜单、必刷、DAY/WEEK 榜）**禁止 `drop/take` 本地切片伪装翻页**；第一页给全，滚动自然到底。
3. 只有服务端返回下一页令牌（`pn` / `page` / `fresh_idx` / `pCursor` / 不透明 `cursor`）时才发下一页；令牌缺失、整页重复或零新增即停。
4. 不支持分页的源不显示加载更多，不重复请求同一批数据。
5. 登录态、App 签名域名等未在未登录环境验证的能力，明确标注「待真机 / 登录复测」，不得写成已验证。
6. 权威参考：
   - B 站：[SocialSisterYi/bilibili-API-collect](https://github.com/SocialSisterYi/bilibili-API-collect)（镜像 https://sessionhu.github.io/bilibili-API-collect ）
   - A 站：[zhuweitung/acfun-api-collect](https://github.com/zhuweitung/acfun-api-collect)、[zangguojun/AcFun-API](https://github.com/zangguojun/AcFun-API)、[zxqdx/AcFunTrend](https://github.com/zxqdx/AcFunTrend)

---

## 5. 可复跑的最小请求（桌面 UA，未登录）

```bash
UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"

# B 站排行榜（无页码，整榜）
curl -s -A "$UA" -H "Referer: https://www.bilibili.com/" \
  "https://api.bilibili.com/x/web-interface/ranking/v2?rid=1&type=all"

# B 站综合热门第 2 页（真分页）
curl -s -A "$UA" -H "Referer: https://www.bilibili.com/" \
  "https://api.bilibili.com/x/web-interface/popular?ps=16&pn=2"

# A 站搜索第 2 页（pCursor，每页 30）
curl -s -A "$UA" -H "Referer: https://www.acfun.cn/" \
  "https://www.acfun.cn/rest/pc-direct/search/video?keyword=test&pCursor=2&pageSize=30&sortType=1&channelId=0&type=video"

# A 站视频频道第 2 页（query/match 页码分页，每页 30；POST 表单）
curl -s -A "$UA" -H "Referer: https://www.acfun.cn/" -H "X-Requested-With: XMLHttpRequest" \
  -X POST "https://www.acfun.cn/rest/pc-direct/channel/resource/query/match" \
  --data "sortField=rankScore&channelId=68&page=2"

# A 站热榜日榜（rankLimit=30，无页码；周榜改 rankPeriod=WEEK）
curl -s -A "$UA" -H "Referer: https://www.acfun.cn/" \
  "https://www.acfun.cn/rest/pc-direct/rank/channel?channelId=0&rankPeriod=DAY&rankLimit=30"
```

---

## 6. 登录态对照（2026-12-30，真机扫码 Cookie，账号为普通非大会员）

同机同 IP、同一时刻，仅切换是否带 `SESSDATA/bili_jct/DedeUserID`：

| 接口 | 未登录 | 登录后 | 结论 |
|---|---|---|---|
| 热门 `popular?ps=16&pn=` | 16/页 | 16/页，`pn=2` 正常 | 条数与分页不变；首条轻微差异来自个性化/实时榜 |
| 全站排行 `ranking/v2?rid=0` | 100 条 | 100 条 | 固定榜，登录也无页码 |
| 搜索 `search/type`（游戏） | 20/页，numResults=1000 | 完全一致 | 登录不增加结果数、不改排序翻页 |
| 收藏夹 `fav/folder/created/list-all` | 3 个/35 条 | 3 个/35 条 | 该账号收藏夹为公开；私密夹与写操作仍需登录 |
| 稍后再看 `x/v2/history/toview` | `-101` | 36 条 | 私人数据，登录解锁 |
| 观看历史 `history/cursor` | `-101` | 20/页，可游标翻页 | 私人数据 |
| 点赞状态 `archive/has/like` | `-101` | `code=0`（0 未赞） | 登录后才能查/点赞 |

> 结论：登录**不改变浏览类接口的每页条数与分页结构**，也不会把固定榜变成可翻页；它解锁的是账号私有数据（稍后再看/历史/点赞状态/私密收藏夹/写操作）与更宽松的风控。Weft 的落地口径不变：浏览/搜索/播放/多源不设登录墙；点赞仅 B站登录后出现；本地收藏是全源唯一事实源，B站云端收藏夹/稍后再看/历史/点赞作为「我的库」可选只读适配器，不双向同步、不覆盖本地。

---

## 7. 发布前真机回归（2026-12-30，MI 8 SE 横屏，versionCode 317/318）

- B站热门：连续遥控器下翻，游标 16→56 单调递增、`total=32→80`（16/页），无回 0、无重复、加载后不自行跳顶；静止 25s 画面不变。
- 搜索排序：结果墙滚到中部后切「最多播放」，列表回顶、排序高亮正确；映射与降序正确（条数差异见 3.1）。
- 收藏：详情页收藏 → 本地即时「已收藏」+ B站默认收藏夹云端 `fav/resource/deal add code=0`，独立查询云端可见；取消双向删除、`code=0`，测试数据已还原；云端失败不回滚本地。
- 评论：只读、热门/最新切换回顶、无发评框与评论点赞写入、无「N 条回复」死元素（见 3.2）。
- 信息架构：右上角多人图标按「任一源已登录」点亮；「我的」仅出现已登录源账号行 + 我的库 + 本地收藏/缓存/历史，无系统开关；设置仅清晰度/自动连播/弹幕/源管理/关于，**未配置 AI 时整组隐藏**（配置页与路由保留，配置后自动出现）；源管理能力标签与开关真实生效（真源默认全开：B站/A站/订阅源/播单/PeerTube/archive，仅演示源默认关）。
- 播放：起播、弹幕、歌词、底部进度条正常；R8 收缩包 media3/Coil 等运行时完整。
- A站频道：游戏频道真机滚动 28→174 条持续加载（`query/match` 页码分页，见 2.1）；其余视频频道共用同一分页实现，热榜为固定日/周榜。
