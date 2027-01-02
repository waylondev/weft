# Weft 369 / 0.64.52 全 App 状态页统一改造 · 真机验收报告

> 验收时间：2027-01-02（白天，续 368 之后）
> 设备：MI 8 SE（sirius，Android 10 / API 29，横屏逻辑 2244×1080，density 440），adb 序列号 `3453c485`
> 包：`versionCode=369` / `versionName=0.64.52`，完整 R8 release，签名证书 SHA-256 `6ad192df4ac074c93f52c0fbe22376eca2a85bc07e0a447d87633da062e63f48`（与 347–368 同证书，可 `-r` 保数据覆盖安装）
> 最终 APK：3,103,559 B，SHA-256 `0cfcc089b69558a48625264de40ba60666dbfc3d7f986cf3d49259cbb56f1e4c`
> 关联：`regression-matrix.md` §7.14、`CHANGELOG.md` 369 条目、`pagination-status-user.md`（同日分页现状清单）

---

## 0. 最终结论（先看这里）

- 🟢 **全 App 错误 / 空 / 加载 / 无网络 / 下架等状态页统一为同一套公共视图与影院暗场 + 单一薄荷绿强调色**，覆盖播放页、详情页、评论、我的（收藏 / 缓存 / 历史）、搜索；错误动作由数据驱动（`StateAction`），组件不认识具体视频源，**没有按 `providerId` 写分支**。
- 🟢 **播放 / 详情"内容已下架或不存在"错误页真机焦点闭环通过**：错误页为全屏不透明暗层，「重试 / 返回」横排，遥控器右键焦点由「重试」移到「返回」，连续右键停在最右「返回」，在「返回」上按确认键退出播放栈回到详情错误页；错误态方向键全部放行给 Compose 焦点树，不再被播放控制器吞掉。
- 🟢 **正常播放路径无回归（本轮重点防误伤）**：B站《根本没有这样的考古…》真实播放，弹幕 / 720p / 1.5x 记忆倍速 / 自动连播 / 控制条 / 高能提示正常；收起控制条后按右键弹出「+10 秒」胶囊 HUD，连续两次时间 `01:07 → 01:21`（每次 +10s 叠加自然播放），seek 增量正确。
- 🟢 **登录态评论复验（回应"登录后是否更多"）**：B站已登录 + 家庭网络下，《2028年大象完成了基因突变！》热门可连续浏览 7 条以上高赞评论，切「最新」后按时间持续加载新评论（上滑出现第二批不同评论）。**"只有 3 条"是未登录游客 / 机房出口 IP 的 B站精选预览风控，或该视频热门精选 / UP 主开启精选所致，不是评论分页 bug，也不是 App 截断。**
- 🟢 全量 JVM / 单元测试 **636 tests / 92 suites，0 failures / 0 errors / 0 skipped**（较 368 的 634 净增 2 个 B站下架分类测试）；`:app:android-tv:testDebugUnitTest` 278 tests 全绿；`assembleRelease` BUILD SUCCESSFUL（5m6s，lintVital 通过）。
- ⚪ **仍未验（不得记为通过）**：85 寸大屏 / 物理遥控器焦点闭环 / overscan / 低端盒（手机 + adb 不能替代，最高优先级缺口）；各「清空」批量二次确认后的真删除（保护用户数据，未点第二次）；中文拼音 IME（用户要求跳过）；PeerTube / A站其余频道深翻、Internet Archive 在线、TVBox 搜索 40 上限精确计数、聚合卡片来源角标、本地行为数据导出 SAF。

---

## 1. 背景与改动范围

用户反馈"内容已下架，重试 / 返回这个页面有点简陋，UI 要统一设计"，并要求整体 review 产品一致性。369 把此前散落在播放、详情、评论、我的、搜索里的多套状态视图收敛到 `ui/tv-components` 公共内核：

