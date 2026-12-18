# Changelog

## 0.18.0 — AI 做入口，不做聊天框

电视端没有键盘、用户在三米外看屏、遥控器输入一次要按十几下方向键。这三件事决定了
"聊天框"在电视上是反的。所以这一版加的不是助手，是**入口层的翻译**：一句话 → 检索条件。

### 三类翻译，先落地第一类
- `IntentParser`：一句话 → 检索词 + 时长/分区约束（本版已实现并接进搜索页）；
- `ContentQa`（播放中问答）、`Curator`（片单）：只立契约、不实现，避免以后改 UI 层接口。
- 契约放 `core:ai-api`，实现放 `ai:openai`——换任何一家模型都不用动界面。

### 三条硬约束（写在设计里，也写在测试里）
1. **失败必须无损**：解析失败 / 超时 / 密钥错，一律退回按原话检索，用户不会白按一次；
2. **1.5 秒上限**：超时立刻降级——AI 入口不能有"转圈等着"的观感，那是聊天框才有的奢侈；
3. **不配就是没有**：默认关闭、不内置任何地址与密钥，未配置时入口不出现，而不是"点了才报错"。

### 提示词与解析：能离线测的部分全部离线测
- 模型不会乖乖只输出 JSON：围栏、前言、字段给字符串、时长带"分钟"单位，每种都进测试；
- 不采信可疑值（超过一天的时长视为胡写，直接当 null），不做正则魔法——猜错了比降级更糟；
- 本地过滤只做时长这一条，且**时长未知的条目保留、过滤后为空退回全集**：
  AI 判断错一次不该让用户看到"没有结果"。

### 设置页与隐私
- 设置 → AI 助手：地址（填到 `/v1` 即可，也接受带 `/chat/completions`）、模型名、密钥、开关；
- 「测试一次」真发一次请求并把理解结果原样显示——搜索页会静默降级，没有这一步用户配错了也无从知晓；
- 只发送当次输入（截断 200 字）；观看历史、收藏、登录态都不外发。

## 0.18.0 同时包含：相关推荐与高能时刻

这两件不属于 AI，但都是"电视端一直看下去"的关键，随这一版一起发。

### 相关推荐（`archive/related`，免登录）
- 详情页底部一行「接着看」，点击直接替换为那条内容的详情页——返回键仍回到来源，不会越点越深；
- 响应是**数组**不是 `data.list`，单独解析；结果里会推当前视频自己（B 站确实这么干），已剔除；
- 失败一律返回空：相关推荐不能影响详情页主体。新增 `RelatedProvider` 独立接口，
  不塞进 `VideoProvider`——否则每个源都被迫实现一个空方法，入口有没有数据变得不可知。

### 高能时刻（端侧，纯本地）
- 按 30 秒窗口统计弹幕密度，取最密的三处，控制条上方一行可一键跳过去；
- 开场 60 秒内不算（用户本来就从开头看）；峰值之间至少隔一个窗口，避免三个点挤在同一分钟；
- 阈值取**中位数 ×2** 而不是均值：弹幕分布长尾，一个爆点会把均值拉高，第二个爆点反而被漏掉；
- 不发任何请求、不依赖 AI 配置，因此永远可用。

### 测试
- `IntentPromptTest`（6）、`IntentFilterTest`（5）、`OpenAiIntentParserTest`（5）、`DanmakuHeatTest`（4）、`BiliRelatedTest`（4）
- 总数 146 → 170。

## 0.17.0 — 直播：从"能点开"到"知道为什么点不开"

云视听最难受的地方之一，是它把直播当成首页角落里的一个入口；而直播恰恰是电视最常开着的形态。
这一版接的是 B 站直播，重点不在"接上"，而在于把三类失败拆清楚。

### 接口选择：只用两个对家用 IP 友好的端点
- 首页分区：`xlive/web-interface/v1/index/getList`（免 cookie）。
- 取流：`xlive/web-room/v2/index/getRoomPlayInfo`（免 cookie）。
- **明确不用** `second/getList` 与 `getInfoByRoom`：实测对家用 IP 极敏感，-352 是常态。
  代价是详情页拿不到"更详细"的房间信息，但列表已经给了标题/主播/封面/在线数，
  按 roomId 缓存后进详情页不再发请求——少一个必失败的请求，比多一个字段划算。

### 选流：fmp4 > ts > flv
- 上游一次给六套（flv / ts / fmp4 × avc / hevc）。优先 HLS+fmp4：起播快、抗抖动，
  且 fmp4 比 ts 少一层封装；只在 HLS 全不可用时才退 flv。
- 只取 `codec_name == "avc"`：电视盒子对 hevc 硬解支持参差不齐，选了 hevc 在部分盒子上是黑屏。
- 实测样本里 6 套流的 `current_qn` 都是 250，所以排序实际由容器类型决定；同档再按 qn 降序。

### 三类失败必须分开
- **没开播**（`live_status != 1`）：`ProviderError.NotFound("主播当前未开播")`，是可读的人话。
- **取不到码流**（stream 数组为空）：同样按未开播处理，不给用户一个永远不会通的地址去重试。
- **网络/接口错误**：照常抛可重试错误。

### 播放器侧
- 直播强制从当前位置 0 起播：任何残留进度都没有意义（`PlayerEngine` 新增 `isLive` 参数）。
- 容器类型显式声明（`MimeTypes.APPLICATION_M3U8` / `APPLICATION_MPD`）：直播地址带一堆 query 参数，
  靠后缀推断一旦失手，报错会指向一个和真实原因无关的解析器。渐进式不设 mime，交给后缀推断。
- 播到流结束只可能是"主播下播"，面板文案改成「直播已结束 / 重新连接」，
  重连走 `vm.load()` 重新 resolve——直播地址是一次性的，复用旧 url 必失败。
- 已有能力沿用：live 不写观看历史、不落进度、进度条不可拖动，控制条显示"直播"。

### 详情页
- 直播详情 `isLive = true`，播放入口文案「进入直播」，不显示毫无意义的"选集/播放信息"。
- 房间信息来自列表缓存；缓存未命中（例如从收藏直接进）时标题用「直播间 {roomId}」，
  并且**不为标题去打敏感接口**。

### 测试
- `BiliLiveTest`（5，真实首页与取流夹具）：模块拍平去重、按在线数降序、选流落到 HLS、
  未开播为 null、`code != 0` 不崩。
- `BiliProviderLiveTest`（6，假传输）：首页直播分区带 live 标记、详情保留 `live:` 前缀、
  取流结果为 HLS 且**请求与候选都带 Referer**（CDN 无 Referer 直接 403）、
  未开播映射为 NotFound、坏 id 不发请求、无缓存也能打开详情。
- 总数 135 → 147。

