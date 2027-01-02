# Weft 371 / 0.64.54 上一版 code review 确定性问题修复 · 真机验收报告

> 验收时间：2027-01-02（云主机单测 / 构建之后，MI 8 SE 真机回归）
> 设备：MI 8 SE（sirius，Android 10 / API 29，横屏逻辑 2244×1080，density 440），adb 序列号 `3453c485`
> 包：`versionCode=371` / `versionName=0.64.54`，完整 R8 release，签名证书 SHA-256 `6ad192df4ac074c93f52c0fbe22376eca2a85bc07e0a447d87633da062e63f48`（与 347–370 同证书，可 `-r` 保数据覆盖安装）
> 最终 APK：3,103,555 B，SHA-256 `74102563c490ed6c38eacf105e0d46d12ad526a9acc40ab66c7c026186be0268`
> CDN：https://aka.doubaocdn.com/s/ZhkdBFS93s ；371 增量 bundle（`d482a68..2d92a22`，28,333 B）：https://aka.doubaocdn.com/s/4kIlR3QCbF
> 关联：`CHANGELOG.md` 371 条目、`docs/regression-matrix.md` §7.16、`docs/acceptance-370.md`

---

## 0. 最终结论（先看这里）

- 🟢 **可在当前设备 / 网络 / 登录态构造的 review 问题全部真机通过**：
  - 断网下**详情（无缓存）/ 播放 / 搜索 / 首页分区**四类错误页的图标、标题、说明、重试 / 返回动作正确；有缓存的详情与首页走离线降级、不卸墙；断网恢复后点「重试」一次成功加载。
  - **播放中切换视频后的快进与底部操作焦点无回归**（369 的 P0「切换后快进 / 底部操作失效」未复现）：快进 HUD 连续累积、控制条焦点链不被吞、切到新视频后按键总线与 HUD 均作用于新播放器。
  - **「我的-收藏」管理态快速连点删除不复活**：用无云端能力的 A站新建 1 条本地收藏，管理态对同一卡片设备本地三连点，收藏数 `1→0`、显示空态，`force-stop` 冷启动后仍为 0（落盘持久化）；缓存区 2 条 / 242MB 未受影响。
  - 搜索空态（最近搜索 + 大家都在搜两列铺满）、遥控器焦点进入热搜、源切换与全局持久化（A站频道流正常 → 切回 B站）、首页实时推荐流均正常。
- 🟡 **当前无法真机构造的分支由单测 + 编译覆盖，真机如实标 ⚪，不把单测写成真机通过**：确定性 `-404/-2` 下架态「仅返回无重试」、`-101` 未登录「去登录」跳扫码页、B站云端收藏双写 / 取消的端到端。
- ⚠️ **本轮新发现、留待用户拍板（未擅自改代码）**：当前匿名 / 风控下，B站 `view/pages` 对「不存在 / 无效 bvid」统一回 `code=-400 请求错误`（不是 `-404/-2`），371 将其诚实归为**可重试**的 `UpstreamChanged`（「内容源接口有变化」）。`-400` 语义混合（无效 id / 跨站校验 / 风控），在拿到登录态对照或真实下架样本前，不简单把 `-400` 当下架或不可重试，避免重蹈「臆测上游原因」。详见 §5。
- 全量单测 **640 tests / 92 suites / 0 failures / 0 errors / 0 skipped**（16 个有测试模块，较 370 净增 4）；`assembleRelease` BUILD SUCCESSFUL（5m5s，`lintVitalRelease` 通过）。
- **用户数据保护**：本轮仅用 A站（无云端能力）新建并删除 1 条本地收藏，最终本地收藏为 0；**未对 B站云端默认收藏夹既有 5 个真实收藏做任何写 / 删操作**；缓存 2 条 / 242MB、订阅 3 条、登录态均原样保留（本轮真实播放新增的观看历史由 300 条硬上限自动裁剪）。

