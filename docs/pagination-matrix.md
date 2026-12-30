# Weft 分页与加载真实性矩阵

> 实测时间：2026-12-29 初测，2026-12-30 复核（含 wbi 签名复测）。环境：云主机出口，桌面 Chrome UA、未登录、无账号 cookie（仅公开指纹参数）。
> 适用分支：`feat/multi-source-local-first`。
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

---

## 2. A 站（provider/acfun）

### 2.1 真分页

| 模块 | 端点 | 分页参数 | 实测 | App 行为 |
|---|---|---|---|---|
| 视频搜索 | `rest/pc-direct/search/video` | **`pCursor`（从 1 起）** + `pageSize=30`；`sortType=1`、`channelId=0`、`type=video` | `pCursor=1/2/3` 各 30 条且相邻零重叠；`totalNum=600`；响应里的 `pageNum=20` 是**总页数**，不是当前页 | `AcFunParser.parseSearch` 解析 `totalNum/pageSize` 得总页数，`search(query,page)` 用 `pCursor=page`，有下一页才 `nextPage=page+1`；到底文案「已经到底了」 |
| 弹幕 | `rest/pc-direct/new-danmaku/list`（POST） | `pcursor`（从 1 起），`no_more` 表示到底，`count≤200` | 已接入 | 游标透传，`no_more` 或整页零新增即停 |

> **修复记录**：旧代码搜索用 `pageNo=1`，该参数被服务端忽略，永远返回第一页，表现为「A 站搜索不能翻页」。真实参数是 `pCursor`。A 站搜索前端走 BigPipe（`quickViewId=video-list`），同样使用 `pCursor/sortType/channelId/type/keyword`，可作旁证。

### 2.2 固定清单（无分页）

| 模块 | 端点 | 实测 | App 行为 |
|---|---|---|---|
| 频道排行 | `rest/pc-direct/rank/channel?channelId=<cid>&rankPeriod=DAY\|WEEK` | 根级 `rankList`；`DAY`、`WEEK` 各 **10** 条且首条不同；`MONTH` 返回 `error_msg`、0 条；`page/pageNo/startPage` 均无效 | 首页把同一频道的 `DAY + WEEK` 去重后一次给完（约 20 条），不做分页、不重复请求 |

A 站频道 `channelId`：`0` 热榜、`60` 搞笑、`63` 资讯、`68` 电影杂谈、`59` 主机单机、`1` MMD·3D、`58` 演奏、`69` 搏击、`70` 汽车、`123` 综合舞蹈、`125` 新鲜事、`201` 美妆。

### 2.3 未找到可用公开分页（不硬凑）

- 频道视频流：空关键词 + `channelId` 调搜索返回 0 条；`/v/list60`、`/channel?channelId=60` 等频道 URL 仅返回 28–30 字节（SEO 壳 / 跳转），未找到免签名的频道视频分页。
- 公开开源项目（如 `zhuweitung/acfun-api-collect`、`zxqdx/AcFunTrend`）也只使用 `rank/channel` 取榜单首屏，未封装频道流分页。
- 不排除 App 域名 `api-new.app.acfun.cn` 存在带签名的频道接口；**在拿到可复现的签名方案前不接入、不猜参数**。

> 产品口径（2026-12-30）：A 站频道/分区是固定日/周榜（去重约 20 条），不是「只有 16 条」的分页 bug；到底统一「已经到底了」，不做本地切片、不伪造下一页。A 站唯一可滚动翻页的是**搜索**（`pCursor`，每页 30）。

---

## 3. 统一的到底与失败表现

- 所有列表（固定榜单、入站必刷、真分页流）到底统一显示 **`已经到底了`**，不显示「共 N 条」等条数（2026-12-30 产品口径：用户不关心总数，只要知道没有更多）。
- 续页整页都是已见 id（零新增）时立即停止并给到底提示，不把同一批重复拼上去。
- 加载失败：底部弱提示 + 轻量重试，**不占用排序 / 筛选行、不弹模态对话框**；失败不吞掉已加载内容。
- 触发方式：遥控器 / 滚动接近网格末端自动续页，不摆放「加载更多」按钮。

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

# A 站频道日榜 / 周榜（各 10 条，无分页）
curl -s -A "$UA" -H "Referer: https://www.acfun.cn/" \
  "https://www.acfun.cn/rest/pc-direct/rank/channel?channelId=60&rankPeriod=DAY"
```