## 0.16.0 — 长视频弹幕不再断在半路，评论区进得来

这一版是"把 B 站能用的接口用起来"的第一批：两件事都属于"接口一直可用、我们之前没接"。

### 弹幕：改走分段接口
- 旧实现用 `x/v1/dm/list.so`，长视频会截断（实测 1200–1500 条就没了）：一部两小时的片子只有开头几分钟有弹幕。
- 现在按 6 分钟一段拉 `x/v2/dm/web/seg.so`，按视频时长算分段数（上限 20 段 / 两小时），
  分段并发 4 条；某段失败只丢那一段，全部失败才退回老接口。
- 响应是 protobuf，手写了一个只认 varint / length-delimited 的读取器（`DmSegParser`），
  不引依赖：字段少且十年没变，引一个 protobuf 运行时反而更重。
- 高级弹幕与代码弹幕（模式 7/8/9）继续丢弃——电视端不执行上游给的脚本。

### 评论：新的详情页入口
- `x/v2/reply`（匿名可用）接进详情页，`Capability.COMMENT` 控制入口是否显示，UI 不写 provider 特判。
- 电视端的评论区不做信息流：按热度排、一条最多 4 行、翻页靠「再看一批」按钮，
  不用无限滚动（遥控器按到底比翻页累）。
- 分页去重：上游热度排序在两次请求之间会抖动，重复条目直接吞掉。

### bvid → aid 本地解码
- 评论接口只认数字 aid，而 `x/web-interface/view?bvid=` 免登录稳定返回 412 风控页。
- 改成在本地按公开算法解码（`BvId`），零请求、零风控；`BV17x411w7KC → 170001` 这类公开对子进测试固定。

### 测试
- `BvIdTest`（3）、`DmSegParserTest`（7，含截断与未知字段）、`BiliRealResponseTest`（5，**用线上真实响应夹具**：
  53KB 的真实弹幕段与真实评论 JSON）。总数 120 → 135。

### 说明
- 线上接口的 JVM 冒烟在这台机器上跑不通（沙箱对非白名单域名的 TLS 直连会被重置，curl 走的是代理），
  所以改为"抓真实响应存夹具 + 解析层测试"，网络链路留给真机验证。

## 0.15.0 — "我选了 480p"这件事，现在每个源都算数

技术债路上撞到的一个真实功能缺陷，不是重构：清晰度上限只有 B 站实现过，Arch / PeerTube 直接把上游候选原样丢给播放器。
用户在设置里选了 480p，换到这两个源依旧先拉最高档，弱网电视上表现成「起播慢」，而用户以为自己已经设过了。

### 修复
- **`QualityPolicy`（core:model）统一清晰度筛选**：AUTO 不设限、按高度降序；有上限时只留 `1..上限`；
  高度未知的候选不参与判断；**筛空则退回全量**，宁可多一次尝试也不能让片子点不开。
- B 站、Internet Archive、PeerTube 的 `resolve` 全部改走 `QualityPolicy.apply(candidates, quality)`。
- `PlaybackPlanner` 的 `min(用户偏好, 设备能力)` 也改为复用 `QualityPolicy.applyCeiling`：
  过去 provider 不筛、编排层筛，两套判断同一件事，一处改了另一处就跟不上。
- 修掉 `Playback.kt` 里一段 KDoc 被写坏的乱码（`<|begin_of_sentence|>` 之类），它不影响编译，但会出现在 IDE 提示里。

### 测试
- 新增 `QualityPolicyTest`（6 个）：AUTO 排序、超限剔除、正好等于上限、筛空回退、高度未知的处理、空列表。
- 测试总数 114 → 120，全绿。

### 验证
- `allTests` + `:app:android-tv:testDebugUnitTest` + `lintDebug` 0 error + `assembleRelease` 通过，签名包 2.9MB。


## 0.14.1 — 给"唯一出网点"补上契约测试

0.14.0 把播放器基础设施搬干净了，但 review 时发现更靠底层的一处欠账：`WeftHttp` 是全应用唯一出网点，
状态码 → `ProviderError` 的翻译决定了用户看到什么提示、能不能重试、要不要引导登录，**却一个测试都没有**。

### 重构
- **`HttpTransport` 出网抽象**：把"怎么发请求"（ktor + OkHttp）和"怎么解释响应"（状态码翻译、重试、解析失败归一）拆开。
  - `WeftHttp(transport = KtorTransport())` 是生产形态，`KtorTransport` 收口整个应用的 `HttpClient`。
  - 测试不再需要 `ktor-client-mock`（该构件在这台机器的镜像上拉不下来），也不用真实网络。
- **`User-Agent` 统一**：接口请求写 `Weft/0.1`、播放器写 `Weft/0.2`，等于对站点自称两个客户端。现在共用
  `WeftHttp.USER_AGENT`（`Weft/0.14 (Android TV)`）。
- `HomeScreen` / `SearchScreen` 的 `state.error!!` 改为 `error?.let { }`，不再在 UI 层做非空断言。

### 测试
- 新增 `WeftHttpTest`（11 个）：200 原文透传、请求头与超时透传、401/403→登录（且不重试）、404→未找到、
  429→限流且 `Retry-After` 秒转毫秒、5xx 重试一次后归为网络错误、重试命中即恢复、其它状态码→上游变更、
  传输层异常→网络错误、畸形 JSON→上游变更（不泄漏序列化异常）、正常 JSON 可解析。
- 测试总数 103 → 114，全绿。

### 验证
- `allTests` + `:app:android-tv:testDebugUnitTest` + `lintDebug`（0 error）+ `assembleRelease` 全通过。

## 0.14.0 — 把播放器的"基础设施"从页面里拔出来

依旧没有新功能。这一版清的是上一版留下的技术债：`PlayerScreen` 还是 929 行，其中约 200 行是和「控制条长什么样」毫无关系的
ExoPlayer 装配代码；`formatTime` 还挂在界面文件里，纯逻辑测不到。

### 重构
- **新增 `PlayerEngine`**（`player/PlayerEngine.kt`）：数据源（OkHttp + Referer 透传）、`DefaultLoadControl`、音频焦点、
  `AnalyticsListener`（解码器 / 分辨率 / 首帧 / 掉帧 / 音频欠载 / 带宽）、`Player.Listener`（错误、播放态、播放结束兜底）
  全部收进一个 composable。
  - 界面只通过回调拿信息：`onPlayer` / `onTick` / `onPlaybackState` / `onPausedWhileReady` / `onError` / `onEnded`，
    引擎不反向读页面状态，页面也不碰 media3 的装配细节。
  - 500ms 轮询也搬进去；"每 20 拍落一次盘"这种业务节奏留在页面，引擎只负责按拍子喊一声。
  - 续播点落在片尾时的兜底（`seekTo(0)`）保留在引擎里，因为它取决于播放器此刻的真实状态，页面拿不到。