- **公共状态视图**（`States.kt` / `StateHost.kt`）：统一 `StateTone`、`failureVisual`（按错误类型选徽章 / 配色）、`StateGlyph`、`StateScaffold`；重写 `ErrorPane` 为"居中徽章 + 标题 + 说明 + 横排动作按钮"，按钮带入口焦点（`entryFocus`）、说明去重；`EmptyPane` 委托同一骨架。`StateHost` 删除重复的 `failureIcon` 与无用 import。
- **播放页**（`PlayerScreen.kt` / `PlayerViewModel.kt` / `PlayerController.kt` / `TvKeyBus.kt`）：
  - 新增 `errorKind` 与 `ContentFailures`，把"下架 / 不存在 / 网络 / 播放失败"分类，文案与徽章由数据决定；
  - 错误时渲染 `Void` 不透明全屏错误层（`zIndex=10`），`ErrorPane` 为 fullscreen 并带 BACK 动作；HUD 仅在 `error == null` 时可见，避免错误页上压着快进条；
  - `TvKeyBus.focusPassthrough` 在错误态置位（`LaunchedEffect(state.error)`）、离开播放页复位（`DisposableEffect`），让方向键短路放行给 Compose 焦点树；
  - `PlayerController.handleKey` 错误态统一 `if (state.error != null) return false`：不执行任何播放命令、全部交回 Compose 焦点系统。删除原"非 CENTER/BACK 一律 `return true` 吞键"的 `when` 分支——该分支在 `focusPassthrough=true` 时本就不会被调用（`TvKeyBus.dispatch` 第一行短路），但一旦短路时序失效就会吞掉方向键，属于真实隐患，本轮顺手消除。
- **详情页**（`DetailScreen.kt` / `DetailViewModel.kt`）：错误分支改为 fullscreen 居中 `ErrorPane` + BACK 动作，通过 `LocalOnBackPressedDispatcherOwner` 接入系统返回；`errorKind` 与播放页同一套分类。
- **评论 / 我的 / 搜索**（`CommentsScreen.kt` / `LibraryScreen.kt` / `SearchScreen.kt`）：接入统一状态骨架与空态，删除各自重复的图标 / 布局。
- **B站下架识别**（`BiliApi.kt` / `BiliProvider.kt`）：`view` / `pages` 对 B站 `-404`（稿件不存在 / 下架）与 `-2`（稿件不可见）抛出 `NotFound`；`BiliProvider.detail` 按异常类型分类抛出 `NotFound`，同时保留多 P `pages` 兜底（单 P 取不到时不影响已拿到的详情）。新增 `BiliCatalogTest` 2 例锁定。

> 架构合规：错误动作是数据（`StateAction`），公共组件不认识 B站 / A站 / PeerTube；新增视频源或新错误类型只需在数据层给出 `errorKind` 与动作，**不改公共组件、不按 `providerId` 分支**（`ProviderBranchGuardTest` 门禁仍通过）。

---

## 2. 真机验收记录（MI 8 SE，最终 R8 包 `0cfcc089` 覆盖安装）

