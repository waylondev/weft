# Provider 契约

一个视频源 = 一个 `VideoProvider` 实现（或一条用户自填的声明式配置）。播放链路只认
`PlaybackSpec`，收藏 / 历史 / 下载 / 登录态等本地能力按 `providerId` 统一存储，
所以**新增一个源不需要改动播放器、"我的"页或公共浏览流程**。

> 本文档与 `main` 代码核对时间：2027-01-01（HEAD `1f49bc8` 之后的工作区改动）。
> 契约发生变化时必须同步更新本文档（`AGENTS.md §7`）。

---

## 1. 分层与依赖方向

- `provider/<name>` 只允许依赖 `core:model`、`core:provider-api`、`core:network`
  （以及 KMP 标准库 / 序列化 / 协程），**不得依赖 `ui`、`app`、`ai` 或 Android 框架**。
- `core` 不依赖任何 `provider` / `ui` / `app`；`ui` 不依赖 `provider` / `app` / `ai`。
- 依赖方向由 `app/android-tv/src/test/.../ArchitectureBoundaryTest.kt` 强制执行。
- 公共流程（`ui`、`core`、`app` 的 ViewModel / 浏览页）**禁止按具体源 id 写
  `if / when` 分支**；源差异只能走「能力声明 + 可选 Provider 接口 + 标准分页游标」。
  该约束由同目录 `ProviderBranchGuardTest.kt` 守门，白名单仅装配（`di/AppModule.kt`）
  与品牌外观（`ui/SourceBrand.kt`）等"按源配置"的集中落点。

---

## 2. 主接口 `VideoProvider`

`catalog / section / sectionPage / comments / auth` 都有默认实现，简单源只需实现
`id / displayName / capabilities / home / search / detail / resolve`。

```kotlin
interface VideoProvider {
    val id: String                  // 稳定标识，参与 MediaId，发布后不可改；小写字母/数字/连字符
    val displayName: String         // 源管理页与顶栏展示名
    val capabilities: Set<Capability>

    suspend fun home(): List<FeedSection>

    // 分类目录：只给"有哪些类别"，必须同步、不发网络；默认空 = 不支持分类浏览。
    fun catalog(): List<FeedSectionRef> = emptyList()

    // 现取某个分区的一页（page 从 1 开始）；null = 不认识这个 key。
    suspend fun section(key: String, page: Int): FeedPage? = null

    // 首页某分区的续页：page 从 2 开始（第 1 页已由 home 给出）。
    // 默认空页：没有分页能力的源滑到底自然停住，不必每个源都写。
    suspend fun sectionPage(sectionKey: String, page: Int): FeedPage = FeedPage(emptyList())

    suspend fun search(query: String, page: Int): FeedPage
    suspend fun detail(id: MediaId): MediaDetail
    suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec
    suspend fun auth(): AuthFlow = AuthFlow.None

    // 评论：默认空实现；没有评论区的源不实现，详情页自然不出现入口。
    // cursor 是上一页 CommentPage.nextCursor 原样回传的不透明令牌，首页传 null。
    suspend fun comments(
        id: MediaId,
        cursor: String? = null,
        sort: CommentSort = CommentSort.Hot,
    ): CommentPage = CommentPage()
}
```

`CommentSort` 只有 `Hot` / `Newest` 两档；不支持排序的源忽略该参数，UI 只在
`Capability.COMMENT` 且源确实给得出两档时展示切换。

### 2.1 能力模型：枚举 + 可选接口（现状）

能力目前是**双轨**的，接入时两者都要看：

1. **`Capability` 枚举**（`core/model`）：`FEED / SEARCH / LIVE / SUBTITLE /
   DANMAKU / COMMENT / PGC / DOWNLOAD`。
   - 行为门控目前只读取 `SEARCH`（搜索源过滤）与 `COMMENT`（详情页评论入口）；
   - 其余枚举主要用于「我的 → 源管理」的能力标签（`Capability.label` 为编译期穷尽 `when`
     中文映射，`SourcesScreen` 用 `FlowRow` 全量换行展示、不截断），不直接驱动功能。
     `PGC / DOWNLOAD` 暂没有任何源声明。
2. **可选 Provider 接口**（`core/provider-api`）：真正的增强功能门控走 `provider is XxxProvider`，
   不实现就不出现入口，**不得放假按钮 / 假数据**：