- **`formatTime` 下沉到 `core:playback-api` 的 `PlayerMath`**：时长格式化是纯函数，没理由住在界面文件里。
- **`PlaybackException → PlaybackFailure` 映射搬到 `PlayerEngine.kt`**，不再和界面代码混在一处。
- `PlayerScreen.kt`：929 → 782 行，且只剩"编排"；顺手清掉抽取后失效的 10 个导入。
- 改正 `@OptIn(UnstableApi::class)`（Kotlin 版）为 `@androidx.annotation.OptIn`——前者对 media3 的 `UnstableApi` 完全无效，
  是上一轮 lint 30 个 error 的同一个根因，这里还漏了一处。
- 清晰度面板里 `format.height ?: 0` 又 `format.height?.let` 的矛盾写法改为一次取值，去掉恒真判空。

### 测试
- 新增 `PlaybackFailureMappingTest`（5 个）：每种 media3 错误码钉死一个产品语义。写错这层映射，
  用户要么只看到「播放失败」，要么编码不支持的片被当成网络问题反复重试。
- 新增 `TimeFormatTest`（3 个）：`0` / 负数 / 超过一小时 的格式化边界。
- `app` 模块 `testOptions { unitTests.isReturnDefaultValues = true }`：media3 构造 `PlaybackException` 时会走
  `SystemClock.elapsedRealtime`，不打开这个开关，映射测试连跑都跑不起来（不是断言失败，是构造就抛）。
- 测试总数 95 → 103（core 74 + app 29），全绿。

### 验证
- `allTests` + `:app:android-tv:testDebugUnitTest` + `lintDebug` 0 error + `assembleRelease` 全通过，发布签名包 2.9MB。

## 0.13.0 — 变成"可以发出去"的包

功能不变，这一版解决的是"能不能分发"：签名、可核对、可回归。

### 新增
- **发布签名落地**：生成 4096 位 RSA 的 `weft-release.jks`（有效期 10000 天），口令写在 `keystore/keystore.properties`，两者都在 `.gitignore` 里。`build.gradle.kts` 自动读取；没有 keystore 时仍退回 debug 签名，保证任何人 clone 都能构建。
  - 从这一版起，正式包签名是 `CN=Weft`，`apksigner verify --print-certs` 可核对。
  - **警告**：keystore 一旦丢失，后续版本无法覆盖安装，只能卸载重装。请自行备份。
- `README` 增加「分发与签名」和四步分发检查单。

### 修复（review 出来的）
- `DanmakuLayer` 的 `remember` 在"无弹幕"提前返回之后：同一条视频有无弹幕会走两套组合 slot 表，弹幕中途加载完成时状态会被重建。现在所有 hook 都在提前返回之前。
- 弹幕文字量测缓存无上限：长视频里唯一文案多时会一路涨。超过 512 条整块清空重来，缓存只做加速，不做存储。

### 验证
- 全量 95 个测试通过；`lintDebug` 0 error；release 包 2.9MB。
- `aapt2 dump badging`：`versionCode=28 / versionName=0.13.0`，`leanback-launchable-activity` 与 `LAUNCHER` 入口都在，`touchscreen`/`leanback` 均为 not-required（一个包同时装电视和手机）。

## 0.12.0 — 把播放页拆开，把判定变成可测的

上一轮自评里我承认了两件事：`PlayerScreen` 一个文件 1394 行，app 层测试覆盖率是 0。这一版就是拆这两块，没有加任何新功能。

### 重构
- **`PlayerScreen` 拆成三层**：
  - `PlayerScreen.kt`（编排：生命周期、播放器装配、状态联动）
  - `PlayerChrome.kt`（`internal` 的界面层：顶栏、控制条、面板、进度条、按钮、时间格式化、`PlaybackException → PlaybackFailure` 映射）
  - `DanmakuLayer.kt` / `SubtitleLayer.kt` / `StreamingClient.kt`（各管一件事）
- **播放会话抽成纯状态机 `PlaybackSession`**（`core:playback-api`）：
  - `ready / select / onFailure / onEnded` 全部返回新状态，不碰 UI 也不碰 Android；
  - `ViewModel` 退化成"把会话的输出贴到 StateFlow 上"，`nextCandidate()` 那套手写分支被删掉。
- **弹幕排版抽成 `DanmakuLayout`**：车道贪心分配、时间窗、固定弹幕车道全是纯计算，渲染层只剩"根据结果画字"。
- **时间换算抽成 `PlayerMath`**：触屏拖动、快进快退、越界钳制共用一个实现，三处手写的 `coerceIn` 收敛成一处。

### 修复（重构时暴露出来的）
- 弹幕离屏后仍占着车道：走到左边缘外的弹幕（`elapsed >= 9s`）现在直接不参与排布，否则它会挡住后面该出现的弹幕。这个问题在纯函数里一眼能看见，在 Canvas 里看不出来。

### 测试
- 新增 **24 个测试**，全量 **95 个通过**：
  - `PlaybackSessionTest` 8 个：网络错误同一候选只重试一次再换、解码错误直接换候选、DRM 不烧候选、全部耗尽才算失败、播完的自动/结束判定；
  - `PlayerMathTest` 4 个：边界钳制、时长未知、横扫全屏 = 2 分钟、宽度为 0 不炸；
  - `DanmakuLayoutTest` 6 个：时间窗、同刻分车道、单车道宁可丢弃不叠字、车道在 9 秒后复用、固定弹幕不占滚动车道、离屏弹幕不占位；
  - `PlayerRequestTest` 5 个（**app 层第一个测试**）：连播推进、重置进度、最后一集、单集、当前集不在列表里时不瞎猜；
  - 外加 1 个 `resumePosition` 的既有规则补测。
- CI 增加 `:app:android-tv:testDebugUnitTest` 步骤，app 层从此也有门禁。

## 0.11.1 — 修一个"看完就看不了"的缺陷

0.11.0 我在播放结束时用当前位置（= 时长）写了历史。这个写法看起来自然，后果很脏：下次从首页或详情页点进来，续播位置就是片尾，播放器一开就结束——**这条内容从此点不开了**。自查时发现的，属于自己埋的雷。

### 修复
- `PlayerViewModel.markFinished()`：播完按"已看完"落盘（position = 0），语义是"下次从头"。
- `HistoryEntry.resumePosition()`：离片尾不足 5 秒视为看完，一律从 0 开始；历史里的旧脏数据也由此兜底。
- 播放页 `STATE_READY` 兜底：首页/我的 传进来的续播点若落在片尾 5 秒内，自动拉回开头。

### 单测
- 新增 3 个：播完从头、正常位置保留、缺时长回落到 0。全量 71 个通过。

