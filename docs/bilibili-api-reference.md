# 哔哩哔哩接口速查（weft provider 参考）

这份文档提炼自 `aiview`（原 `waylondev/aiview`，2026-12-17 归档删除）里的
`aiview-cli/internal/platform/bilibili` 与 `aiview-cli/commands/bilibili`。

用途：写 `provider/bilibili` 时不用再翻一遍 B 站风控的坑。**不是 API 文档的替代**，
只记录实测可用的路径、必需的签名与指纹，以及我们在 weft 里踩出来的正确做法。

源码备份：`archive-before-delete/aiview-20261217.bundle`（45 提交，含 6 平台实现）。
`git clone <bundle> aiview` 即可恢复完整实现。

## 1. 三件必须带的东西

| 项 | 作用 | 缺失后果 |
|---|---|---|
| `buvid3` / `buvid4` | 设备指纹 | 排行榜类接口直接 `code=-352`（风控拦截） |
| `SESSDATA` + `bili_jct` | 登录态 / 写操作 CSRF | 最高画质锁 720P，写接口 `-101` 未登录 |
| `Referer: https://www.bilibili.com` | 取流防盗链 | `playurl` 返回的 CDN 直连 403 |

`User-Agent` 必须是桌面 Chrome UA，并同时带 `sec-ch-ua-platform: "Windows"`——
aiview 的 `client.go` 里就是这么设的，缺任一都可能被判定为脚本。

### 指纹：aiview 的取巧 vs weft 的正解

aiview 在 352 时的处理是**塞一个占位值重试**：

```go
retryReq.Header.Set("Cookie", existingCookie+"; buvid3=placeholder")
```

能过一部分接口，但服务端拿到的是无效指纹，风控账本上会记账，长期跑会被升级拦截。

weft 用的是真实指纹：调 `https://api.bilibili.com/x/frontend/finger/spi` 拿 `b_3` / `b_4`，
拼成 `buvid3=...; buvid4=...` 注入，缓存 12 小时。**新代码一律走这条，不要复制占位符写法。**

## 2. WBI 签名

需要签名的是 `/wbi/` 路径下的接口（搜索、推荐流、用户投稿列表）。流程：

1. `GET /x/web-interface/nav` → `data.wbi_img.{img_url, sub_url}`
2. 从两个 URL 的文件名去扩展名，得到 `imgKey`（32 字符）与 `subKey`（32 字符）
3. `rawKey = imgKey + subKey`，按固定 64 元素置换表 `mixinKeyEncTab` 取 32 位得到 `mixin_key`
4. 请求参数按 key 排序拼 query，末尾追加 `w_rid = md5(query + mixin_key)`
5. key 缓存 1 小时（服务端每天轮换）

置换表（aiview `wbi.go` 原样，开源实现通用）：

```
46,47,18,2,53,8,23,32,15,50,10,31,58,3,45,35,
27,43,5,49,33,9,42,19,29,28,14,39,12,38,41,13,
37,48,7,16,24,55,40,61,26,17,0,1,60,51,30,4,
22,25,54,21,56,59,6,63,57,62,11,36,20,34,44,52
```

未签名直接打 `/x/web-interface/wbi/search/type` → `412`。

## 3. 只读接口清单

aiview 里出现过的全部 40 条路径，按用途分组。`✅` 表示 weft 已实测可用。

**发现 / 榜单**

| 路径 | 用途 |
|---|---|
| `/x/web-interface/popular` ✅ | 综合热门（`pn`/`ps` 分页，单页上限 50） |
| `/x/web-interface/popular/precious` | 入站必刷 |
| `/x/web-interface/popular/series/one` | 热门系列（每周必看） |
| `/x/web-interface/ranking/v2` ✅ | 排行榜（`rid` 分区，缺 buvid 会 `-352`） |
| `/x/web-interface/dynamic/region` | 分区最新 |
| `/x/web-interface/wbi/index/top/feed/rcmd` | 首页推荐流（需 WBI） |

**搜索（全部需要 WBI）**

| 路径 | 用途 |
|---|---|
| `/x/web-interface/wbi/search/type` ✅ | 综合搜索；返回标题含 `<em class="keyword">` 需清洗 |
| `/x/web-interface/wbi/search/square` | 热搜词 |
| `/x/web-interface/search/default` | 默认搜索词 |

**视频**

| 路径 | 用途 |
|---|---|
| `/x/web-interface/view` | 视频详情——**机房 IP 高概率 412，weft 已弃用** |
| `/x/player/pagelist` ✅ | 分 P 列表（替代上一条取 cid） |
| `/x/player/playurl` ✅ | 取流，见第 4 节 |
| `/x/player/v2` | 播放器配置、字幕/互动信息 |
| `/x/web-interface/archive/related` | 相关推荐 |
| `/x/web-interface/view/detail/tag` | 视频标签 |
| `/x/player/online/total` | 同时在看人数 |

**用户 / 关系**