| 接口 | 能力 | 约定要点 |
|---|---|---|
| `AccountProvider` | 登录 / 扫码 / 凭证恢复 / 当前用户 | 凭证由宿主 `WeftStore` 保管，源不自己落盘；`onSessionRefreshed` 回写新凭证 |
| `CloudFavoriteProvider` | 云端收藏写入 | 本地收藏是唯一事实源；实现**永不抛异常**，失败仅弱提示、不回滚本地 |
| `WatchReporter` | 观看进度回写云端历史 | 只做可选同步；本地进度始终存在；**永不抛异常**，失败不打断播放 |
| `ReactionProvider` | 点赞 / 取消点赞 | 未登录 / 失败返回 `null`，界面保持原状，不弹错误页 |
| `DanmakuProvider` | 弹幕 | `supports(id)` 做内容级门控（如直播不支持）；失败返回空列表，不拖垮播放 |
| `SubtitleProvider` | 已解析字幕 cue | 用于播放器解不了的字幕（如 B 站 AI 字幕 JSON） |
| `RelatedProvider` | 相关推荐 | 详情页"相关推荐"区 |
| `LibraryProvider` | 源自己的片库 / 收藏夹列表 | 与本地收藏区分：这是源云端库的只读浏览 |
| `SearchDiscovery` | 热搜词 | 单源热搜；搜索页按当前源 `as? SearchDiscovery` 取用 |
| `FilterableSearch` | 服务端排序 / 分类筛选 | `supportedSorts` 只声明**实测支持**的维度；不支持的排序不得露出，禁止静默降级冒充 |

> 已知技术债（收敛需走 ADR，勿在业务代码里继续扩散）：枚举声明与可选接口实现之间
> 没有一致性测试，可能出现"标签显示弹幕但未实现 `DanmakuProvider`"之类的漂移；
> 源管理页能力标签当前 `take(5)` 会截断超过 5 项的声明。统一方向是"能力 = 可选接口"，
> 枚举仅保留纯 UI 门控并由接口推导，或补一致性测试强制声明 ↔ 实现对齐。

---

## 3. 分页与游标（红线）

- 游标 `nextCursor` 是**不透明字符串**：可能是页码、递减大整数或复合 key，
  接口层与 UI 都不得解析它，只原样回传。
- `section()` 的 `page` 从 1 开始（第 1 页也现取）；`sectionPage()` 从 2 开始，
  第 1 页由 `home()` 给出。
- **只有上游给了真实下一页（有效游标 / `hasMore`）才继续**；无数据、重复页、
  假游标都必须收口，不能把同一批内容反复拼接，也不能把"重复加载"当分页。
- 整页零新增（`stalePage`）时丢弃游标并停止自动续页，避免拿着同一游标无限请求。
- 续页失败**保留已加载内容与游标**，在列表底部提供可重试入口；不得静默吞掉，
  也不得用整页错误覆盖已有列表（见 `CommentsViewModel.appendError` 范式）。
- 标准 CMS 的页码 / 总页数判定复用 `provider/subscription` 的 `cmsNextPage(...)`，
  不要每个源各写一套"是否还有下一页"。

---

## 4. 数据模型与播放

```kotlin
data class PlaybackCandidate(
    val url: String,
    val container: Container,       // PROGRESSIVE / HLS / DASH
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val height: Int? = null,        // 用于降级排序，能填就填
    val bandwidth: Int? = null,
    val headers: Map<String, String> = emptyMap(), // 与 url 成对（Referer/UA 防盗链）
)
```

- `resolve` 至少给 1 条候选；画质降级由 `PlaybackPlanner` / 播放器做，provider 不做 UI 决策。
- 播放链路：`ProviderHub.resolve()` → `PlaybackPlanner.plan()` → `PlayerEngine`（Media3）
  按容器与候选顺序尝试；解码 / 容器不支持换候选，网络错误同条重试一次再换，DRM 明确提示。
- **离线缓存只支持 `PROGRESSIVE` 多段直链**：HLS / DASH 可在线播放，但不做完整离线下载；
  下载能力由播放候选的容器 / 分段在运行时判定，不使用静态 `Capability.DOWNLOAD` 门控，
  不支持时在缓存卡片给出"分片流暂不支持离线"的明确提示。
- 有本地缓存时播放器优先读 `file://` 分段（`PlayerViewModel`），断网 / 直链过期也能看。

---

## 5. 错误与超时

- 只允许抛 `ProviderError` 子类型：`AuthRequired / RegionBlocked / RateLimited /
  NotFound / UpstreamChanged / Network / Timeout / Unsupported`（以 `core/provider-api`
  源码为准）。UI 按类型给中文文案，**不解析 `message`**，message 只进日志。
