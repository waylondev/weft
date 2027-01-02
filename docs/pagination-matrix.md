# Weft 视频源、功能清单与分页真实性矩阵

> **2027-01-01 复核基线**：`main` @ `f437db2`，`versionCode=359` / `versionName=0.64.42`（正式 R8 包已装 MI 8 SE 冒烟）。本次按当前代码逐文件核对源注册、分区表、分页实现与默认开关，并与 `docs/regression-matrix.md` §7.1–§7.8 的真机记录对齐。
>
> **验证状态图例（务必区分，接口能翻页 ≠ App 已在手机上翻页）**：
> - 🟢 **真机验收**：MI 8 SE（Android 10，横屏）真机操作通过，证据为 `regression-matrix.md` §7.x 编号与截图（Windows `C:\weft-test\shots\`，未入库）。
> - 🟡 **接口实测 / 代码+单测核对**：云主机 curl/探针真实请求过上游，或仅由当前源码与 JVM 单测佐证；**未在 App 真机滚动验证**。
> - ⚪ **未在线 / 未真机**：网络不可达、无用户自备地址或本轮未覆盖，**不得视为已验证**。
>
> 实测历史：2026-12-29 初测，2026-12-30 复核（含 wbi 签名复测），2026-12-30 晚补测 A站频道流 `query/match` 与 B站登录态对照。环境：云主机出口，桌面 Chrome UA、未登录、无账号 cookie（仅公开指纹参数）；登录态对照使用真机扫码 Cookie（见第 6 节）。
> 代码主线：`main`（以 GitHub 远端为准，见 `AGENTS.md` §2）。
> 总原则：**服务端给页码 / 游标才翻页；固定榜单、一次性清单第一页给全，不做本地切片、不伪造下一页、不重复加载凑数。**
> 单一事实源：**功能用例与真机证据以 `regression-matrix.md` 为准**；本文管「有哪些源、哪些分区/搜索真分页、上游端点与判底口径」。新增源或分区必须同时更新本文 §0 与 `regression-matrix.md` §3.7 覆盖矩阵。

---

## 0. 一页速查（2027-01-01，`main@f437db2` / 359）

### 0.1 视频源总表（`ProviderHub` 注册 6 个；`demo` 不进正式包）

| 源（id） | 默认 | 接入 / 能力 | 分页一句话 | 真机验收状态 |
|---|---|---|---|---|
| **B站** `bili` | ✅ 开 | 免登录；FEED/SEARCH/LIVE/DANMAKU/SUBTITLE/COMMENT；登录后点赞、收藏云写 | 推荐/热门/直播/搜索真分页；20 个榜 + 入站必刷整榜 | 热门滚动 🟢（317/318）；搜索结果/排序、点赞收藏、评论、播放、缓存 🟢（358/359）；推荐/直播/搜索深翻 🟡 |
| **A站** `acfun` | ✅ 开 | 免登录；FEED/SEARCH/DANMAKU（无评论/字幕/直播） | 10 个视频频道 + 搜索真分页；热榜固定 | 游戏频道滚动 28→174 🟢（317/318）；359 简介 `null` 修复 🟢（n18/n29）；其余频道/搜索翻页、实际播放 🟡/⚪ |
| **PeerTube** `peertube` | ✅ 开 | FEED/SEARCH；默认实例 tilvids.com，搜索走 sepiasearch.org | 热门 + 16 分类、搜索、相关推荐均偏移真分页 | 源开关/能力标签/超时错误态 🟢（s45–49）；列表滚动、搜索、播放 🟡（仅云主机接口实测） |
| **Internet Archive** `archive` | ⛔ 关 | FEED/SEARCH；国内持续超时，源管理手动开 | 首页 3 合集固定；搜索页码真分页 | ⚪ 未在线，仅代码核对（§2.7） |
| **我的播单** `playlist` | 添加 M3U 后自动开 | FEED/SEARCH/LIVE；本地解析 M3U | 入口卡整页、本地频道搜索均不分页；频道表整表解析 | 入口卡/无到底胶囊/失败隔离 🟢（s17）；直播换台+失效错误页 🟢（s23–27）；本地频道搜索 ⚪ |
| **订阅源** `subscription` | 添加地址后自动开 | FEED/SEARCH；标准苹果 CMS / TVBox JSON | **单站 CMS 分类列表**真分页；**TVBox 聚合单批 24**；**搜索统一单批 40 不分页** | 🟢 单站 CMS（360zy）363 真机：分类真分页连续滚动、详情/选集/相关推荐/播放；365 真机：不可达 TVBox 配置超时引导+重试；**368 真机：真实双 JSON 源聚合 24 条单批到底、多站详情/播放、搜索合并，无后缀地址运行时嗅探自愈（§2.8、`acceptance-368.md`）**。🟡 搜索 40 上限真机未精确计数（curl 两源各 20 + 单测）；聚合卡片来源角标未渲染（仅详情页） |
| ~~演示源~~ `demo` | — | 本地假数据，仅测试 | 固定清单 | **未在 `AppModule.ProviderHub` 注册，不进正式包**（仅 `provider/demo` 单测引用） |

> 默认开关常量：`Entities.DEFAULT_ENABLED_PROVIDERS = {bili, acfun, peertube}`；`archive` 注册但默认关，播单/订阅是用户自建容器、添加成功后自动开。

### 0.2 分区 / 频道「真分页 vs 整榜」速查

> **全源统一分区入口（2027-01-02 368 真机复验，手机 MI 8 SE 横屏 2244×1080）**：首页分区行固定常显 **7 枚** chip（`HomeChrome.CHIP_VISIBLE=7`；选中项不在前 7 时顶掉末位，保证"当前分区"始终可见）；当分区总数 `>7` 时行末出现「更多」（网格图标），点开是 6 列「全部分区」网格面板（`HomeCategoryPanel.CategoryPanel`，一屏列全、超出可滚），遥控器方向键移动自绘游标、确认切换、BACK 先收面板不退出首页；`≤7` 个分区的源不显示「更多」（避免点进去是同一批内容的假入口）。实测 B站 24 格一屏列全（推荐/热门/全站/动画/影视/游戏/知识/校园学习/科技/纪录片/音乐/生活/鬼畜/舞蹈/时尚/美食/动物圈/汽车/运动/娱乐/电影/国创/入站必刷/直播），A站 11 频道（常显 热榜/娱乐/影视/游戏/动画/音乐/体育，其余 4 个在面板）；chip 行无溢出、「更多」完整可见，面板内右键移动高亮、确认后关闭面板并切换内容墙、焦点回到对应 chip，闭环正常。注意：常显 7 枚里包含「推荐 / 热门」两个一级入口，用户数"分区"时容易只数到后面 5 个；「更多」当前为弱视觉（与普通 chip 同色 + 网格图标），电视端靠焦点高亮可辨，手机端可发现性一般，是否做强调色/描边留待产品拍板，暂不擅改视觉。截图 `C:\weft-test\shots368\chip_01–07.png`（Windows 侧，未入库）。

**B站：`specs` 共 24 个分区，仅 3 个真分页，其余 21 个整榜一次给完。**

- 🟢/🟡 **真分页（3）**：**推荐** `recommend`（`fresh_idx` 游标，整页重复即停）、**热门** `popular`（`pn`；风控时仅第 1 页回落整榜，续页失败即停，不重复凑）、**正在直播** `live`（首屏精选 + `page` 续页，零新增即停）。
- ➖ **整榜一次给完、`nextPage=null`（21）**：全站排行 `rank_all`（rid=0）+ **19 个题材/二级榜**：动画1、影视181、游戏4、知识36、**校园学习208（二级分区，走老版 `ranking/region`，非搜索伪装）**、科技188、纪录片177、音乐3、生活160、鬼畜119、舞蹈129、时尚155、美食211、动物圈217、汽车223、运动234、娱乐5、电影23、国创168；外加**入站必刷** `precious`（约 98 条固定全集）。榜单缓存 10 分钟，网格自然滚到底，不做本地切片。

**A站：11 个频道，热榜固定，其余 10 个视频频道真分页。**

- **真分页（10）**：娱乐60、影视68、游戏59、动画1、音乐58、体育69、科技70、舞蹈·偶像123、鱼塘125、生活201（`query/match` 页码，每页 28/29/30 波动；本页非空即给下一页，越界空页 `result=21` 或跨页零新增终止，最多多探一次空页）。
- **固定清单（1）**：**热榜** `cid=0`，日榜 DAY + 周榜 WEEK 去重后第一页给完，不分页。
- 分区入口与全源一致：chip 行常显 7 枚（热榜/娱乐/影视/游戏/动画/音乐/体育），其余 4 个频道（科技/舞蹈·偶像/鱼塘/生活）在「更多」面板（2027-01-02 真机确认）。`AcFunProvider.HOME_CHANNELS = CHANNELS.take(4)` 只是数据层 `home()` 首屏并发聚合前 4 个频道用的常量，**不是**旧版"首页四行"UI；当前用户可见的分区选择统一走 chip + 「更多」面板。文章频道 `cid=63` 只含文章，不接入。

**PeerTube：热门 + 16 个分类全部真分页（`start` 偏移 + `total` 判底）。**

- 分类 id：15 科技、13 教育、10 娱乐、7 游戏、12 教程、11 新闻时政、6 旅行、1 音乐、2 电影、9 喜剧、3 交通工具、18 美食、4 艺术、5 体育、8 人物、14 公益。
- 相关推荐取「同分类热门流」（非关键词搜索伪装），同样 `start` 真分页（每页 14）；直播被过滤（列表拿不到稳定地址，不做直播入口）。

**Internet Archive（默认关）**：首页 3 个固定合集（经典长片/老动画/黑色电影）各取 18 条、不分页；搜索 `rows=24` 页码真分页。

**我的播单**：首页是「每个 M3U 一张入口卡」的整页型网格，**不可翻页、不显示"已经到底了"**；点进去是 M3U 整表本地解析的频道两栏；本地频道搜索最多 40 条、不分页。

**订阅源**：见 0.1 与 §2.8——单站标准苹果 CMS 的**分类列表**用 `CmsApi.cmsNextPage`（`pagecount` 总页数 + 满页启发）真分页；TVBox 多站聚合只按站点顺序凑满 24 条单批，`page>1` 直接空、`nextPage=null`；**搜索对 CMS/TVBox 统一只取各站第 1 页、去重后上限 40，`page>1` 空，不分页**（不把同一页码广播给各站伪造翻页）。（2027-01-02 363/365 真机：单站 CMS 真分页与详情/选集/相关推荐/播放通过；TVBox 配置不可达时给可操作引导。**368 真机：真实双 JSON 源聚合成功——先取 360zy 20 条再补巨量前 4 条凑满 24、`nextPage=null` 到底，多站详情/播放/搜索合并通过；无 `.json` 后缀短链被误判 CMS 时，复用首次业务响应嗅探升级并把类型落盘为 TVBOX（详见 §2.8 与 `acceptance-368.md`）。** 搜索 40 上限真机未逐条计数，仍以 curl + 单测为准。）

### 0.3 搜索分页速查

| 源 | 搜索分页 | 排序/筛选 |
|---|---|---|
| B站 | 🟡 真分页（`page`，WBI 签名；空页停、重复 id 去重） | 综合/最多播放/最新发布/最多弹幕（按 `FilterableSearch` 能力显示，紧凑小 chip） |
| A站 | ⚠️→🟡 历史真分页（`pCursor`，总页数优先，缺总数非空即续）；**2027-01-02 匿名搜索当前第一页即空壳，上游受限，见 §10** | 按源能力显示 |
| PeerTube | 🟡 真分页（`start` 偏移） | 综合/最新/最多播放；**无弹幕排序**，传入不支持项 fail-closed |
| Internet Archive | ⚪ 页码真分页（`rows=24`，未在线实测） | — |
| 订阅源 | 🟢 合并与到底 368 真机（真实双源搜「AI」，两站结果合并、滚到底）；🟡 **单批 40、不分页**的精确上限未真机计数（代码 `take(40)` + JVM 单测，curl 两源各 20）；CMS 单站搜索未单独真机 | 不做跨站聚合排序 |
| 我的播单 | 本地已缓存频道过滤，单批 ≤40 | — |

> 搜索是**单源**搜索，不做跨源融合；空态为「最近搜索 + 大家都在搜」两列（热搜按行配对编号），无时长筛选项；筛选按源独立记忆。

### 0.4 功能清单（基线 359 / 0.64.42，持续追加至 368 / 0.64.51；✅=真机验过，其余为代码 / 既有验收）

- **首页与导航**：✅ 源行 + 分区行 + 内容墙的发现流（无「推荐/热门」页签层）；源切换器唯一入口在左上品牌行、全局跟随并持久化；分区按需加载、失败按墙隔离 + 重试；整页型容器（播单）不显示到底胶囊；到底统一「已经到底了」；✅ 首页在顶部按 BACK 弹居中二次确认浮层（方向键可取消，2 秒内再按才退出）。
- **搜索**：✅ 单源搜索、空态两列、热搜按行编号、紧凑排序 chip、最多播放降序（s30–35）；真实 `nextPage` 才续页，空页/零新增不拼接；筛选按源记忆。
- **详情与相关推荐**：✅ 封面/标题/指标/动作按钮/相关推荐一屏；✅ 播放/收藏/点赞（仅登录 B站，能力驱动，A站等不显示）/评论（仅 B站）/缓存；多 P 选集；✅ 简介 `null/undefined` 整块不渲染（n18/n29）；相关推荐用公共 `LoadingPane`，首屏失败整块隐藏、续页尾部重试；PeerTube 相关可分页，其余源相关为单批。
- **播放**：✅ 暂停/完整控制条/进度条拖拽 seek/观看态左右 ±10s HUD 与控件态焦点移动双模式/倍速面板（0.75–2x）/续播记忆（n05–n24）；ExoPlayer 硬解、清晰度上限 720P 不绕大会员；弹幕开关、字幕、自动连播队列异常降级；✅ 直播 DOWN 换台、失效台错误页 + 重试/返回（s23–27）。直播不写历史、进度不可拖、遥控快进被拦截并提示「直播中·暂不支持快进或拖动进度」、起播强制 1x、弹幕按内容级 `supports()` 隐藏（`PlayerController`/`PlayerViewModel` 代码核对；直播倍速面板手动选择的最终拦截建议电视端抽测）。
- **弹幕 / 评论**：B站视频弹幕分段 + 字幕；A站弹幕；✅ 评论只读 + 热门/最新切换（无发评框、无评论点赞写入，s42–43），评论走不透明 `cursor` 游标分页。
- **本地统一层（全源唯一事实源，条目带 `providerId`）**：✅ 收藏全源本地纯标记 + B站登录后云端默认收藏夹双写、「我的-收藏」管理态**单删同步取消云端收藏**（与详情页心形共用 `FavoriteCloudSync`，本地先删、云端 best-effort、失败不回滚仅提示），批量「清空收藏」**只清本机**并武装二次确认（367 真机云端计数 5→6→5 闭环，见 `acceptance-367.md`）；观看历史 300 条硬上限 + 进度/剩余时间，✅ 管理态单删 + 清空两步确认（未真删，n13/n14）；✅ 离线缓存仅 PROGRESSIVE 多段（B站 durl，179MB 实测完成），进度百分比 + 封面进度条 + 下载中点击提示 + 失败重试，HLS/DASH 标记「不支持离线」不放假文件（s11–s39），串行队列、批量清空两步确认；**360 起补齐单删（管理态；下载中删除会停止并清理临时分片）与「只清失败 / 不支持 / 已取消」，361 真机实测「我的-缓存」列表下载中实时百分比（25%→44%）、下载中单删后容量即时回准（3/263MB→2/242MB）、断网离线播放（01:06/01:30）且离线进度回写历史**；继续观看固定在「我的」。
- **直播 / 播单**：✅ M3U 添加/删除/友好命名；两栏分组 + 频道网格 + 焦点闭环；失效频道来自 iptv-org 等动态上游，**不做静态硬删除**（删除后刷新会恢复且无法区分临时不可达/永久失效），当前以错误页兜底；「本地屏蔽某频道」属待拍板的新功能；B站另有「正在直播」分区。
- **源 / 账号 / 设置**：✅ 源管理开关 + 能力标签（s45–49，关闭 PeerTube 首页源行即时移除）；设置为独立一级入口（清晰度/自动连播/弹幕 + 源管理）；B站扫码登录为可选增强、无登录墙、不逐源登录；AI「一句话片单」为可选功能——配置 API Key 后出现，模型只把一句话拆成检索词、**每条词都走真实搜索**、只保留有结果的行，未配置时入口与生成按钮隐藏（`PlanViewModel`，本轮未配置 AI，未端到端验收）。
- **其他**：诊断日志、隐私说明、夜间静音。

### 0.5 真机分页证据与明确缺口（不得把 🟡/⚪ 记成已验）

- **最近一次真机滚动加载下一页**：317/318（2026-12-30）B站热门连续下翻游标 `16→56`、`total 32→80`、无回 0/重复/跳顶；A站游戏频道滚动 `28→174` 条持续加载（`regression-matrix.md` §7 第 294、300 行）。
- **358/359（2027-01-01）分页代码零改动**：`git diff b3fe054..f437db2 -- provider/` 仅 `AcFunParser.kt`（简介 `null` 归一化，6 行），分页实现未变；但本轮**未在 359 包重跑分区滚动**，上述旧证据跨 41 个 versionCode，电视端出包前建议抽测 B站热门 + A站游戏各滚 2 页。
- **358/359 真机已覆盖的加载/列表相关项**：搜索结果与排序降序（s30–35）、我的播单整页无到底胶囊且失败条按墙隔离（s17）、直播换台与失效页（s23–27）、评论热门/最新（s42–43）、源开关与能力标签（s45–49）。
- **仅接口实测或单测、未在 App 真机滚动**：B站推荐/直播/搜索深翻、A站其余 9 个频道与搜索、PeerTube 全部列表/搜索/相关推荐、Archive、TVBox 聚合搜索 40 上限的精确条数（聚合列表 24 单批与搜索合并 368 已真机）、播单本地频道搜索。
- **完全未覆盖（延续 §7.8）**：85 寸大屏/物理遥控器/overscan/低端盒；中文拼音 IME（用户要求跳过）；多 P 选集面板、自动连播队列、高能点焦点、左栏分组深滚返回位置。
- **TVBox 聚合成功端到端：368 已真机关闭**（真实双 JSON 源：聚合 24 单批到底 / 多站来源详情 / 播放 / 搜索合并 / 无后缀嗅探自愈 + 类型持久化，见 `acceptance-368.md`）；剩余仅「搜索 40 上限精确条数」「聚合卡片来源角标」两个 🟡 项（见 §0.1）。TVBox 标准 CMS 候选的国内公开订阅复核仍按用户要求置后（爬虫 Jar/JS 源明确不做、不下载执行、不内置地址）。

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
| 排行榜（全站 + 19 个题材/二级分区，含校园学习 `rid=208`） | 常规：`x/web-interface/ranking/v2?rid=<rid>&type=all`；二级分区 208：老版 `x/web-interface/ranking/region?rid=208`（`ranking/v2` 对二级 rid 回 -400） | **无页码**；`pn`、`ps` 均被忽略，`pn=1/2` 首条完全相同 | 整榜约 90–100 条：`rid=0` 全站 100、`1` 动画 93、`181` 影视 91、`4` 游戏 96、`36` 知识 94；`ps=20/100` 返回一致。208 校园学习为 `ranking/region` 真分区榜（公开课/四六级/考研/竞赛），不是搜索伪装 | `rankAll(rid)` / `regionRankAll(208)` 一次取全量（缓存 10 分钟），`nextPage=null`，网格自然滚动到底；到底统一文案「已经到底了」（不显示条数，2026-12-30 产品口径）。当前 `BiliProvider.specs` 共 24 项：3 个 `paged=true`（推荐/热门/直播）+ 20 个 rank（含全站与 208）+ 入站必刷 |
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
| 168 | 国创排行 | 208 | 校园学习（二级分区，走 `ranking/region`） |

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
- 产品分档：**第一档 B 站合集**（`ugc_season` + 归档，匿名稳定、有 total、可真分页，且天然是同系列连续观看）；**UP 的合集列表 `seasons_series_list` 虽匿名可用，但属额外「作者主页」入口，默认后置**，避免与「当前视频所属合集」两个入口并行铺摊子；**第二档 UP 全部投稿**（依赖 space 风控，家宽/登录复测后再定，仅登录可用时按可选能力门控、未登录隐藏）。不做粉丝/关注/私信/动态等社交功能，不做跨源「同一作者」自动匹配。

> **2027-01-02 家用宽带匿名复验（Windows 本机，桌面 UA + Referer，无 cookie、低频；样本 UP `mid=335692980`「百万剪辑狮」、合集 `season_id=457642`）**：
> - 同期 vm 机房出口对 `x/web-interface/view` 也回 `HTTP 412 code=-412 request was banned`，说明机房 IP 风控会漂移，**机房 412 不能作为接口不可用依据**；切家宽后同接口 `code=0`。
> - `view?bvid=BV1cv1ZzeER8`：`code=0`，`owner.mid=335692980`、`ugc_season{id=457642,title=历史年度混剪,ep_count=14,sections=1}` 齐全。
> - `seasons_archives_list` 真分页成立：`page_size=5` 时 `page_num=1` 返回 5 条（`BV1cv1ZzeER8` 等，2026→2023）、`page_num=2` 返回另外 5 条（`BV1Bi4y1R7GV` 等，2020→2008），`data.page.total=14`、`page_num/page_size` 回显正确；`archives[]` 节点与普通视频同构，可复用 `videoFrom` 与卡片。
> - `seasons_series_list?mid=335692980`：`code=0`，`items_lists.seasons_list` 共 10 个合集，`meta.season_id/name/total` 齐全（备用，本档不做入口）。
> - `x/space/wbi/arc/search`：**裸调与「nav 取 wbi_img + mixin 签名（wts/w_rid）」后在家宽匿名均为 `HTTP 412 code=-412`**，而同一出口 IP 的 view/archives/series 均 `code=0`，判定为该敏感投稿接口对未登录 / 无完整风控指纹请求的单独拦截，**不是签名算法问题、也不是整 IP 被封**。登录 `SESSDATA` 后是否可用**尚未验证**（不手动提取凭证）；按 2027-01-02 决策，UP 全部投稿本档不做、不投入，将来若做必须先在真机登录态专项验证通过，并接受 wbi/风控维护成本；仍禁止用搜索冒充投稿。
> - 结论：第一档「当前视频所属合集浏览 + 真分页 + 连看」API 证据充分，进入实现（可选 `CollectionProvider` 能力，不写 providerId 分支）；UP 全部投稿与 UP 合集聚合页后置。

> **2027-01-02 实现与真机验收（372 / 0.64.55）**：第一档已落地。新增可选 `CollectionProvider` 与 `ProviderHub.collectionPage` 能力门控（不支持源 / 未知源返回空页、异常上抛、超时复用内容页预算）；B站 `BiliProvider.collectionPage` 调 `seasons_archives_list`（`pageSize=limit.coerceIn(1,30)`，`nextPage` 优先 `data.page.total`、total 缺失时满页启发式，空页即到底；非法 `<mid>_<sid>` 本地返回空页且不发请求）；`MediaDetail.collection` 仅在解析到 `ugc_season` 时非空，详情动作条条件出「合集」，合集页复用公共网格 / 分页 / 焦点 / 四态。全量 649 测试通过，MI 8 SE 真机验收见 `docs/acceptance-372.md`：样本合集 14 条 < 每页 20，真机单页到底，**触底翻第 2 页未在真机触发**，由 `BiliCollectionTest`（total 翻页 / 末页 / 满页启发式）+ 上述家宽两页零重叠接口证据覆盖。UP 全部投稿（wbi+风控，登录态未验证）与 UP 合集聚合页 `seasons_series_list` 仍后置。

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
- 分区 / 列表 `sectionPage → list(config, page)`（2027-01-01 按 `SubscriptionProvider` 当前代码复核，**按订阅形态分流**）：
  - **单站标准苹果 CMS**（`kind=CMS`，用户直接填 `api.php/provide/vod` 地址）：`listCms` 调 `api.list(source, page, limit=24)`，用 `CmsApi.cmsNextPage(page, pageCount, items.size, pageSize)` 判下一页（上游 `pagecount` 总页数优先，缺失时满页启发），**真分页**，`page` 透传给该 CMS 站。
  - **TVBox 多站聚合订阅**（`kind=TVBOX_JSON`）：`listAggregated` 按站点顺序取前若干站、每站只拉第 1 页，凑满 `PAGE_SIZE=24` 即停；**第 2 页起直接返回空、`nextPage` 恒为 `null`**——各站页码口径不同、没有跨站游标，不把同一 `page` 广播给各站伪造翻页。旧版「满 24 给 `page+1`、页码透传各站」的跨站凑页实现已被此诚实单批取代（见 `regression-matrix.md` SUB-06）。TVBox 配置先拉取（`CONFIG_TIMEOUT_MS=8s`、缓存 30 分钟；刻意小于首屏统一超时 12s，让配置阶段的具体网络错误先抛出并展示可操作引导，避免外层 `withTimeout` 先取消、覆盖内层错误），单站 `LIST_TIMEOUT_MS=6s` 超时跳过，不拖垮整页。
- 搜索 `search(query, page)`：**CMS 与 TVBox 统一单批、不分页**——`page>1` 直接返回空；跨所有启用订阅的站点（每站 `SEARCH_TIMEOUT=4s`）只请求第 1 页，按 `站点|vodId` 去重，`take(MAX_SEARCH_ITEMS=40)`，`FeedPage` 不带 `nextPage`。搜索不做深翻，避免几十个站点逐页请求；`searchable=0` 的站不参与搜索，`type=1` XML 站当前跳过（122 个 XML 条目不算已支持），`type=3/4` 的 Jar/JS/Python 爬虫源不下载、不执行。
- **无 `.json` 后缀地址的运行时嗅探自愈（368）**：添加时仍只按 URL 后缀预判类型（不发探测请求，避免慢地址卡十秒）；若无后缀短链 / 网盘地址实际返回 TVBox 配置，首次列表 / 搜索复用**当次业务响应**做结构嗅探（根对象含 `sites[]`/`urls[]` 且无 `list[]` 即订阅配置），自动升级为多站聚合、用该响应展开（不重复拉根配置），并把持久化 `kind` 从 `CMS` 校正为 `TVBOX`（`WeftStore.updateSubscriptionKind`，只改类型；落盘失败不阻断本次展示，协程取消照常传播）。`sourcesOf` 的展开缓存检查提前到 kind 判断之前，保证升级后详情 / 播放 / 相关推荐的站点 key 与列表一致；升级后若无可播放站点（全爬虫 / XML / 空 `sites`）给与正常 TVBox 分支一致的跳过引导。
- **真机状态（2027-01-02 更新，严格分级）**：
  - 🟢 **单站标准苹果 CMS 已端到端真机**（363，测试地址 `https://360zy.com/api.php/provide/vod/`，仅验证、不内置不传播）：添加后首页类别 chip 即时出现；分类列表连续滚动真分页（实测 10→50、每轮 +8、无重复 id；服务端 `pagecount=3920`、`total=78385`、强制 `limit=20`）；详情选集（如《黄蜂第四季》6 集 m3u8）、相关推荐互推且排除自己、来源称谓「来源·360zy.com」、播放均通过。
  - 🟢 **TVBox 订阅配置不可达的失败引导**（365，`fastly.jsdelivr.net/gh/SakuraByteCore/subHub@main/tvbox.json` 手机网络持续超时）：首屏不再只显示通用「内容源响应超时，稍后再试」，而展示订阅专用引导「订阅源暂时无法加载（网络较慢，或订阅地址 / 内容站失效）。可稍后重试，或在「源管理」检查、更换订阅地址。」，「重试」可点并进入加载态。文案由 `SubscriptionProvider.timeoutHint` 声明、`ProviderHub` 统一超时转换透传；公共内核只读多态属性，不按源 id 写分支（`ProviderBranchGuardTest` 门禁）。
  - 🟢 **TVBox 多站聚合成功路径 368 真机通过**（真实双标准 JSON 源 360zy + 巨量，临时配置仅验收、不内置不传播；无后缀短链触发嗅探自愈）：聚合列表先取 360zy 20 条再补巨量前 4 条凑满 24、底部「已经到底了」（单批不分页）；巨量条目详情「来源 · 聚合测试-巨量」、选集完整、真实播放出画；搜索「AI」两站合并并到底；杀进程重启后源管理标签 `CMS→JSON`（类型落盘）且聚合可用。详见 `acceptance-368.md`。🟡 搜索 40 上限精确条数与聚合卡片来源角标仍未真机验证（单测 / curl 佐证，见 §0.1）。
  - ~~🟡 TVBox 多站聚合成功路径仍未真机~~ **该缺口已于 368 真机关闭**（真实双 JSON 源聚合 24 / 多站详情播放 / 搜索合并 / 无后缀嗅探，见上一条与 `acceptance-368.md`）。搜索 40 上限精确条数、聚合卡片来源角标仍为 🟡（单测 / curl 佐证，未逐条真机计数）；其余 `page>1` 为空、去重等由 `CmsApiTest` / `SubscriptionProviderTest` 覆盖，**不使用 mock 成功响应冒充真机结果**。
  - 订阅地址由用户自备、仓库不内置；早期只读可行性报告：44 个去重订阅中 93.45% 为爬虫 / 脚本源，仅 6 个静态 `type=0` 候选且云主机 503 / 空回复；`type=3/4` 的 Jar / JS / Python 爬虫源不下载、不执行。