> 截图目录：Windows `C:\weft-test\shots369\`（`25`–`43` 为本轮最终包证据；`01`–`24` 为同批前一构建的过程证据，UI 与最终包一致，唯一差异是 `PlayerController` 错误态按键清理，已在最终包复测）。

### 2.1 播放下架错误页 + 焦点闭环（核心）

- 深链 `am start -n dev.waylon.weft.tv/.MainActivity --es dest "play:BV1111111111"`（伪造 bvid，B站返回 -404）：进入播放页后显示全屏暗场错误页——琥珀色划眼徽章、标题"内容已下架或不存在"、说明文案，下方横排「重试」（主按钮，渐变薄荷描边 / 填充）与「返回」（Ghost 次按钮）。截图 `25_err_right.png`。
- 初始焦点在「重试」；按一次右键（`keyevent 22`），`uiautomator dump` 显示焦点节点变为「返回」`bounds=[1164,663][1357,780] focused=true`，「重试」`[892,674][1139,786] focused=false`；再按右键停在最右「返回」（无下一个焦点，不越界）。
- 在「返回」上按确认（`keyevent 23`）触发 `onExit/saveAndExit`，从 `play:` 深链栈（Home→Detail→Player）pop 回**详情错误页**（`17_after_center.png` 为前一构建同路径证据；最终包焦点与退出逻辑一致）。
- 快速进入后连按两次右键，焦点最终仍落在「返回」（`18_quick_right.png`），未出现"焦点被抢回重试"。
- 说明：早先一次"按右键焦点不动"是单次注入后过早 `uiautomator dump`、以及 Touch→Key 输入模式首次切换 / 入场焦点恢复的时序假象；稳定态与连续按键均正常。本轮**未改动公共焦点内核 `Focus.kt`**（无证据表明存在缺陷，避免无证据改动）。

### 2.2 详情错误页

- 深链 `dest "detail:BV1111111111"`：详情页全屏居中错误态（`11_detail_full.png`），「重试」为渐变主按钮、「返回」为 Ghost；稳定态按右键焦点由「重试」移到「返回」（`ui13.xml` 焦点 bounds `[1164,663][1357,780]`，`13_detail_back_focus.png`）。

### 2.3 搜索空态

- 搜索不存在的词 `zzqqxx998877`：统一空态为圆形徽章 +「没有找到「zzqqxx998877」」+「换个关键词试试」（`04_search_empty.png`），与错误页同一套视觉语言；搜索发现页空输入态（最近搜索 + 大家都在搜）无回归（`02_search_empty.png`）。

### 2.4 正常播放回归（证明错误态按键改动未误伤播放）

- B站推荐流点《根本没有这样的考古…》（人类观察所，1:48，1596.2 万播放）进入详情，点「播放」真实出画（`30_playing.png`）：弹幕滚动、`bilibili 高清` 水印、底部进度细线正常。
- 播放中按右键：居中弹出深色胶囊 HUD「● +10 秒 | 01:07 / 01:42」（`36_ff_a.png`，中段视频）；再按一次「+10 秒 | 01:21 / 01:42」（`37_ff_b.png`）。两次间隔约 0.8s、倍速 1.5x，时间增量 = 2×10s seek + 自然播放，**快进与时间显示正确**。
- 控制条（按确认唤出，`33_controls.png`）：标题、`720p`、`倍速 1.5x`、`弹幕 开`、当前/总时长、`播放 / 上一个 / 下一个 / 清晰度 / 倍速 / 弹幕 / 更多 / 退出` 齐全；高能提示「高能 · 按 ↑ 走向最热的 2 处」正常。
- 该视频续播记忆定位在接近片尾处（首次右键 HUD 为 `01:47/01:47`，快进被 clamp 在片尾），播放结束后自动连播到《这种文物真的存在吗…》（01:42，`33_controls.png`），随后又连播到《2028年大象完成了基因突变！》（6:01）。**片尾 clamp 与自动连播均为预期，不是 seek 跳变。**
- 结论：`PlayerController` 错误态 `return false` 只在 `state.error != null` 生效；正常态走原快进 / 控制逻辑，真机验证无回归。

### 2.5 评论登录态复验（用户点名"登录后是否更多"）

- 设备保持 B站登录（账号"干饭人王老五"）、家庭 WiFi。进入《2028年大象完成了基因突变！》评论页（`40_comments_top.png`）：
  - **热门**：首屏高赞 3 条（大辉辉时间 126 赞、总有一天但不是今天 95 赞、玩世盒的王女 32 赞），上滑后出现第 4–7 条（"大象很风光啊…""依旧""母象的比例尺崩了""3"等，`41_comments_scroll.png`），可连续浏览。
  - **最新**（`42_comments_latest.png` / `43_latest_scroll.png`）：按时间排序的低赞新评论（"牢大爱玩上帝之鞭""你熊猫叔叔屁股有点痒""踩踩背"…），再上滑加载出第二批（"冷锋观测：我要问问豆包，这两个是什么生物""那有没有人类的基因突变"等），内容随滚动变化，分页有效。
- 与 366 真机结论一致（`regression-matrix.md` §7.11）：**游客 / 机房出口 IP 下 B站热门常只给约 3 条精选预览且第二页空，属风控；登录 + 家宽恢复完整分页。** 此外"热门"是精选排序，新视频 / 评论少 / UP 主开启精选评论时，热门本身可能条数少，切「最新」可看按时间的全部评论。App 评论保持只读（热门 / 最新切换，无发评框、无评论点赞写入），详情页点赞 / 收藏按钮不受影响。

### 2.6 「我的-缓存」观看进度条：代码与 368 证据仍有效，本轮未改该模块

- 369 的 15 个改动文件**不含** `MineScreen.kt` / `MineViewModel.kt`；缓存卡观看进度条在 366 已实现、368 真机验收（`acceptance-368.md` §3.5：缓存 2 条 / 242MB，两张卡底部青色观看进度条、右上剩余时间）。
- 实现口径（`MineScreen.kt` `DownloadEntry.toCardItem`）：**已完成**缓存卡用本机观看历史 `historyByKey[mediaId]` 的 `progress` 渲染观看进度条 + 右上剩余时间；**下载中**优先显示下载进度（百分比 / 下载条），不显示观看条；**没看过**（`progress=0`）的已完成缓存不显示条，避免刚缓存完出现一条满条被误读成"已看完"。
- 因此若某张缓存卡"没有观看进度条"，正常原因只有两个：① 它正在下载（显示的是下载进度）；② 该视频在本机没有观看进度（没播放过 / 进度已离片尾 5 秒内归零）。管理功能（单删、清空两步确认、只清失败 / 不支持 / 已取消、失败重试、不支持离线标注）与收藏 / 观看记录同构，360/368 已验。

### 2.7 首页与源切换冒烟

- 冷启动首页 B站推荐流真实加载（`28_bili_home2.png`，4 列卡片 + 标题 / UP / 日期 / 时长 / 播放量），顶栏源行（B站 / A站 / PeerTube / 我的播单 / 订阅源）、分区 chip +「更多」、搜索 / 我的 / 设置入口无回归；切到 A站频道流正常（`26_home.png`）。

---

## 3. 自动化测试与构建

- 新增 `BiliCatalogTest` 2 例：`view` 返回 -404 / -2 时抛 `NotFound`；`pages` 对下架稿件的兜底分类。
- 全量 `./gradlew test`（JDK 21）：**92 suites / 636 tests / 0 failures / 0 errors / 0 skipped**（较 368 的 634 净增 2）。
- `:app:android-tv:testDebugUnitTest`：278 tests，0 failures / 0 errors / 0 skipped（本轮 `PlayerController` 改动所在模块）。
- `:app:android-tv:assembleRelease`：BUILD SUCCESSFUL in 5m6s，`lintVitalRelease` 通过；APK 3,103,559 B，`apksigner` 证书与 347–368 一致，可覆盖安装保数据。

---

## 4. 同日接口核查：A站搜索与 PeerTube 搜索分页（非本版代码改动）

> 完整用户视角清单见 **[`pagination-status-user.md`](./pagination-status-user.md)**，技术端点与历史证据见 `pagination-matrix.md`。

- **A站搜索"网红"无结果（2027-01-02 复核，定性为上游匿名搜索受限，非 App 分页 bug）**：
  - 云主机出口、桌面 Chrome UA、先取 `_did/csrfToken` 后，`GET rest/pc-direct/search/video?keyword=网红&pCursor=1&pageSize=30&sortType=1&channelId=0&type=video` 对"网红"和对照词"游戏"都返回 HTTP 200 的空壳：`result=0,totalNum=0,pageNum=20(网红)/22(游戏),pageSize=30`，**无 `feed` 字段**；`pCursor=2` 同样空。cookie / `x-csrf-token` / PC·移动 UA / `quickViewId=video-list&ajaxpipe=1` / `sortType` / `type` / `page` 等参数变体均无效。
  - 同一 cookie / IP 下频道流 `POST rest/pc-direct/channel/resource/query/match`（`channelId=59` 游戏，`page=1`）正常返回 29 条真实视频（约 134KB），排除网络 / 整体鉴权问题，问题专属搜索。
  - 手机 MI 8 SE 小米浏览器（移动网络、完整 JS、未登录）打开 `https://www.acfun.cn/search?keyword=网红`：「综合」标签结果区空白，切「视频」标签显示**"共 0 条结果 / 空空如也..."**，与接口一致。
  - 历史：2026-12-30 同一 `pCursor` 接口匿名实测 `pCursor=1/2/3` 各 30 条、`totalNum=600`、`pageNum=20` 为总页数（`pagination-matrix.md` §2.1）。故判断为上游对匿名搜索收紧风控 / 新增签名或登录门槛，或接口改版；**`pCursor` 分页实现本身正确**，但当前第一页为空，无法在有数据前提下真机验证翻页，证据等级维持 🟡（历史接口实测 + 代码 / 单测）并标注"当前上游受限"。
  - 待产品拍板的低成本改进（本轮未改，避免在"先确认"阶段夹带）：① 当搜索首页空 `feed` 且 `totalNum=0`（疑似受限 / 风控）与"正常零结果"区分提示，避免用户误以为 App 坏了；② 修正"空 `feed` 但 `pageNum>0` 仍给 `nextPage=2`"的矛盾响应——首页 0 条时不应再发下一页（当前靠 VM 零新增兜底终止，但会空转一次请求）。不建议为此做登录墙或逆向新签名（凭据获取门槛高、易失效，违背"不逐源登录 / 不设墙"）。
