# Weft 扩展架构评审与阶段验收（2027-01-01）

- 评审基线：`main` `1f49bc8`，叠加本地 5 个提交（`35cd376`、`0d310d2`、`f261504`、`1747060`、`b2fe34e`），**尚未 push**。
- 评审方式：只读核对 `core/provider-api`、`core/model`、`core/store`、`provider/*`、`app/android-tv`、`ui/*` 源码与测试；未做真机 / TV 验收。
- 配套文档：接入步骤与契约见 [`provider-contract.md`](./provider-contract.md)；分页事实见 `pagination-matrix.md`；真机验收证据见 `regression-matrix.md`。

## 1. 一句话结论

扩展主干已经是"**声明式为主、代码型源仅少量装配胶水、公共流程无源分支**"的形状，
**不需要为"未来加源"做大规模重构**。剩余是一处能力模型双轨的一致性债（建议发版后走 ADR）、
两个测试基建缺口，以及若干必须真机复验的体验项。

## 2. 扩展能力评分（按"新增一个源要改多少"）

| 路径 | 要做的事 | 评价 |
|---|---|---|
| 标准 CMS v10 / TVBox·LibreTV JSON / M3U 播单 | 用户在"我的→源/订阅/播单"粘贴地址，**零 Kotlin** | 成熟；诚实跳过 JS/Python 爬虫与 XML，分类统计跳过原因 |
| 代码型源（如 B站/A站） | ① `settings.gradle.kts` include；② `AppModule` 一个 `single` + 加入 `ProviderHub`；③ 要默认开则加 `Entities.DEFAULT_ENABLED_PROVIDERS` | 3 处"新增一行"，无 `if/when` 源分支 |
| 源开关 / 源管理 | 由 `hub.descriptors()` 自动驱动 | 零改 UI |
| 首页 / 分区 / 搜索 / 详情 / 播放 / 我的（收藏·历史·下载·登录态） | 全部走通用内核 + 能力接口 + 带 `providerId` 的本地统一层 | 新源自动生效，零改公共流程 |
| 品牌外观 | `SourceBrand` 集中映射；未知源哈希取色 + 首字兜底 | 可选，不强制改 |
| 架构守护 | `ArchitectureBoundaryTest`（import 方向）+ 新增 `ProviderBranchGuardTest`（禁裸源 id 分支） | 依赖方向与"禁源分支"均已可执行 |

播放只认 `PlaybackSpec`（`PlaybackPlanner` + Media3 按 PROGRESSIVE/HLS/DASH 降级）；
离线仅支持 PROGRESSIVE 多段，HLS/DASH 在线播放、运行时按容器提示不支持缓存，不使用静态下载能力位。

## 3. 能力模型现状（双轨，已知债）

- `Capability` 8 值：`FEED/SEARCH/LIVE/SUBTITLE/DANMAKU/COMMENT/PGC/DOWNLOAD`。
  - 行为门控实际只读 `SEARCH`（搜索源过滤）与 `COMMENT`（详情评论入口）；
  - 其余主要用于源管理页能力标签（`Capability.label` 穷尽 `when` 中文映射，`FlowRow` 全量换行；2027-01-02 / 365 已移除旧字符串 Map 与 `take(5)` 截断，`COMMENT→评论` 不再缺失）。
- 真实增强功能走 10 个可选接口：`Account / CloudFavorite / WatchReporter / Reaction /
  Danmaku / Subtitle / Related / Library / SearchDiscovery / FilterableSearch`。
  不实现即不出现入口，无假按钮。
- 已核实的一致性：
  - B站：6 个枚举 + 10 个接口，最全；AcFun：`DANMAKU` ↔ `DanmakuProvider` 一致。
  - **已修**：Demo 声明 `SUBTITLE` 但无字幕轨（`MediaDetail.subtitles=emptyList()`）也未实现
    `SubtitleProvider`，属"假标签"，`b2fe34e` 移除该声明。
  - 遗留（非假能力，是标签覆盖不全）：PeerTube 实现了 `RelatedProvider/FilterableSearch`，
    但枚举没有对应值，源管理页不显示这两项；`take(5)` 会把 B站第 6 个能力 `COMMENT`
    截掉。统一解决依赖下面的 P2。

## 4. 本轮已落地（本地提交，单测通过）

1. `35cd376` **fix(comments)**：续页失败保留已加载评论与游标，列表底部显示"重试"
   （新增 `appendError` 状态与 `AppendRetryRow`）；失败时关闭自动续页，避免错误行高度变化
   触发"失败→自动重试"循环；补 ViewModel 单测。
2. `0d310d2` **refactor**：删除无生产调用的 `SearchFacets`（跨源搜索分面，搜索已定单源）、
   `ProviderHub.hotKeywords` 跨源聚合版（单源 `SearchDiscovery.hotKeywords` 保留）、
   无调用的 `SkeletonRow`。
3. `f261504` **test(arch)**：新增 `ProviderBranchGuardTest`，扫描 `ui/core/app` 主代码，
   禁止裸源 id 的 `==/!=` 与 `when "id" ->` 分支；白名单仅 `di/AppModule.kt`、
   `ui/SourceBrand.kt`，含检测器自检（合法变量比较 / 集合 / map / 构造 / 函数参数不误报）。
4. `1747060` **docs(provider)**：`provider-contract.md` 按当前代码补齐
   （全方法、可选接口、分页游标红线、超时、CMS/TVBox/M3U 零代码接入、装配步骤、本地统一层边界）。