- 详情 / 播放：`detail` 拉 CMS 线路与分集；`resolve` 取指定集（默认第 1 集）的最终地址，按 URL 后缀识别 HLS（`.m3u8`）/ DASH（`.mpd`）/ 渐进式，**不猜、不拼、不代转码**；无线路抛 `Unsupported`。

### 2.9 Weft 演示源（provider/demo）

> 内置本地源，无网络 API，用于播放链路回归（三种容器 + 多候选降级）与单元测试。**2027-01-01 核对：`AppModule.ProviderHub` 未注册 `DemoProvider`，正式包源行/源管理中不出现**；它只在 `provider/demo` 的测试里被引用。下列分页行为仅对测试夹具成立。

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
6. **接口实测 ≠ 真机验收**：上游接口能翻页只代表「分页支持」；只有在 MI 8 SE / 电视端真机滚动过，才标 🟢 并在 `regression-matrix.md` 留用例与截图编号，否则标 🟡/⚪。新增源或分区必须同步更新本文 §0 速查表与 `regression-matrix.md` §3.7 覆盖矩阵。
7. 权威参考：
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

> **历史记录（保留原样，不代表 359 现状）**：本节是 317/318 版本的真机证据。其中「真源默认全开（含 archive/播单/订阅）」的默认开关策略，已于 2027-01-01 调整为**新装默认仅 B站/A站/PeerTube**，`archive` 默认关、播单/订阅添加地址后自动开（见 §0.1 与 `Entities.DEFAULT_ENABLED_PROVIDERS`）。分页滚动证据（B站热门、A站游戏频道）对应的分页代码在 358/359 未改动（见 §0.5），但未在 359 包重跑；最新一轮 358/359 真机记录见 `regression-matrix.md` §7.8 与本文 §8。