---

## 1. 背景与改动范围

370（`d482a68`）之后，对一版静态 code review 的确定性问题做修复，共 5 个提交（已 push 到 `origin/main`，fast-forward，远端 `2d92a22`）：

| 提交 | 主题 |
| --- | --- |
| `688d36c` | fix(ui)：`StateHost` 透传 `failure.kind`，恢复错误分类视觉与动作（P1） |
| `8ebb3dc` | fix(bilibili)：业务错误码正确分类（补 `-403`），确定性 `-404/-2` 下架优先于旧缓存，无数据兜底由误报 NotFound 改为 `UpstreamChanged`（P2-a/b） |
| `9f4b836` | fix(favorite)：「我的」单删收藏走幂等 `removeFavorite`，重复触发不再复活、不再误发云端 `added=true`（P2-c） |
| `5e7650b` | fix(detail,player)：详情 / 播放错误页按 `ContentFailure` 数据驱动重试与动作，全屏错误层 `ensureBack` 补返回，`LOGIN` 接通 B站扫码账号页（P1 收尾） |
| `2d92a22` | chore(release)：371 / 0.64.54 版本号、CHANGELOG 与验收 / 分页文档 |

功能范围与 370 一致：**未新增视频源、未做订阅多地址 / TVBox 专项（按用户要求延后，动前再确认）；A站搜索代码不动**（协议成功 `code=0` 但 0 条，A站无登录能力，缺对照证据不臆测）。

---

## 2. 真机验收记录（MI 8 SE，371 包 `74102563` 覆盖安装）