## 0.11.0 — 把"设置里有、实际没接"的功能接上

这一轮全是补齐：翻代码发现有三处在设置里能点、但链路根本没走到，属于"界面骗人"，必须修。

### 新增
- **自动连播**（此前只有开关，没有实现）：详情页把剧集顺序带给播放页（`PlayerRequest.episodes` + `next()`），播完按设置自动切下一集。连播是**替换栈顶**而不是再压一层，返回键仍然回到详情页，不会连按十次才退出。
- **单集播完的落点**：没有下一集时不再黑屏停住，给「播放结束」面板（重新播放 / 返回）。
- **B 站 AI 字幕**（`SubtitleProvider` + `BiliSubtitleParser` + `SubtitleLayer`）：
  - `x/player/v2` 取字幕轨列表，`subtitle_url` 是 `//` 开头的协议相对地址，补 https；未登录时 B 站返回空数组，这是正常结果不是错误；
  - 正文是 `{"body":[{"from","to","content"}]}`，解析时丢空句、修 `to <= from`、按开始时间排序、上限 6000 句；
  - **自绘**而不是交给 Media3：电视 3 米外看，Media3 默认字幕又小又没底衬，亮场景读不清。这里大字 26sp + 半透明底 + 居中，位置留在控制条上方；
  - 自绘字幕与内嵌字幕轨互斥（同时开会把一句话画两遍），面板里能选「关闭 / 各语言字幕 / 内嵌轨」。
- **触屏手势**（这个 APK 也装手机）：单击显隐控制条、双击播放/暂停、横向拖动进度（横扫全屏 = 前后 2 分钟，与电视端连按快进的量级一致），拖动时实时出时间 HUD。

### 修复
- **「最大清晰度」设置形同虚设**：`PlayerViewModel` 一直硬编码 `Quality.AUTO`，用户在设置里选的档位从来没生效过。现在解析前先读设置。
- 播放页 OSD 的字幕入口改为同时兼容自绘字幕与内嵌轨，否则只有 AI 字幕的视频看不到字幕按钮。

### 单测
- 新增 4 个：字幕 JSON 解析、坏区间丢弃与排序、垃圾输入容错、`cueAt` 二分查找（含句间空隙返回 null）。全量 **68 个通过**。

### 质量
- `lintDebug` 通过（0 error），CI 已包含 lint 步骤。

## 0.10.0 — 播放器工程化 & 静态门禁

这一版没有新功能，全在修"用久了才会疼"的地方，以及把质量门禁真正立起来。

### 新增
- 弹幕样式面板（`弹幕样式`）：字号（小/标准/大）、不透明度（100/70/40%）、显示区域（半屏/标准/全屏），三项都落盘。
  - 字号会同时放大行距（`laneHeight` 跟字号走），否则放大后必然叠字；
  - 不透明度只压 alpha，不改变原色相，白色弹幕压到 40% 后仍是白而不是灰。

### 优化
- **流媒体 HTTP 客户端改为全应用单例**（`StreamingClient`）。此前每集都 `OkHttpClient.Builder().build()`，等于每次换集丢掉连接池、线程池和 TLS 会话，连续追剧的"下一集多等一秒"就是这么来的。
- **缓冲策略按电视场景重调**（`DefaultLoadControl`）：起播所需 800ms、卡顿恢复 1600ms、下限 12s、上限 45s。取舍写清楚了：起播慢是用户第一眼就能感知的失败，卡顿排第二。
- 音频属性设为 `USAGE_MEDIA / CONTENT_TYPE_MOVIE`，并打开 `setHandleAudioBecomingNoisy`——蓝牙耳机断开时暂停，而不是突然从电视外放。
- 快进/快退步长显式设为 10s，与 OSD 文案一致（不再依赖 Media3 默认值）。

### 修复（静态检查）
- **Lint 从 36 errors 清零，并接入 CI 作为门禁。**
  - 30 处 `UnsafeOptInUsageError`：Kotlin 里对 media3 `UnstableApi` 必须用 `androidx.annotation.OptIn(markerClass = [...])`，`kotlin.OptIn` 不被 lint 识别——这就是这批错误长期存在、看起来"已注记"却一直报的原因。
  - `RestrictedApi` 2 处：`ComponentActivity.dispatchKeyEvent` 是公开 API，lint 只按 groupId 前缀判断，属误报，已就地注释说明后抑制。
  - `DefaultLocale` 2 处：`String.format` 显式指定 `Locale.US`（这些是给诊断面板看的数字，不该跟随系统语言变小数点）。
  - `ModifierParameter` 2 处：`modifier` 移到第一个可选参数位置。
  - `UseKtx`、`ObsoleteSdkInt`、`MonochromeLauncherIcon`、`UnusedResources` 逐条修掉：图标目录 `mipmap-anydpi-v26` → `mipmap-anydpi`（minSdk 已是 26）、主题图标补 `<monochrome>`、删掉未被引用的 `weft_accent`。
  - `IconLauncherShape` 用 `lint.xml` 显式关闭并写明理由：该规则针对手机桌面（系统会裁圆角），电视 Launcher 不裁剪，铺满反而更清晰。

### 单测
- 全量 64 个通过。

## 0.9.1 — B 站弹幕

B 站的内容有一半在弹幕里。这版把弹幕真正接到播放器上，而不是「解析得出来但看不见」。

### 新增
- `core/model/DanmakuComment`：`progressMs / text / mode / colorArgb / fontSizeSp`。
- `core/provider-api/DanmakuProvider`：源只要实现 `danmaku(id)` 就能被播放器用上，与具体源无关；`ProviderHub.danmaku()` 统一 8s 超时，失败即空列表，绝不影响起播。
- `provider/bilibili/BiliDanmakuParser`：手写解析 `x/v1/dm/list.so?oid={cid}` 的 XML，不引 XML 库。
  - 只留模式 1/4/5（滚动/底部/顶部），**丢弃 7/8/9**：高级弹幕与代码弹幕需要执行上游脚本，电视端不该执行任何人给的代码；
  - 颜色按 B 站约定补 alpha（十进制 RGB，`16711680`=红）；字号越界回落 25sp；
  - 反转义五种 XML 实体；单条超过 100 字、时间非法、属性残缺逐条跳过，不整批失败；
  - 结果按 `progressMs` 排序（上游是按发送时间打散的）。
- `DanmakuLayer`：Canvas + `TextMeasurer` 直绘，不为每条弹幕建 Composable 节点。
  - 只画当前时刻前 9s 的窗口，顺序单次遍历并可提前 break；
  - 滚动弹幕按「车道空闲时间」分配，同一行不叠字，最多 12 行；
  - **自己按帧取播放器时钟**：播放页的进度状态是 500ms 刷一次，直接拿来画会一顿一顿；弹幕层只重组自己，不牵动整页。