- B站热门：连续遥控器下翻，游标 16→56 单调递增、`total=32→80`（16/页），无回 0、无重复、加载后不自行跳顶；静止 25s 画面不变。
- 搜索排序：结果墙滚到中部后切「最多播放」，列表回顶、排序高亮正确；映射与降序正确（条数差异见 3.1）。
- 收藏：详情页收藏 → 本地即时「已收藏」+ B站默认收藏夹云端 `fav/resource/deal add code=0`，独立查询云端可见；取消双向删除、`code=0`，测试数据已还原；云端失败不回滚本地。
- 评论：只读、热门/最新切换回顶、无发评框与评论点赞写入、无「N 条回复」死元素（见 3.2）。
- 信息架构：右上角多人图标按「任一源已登录」点亮；「我的」仅出现已登录源账号行 + 我的库 + 本地收藏/缓存/历史，无系统开关；设置仅清晰度/自动连播/弹幕/源管理/关于，**未配置 AI 时整组隐藏**（配置页与路由保留，配置后自动出现）；源管理能力标签与开关真实生效（真源默认全开：B站/A站/订阅源/播单/PeerTube/archive，仅演示源默认关）。
- 播放：起播、弹幕、歌词、底部进度条正常；R8 收缩包 media3/Coil 等运行时完整。
- A站频道：游戏频道真机滚动 28→174 条持续加载（`query/match` 页码分页，见 2.1）；其余视频频道共用同一分页实现，热榜为固定日/周榜。

