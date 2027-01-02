# B 站「作者合集 / 系列」能力验证

- 验证日期：2027-01-02
- 验证环境：家用宽带（非机房 IP），**匿名**请求（未携带 SESSDATA），只读、低频，请求方式与 `BiliApi.kt` 同源（finger/spi 取 buvid、nav 取 wbi_img、`Wbi.kt` 同款签名、Chrome/131 UA、具体页 Referer）。
- 结论：**可做**轻量「作者的合集 / 系列」聚合与合集 / 系列分集；**UP 全部投稿匿名不可稳定获取**，后置，不做任何逆向或验证码对抗。

## 1. 作者合集 + 系列混合列表（可用，wbi 签名）

```
GET https://api.bilibili.com/x/polymer/web-space/seasons_series_list
    ?mid=<mid>&page_num=<n>&page_size=<n>&w_rid=<sign>&wts=<ts>
```

- 匿名 `code=0`。`data.items_lists.page = { page_num, page_size, total }` 是**真分页**。
- `data.items_lists.seasons_list[]`（UGC 合集）与 `series_list[]`（视频系列），服务端顺序固定为**先全部合集、后全部系列**，两类共用同一个 `total` 与页码，不需要客户端合并分页。
- 每个元素的摘要在 `meta`：
  - 合集 `season`：`meta.season_id`、`meta.title`（干净标题）、`meta.name`（带「合集·」前缀）、`meta.cover`、`meta.total`、`meta.description`。
  - 系列 `series`：`meta.series_id`、`meta.name`（**无前缀**，即标题）、`meta.cover`、`meta.total`、`meta.description`。
- 元素还预载 `archives`（合集 ≤6、系列 ≤4）与 `recent_aids`，因此单页 payload 较大。
- 页长稳定性（实测）：`page_size=10` 稳定；`=20` 偶发 `-504` 超时；`=50` 稳定返回 `-400`。App 固定小页长 **10**（`BiliProvider.AUTHOR_COLLECTION_PAGE_SIZE`），不把上游的大页长暴露给 UI。
- 样本：`mid=335692980`（百万剪辑狮），`total=13`（10 个合集 + 3 个系列）；`ps=10` 时第 1 页为 10 个合集、第 2 页为 3 个系列。

## 2. UGC 合集分集（已上线，裸 GET 免签名）

```
GET https://api.bilibili.com/x/polymer/web-space/seasons_archives_list
    ?mid=<mid>&season_id=<id>&page_num=<n>&page_size=<n>&sort_reverse=false
```

- `data.archives[]` 为完整视频节点，复用 `videoFrom`；`data.page.total` 为总集数。
- 样本：`season_id=457642`《历史年度混剪》`total=14`，`page_size=5` 两页 bvid 零重叠。

## 3. 视频系列分集（本次新接，裸 GET 免签名）

```
GET https://api.bilibili.com/x/series/archives
    ?mid=<mid>&series_id=<id>&pn=<n>&ps=<n>
```

- 注意分页参数是 **`pn` / `ps`**，不是 `page_num` / `page_size`；`data.page = { num, size, total }`。
- `data.archives[]` 是**精简结构**：`aid / bvid / title / pic / pubdate / ctime / duration（整数秒）/ stat.view / upMid`，**没有** `owner.name`、弹幕、点赞。`videoFrom` 对缺失字段给默认值（作者留空、时长按秒解析），集内卡片不显示作者，可直接复用。
- 样本：`series_id=1890134`《公益广告》`total=4`。
- 旧路径 `/x/polymer/web-space/series_archives_list` 返回 404 HTML，**不存在**，不要误用。

## 4. UP 全部投稿（匿名不可用，后置）

```
GET https://api.bilibili.com/x/space/wbi/arc/search?mid=<mid>&pn=&ps=&order=
```

修正「nav 即使 `code=-101` 也下发 `wbi_img`、`key()` 不判 code 直接取密钥」这一关键点后，使用正确的 wbi + buvid 仍被风控：

- 空间页 Referer：HTTP 200 但 `code=-352` 且带 `data.v_voucher`（人机验证），或直接 HTTP 412 `request was banned`；
- 热门页 Referer：412；
- 补 `web_location=1550101/333.934`、`order_avoided`、`platform=web` 后仍为 `-403` / 412；`order=click` 同样 412；
- 旧版 `/x/space/arc/search`（无签名）412；连续请求后由 `-352` 升级为 412（频率风控）。

**结论**：匿名无法稳定获取 UP 全部投稿。不做滑块 / JS 指纹对抗，不做任何逆向。登录 `SESSDATA` 是否放行**未验证**（不导出用户凭据）；若未来要做，必须先在真机登录态验证，再作为「登录后可选增强」，未登录 / 风控时诚实提示，不假装成完整投稿。

也**不**用全局搜索 `search/type&mid=<mid>` 冒充完整投稿：搜索召回不全、排序与投稿流不同，违背「真实分区 / 真实分页」原则。

## 5. 产品范围（2027-01-02 用户拍板）

- 做：详情页 UP 名（能力驱动，无 `authorId` 或源不支持时为纯文本）→ 作者合集 / 系列单网格页（左上角标「合集 / 系列」，复用公共分页墙与焦点）→ 点卡片进入现有合集分集页连播；合集页标题栏提供「TA 的合集」兜底入口。
- 不做：完整作者主页、UP 全部投稿流、登录墙、任何逆向；不做跨源自动匹配。
- 合集 id 编码（公共层不透明，仅 B 站 provider 解释）：
  - UGC 合集沿用 `<mid>_<seasonId>`，**不破坏**既有深链、收藏与真机验收；
  - 视频系列新增 `series_<mid>_<seriesId>`，`CollectionProvider.collectionPage` 按 `series_` 前缀路由到 `x/series/archives`，其余走 `seasons_archives_list`。
- 深链（adb 真机回归）：
  - `author:bili:335692980:百万剪辑狮`
  - `collection:bili:335692980_457642:历史年度混剪`
  - `collection:bili:series_335692980_1890134:公益广告`

## 6. 证据分级

- 接口端点、字段、分页与风控表现：2027-01-02 家宽匿名只读探针实测（脚本与原始 JSON 响应保存在真机测试目录，不入库）。
- App 内解析、id 路由与能力转发：`BiliAuthorCollectionTest`、`BiliCollectionTest`、`ProviderHubTest` 单测。
- 电视 / 手机真机交互（焦点、角标、连播、返回栈）：待出包后在 MI 8 SE 回归，结果回填 `docs/acceptance-*.md`。