- 超时由 `ProviderHub` 统一兜底（当前默认值，以源码常量为准）：
  `home` 12s、`search` 20s、`resolve` 8s、`danmaku` 8s、`subtitle` 10s、
  `related` 10s；聚合类调用单源失败只让该源缺席，不拖垮整页。
- 日志不得打印 token、cookie、完整带签名直链。

---

## 6. 零代码接入：用户自填的声明式源

不是每个源都要写 Kotlin。下列形态由现有容器源承载，用户在「我的 → 源 / 订阅 / 播单」
粘贴地址即可，**不内置具体站点、不下载执行 Jar/JS 爬虫**：

| 形态 | 承载模块 | 说明 |
|---|---|---|
| 苹果 CMS v10 采集接口（`ac=videolist` / `ac=detail`、搜索 `wd`、分页 `pg`） | `provider/subscription` + `CmsApi` | 支持列表 / 分类 / 搜索 / 详情 / 播放地址，含部分站点加密地址处理与真实分页 |
| TVBox / LibreTV JSON 订阅（内联 `sites[]`、顶层 `urls[]` 子仓） | `provider/subscription` + `SubscriptionParse` | 仅展开一层、多站并发、单站失败不影响其它、缓存 30 分钟；诚实跳过 JS/Python 爬虫、XML 站点与 disabled/invalid 项并分类统计原因 |
| M3U / IPTV 播单（含公开频道表） | `provider/playlist` | 频道表 / 直播 / 直接播放；频道可用性受上游影响，不保证全部可播 |

判定规则：订阅地址以 `.json` 结尾按 TVBox/LibreTV 配置解析，其余按 CMS 采集接口处理
（不做"探测一下再决定"，避免连不上时长时间等待）。添加成功后自动启用对应的容器源
（`playlist` / `subscription`）；用户也可在源管理里关闭。

---

## 7. 代码型新源：装配步骤

1. **建模块**：`settings.gradle.kts` 增加 `include(":provider:<name>")`，模块依赖
   `core:model`、`core:provider-api`、`core:network`。
2. **实现 `VideoProvider`**：`id` 用小写字母 / 数字 / 连字符且发布后不可变；
   按需实现第 2.1 节的可选接口（不实现就不出现对应功能）。
3. **装配**：`app/android-tv/di/AppModule.kt` 增加
   `single { XxxProvider(http = get()) }`，并把它加入 `ProviderHub(listOf(...))`。
4. **出厂默认开关**（仅当希望默认开启）：把 `id` 加入
   `core/store` 的 `Entities.DEFAULT_ENABLED_PROVIDERS`。用户显式设置优先于默认值；
   需要用户自备地址 / 凭据的源默认关闭，添加配置成功后再由 UI 打开。
5. **外观与文案（可选）**：在 `app/.../ui/SourceBrand.kt` 加品牌色 / 图标，
   缺省时用哈希取色 + 首字兜底；在 `SourcesScreen.PROVIDER_BLURB` 补一句用户可见定位。
6. **测试**：在 `src/commonTest` 用固定样例离线测试解析、分页游标、去重 / 收口、
   错误类型与 `MediaId` 稳定性，不依赖外网；`ArchitectureBoundaryTest` 与
   `ProviderBranchGuardTest` 必须通过。

新增源后，源开关、首页 / 分区、搜索、详情、播放、本地收藏 / 历史 / 下载、"我的"页
均自动生效，不需要改这些公共流程。

---

## 8. 本地统一层与云端能力的边界

- 收藏（`FavoriteEntry`）、观看历史（`HistoryEntry`，300 条硬上限自动裁剪）、
  下载条目、第三方登录态都带 `providerId`，本地是**全源唯一事实源**，离线可用。
- 云端能力（B 站云端收藏夹、云端历史、点赞等）只是按能力声明出现的**可选适配器**：
  不做双向同步、不覆盖本地；云端写失败不回滚本地，仅给弱提示。
- 不做跨源融合搜索：搜索页只读当前选中源（`ProviderHub.searchIn`）；跨源 `searchPaged`
  仅用于 AI 策展等内部检索，不构成搜索页融合。
- 不做跨源自动换源；需要换源时由用户手动"在其他源搜索"。

---

## 9. 播放侧如何消费

`ProviderHub.resolve()` → `PlaybackPlanner.plan()` → 播放器按候选顺序尝试：

- 解码失败 / 编码不支持 / 容器不支持 → 换下一条候选；
- 网络错误 → 同一条重试一次，再换候选；
- DRM → 直接给用户明确提示，不做无效降级。