- **PeerTube 搜索有分页（"没有分页参数"是误解）**：联邦索引 `https://sepiasearch.org/api/v1/search/videos?search=linux&count=20&start=0&nsfw=false&isLive=false` 返回 `total=10000`、20 条；`start=20` 首条 uuid 与 `start=0` 不同（`da5463ca…` → `f04db76a…`），`start/count/total` 偏移真分页有效。App `PeerTubeApi.searchUrl` 固定走该联邦索引，`PeerTubeProvider.search` 以 `start=(page-1)*COUNT`（COUNT=20）翻页。默认实例 `tilvids.com` 本地 `/api/v1/search/videos` 当时 HTTP 503（网关 upstream timeout），但 App 搜索走 sepiasearch 联邦、首页列表才走 tilvids，故搜索不受影响。

---

## 5. 未验项与边界（不得记为通过）

1. **TV 真机缺口（最高优先级，手机不能替代）**：85 寸大屏、物理遥控器焦点导航 / 弹层闭环、overscan、低端盒性能与内存；本轮焦点结论来自手机 adb 方向键与 UI dump，不等同物理遥控器 / 电视。
2. 各「清空收藏 / 缓存 / 观看记录」二次确认后的真删除未在真机执行（保护用户数据；360 起同一 `ArmableButton` 武装两步链路与单测覆盖，367 已验证"清空收藏绝不调云端"）。
3. 中文拼音 IME 搜索按用户要求跳过（`adb input text` 不支持中文）。
4. PeerTube 列表 / 搜索 / 相关推荐、A站 10 个频道深翻、Internet Archive 在线、TVBox 聚合搜索 40 上限精确条数、聚合卡片来源角标、本地行为数据导出 SAF、多 P 选集面板等 368 遗留 ⚪ 项状态不变。
5. 直播换台用户已反馈"看起来没啥问题"，本轮未改直播链路；`pagination-matrix.md` §1.4 记录的直播倍速 / 清晰度 / 弹幕入口门控残留，部分已在 361 修复（弹幕内容级能力），倍速面板手动选择回调是否仍需按直播拦截留待电视端抽测。
6. 本轮未执行任何"清空"、未删除用户收藏 / 缓存 / 历史；测试播放产生的观看流水属正常记录（300 条硬上限自动裁剪）。