---

## 8. 2027-01-01（358/359）分页与加载相关复核

> 完整 358/359 真机用例与证据编号见 `regression-matrix.md` §7.8（s01–s49、n01–n29）；本节只汇总与「列表加载 / 分页 / 直播换台 / 源开关」直接相关的结论，避免两处维护同一批数字。

- **本轮分页代码零改动**：`git diff b3fe054..f437db2 -- provider/` 仅 `AcFunParser.kt` 的简介 `null/undefined` 归一化（与分页无关）；B站 / A站 / PeerTube / 订阅 / 播单 / Archive 的 `section` / `sectionPage` / `search` 与 `FeedPage.nextPage` 判底逻辑均未变。
- ✅ 搜索：B站结果数据完整、紧凑排序条与「最多播放」降序（1332.2 万→1117.1 万）；空态两列 + 热搜按行编号（n16/n28）。**本轮未滚动搜索结果第 2 页**（深翻证据停留在 317/318 与云主机接口实测）。
- ✅ 我的播单（整页型源）：只剩「中国频道」入口卡，PeerTube 失败重试条与底部「已经到底了」不再串显（s17，对应用户截图）；整页型源不显示到底胶囊、失败条按墙 key 隔离。
- ✅ 直播换台：M3U 频道 DOWN 切换时 ExoPlayer release→重建、画面同步切换；上游失效台显示统一错误页 + 重试/返回，不再标题变而画面卡死（s23–s27，`live-switch.txt`）。
- ✅ 源管理：能力标签真实（B站 首页/搜索/直播/弹幕/字幕；A站 首页/搜索/弹幕；PeerTube 首页/搜索；Archive 已关闭）；关闭 PeerTube 后首页源行即时移除（s45–49）。
- ✅ 评论：热门/最新切换回顶、无发评与评论点赞写入（s42–43）；本轮未深翻评论游标。
- 直播控制代码复核（2027-01-01，`PlayerController.kt` / `PlayerViewModel.kt` / `PlayerOsd.kt`）：进度条 `seekable=!isLive` 不可拖；`seekTo` 在不可寻址时直接 return，`seekBy` 弹「直播中·暂不支持快进或拖动进度」HUD 而非静默吞键；起播/换候选对直播强制 `1x`（不套记忆倍速）；直播不写历史、不记看完；弹幕改为「源能力 + 内容级 `DanmakuProvider.supports(target)`」，B站 `live:` 无 cid 锚点时不显示弹幕入口（§1.4 残留缺口 4 已修）。**待电视端抽测**：倍速面板入口在直播是否隐藏、面板内手动选倍速的回调（`PlayerController` 选择处）是否也应按 `seekable` 拦截——代码选择回调未显式判直播，建议真机确认后再决定是否补门控。
- 仍未真机（不得记通过）：PeerTube / A站 / Archive / 订阅的分区滚动与搜索深翻、订阅真实地址端到端、播单本地频道搜索、多 P 与自动连播；详见 §0.5 与 `regression-matrix.md` §7.8「本轮未覆盖」。