- 播放页 OSD 增加「弹幕 开/关」，状态落盘到 `AppSettings.danmakuEnabled`，关掉时不发起弹幕请求。
- 源能力声明 `Capability.DANMAKU`，源管理页显示「弹幕」。

### 单测
- 7 个：时间/模式/颜色解析、乱序排序、实体反转义、丢弃 7/8/9、颜色与字号回落、坏条目容错、空/垃圾输入。全量 64 个通过。

### 实测
- `BV1XQmmzfEhr`（cid 44501371904）：返回 1200 条，模式分布 `{1:866, 4:9, 5:325}`，全部保留；颜色为 24 位 RGB。

### 已知
- 弹幕是单次全量拉取（B 站单接口上限约 1200-1500 条），超长视频后段弹幕会稀疏；分段拉取留待后续。
- 弹幕字号目前用上游值，未接「字号/透明度/显示区域」用户设置。

## 0.9.0 — 跨源结果分面

多源搜出 30 部片混在一屏，用户第一反应是「这个源到底有没有」——以前只能滚动几十张卡去确认。这版给结果加了一排源筛选胶囊，每个源后面直接跟命中数。

### 新增
- `core/provider-api/SearchFacets`：`countBySource()` + `filter()`。
  - 只保留有命中的源（点了必然是空页的入口不该出现）；
  - 顺序跟随源注册顺序，不按数量排——按数量排会让筛选条在翻页时跳位置，遥控器很难点；
  - 未注册的源补在末尾而不是丢掉。
- 搜索页：`全部 N` + 每个源的 `源名 N` 胶囊，点一下只看该源；选中态由应用状态驱动（`KeywordChip(forceFocused)`），不占系统焦点。换关键词后筛选自动回到「全部」，避免「明明有结果却是空屏」。
- 单测 3 个：命中计数与顺序、未注册源不丢、按源过滤。

### 变更
- 版本 0.9.0（versionCode 22）。

## 0.8.1 — 搜索分页与取消语义

代码审计发现三个「能力已经在契约里、但链路被截断」的问题，逐个补上。

### 修复
- **搜索结果只有第一页**：三个源都在算 `nextPage`，但 `ProviderHub.search()` 只回传 `items`，UI 也没有翻页入口。新增 `ProviderHub.SearchPage` 与 `searchPaged()`（`hasMore` 取各源的「或」，任一方未到底就算有），搜索页底部加「加载更多」。
- **取消被当成失败**：`runCatching` 会连 `CancellationException` 一起吞掉——换关键词、清空输入、切页都会取消上一次请求，结果却可能被写成「搜索失败」。`ProviderHub.searchPaged/hotKeywords` 与 `SearchViewModel.submit/loadMore` 改为显式 `catch (CancellationException) → rethrow`。
- **PeerTube 超时白给**：sepiasearch 与详情用了 12s，而 hub 的搜索超时是 10s，等于永远先被 hub 掐断。统一压到 8s，留出解析余量。
- **B 站日志**：`println` 换成 kermit（与 `WeftHttp` 同一个 logger），避免正式包里只有裸 stdout。

### 单测
- 新增 2 个：`searchPaged.hasMore` 取「或」的聚合语义、取消必须继续上抛而不是被吞。全量 54 个通过。

## 0.8.0 — 第五个源：PeerTube

多源设计要能自证：新增一个源应该只是「一个模块 + 一行注册」。这版用 PeerTube 走了一遍这条路——业务层与 UI 一行未改。

### 新增
- `provider/peertube`：联邦式开源视频平台源。
  - 首页三个分区取自 tilvids 实例（本周热门 / 最新上传 / 播放最多）；
  - **搜索走 sepiasearch 全局索引**，用结果里的 `url` 反解出视频真正所在的实例，再回源站取流——只搜单实例等于把一个联邦网络降级成一个小站点；
  - 取流优先 HLS（`streamingPlaylists[].playlistUrl`），progressive 文件兜底；`resolution.id == 0`（仅音频）不作为视频候选；
  - 直播一律过滤：拿不到稳定播放地址时给入口等于骗点击。
- 单测 7 个：联邦 host 反解、缺字段不丢整条、坏 JSON 抛 `UpstreamChanged`、HLS 优先与音频剔除、无可播文件抛 `NotFound`、`host|uuid` 编解码往返。

### 变更
- 源管理页：能力标签从枚举名改成中文（首页 / 搜索 / 直播 / 字幕 / 弹幕 / 影视库 / 离线），每个源补一句定位说明。
- README：说明同一 APK 可装手机直接使用（触屏可点，界面按 TV 尺度设计）。
- 版本 0.8.0（versionCode 20）。

## 0.7.0 — 搜索页不用打字

电视上搜索的真正瓶颈不是结果质量，是输入：遥控器逐字选字，一个三字片名要按十几次方向键。0.7.0 把搜索页从「一个输入框」改成「一屏可点的词 + 输入框 + 结果」，零按键就能出内容。

### 新增
- `SearchDiscovery`（provider-api 可选接口）：源可以自报热搜词。不实现就缺席，不做假兜底。
- `ProviderHub.hotKeywords()`：并发问所有已启用源，合并去重、保留源序，单源失败或超时只让它缺席，不影响整块。
- B 站热搜：`x/web-interface/wbi/search/square`（WBI 签名）+ 30 分钟内存缓存；拿不到时沿用旧缓存，搜索页热搜区不会忽隐忽现。
- 最近搜索：`AppSettings.recentSearches`，最多 8 条，去重忽略大小写、最新置顶；**只有真的搜出结果才记录**，打错字留下的垃圾词不占位。
- 搜索页重做：最近搜索 / 大家都在搜两条横向胶囊列表（`KeywordChip`），一键即搜；结果区显示「N 个结果 · 来自 M 个源」；搜索框在有内容时给「清除」出口。
- 单测 12 个：最近搜索去重 / 上限 / 跨重启持久化 / 清除，热搜聚合去重 / 限量 / 无源缺席 / 单源失败隔离，热搜 JSON 解析（非 0 code、坏结构、非字符串字段）。

### 变更
- 版本 0.7.0（versionCode 19）。
- 搜索页空态不再是「请输入关键词」，而是把可点的词铺满一屏。

## 0.6.1 — 小屏与焦点修正

模拟器上把 `wm size/density` 拉到 640×360dp（低端盒子/老电视上常见的逻辑尺寸）后，账号页的固定 340dp 二维码把说明列挤成单字竖排；进账号页时焦点还留在左侧导航，用户会以为遥控器失灵。

### 修复
- 账号页二维码改为按可用宽度自适应（`min(340dp, 40% 宽, 90% 高)`，下限 180dp），说明列保留可读宽度。
- 进账号页 / 已登录面板自动把焦点交给主按钮（重新获取 / 退出登录），不再需要先按方向键找回内容区。
- `WeftButton` 文案强制单行：小屏下「返回」曾被折成两行。