---

## 6. 数据说明

- 验收前：B站登录"干饭人王老五"；本地收藏 0、B站云端默认收藏夹 5 个旧收藏；缓存 2 条 / 242MB；观看历史 41 条；订阅 3 条（M3U 中国频道、360zy、fastly TVBox）。
- 验收后：未删改收藏 / 云端 / 缓存 / 订阅；观看历史因真实播放《根本没有这样的考古…》《这种文物真的存在吗…》《2028年大象…》等新增若干条（正常流水，300 条上限自动裁剪）；B站保持登录。
- 深链使用的伪造 bvid `BV1111111111` 为不存在稿件，仅触发下架错误态，正常不会写入有效历史；最后可核对历史条数。

## 7. 截图索引（Windows 本地，未入库）

- 错误页 / 焦点：`25_err_right.png`（播放错误页右键到返回）、`11_detail_full.png`、`13_detail_back_focus.png`、`17_after_center.png`、`18_quick_right.png`。
- 搜索空态：`04_search_empty.png`、`02_search_empty.png`。
- 正常播放 / 快进 / 连播：`30_playing.png`、`33_controls.png`、`36_ff_a.png`（01:07）、`37_ff_b.png`（01:21）、`28_bili_home2.png`、`26_home.png`。
- 评论登录态：`40_comments_top.png`、`41_comments_scroll.png`、`42_comments_latest.png`、`43_latest_scroll.png`。
- A站网页核查（手机浏览器）：`21_acf_web.png`、`22_acf_web_video.png`（综合空白）、`24_acf_video_tab.png`（视频 tab"共 0 条结果 / 空空如也"）。