---

## 9. 2027-01-01 晚（361 / 0.64.44）分页与加载复核

> 完整真机结果见 [`acceptance-361.md`](./acceptance-361.md) 与 `regression-matrix.md` §7.10；本节只记录与「分页 / 加载 / 直播换台」直接相关的结论。

- **分页代码零改动**：`git diff f437db2..59b1ed4 -- provider/` 仅 `DemoProvider.kt` 3 行（移除假 `SUBTITLE` 声明），B站 / A站 / PeerTube / 订阅 / 播单 / Archive 的 `section` / `sectionPage` / `search` 与 `FeedPage.nextPage` 判底均未变；§0–§8 的端点、条数与判底口径继续有效。
- ❗ **搜索末页误报失败（P1，待修）**：B站「最多播放」(`order=click`) 等 `numPages=1` 的少页排序，`p=1` 已返回 9 条 / `numPages=1`，客户端仍探 `p=2`；末页响应 `code=0` 但无 `result` 数组（约 904 B，非 `v_voucher`），被当可重试异常退避 2 次后在尾部显示「加载失败，点此重试」。正确行为：续页已有数据时把「无 `result` 的空 / 降级体」判为到底（不重试、不阻断），仅首页无数据时走全屏错误 + 重试；并补 `numPages=1` 不发第 2 页、续页空体不报错的单测。详见 `acceptance-361.md` §2.1 与本文 §3.1「残余边界」。
- ✅ **直播换台（M3U）361 复核正常**：控制条收起态 `DPAD_DOWN` 严格按 M3U 顺序 `ABN China → Ando TV → Angel TV Chinese` +1，标题 / 清晰度（576p→720p）/ `LIVE` 与 `ExoPlayer Release→Init` 重建同步；`KEYCODE_CHANNEL_UP(166)` 未绑定（预期，电视用方向键）。用户反馈的「Ando 标题却是 CCTV-1 画面」经上游核查为 **Ando TV 第三方流 `play.kankanlive.com` 错链到 CCTV-1**（同组 Angel 内容与标题一致），属 iptv-org 上游质量，非客户端换台 / 分页缺陷；失效台错误页兜底对「错链播错内容」无效，频道实时预览缩略图为可选缓解（用户已明确非重点）。
- ✅ **缓存列表进度与单删**：下载中在「我的-缓存」卡片显示实时百分比；下载中管理态单删会停止并清理临时分片、容量即时回准（见 §0.4 更新）。
- 🟡 **仍未在 361 真机重跑分页滚动**：B站热门 / A站游戏频道的深翻证据停留在 317/318（分页代码 359→361 未变）；PeerTube / A站其余频道 / 订阅 / Archive 仍为 🟡/⚪，不得因本轮手机冒烟通过而记为已验。TV 大屏与真实遥控器焦点专项仍全部 ⚪。