| 路径 | 用途 |
|---|---|
| `/x/web-interface/nav` ✅ | 登录态与 WBI key 来源 |
| `/x/web-interface/card` | 用户名片 |
| `/x/relation/stat` | 关注/粉丝数 |
| `/x/relation/followings` | 关注列表 |
| `/x/relation/fans` | 粉丝列表 |
| `/x/space/wbi/arc/search` | UP 主投稿（需 WBI） |
| `/x/polymer/web-space/home/seasons_series` | 合集/系列 |

**动态**

| 路径 | 用途 |
|---|---|
| `/x/polymer/web-dynamic/v1/feed/all` | 关注动态流 |
| `/x/polymer/web-dynamic/v1/feed/space` | 用户动态 |
| `/x/polymer/web-dynamic/v1/opus/schedule` | 图文定时发布 |

**收藏 / 历史**

| 路径 | 用途 |
|---|---|
| `/x/v3/fav/folder/created/list-all` | 收藏夹列表 |
| `/x/v3/fav/resource/list` | 收藏夹内容 |
| `/x/v2/history/toview/web` | 稍后再看 |
| `/x/web-interface/history/cursor` | 观看历史（游标分页） |

**弹幕 / 评论（读）**

| 路径 | 用途 |
|---|---|
| `/x/v1/dm/list.so?oid=<cid>` | 弹幕 XML（老接口，返回 deflate 需解压） |
| `/x/v2/reply` | 评论列表（按热度） |
| `/x/v2/reply/main` | 评论区主列表（新模式） |

**写操作（需登录 + `bili_jct`，weft 不实现）**

| 路径 | 用途 |
|---|---|
| `/x/web-interface/archive/like` | 点赞 |
| `/x/web-interface/archive/like/triple` | 一键三连 |
| `/x/web-interface/coin/add` | 投币 |
| `/x/v3/fav/resource/deal` | 收藏/取消收藏 |
| `/x/relation/modify` | 关注/取关 |
| `/x/v2/comment/add` `/x/v2/comment/del` | 发/删评论 |
| `/x/v2/dm/post` | 发弹幕 |

> weft 是播放器，只读。这批写接口列在这里是为了说明**它们是 `bili_jct` 的唯一用途**，
> 不要在 provider 里引入。

## 4. 取流参数

```
GET /x/player/playurl?bvid=<bv>&cid=<cid>&qn=80&fnval=4048&fourk=1
```

| 参数 | 取值与效果 |
|---|---|
| `qn` | `80` = 1080P。未登录实际被降到 720P（`accept_quality=[64,16]`） |
| `fnval` | `1` = `durl[]` progressive MP4；`4048` = DASH（音视频分离，需自行合流） |
| `fourk` | `1` 允许 4K，仍需登录 + 大会员 |

weft 的策略是**先 `fnval=1` 拿 progressive**（单文件、无需合流、Media3 直接吃），
拿不到再退 DASH。aiview 走的是 `fnval=4048` DASH 路线，因为它要下音频分段。

CDN 地址带时效签名，**必须带 `Referer` 请求**，否则 403。

## 5. 扫码登录

| 步骤 | 接口 | 处理 |
|---|---|---|
| 申请二维码 | `passport.bilibili.com/x/passport-login/web/qrcode/generate` | 拿 `url` + `qrcode_key` |
| 轮询 | `.../qrcode/poll?qrcode_key=` | `86101` 未扫 / `86090` 已扫待确认 / `86038` 过期 / `0` 成功 |
| 成功后 | 回调 URL 的 query | 取 `SESSDATA`、`bili_jct`、`DedeUserID` |

成功回调给的是 URL 编码串，要手工 percent-decode 后按 `key=value&` 解析——
aiview 和 weft 都是手写的，不要引 JVM 的 `URLDecoder`（Android TV 上没必要）。

## 6. 与 weft 现状的对照

| 能力 | weft 状态 |
|---|---|
| 热门 / 排行榜 / 分区 | 已实现，分波 2 并发 + 9s 单区 / 16s 整体预算 |
| 搜索 | 未做（aiview 的 `search/type` 可直接照搬，注意 `<em>` 清洗） |
| 分 P 点播 | 接口可取，UI 未接 |
| 扫码登录 | 0.6.0 已实现全流程 |
| 弹幕 / 评论 / 字幕 | 未做，接口在上面的清单里 |
| 直播 | 未做（`/xlive/` 系列，aiview 有 `live.go` 可参考） |

## 7. 需要避开的坑

- `/x/web-interface/view` 在云厂商 IP 上几乎必 412，**用 `pagelist` + `search/type` 组合替代**
- 排行榜 `rid` 必须显式传，`rid=0` 是全站
- `i0/i1/i2.hdslb.com` 封面无防盗链，可直接给 Coil
- 所有 `code != 0` 的响应，`message` 原文透传，不要自己编错误文案
- 分区请求别并发太猛：aiview 用 6 平台 × 多命令的调度器压过，我们只 2 并发 + 预算就够