5. `b2fe34e` **fix(demo)**：移除未实现的 `SUBTITLE` 能力声明。

验证（JDK 21 `/home/user/toolchain/jdk21`，Gradle 9.9.4）：

- `:core:provider-api:jvmTest` ✅
- `:app:android-tv:testDebugUnitTest` ✅（含新增评论重试、架构门禁；主代码 `compileDebugKotlin` 通过）
- `:provider:demo:jvmTest` ✅
- 仅有既有的 Compose deprecation 警告（`BasicTextField`、`createComposeRule`），与本次无关。
- **未执行**：`lintDebug`、完整 R8 `assembleRelease`、真机 / TV 验收。

## 5. 缺口与路线（按优先级）

### P0 发版前（建议随 0.64.44 / 361 完成）

- 评论"只有三条"的体感优化（**UI 改动，待确认**）：主因是卡片过高、横屏一屏仅约 2.5–3 条，
  非接口截断（请求 `ps=20`、解析全量、`LazyColumn` 全量；同机高评论视频正常）。
  建议正文默认行数 / 间距紧凑化，并在"热门精选且总数远大于已加载"时把"切到最新"做成
  列表内显眼引导（当前仅滚到底的小字）。特定歌单视频是否被 UP 开精选降级需真机滚动取证。
- 搜索管理态首词 `UP` 焦点与收藏 / 缓存 / 历史管理态统一（非管理态"首词 UP 回搜索框"不变）。
- 真机复验：缓存"打开即播不重新加载 + 进度"（离线 `file://` 优先已在 `PlayerViewModel`）、
  首页二次返回退出浮层、相关推荐 `LoadingPane` 统一表现、评论续页重试。
- `provider-contract.md` 已更新；`regression-matrix.md` 待 361 真机结果追加（证据分级，
  不得把单测写成真机通过）。

### P1 发版前最好有（低成本高守护）

- 能力声明 ↔ 可选接口一致性测试：先机械校验 `DANMAKU↔DanmakuProvider`、
  `SUBTITLE↔SubtitleProvider`；`SEARCH/COMMENT` 因主接口抽象 / 默认空实现需另设计判定。
- 新源契约测试公共套件（KMP `commonTest` 抽象基类 + 固定样例夹具）：id / 显示名、
  能力与接口一致、`home/catalog/section` 不抛或抛 `ProviderError`、空搜索、
  分页游标不透明且不重复拼接、`MediaId` 往返、错误类型。

### P2 发版后走 ADR（勿临发版改公共契约）

- 能力模型单一事实源：推荐"能力 = 可选接口"，枚举仅保留纯 UI 门控并由接口推导，
  或保留枚举但加一致性测试。
  - 【2027-01-02 更新】标签展示问题已先行关闭：旧 `SourcesScreen.CAPABILITY_LABEL` 字符串 Map 与 `take(5)` 截断已删除，改为 `Capability.label` 编译期穷尽 `when`（新增枚举漏配中文会编译失败）+ `FlowRow` 全量换行；B站 `COMMENT` 标签缺失、标签被截断的问题不再存在。**枚举与 10 个可选接口的双轨模型本身仍按本 P2 待发版后走 ADR 收敛，临发版不动公共契约。**
- 出厂元数据自描述：把"默认启用 / 需自备地址 / 图标 key / 一句话定位"从
  `Entities.DEFAULT_ENABLED_PROVIDERS`、`SourceBrand`、`SourcesScreen.PROVIDER_BLURB`
  收敛到 `ProviderDescriptor`，DI 装配时汇总；涉及持久化默认值迁移，需幂等。

### 已被用户降级 / 暂缓

- 直播"下一个频道切换了但视频源没切换"、频道实时画面卡片：用户明确"不是重点，先这样"。
- 失效频道自动探测剔除：内置仅一个公开 iptv-org M3U 地址，频道运行时拉取、上游失效无法静态删；
  播放探测成本高且易误判，建议暂缓。TVBox / JS 爬虫源按既定口径置最后，且不阻塞本次
  （标准 CMS/JSON/M3U 已可用，JS/Python 爬虫刻意不执行）。

## 6. 能否发 Release

**不建议现在直接打正式 GitHub Release。** 建议先出 `361 / 0.64.44` 测试包：

1. 落地 P0 体验项并跑 `allTests` + `lintDebug` + 完整 R8 `assembleRelease`（正式签名 / 对齐）；
2. 手机全功能回归（MI 8 SE 等）+ **TV 专项**（85 寸 / 真实遥控器焦点与手感 / 低端盒子 / overscan），
   手机结果不能替代 TV 验收（`AGENTS.md §3.2`）；
3. 理清版本线：远端最新 Release 为 `v0.64.0`，而 `versionName` 已到 `0.64.43`，
   中间迭代只发了 APK、未发 Release；正式版号与 CHANGELOG 需对齐。

远端现有 **21 个正式 Release**（`v0.63.11`～`v0.64.0`，均挂 APK），删除不可逆；
是否删除、是否同时删除对应 git tag 待用户确认（删 Release 不影响 main 与 tag）。

## 7. 安全备注

`git remote -v` 的 URL 内嵌明文 GitHub token；建议改用 credential helper / SSH，
并在确认后轮换该 token。本文档与提交记录中不记录该凭据。