---

## 10. 2027-01-02（369 / 0.64.52）A站搜索受限与 PeerTube 搜索复测

> 本轮只做接口核查与文档，**未改分页代码**；用户视角汇总见 [`pagination-status-user.md`](./pagination-status-user.md)。

### 10.1 A站匿名搜索当前整体空壳（⚠️ 上游返回 0 条；"受限 / 需登录"为未证实假设，非 App 分页 bug）

> **2027-01-02 晚（371）口径更新（用户拍板）**：本节为 369 时期的排查快照，其中"风控 / 签名 / 登录门槛"是当时的**候选假设而非证实结论**。最新口径：HTTP 200 且业务 `code=0` 属协议成功，仅 `result=0 / totalNum=0` 返回 0 条；A站无登录能力、不设登录墙，**代码与分页行为保持不动**，不做推测性受限 UI，待未来接入登录后用登录态复验。

- 云主机出口、桌面 Chrome UA、先访问首页取 `_did` / `csrfToken` cookie 后，`GET https://www.acfun.cn/rest/pc-direct/search/video?keyword=<词>&pCursor=1&pageSize=30&sortType=1&channelId=0&type=video`：
  - 关键词「网红」与对照词「游戏」均 HTTP 200，响应体约 149B 空壳：`result=0,totalNum=0,pageNum=20(网红)/22(游戏),pageSize=30`，**无 `feed` 字段**；`pCursor=2` 同空。
  - 已排除：`x-csrf-token` 头、PC / 移动 UA、`quickViewId=video-list&ajaxpipe=1` BigPipe、`sortType=0/缺省`、`type=all/缺省`、用 `page` 代替 `pCursor`、`filter=0`、`searchType=video` 等变体，结果一致。旧端点 `/rest/pc-direct/search` 已 404。