### 变更
- 版本 0.6.1（versionCode 18）。

## 0.6.0 — 电视端扫码登录

电视没有键盘，「输账号密码」这条路在遥控器上不成立。0.6.0 采用手机扫码授权：二维码在本机生成，登录态只写本机存档，随时可退出。

### 新增
- `BiliApi`：`qrTicket()`（`x/passport-login/web/qrcode/generate`）、`qrPoll()`（`poll`，把 86101/86090/86038 翻成 `Waiting/Scanned/Expired/Confirmed`）、`me()`（`nav` 取昵称与 UID）。
- 登录成功时从 crossDomain 回调 URL 的 query 解出 `SESSDATA / bili_jct / DedeUserID`，拼成 Cookie 头（自带 percent-decode，不引 JVM URL）。
- 会话注入：`BiliProvider.setSession()`，指纹 cookie 与登录态按层合并，登录态在最外层。
- 存储：`AppSettings.providerSessions`（按 providerId 存），`WeftStore.setProviderSession()`；冷启动时 `WeftApplication` 直接恢复，保证首次进入详情页就是登录态清晰度。
- 账号页（设置 → 账号）：左侧纯白底二维码（zxing core 编码，深色码点保证手机对焦），右侧三步引导 + 状态点（待扫码 / 已扫码待确认 / 过期 / 超时）；已登录显示头像、昵称、UID 与「退出登录」。
- `am start -n dev.waylon.weft.tv/.MainActivity --es dest account` 可直达账号页。

### 变更
- 版本 0.6.0（versionCode 17）。

### 说明
- 登录后可请求 1080P；大会员/付费内容仍受平台限制，本应用不绕过。取流仍走 `fnval=1` 的 progressive MP4，不引入 DASH 音视频合并的复杂度。

## 0.5.0 — 真机可回传：应用内诊断与日志

真机验证的瓶颈一直不是「能不能跑」，而是「跑完之后用户怎么把现象告诉我」。0.5.0 把这件事做成产品能力：所有读数在电视上可见、可拍照、可导出、可局域网读取，不需要 adb、不需要 logcat。

### 新增
- `diag/Diag`：进程级事件环（400 条）、冷启动、首帧、解码器、视频格式、丢帧、缓冲次数/时长、音频欠载、实时码率、最近错误。
- `diag/DeviceProbe`：机型 / SoC / 核数 / ABI / 屏幕分辨率与刷新率 / HDR 类型 / 内存 / H.264·HEVC·AV1·VP9 硬解能力。
- `diag/LogTee`：把 `System.out/err` 织成分流管道，Provider 既有 `println` 原样打印并抄一份进事件环——不改造 Provider 也能收到 `-352` 这类诊断。
- `diag/CrashCatcher`：未捕获异常落盘 + 自动导出报告，崩溃不再只留在 logcat。
- `diag/DiagServer`：应用内只读 HTTP，`http://<电视IP>:8388/` 网页看报告，`/report.txt` 纯文本可复制，`/health` 探活。
- `ui/DiagnosticsScreen`：设置 → 诊断，五个大号指标块 + 设备/硬解/播放/网络四块 + 日志尾，可「导出到文件」「重启上报服务」「刷新」。
- 播放页接 `AnalyticsListener`：起播耗时从 `prepare()` 到首帧真实计时，解码器名字与初始化耗时、丢帧窗口、带宽估算全部入库。

### 变更
- 版本号 `0.5.0` / `versionCode 16`；设置页入口接入诊断页（返回回到设置）。
- 设置页版本号改为读取 `BuildConfig`，不再写死。

### 验证（Android TV 30 模拟器，release `versionCode 16`，md5 `4e91c9d322ed926753b24a558ed12c99`）
- `:app:android-tv:assembleRelease` 通过（lintVital + R8 全绿）。
- 诊断页读数：设备 `Google AOSP TV on x86`、芯片 `ranchu · 2 核 · x86`、屏幕 `1920×1080 · 320dpi · 60Hz · SDR`、内存 `1.9G / 堆上限 192MB`、硬解表 H.264/HEVC 软解、AV1/VP9 不支持；冷启动 `947 ms`。
- 上报服务：`adb forward tcp:8388` 后 `GET /health` → `ok`；`GET /report.txt` 返回 1249B 完整报告（版本/设备/播放/网络/日志尾）。
- 导出：按下「导出到文件」→ `/storage/emulated/0/Android/data/dev.waylon.weft.tv/files/diag/weft-diag-1797463515323.txt`，界面与日志尾同步回显。
- 真实播放埋点（B 站《毁灭博士喝大了！非得跟他们打》）：
  - 起播 `9164 ms`（模拟器纯软解 + swiftshader，真机应远低于此）
  - 解码器 `OMX.google.h264.decoder`（初始化 `458 ms`）
  - 视频格式 `1280x544 · video/avc · 24fps · 1180kbps`，实时码率 `2400 kbps`
  - 丢帧 `6 帧`、缓冲 `14 次 / 19236 ms`、音频欠载 `17 次`（`-no-audio` 模拟器所致）
- 日志尾自动收录 Provider 的 `println`：`WeftBili: rank_all -> 16`、`popular -> 16` 等全部进入事件环，并且已过滤 SLF4J 启动噪声。
- 新增 `am start -n dev.waylon.weft.tv/.MainActivity --es dest diagnostics` 直达诊断页（支持远程指引，不必摸遥控器）。

## 0.4.6 — 五个分区全部到位（根因：B 站 -352 风控）

0.4.3～0.4.5 一路在「并发 / 超时」上找原因，全是错的方向。0.4.5 加上分区级诊断输出后，logcat 直接给出真相：

```
WeftBili: popular -> 16
WeftBili: rank_all -> 16
WeftBili: rank_anime failed: om2 接口返回 -352 -352
WeftBili: rank_game failed: om2 接口返回 -352 -352
WeftBili: rank_knowledge failed: om2 接口返回 -352 -352
```

`-352` 是 B 站风控码：请求没带 `buvid3/buvid4` 指纹 cookie，家用宽带 IP 上部分 ranking 分区会被直接拦掉。云主机（机房 IP）复现不出来，所以之前一直误以为是模拟器慢。

### 修复
- `BiliApi` 增加指纹 cookie 引导：`x/frontend/finger/spi` 取 `b_3/b_4` → 拼 `buvid3=…; buvid4=…` 注入所有请求，12h 缓存；取不到就退回无 cookie，不阻塞首页。
- 分区抓取改**分波**（每波 2 个并发，波内并行），单区 9s、整体 16s 预算，超预算剩余分区跳过而不是整页失败。
- `BiliProvider` 改**分区级缓存**（命中即返回，只补抓缺失分区）；`HomeViewModel` 改**渐进式刷新**：先渲染已有分区，再后台补抓，最多 3 轮，只增不减。
- 分区收敛到 5 个：热门、全站排行、动画、游戏、知识（各 16 条）。
- `ProviderHub` 首页预算 18s。