> 截图与 UI dump 目录：Windows 验收机 `C:\weft-test\shots371\`（二进制不入库，仅作留档；下列文件名可在该目录查看，同名 `.xml` 为 `uiautomator dump` 文本树）。
> 深链方式：`adb shell am start -n dev.waylon.weft.tv/.MainActivity --es dest "<home|search|mine|detail:<bvid>|play:<bvid>>"`；断网 `adb shell svc wifi disable`、恢复 `svc wifi enable`（adb over USB 不受影响）。

### 2.1 装机、版本与三端同步 🟢

- `adb install -r` Success；`dumpsys package` 确认 `versionCode=371 / versionName=0.64.54`，同签名覆盖、本地数据保留。
- 云主机 `origin/main=2d92a22`；Windows 本地经 371 增量 bundle（`git bundle verify` okay）`fetch + merge --ff-only` 快进到 `2d92a22`，工作区干净；三端一致。

### 2.2 播放焦点与「切换视频后快进 / 底部操作」P0 回归（用例⑥）🟢

真实视频 `play:BV1hC2vzXEWT`（《千万别报恩》7:01 / 422s，UP Flicker2045，720p）正常出画、弹幕、进度。

1. 控制条隐藏时按 `DPAD_RIGHT` 触发快进：黑色胶囊 HUD「**+10 秒** | 02:24 / 07:01」，约 1.4s 消失（`v371_06_ff_hud.png`；`v371_03~05` 为按下前后画面）。
2. `DPAD_CENTER` 呼出控制条并暂停，初始焦点在「播放」（青色填充 + 描边）；连按 RIGHT，焦点依次 **播放 → 下一个 → 清晰度（720p）→ 倍速（1x）**，3 次到倍速，描边清晰、不被吞、不越界（`v371_07_bar.png`、`v371_08_focus_right.png`）。
3. 聚焦「下一个」并确认，成功切换到连播队列新视频并自动播放（竖版视频居中黑边）；**切换后再按 RIGHT，HUD 在新视频上正常**：`+10 秒 | 00:23 / 00:47`，再按 `00:38 / 00:47`，连按增量正确，证明按键总线 / 进度回调未发给旧播放器（`v371_10_after_switch.png`、`v371_11_switch_ff.png`、`v371_12_switch_ff2.png`）。
4. 切换后控制条出现「上一个 / 下一个」，RIGHT×2 焦点落到「下一个」（`v371_13_switch_bar.png`、`v371_14_switch_bar_focus.png`）。期间短视频播完还观察到自动连播到队列第三个视频。

> 369 报告的「播放中切换视频后快进及底部操作失效」本轮**未复现**。
> 次要遗留：`PlayerController.kt` 快进 HUD 注释仍写「+15 秒」，真机实际为 **+10 秒**，属过时注释（行为以真机为准）；本轮未改代码、未扩大范围，建议下次顺手修正。

### 2.3 搜索空态与遥控器焦点 🟢

- `dest=search` 空态：搜索框聚焦；「最近搜索」（music / AI / 2027新年贺词 / 一个 BV 号，含清空 / 管理）与「大家都在搜」两列 10 条热搜在宽屏铺满（`v371_15_search_empty.png`），符合既定决策（空态只留最近搜索 + 热搜，删掉右栏热门海报）。
- `input text` 对 Compose 输入框未成功（中文 / 文本注入限制，中文拼音 IME 本就列为跳过项）；改用 `DPAD_DOWN` 一次焦点落到「最近搜索 · music」chip，`CENTER` 触发搜索成功，证明焦点链「输入框 ↓ 内容」正常（`v371_21_search_down.png`）。

### 2.4 断网错误态四类 + 重试闭环（用例②）🟢

`svc wifi disable` 后 `wifi_on=0`、`mNetworkInfo DISCONNECTED/available:false`（移动数据本就关闭）。

| 场景 | 真机表现 | 证据 |
| --- | --- | --- |
| 详情（无缓存真实 bvid `BV18umRzrEBX`） | 全屏「**网络连接异常**」+「重试」「返回」；`ensureBack` 生效，全屏错误层始终有返回出口 | `v371_17_offline_detail_nocache.png` |
| 播放（`BV1hC2vzXEWT`） | 播放错误页「网络连接异常」，「重试」初始聚焦（bounds `[886,663][1145,780]`）+「返回」 | `v371_18_offline_play.png` |
| 搜索（music） | 结果区内嵌错误：WifiOff 图标 +「**搜索失败**」+「网络连接失败，检查网络后重试。」+「重试」；顶部排序条（综合 / 最多播放 / 最新发布 / 最多弹幕）正常 | `v371_22_offline_search_err.png`（`v371_19/20`） |
| 首页分区（切到未缓存的「动画」） | 分区行保持选中，内容区 StateHost：WifiOff +「网络连接异常」+「重试」；内嵌区无「返回」（`ensureBack` 仅用于全屏 ErrorPane，属设计） | `v371_24_offline_region.png` |
| 有缓存详情 / 首页 | 断网仍用内存 / 磁盘缓存渲染完整详情（标题 / UP / 播放量 / 简介 / 继续播放 / 收藏 / 评论 / 缓存）与首页推荐流，属「有可渲染数据降级不卸墙」 | `v371_16_offline_detail.png`、`v371_23_offline_home.png` |

**重试闭环**：恢复 WiFi（1s 重连 CONNECTED）后，停在上述详情错误页点「重试」，**一次成功**加载《今天有神仙来视察》完整详情（UP Flicker2045、播放 364.6 万 / 弹幕 2190 / 点赞 25.5 万、简介、播放 / 收藏 / 点赞 / 评论 / 缓存、相关推荐 5 条），错误页消失（`v371_34_retry_err.png` → `v371_35_retry_ok.png`）。

### 2.5 收藏单删幂等（用例⑤）🟢 真机（纯本地源）／🟡 云端同步

为**不触碰 B站云端默认收藏夹既有 5 个真实收藏**，选用无 `AccountProvider`、收藏只写本地的 **A站** 完成端到端：

1. 首页左上品牌切换器切到 A站，频道流（热榜 / 娱乐 / 影视 / 游戏 / 动画 / 音乐 / 体育）正常加载（`v371_25_a_home.png`）。
2. 进入第一个视频《哇，真的很吸睛啊！欢乐八点档-1880》详情：操作区为 继续播放 / **收藏** / 缓存；A站无点赞写入按钮（只展示「359 赞」统计，符合「点赞仅 B站登录后源专属」）（`v371_26_a_detail.png`）。
3. 点收藏，按钮变「**已收藏**」（`v371_27_fav_on.png`）；「我的」页「收藏 · 1」出现该 A站卡片与云端边界文案（`v371_28_mine.png`）。
4. 点「管理」进入管理态：按钮变「✓ 完成」、提示「按确认键删除」、卡片左上红色「删除」角标（`v371_29_fav_manage.png`）。
5. 对同一卡片位置在设备本地**快速连发 3 次点击**（`input tap ...; input tap ...; input tap ...`）：收藏数 `1→0`、显示空态「还没有收藏」，**未复活**；「清空收藏」按钮在为空时消失，缓存区「缓存 · 2 / 242 MB」与「清空缓存 / 管理」原样保留，未误删（`v371_31_fav_deleted.png`）。
6. `am force-stop` 后冷启动深链 `dest=mine`：仍为「收藏 · 0 / 还没有收藏」，删除已落盘持久化（`v371_32_fav_persist.png`）。

- 🟡 **幂等逻辑本身**由 `WeftStoreTest` 锁定：连删两次不复活、删不存在 key 不影响其它收藏；`MineViewModel.removeFavorite` 仅在 `store.removeFavorite` 返回 `true`（确实删除）时才调 `FavoriteCloudSync.sync(...false)`，重复触发直接 `return`，不会重复取消云端。
- ⚪ **B站云端收藏双写 / 取消的真机端到端本轮未做**（保护既有 5 条云端收藏；本轮零 B站写调用，A站 `providerId` 不匹配，`FavoriteCloudSync` 直接跳过）。该云端计数闭环在 367 已做过（5→6→5），本轮仅把单删入口从 `toggleFavorite` 换成幂等 `removeFavorite`、云端同步条件改为「真删才发」，云端失败不回滚本地的策略未变。

### 2.6 源切换、首页与收尾 🟢

- 切到 A站后全局源与分区联动正确；验收末尾切回默认 **B站**，首页推荐流实时加载（日期至 2027-01-01，播放量 / UP / 时长 / 角标齐全，`v371_33_bili_back.png`），源选择持久化已恢复为用户默认。
- 设备 WiFi 已恢复开启（`wifi_on=1`、`CONNECTED`），当前停在 B站首页。

### 2.7 未能在真机复现的分支（用例①③④）🟡 单测 ／ ⚪ 真机

- **① 带旧 meta / 分 P 缓存的失效 bvid 仍报「已下架」且无重试**、**③ 下架态只有「返回」无「重试」**：真机用伪造 bvid（`BV1111111111`、`BV1aaaaaaaaaa`）无法构造，原因见 §5（当前上游对无效 id 统一回 `-400` 而非 `-404/-2`）。🟡 由 `BiliCatalogTest` 覆盖：`-404/-2`→`NotFound`、陈旧 meta / 分 P 缓存下确定性下架优先、`code=0,data=null` 兜底；🟡 由 `StateHostErrorTest` 覆盖 NotFound 标题且无重试、有返回，以及全屏 `ensureBack` 补返回且不重复。⚪ 真机待拿到真实「曾存在但被删 / 下架且 bvid 有效」的稿件后补验。
- **④ B站登录态触发 `AuthRequired` 时「去登录」跳扫码账号页、返回后可重试**：当前设备 B站已登录（「干饭人王老五」），无法在不登出（影响用户登录态）的情况下构造 `-101` / 地区 / 未登录场景。🟡 `BiliCatalogTest` 覆盖 `-101→AuthRequired`、`-403→RegionBlocked`、`-412→RateLimited`；`StateHostErrorTest` 覆盖 `LOGIN` 动作路由到 `Routes.account`（复用既有扫码页，无新建 UI、无死按钮），编译与导航由 app 278 例回归。⚪ 真机待未登录 / 地区受限环境补验。

> **对 369 历史证据的重新定性**：369 报告曾用同一类伪造 bvid 在真机看到「内容已下架或不存在」。结合本轮 curl 对照（真实热门 bvid `BV1hC2vzXEWT` 的 `view` 返回 `code=0`；随机不存在但格式合法的 `BV1aaaaaaaaaa` 与全 1 的 `BV1111111111`，`view` 与 `pagelist` 均回 `{"code":-400,"message":"请求错误"}`），当时的下架页**很可能是旧代码把 `-400` 吞成空、`detail` 兜底误报 `NotFound`**——正是本轮 P2-a/b 修复的缺陷。371 对该 id 诚实显示「内容源接口有变化」+ 重试 / 返回（`v371_01_detail_gone.png`），方向正确；因此**不把 369 的伪造 id 下架截图当作「真实下架态」证据**，下架态以单测 + 未来真实下架稿件为准。

---

## 3. 测试与构建

- 全量 `./gradlew test`（JDK 21 / Gradle 9.9.4）：92 个测试套件 / **640 tests，0 failures / 0 errors / 0 skipped**，16 个有测试模块（较 370 净增 4：bilibili +3、store +1）；日志 `/home/user/weft-dist/test-all-371.log`。
- Robolectric 渲染测试 `StateHostErrorTest` 5 例默认随截图测试排除，以 `WEFT_SCREENSHOT=1` 显式运行通过。
- `:app:android-tv:assembleRelease`：BUILD SUCCESSFUL in 5m5s，`lintVitalRelease` 通过；日志 `/home/user/weft-dist/build-371.log`。R8 包 3,103,555 B，SHA-256 `74102563…be0268`，已复制 `/home/user/weft-dist/weft-0.64.54-371-release.apk` 并上传 CDN。
- 覆盖安装：`adb install -r` Success，`dumpsys package` 确认 `versionCode=371 / versionName=0.64.54`，签名与历史版本一致，本地收藏 / 缓存 / 历史 / 登录态 / 订阅均保留。

---

## 4. 未验项与边界

- 本版真机为手机横屏（MI 8 SE）。**电视端**大屏密度 / 物理遥控器 / overscan / 85 寸 / 低端盒仍是发布前最高优先级缺口，手机 adb 不能替代。
- 各「清空」类操作的二次确认后真删除（保护用户数据，未点第二次）；中文拼音 IME（用户要求跳过，`input text` 注入 Compose 框未成功与此一致）。
- 既有未验源 / 能力：PeerTube 滚动、A站频道深翻（本轮仅验证首屏频道流与详情）、Internet Archive 在线、TVBox 搜索精确计数与订阅多地址 / 子站提升（专项延后，动前再确认）、聚合来源角标、本地行为数据 SAF 导出。
- 本轮新增 ⚪：真实 `-404/-2` 下架稿件的「仅返回」态、未登录 / 地区受限下的「去登录」跳转真机、B站云端收藏双写 / 取消的真机端到端（见 §2.5、§2.7）。
- 播放页 / 详情页 B站「点赞」写操作本轮未做真机写入（沿用「以接口成功 + 状态回读为准」，且避免不必要的云端写）；点赞按钮在 B站登录态详情正常渲染（`v371_35`）。

---

## 5. 待用户拍板 / 次要遗留（本轮未擅自改）

1. **B站 `-400` 语义混合，是否细分可重试性 / 文案**：当前匿名（或当前机房风控）下，`view` / `pagelist` 对「不存在 / 无效 bvid」统一回 `-400 请求错误`；`BiliApi.codeError` 仅对 `-412/-101/-403` 特化，其余（含 `-400`）归 `UpstreamChanged`，`BiliProvider.detail` 在无任何可渲染数据时抛出，故真机显示「内容源接口有变化」+「重试 / 返回」。对「无效 id」而言重试无意义，但 `-400` 也可能由跨站校验 / 风控触发（`BiliApi.kt` 注释明确记录缺 Origin 等校验也回 `-400`，像参数问题实则校验 / 风控）。**在无登录态对照或真实下架样本前，不把 `-400` 直接映射为下架 / 不可重试**，避免再次臆测。可选方向（需用户确认后再做，并补对应单测）：仅对 `view` 端点「HTTP 成功但 `code=-400` 且无 `data`」的无效 id 场景，文案 / 可重试性与真正的接口结构异常区分；或维持现状（诚实归为可重试异常）。
2. **过时注释**：`PlayerController.kt` 快进 HUD 注释写「+15 秒」，真机与实际 seek 步长为 `+10 秒`；下次改动顺手修正，不单独为此发版。

---

## 6. 截图索引（`C:\weft-test\shots371\`，二进制不入库）

| 文件 | 内容 |
| --- | --- |
| `v371_00_home_source.png` | 首页 B站源实时推荐流、左上品牌切换器与分区 chip |
| `v371_01_detail_gone.png` | 伪造 bvid：上游 `-400` 被诚实归为「内容源接口有变化」+ 重试 / 返回（非下架） |
| `v371_02_play_real.png` | 真实视频出画、弹幕、右侧竖排工具条 |
| `v371_06_ff_hud.png` | 快进 HUD「+10 秒 \| 02:24 / 07:01」 |
| `v371_07_bar.png` / `v371_08_focus_right.png` | 控制条与焦点链（播放→下一个→清晰度→倍速） |
| `v371_09_focus_next.png` | 焦点在「下一个」 |
| `v371_10_after_switch.png` | 切换到连播队列新视频并自动播放 |
| `v371_11_switch_ff.png` / `v371_12_switch_ff2.png` | 切换后新播放器快进 HUD 累积 `00:23→00:38` |
| `v371_13_switch_bar.png` / `v371_14_switch_bar_focus.png` | 切换后控制条含上一个 / 下一个，焦点正常 |
| `v371_15_search_empty.png` | 搜索空态：最近搜索 + 大家都在搜两列 |
| `v371_16_offline_detail.png` | 断网有缓存详情降级渲染 |
| `v371_17_offline_detail_nocache.png` | 断网无缓存详情：网络连接异常 + 重试 / 返回 |
| `v371_18_offline_play.png` | 断网播放错误页（重试聚焦 + 返回） |
| `v371_22_offline_search_err.png` | 断网搜索：WifiOff + 搜索失败 + 重试，排序条正常 |
| `v371_23_offline_home.png` | 断网首页推荐缓存流 |
| `v371_24_offline_region.png` | 断网首页「动画」分区 StateHost 错误 + 重试 |
| `v371_25_a_home.png` / `v371_26_a_detail.png` | A站频道流与详情（无点赞写入按钮） |
| `v371_27_fav_on.png` | A站收藏后按钮变「已收藏」 |
| `v371_28_mine.png` | 我的页「收藏 · 1」与云端边界文案 |
| `v371_29_fav_manage.png` | 收藏管理态：完成 / 按确认键删除 / 红色删除角标 |
| `v371_31_fav_deleted.png` | 三连点删除后「收藏 · 0 / 还没有收藏」，缓存未受影响 |
| `v371_32_fav_persist.png` | force-stop 冷启动后仍为空（持久化） |
| `v371_33_bili_back.png` | 切回 B站，首页实时推荐正常 |
| `v371_34_retry_err.png` / `v371_35_retry_ok.png` | 恢复网络点重试：错误页 → 完整详情加载成功 |