- **同 cookie / IP 对照**：频道流 `POST rest/pc-direct/channel/resource/query/match`（`channelId=59` 游戏，`page=1`，表单 `sortField=rankScore`）正常返回 29 条真实视频（约 134KB），证明网络 / 整体鉴权正常，问题专属搜索。
- 手机 MI 8 SE 小米浏览器（移动网络、完整 JS、未登录）打开 `https://www.acfun.cn/search?keyword=网红`：同意隐私协议后「综合」标签结果区全空白（仅 AI 搜索气泡），切「视频」标签明确显示 **"共 0 条结果 / empty-img / 空空如也..."**（截图 `C:\weft-test\shots369\21–24_acf_*.png`，Windows 侧未入库）。
- 历史对照：2026-12-30 同一 `pCursor` 接口匿名实测 `pCursor=1/2/3` 各 30 条、`totalNum=600`、`pageNum=20` 为总页数（§2.1）。故定性为**上游对匿名搜索收紧风控 / 新增签名或登录门槛，或接口改版**；`AcFunProvider.search` 的 `pCursor` 实现正确，但当前首页无数据，无法在有数据前提下复验翻页，证据维持 🟡（历史接口 + 代码 / 单测）并标 ⚠️ 当前受限。
- 待拍板的健壮性改进（本轮未改）：
  1. 首页空 `feed` 且 `totalNum=0`（疑似受限 / 风控）与"正常零结果"分开提示，走公共空态 / 错误类型声明，**不按 `providerId` 分支**；
  2. `AcFunProvider.search`（约 136–152 行）在首页 cards 为空且 `totalNum=0` 时不应因响应里 `pageNum>0` 给出 `nextPage=2`（当前靠 VM 零新增终止兜底，会空转一次）；`AcFunParser.parseSearch`（约 135 行）对矛盾响应的总页数解析需一并收敛。
- 不建议为该问题做登录墙（违背"不逐源登录 / 不设墙"）或逆向新签名（易失效、维护成本高）；登录态（`acPasstoken/auth_key`）复测成本高，需用户拍板后再做。

### 10.2 PeerTube 联邦搜索 `start` 偏移真分页复测（🟡）

- `GET https://sepiasearch.org/api/v1/search/videos?search=linux&count=20&start=0&nsfw=false&isLive=false` → `total=10000`、20 条，首条 uuid `da5463ca-fbc7…`；`start=20` 首条 `f04db76a-7493…`，与第 1 页不同，偏移分页有效。
- 默认实例 `https://tilvids.com/api/v1/search/videos?search=linux&start=0` 当时 HTTP 503（`upstream connect error … connection timeout`，实例网关超时）；App 搜索固定走 sepiasearch 联邦索引（`PeerTubeApi.searchUrl`），首页列表才走 tilvids，故搜索不受该实例 503 影响。
- 代码口径不变：`PeerTubeProvider.search` 以 `start=(page-1)*COUNT`（COUNT=20）翻页，`nextPage` 按"本页满 20"启发；相关推荐每页 14、`start+count<total` 判底（§2.5.1 / §2.5.2）。