### 验证（Android TV 30 模拟器 1920×1080，release 包 `versionCode 15`）
- logcat：`pass0` 3 分区 → `pass1` **7 行齐全**（demo 2 行 + B 站 5 行，各 16 条）。
- 首页截图：热门 / 全站排行 / 动画排行 / 游戏 / 知识 逐行真实封面，页脚正常收尾。
- 详情页：`哔哩哔哩 · 2026 · 人类早期纪录片 · 日常`、播放 363.2 万、分集「正片」。
- 起播：真实出画（`《大通透时代》…`，右上 bilibili 水印 + UP 主水印）。
- 仍未覆盖：搜索页 UI、多 P 分集点播、`segments` 多段顺序播放、字幕、直播、真实电视芯片解码、登录态 1080P+。


## 0.4.5 — 分区诊断落地

- `BiliProvider` 分波抓取（每波 2 个）+ 每区成败 `println` 日志，16s 整体预算，超预算跳过。
- 用日志把失败原因从「超时」缩小到「上游返回 -352」。

## 0.4.4 — 渐进式首页

- `BiliProvider` 分区级缓存；`HomeViewModel` 三轮渐进刷新，先出图后补齐。
- 此时仍只出 2 行：缓存让第二轮变快，但 -352 的分区永远拿不到数据。

## 0.4.3 — 分区收敛 + 放大预算

- 分区 7 → 5，并发闸门 5、单区 12s、首页 18s。结果仍是 2 行，证明不是预算问题。


# Changelog

## 0.4.2 — 七个分区一起出现（结论已被 0.4.6 推翻）

0.4.1 在模拟器上只稳定出现 2 个分区（热门、知识排行），其余 5 个被 7s 单区超时切掉。原因不是接口挂了，而是**请求放得太开**：Ktor/OkHttp 对同一 host 的并发连接有限，冷启动 TLS 又贵，7 个同时发等于互相排队，晚到的自然掉队。

### 变化
- 首页分区加**并发闸门**（Semaphore 3）：最多 3 个请求在飞，其余排队；单区超时 7s → 9s。
- `ProviderHub` 预算调整：首页 12s → 15s、单集解析 6s → 8s（B 站每条 playurl 都要过一次风控）。
- 版本 `versionCode 11`。

### 验证（如实记录，别信漂亮话）
模拟器冷启动（`pm clear` 后）**只稳定出现 2 个分区**（热门、全站排行），其余 5 个缺席。当时的「7 行全出」是误判，实际未复现。真因在 0.4.6 才定位：缺 buvid 指纹 cookie 导致 ranking 部分分区返回 `-352` 风控错误，与并发无关。


## 0.4.1 — 多源分区 + 真机复验

### 新增
- 哔哩哔哩源从 4 个分区扩到 **7 个**：热门、全站排行、动画、游戏、知识、科技、音乐（各 16 条）。
- 首页分区改为**逐区限时并发**（单区 7s 上限 + 整页 3 分钟内存缓存）：慢分区只让自己掉队，不再拖垮整页；二次进入首页瞬时出图。

### 修复
- 详情页背景封面过于花哨时标题不可读：在原有竖向渐隐之外，叠加左侧 72% 宽度的横向压暗层（0.88 → 0.55 → 0），标题/元信息在任何封面上都清晰。
- 模拟器侧确认此前的「B 站分区不出现 / 一直转圈」有两个独立原因，均已解决：① 四个分区串行握手吃光 8s 预算（改并发 + 提高预算）；② 模拟器自身虚拟 Wi‑Fi 掉线（`wlan0 NO-CARRIER`），需 `cmd wifi connect-network AndroidWifi open` 恢复。

### 验证（release 包，`versionCode 10`，Android TV 30 模拟器 1920×1080）
- 首页出现「哔哩哔哩 · 热门 / 全站排行 / 动画排行」多行真实封面与标题，卡片角标 `B站`。
- 详情页：`哔哩哔哩 · 2026 · UP 主 · 分区` 标签、播放量、分集「正片」。
- 起播：B 站 720p 直链真实出画（`b站热度年度总结★【年度套娃2026】`，进度 04:45 / 14:02，控制条显示 `清晰度 720p`）。
- 说明（不糊人）：免登录状态下 B 站只给到 720P/360P；4K / 1080P+ / 番剧 / 弹幕需要登录态，本版没有做。

## 0.4.0 — 接入哔哩哔哩源

第一个「真实平台」的 Provider，地位等同于一次对外承诺：它的每一处妥协都写在这里。

### 新增
- 新模块 `provider/bilibili`（纯 Kotlin，commonMain）：`Md5.kt`（自写 RFC1321，不依赖 JVM `MessageDigest`）、`Wbi.kt`（WBI 签名：64 位 rawKey → `MIXIN_TAB` 打乱 → 取 32 位）、`BiliApi.kt`、`BiliProvider.kt`。
- 能力：`FEED`（热门 + 排行榜）+ `SEARCH`（WBI 签名后的 `search/type`，标题里的 `<em>` 会被清洗）。
- 详情：用 `x/player/pagelist` 建分集，多 P 视频按 `bvid|cid` 拆集；列表页拿到的元信息走 240 条 LRU，避免去打必然 412 的 `x/web-interface/view`。
- 播放：`x/player/playurl`（`qn=80` 失败退 `qn=32`），`durl` 多段写进 `PlaybackCandidate.segments`，播放页按队列顺序串播。
- 模型层新增 `PlaybackCandidate.segments`（默认空），不改既有契约。
- 默认启用源改为 `{"demo", "bili"}`。

### 边界（写死在代码注释与本条里）
- 只走**公开网页接口**，不解析 HTML、不伪造 App 签名、不碰登录态能力。
- 未登录仅 720P/360P，这是平台侧限制，不是实现偷懒。

## 0.3.1 — 播放页的“最后一公里”

0.3.0 把皮肤换完了，这一版修的是真机上暴露出来的四个具体问题，并且都在 Android TV 30 模拟器（1920×1080）上逐屏复验过。

### 修复
- **起播清晰度**：电视端默认按最高可用档起播（`setForceHighestSupportedBitrate(true)`）。慢设备上 ABR 原本会先挑 184p，画面糊到不可用；现在 HbbTV 类源一进就是 1080p。
- **快进/快退 HUD 实际可见**：胶囊改为近乎不透明（`#F0111419`）+ 18dp 投影 + 薄荷状态点，去掉会和文字打架的箭头图标；暂停时 HUD 常驻不清空（播放中仍然 2.6s 后淡出），逐帧找位置更顺手。
- **缓冲环让位**：HUD 出现时隐藏中央缓冲指示器，两者不再叠在一起。
- **可读性**：右上角操作提示透明度 0.30 → 0.55；修正文案「快进退」→「快退 / 快进」。
- **底部控制条**：底部留白 30 → 38dp、时间码与按钮间距收紧到 18dp，1080p 下按钮行不再贴边。

### 验证（release 包，`versionCode 8`）
首页 / 源管理 / 设置 / 播放页 OSD / 快进 HUD（`+10 秒 · 00:10 / 10:34`，1080p 标识）逐屏截图确认，无崩溃、无布局溢出。

## 0.3.0 — 视觉与手感的整体重做

这一版没有加新内容源，全部工作都在「看起来像不像一个 2026 年的电视应用」上。

### 视觉语言
- 新增极光环境光背景（`AmbientBackdrop`）：薄荷 / 靛紫 / 暖玫瑰三团光以 52s 周期缓慢漂移，静止时不抢戏，换页时能看出画面是活的。
- 焦点系统重做：`spring` 弹性放大到 1.07x，描边由单色改为「薄荷 → 青」线性渐变，卡片下沿带一层柔光晕。
- 新增 `WeftMotion` 动效令牌（焦点弹簧、浮层入场 240ms ease-out / 退场 160ms）与 `GlassPanel` 玻璃面板组件。
- 首页 Hero：46s 往返的极慢推镜（Ken Burns）、56sp 大标题、`本次精选` 小字眉标 + 极光线、左下极光提亮；遮罩从「压死」改成只压左半边，右侧留出画面。
- 行标题统一为「薄荷短竖线 + 标题 + 两位序号」。
- 侧栏：品牌区加定位线，选中高亮改为**整块滑动**（spring 跟手），底部加 `MULTI-SOURCE TV CLIENT` 铭牌。

### 播放页
- 顶部标题条改为悬浮玻璃胶囊（返回圆钮 + 标题 + 清晰度 + LIVE），亮画面上不再糊字。
- 控制条与顶部条分别做滑入/滑出（不再整块淡入），底部遮罩加深到 0.97。
- 进度条：轨道/缓冲/播放三段分色，播放段用「深薄荷→薄荷」渐变，拖柄 15dp 白色 + 薄荷光晕，进度用 280ms 补间平滑推进；左右时间码提亮。
- 新增快进/快退中央 HUD：玻璃胶囊显示 `+10 s · 00:12 / 10:34`，1.4s 自动淡出，连按会自动续期。
- 清晰度/倍速/字幕/画面比例面板改为右侧玻璃抽屉，带 `QUALITY` 眉标、选中项左侧薄荷竖条 + 勾选，并从右侧滑入；面板上移不再压住控制条。

### 导航
- 页面切换加 `AnimatedContent`：淡入 + 0.985→1 缩放，退场更快（140ms），换页不再硬切。

### 修复
- 首页进入时不再自动抢焦到 Hero 播放按钮：之前 LazyColumn 会为「让按钮可见」整页滚动，首屏 Hero 被切掉一截。
- 详情页背景接入环境光，与首页一致。

所有条目按「能装到电视上自己看见」的粒度记录，不做内部术语堆砌。

## 0.2.3 — 本机模拟器实测修完的两处真问题

本轮验收方式变了：不再靠真机 ADB，改为在 Windows 上跑 Android TV 模拟器（swiftshader 软件渲染），
用本地 HTTP 服务喂真实视频，逐屏截图对账。下面两条都是这样被「用出来」的：

### 修复
- **首页不刷新**：首页数据只在 ViewModel 初始化时拉一次，导入播单或开关源之后回到首页仍是旧内容。
  改为「每次进入首页即刷新」，源管理里的改动立刻可见。
- **封面占位像占位图**：没有海报时之前会画一个巨大的首字母 + 角落 WEFT 水印，观感就是"图没加载出来"。
  改为排版海报：超大低透明度首字 + 一道细高光 + 纬线织纹 + 底部压暗，同一内容永远同一配色。

### 新增
- **推荐播单**：源管理里给出三个公开托管的 IPTV 列表（iptv-org 中国 / iptv-org 全球 / Free-TV），
  一键加入即启用。电视遥控器敲 URL 本来就不现实，常用列表应该点一下就有。
  weft 不镜像、不内置这些内容，可用性与授权由列表维护方负责。

### 说明
- 推荐列表里没有内置任何"影视聚合源"。要接自己的源，走 M3U 地址或写一个 provider module（见 docs/provider-contract.md）。

## 0.2.2 — 输入与手感

### 修复
- 源管理的播单输入框支持遥控聚焦（聚焦时描边变亮并自动唤起输入法），不再只能靠触摸。
- 首页进入即刷新，见 0.2.3 说明（该修复在此版本落地）。

## 0.2.1 — 播放页遥控模型与覆盖层修复

### 修复
- **遥控按键丢失**：`PlayerScreen` 退出时会把 `TvKeyBus.handler` 无条件置空，后注册的 handler 被误清。改为身份守卫（只有自己注册的那份才允许清），连续按键不再「按了没反应」。
- **播放页控制条不显示**：控制条改为常驻结构 + `AnimatedVisibility` 淡入淡出，避免条件分支频繁重建导致的覆盖层丢失；实测在模拟器（host GPU）与真机路径下均可稳定显示。
- **左右键行为**：`panel == null` 时左右键恒为 ±10 秒快进/快退（不再依赖控制条是否可见），并顺带点亮控制条，让用户看到拖动结果。

### 变更
- 上/下键：控制条可见时在按钮间循环，面板打开时在选项间移动。
- 确认键：控制条隐藏时等价于播放/暂停；面板打开时选中当前项；否则触发当前按钮。
- 菜单键：切换控制条；返回键：面板 → 控制条 → 退出并保存进度，逐级回退。

### 移除
- 删除「+10 秒」快进提示气泡：在部分渲染路径上不可见，改用「快进即点亮控制条」这一更可靠、也更符合电视遥控习惯的反馈。

## 0.2.0 — 播放页

- 自动起播、清晰度面板（自动 + 多档位，真实切档）、倍速面板、画面比例（适应/拉伸/裁切）、5 秒无操作自动收起控制条、进度与缓冲条、继续观看。
- HLS 多码率真实解码与切换、DASH 容器、渐进式 MP4。

## 0.1.0 — 首个可安装版本

- 首页（Hero + 继续观看）、详情页、源管理（插件开关 + M3U 导入）、设置页。
- Provider 插件化骨架：新增一个视频源 = 新增一个 module + 注册一行。
