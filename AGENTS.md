# AGENTS.md — Weft 开发准则（Agent 必读）

> 约束所有在本仓库工作的 AI agent 与协作者。本文件只写**约束、流程与验收维度**，不写版本号、
> 模块清单、目录树、当前缺陷这类会随一次提交过期的“快照”；事实一律从仓库对应文件推导（见第 1 节）。
> 同一条规则只在一处维护，本文件通过指针引用权威文档，不复制其内容。

---

## 0. 效力顺序与写法

### 0.1 权威顺序（冲突时自上而下，不得用“通用最佳实践”覆盖更高优先级）

1. **用户当次明确指令**（含口头拍板的产品决策）。
2. [`docs/product-principles.md`](docs/product-principles.md) —— 产品与交互红线、发布回归清单。
3. 本文件 `AGENTS.md` —— 工程协作、验证、提交与交付门禁。
4. [`docs/adr/`](docs/adr/) 中的架构决策记录。
5. [`README.md`](README.md) / [`README.en.md`](README.en.md) / [`docs/index.html`](docs/index.html) 与其他 `docs/*`。

用户最新决策与旧文档冲突时，以用户最新决策为准，并在同一次改动里回写对应文档（文档不得停留在旧口径）。
开工前固定动作：读本文件 → 读相关 ADR 与 `product-principles.md` 对应章节 → `git log --oneline -20` 看当前节奏。
**不读就动手视为违规。** 不确定时停下确认，不允许用“猜一个合理实现”替代“确认边界”，也不允许静默扩大或缩小改动范围。

### 0.2 本文件的防腐规则

- 只写**约束**，不写**快照**：版本号、模块清单、目录树、依赖列表、当前缺陷、今天的状态一律不写。
- 事实用“从哪读”表达（第 1 节），不复制内容；指针只到“文件名 + 角色”，不引用易变的章节号或某段措辞。
- 一条规则只存在一处；其他地方引用而不重复，发现重复就删一份。
- 判据：**会随一次普通提交变化的是事实（不写）；只在架构/流程变更时才变的是规则（写）。**
- 被引用文档改名/合并时，在同一次提交里修好指针，避免制造第二份断链事实。

---

## 1. 事实从哪读（不要凭记忆写死）

| 想确认的事实 | 权威来源 |
|---|---|
| 模块/依赖坐标、插件、仓库 | `settings.gradle.kts`、`gradle/libs.versions.toml`、各模块 `build.gradle.kts` |
| 编译 SDK、JDK toolchain、版本号、签名、混淆、包名后缀 | `app/android-tv/build.gradle.kts`、`AndroidManifest.xml`、[`SIGNING.md`](SIGNING.md) |
| CI 实际跑哪些任务、JDK/SDK 版本 | `.github/workflows/ci.yml`（命令以它为准，本文件不另立一套） |
| 产品边界、信息架构、搜索/视觉/数据口径、发布清单 | [`docs/product-principles.md`](docs/product-principles.md) |
| 回归用例、焦点边缘场景、改动影响面必跑子集、执行记录 | [`docs/regression-matrix.md`](docs/regression-matrix.md) |
| 一个源必须实现的接口、错误类型、能力位 | [`docs/provider-contract.md`](docs/provider-contract.md) |
| 每个源的真实分页参数、固定榜单、已废弃端点、实测结论 | [`docs/pagination-matrix.md`](docs/pagination-matrix.md) |
| 架构重大取舍（存储、焦点、候选降级、订阅、B站等） | [`docs/adr/`](docs/adr/) |
| 源接入调研与可用性结论 | `docs/source-expansion-research.md` 等 `docs/` 调研文档 |
| 对外介绍与功能清单 | `README.md`、`docs/index.html`（必须与代码一致，只留最新事实） |
| 默认启用源集合、源显示名 | 代码中的默认集合常量与各 `Provider.displayName`（以代码为单一事实源） |

新模块沿用与存量一致的 JDK toolchain、jvmTarget、minSdk、compileSdk，不因新模块抬高或降低；要改就全局一起改、单独提交并全量验证。
代码不得调用高于 minSdk 的平台 API，除非有 `Build.VERSION` 分支并写清降级行为。技术选型（UI、网络、序列化、DI、存储、播放）已由 ADR 与版本目录定下，**不引入第二套同职能库**，替换先写 ADR。

---

## 2. 协作、分支与三端同步（硬流程）

### 2.1 三端以远端为准

代码有三份副本，**GitHub 远端 `main` 是唯一权威**：

- **云主机 vm**：`/home/user/weft-repo` —— 构建、跑测试、出 APK、`git commit`/`push` 的主工作区。
- **GitHub**：`https://github.com/waylondev/weft.git` 的 `main`。
- **Windows 本地**：`D:\Users\Administrator\workspace\weft` —— 主要用于 `adb` 真机安装与截图；不在这里做绕过云端的提交。

另有 `D:\Users\Administrator\workspace\weft-hardening` 是**独立的只读评审 clone**（可能含未提交的他人/旧 agent 改动），**不是同步副本，禁止在其中提交、构建或覆盖**。

每次云端 `push` 成功后，到 Windows 主副本执行 `git fetch origin && git pull --ff-only`，保持三端一致。
多副本出现分叉或未提交改动时：先 `git status`/`git fetch` 核对，以远端为准；**不得擅自 `reset --hard`、`merge`、`force push` 或覆盖用户本地改动**。确需清理/对齐前，先把未推送提交与未跟踪文件用 `git bundle`/复制归档到 `/home/user/weft-dist/branch-backups/`（Windows 侧归档到 `C:\weft-test\` 下），留可回退指针。

### 2.2 分支与提交

- 默认**只在 `main` 上工作**，不主动创建、切换、合并分支或走 PR；用户明确要求分支时才开。
- 非 `main` 分支合并后及时清理；删除含未合并提交的分支前，先 `git bundle` 归档，远端只保留 `main`。
- 提交信息用中文 [Conventional Commits](https://www.conventionalcommits.org/)：`feat` / `fix` / `refactor` / `test` / `docs` / `chore` / `perf` / `build` / `ci`，标题简短，正文说明“为什么改 + 验证了什么”；提交信息里体现验证方式（真机/单测/仅静态），未真机验收要写明原因。
- **一次提交只做一件事**，最小 diff；功能、重构、格式化、文档、依赖升级不混在一个提交。
- `push` 前先 `git fetch` 确认远端无新提交，禁止 `--force` 推 `main`；推送输出中的 token 必须脱敏。
- 不得提交：构建产物（`build/`、`*.apk`、`*.aab`）、本地密钥（`keystore.properties`、`*.jks`、`*.keystore`）、本地 agent 状态目录（如 `.workbuddy/`）、`local.properties`、截图与临时脚本/日志；这些必须在 `.gitignore` 中。

### 2.3 对外动作边界

只改自家可控渠道：仓库内文档、`README`、GitHub Pages（`docs/index.html`）、Releases、仓库 `topics/description`。
**禁止**替用户向第三方做推广：不发 Awesome list 收录申请、不在他人仓库 Discussions/Issue/PR 自荐或贴链接。

---

## 3. 验证与出包门禁

### 3.1 云端自动化（vm，提交前必过）

以 `.github/workflows/ci.yml` 为准，至少本地跑通：

| 目的 | 命令（仓库根执行） |
|---|---|
| 全量单测（KMP `core/*`、`provider/*`、`ai/*` 的 JVM 测试） | `./gradlew allTests` |
| app 单测 | `./gradlew :app:android-tv:testDebugUnitTest` |
| 静态检查（lint error 必须为 0；warning 能修就修，新增 warning 不允许） | `./gradlew :app:android-tv:lintDebug` |
| 编译 debug | `./gradlew :app:android-tv:assembleDebug` |
| 正式发布包（现有正式 keystore，见 `SIGNING.md`） | `./gradlew :app:android-tv:assembleRelease` |

- `./gradlew :app:android-tv:assembleRelease -PweftFastRelease=true` 会跳过 R8 收缩（包约 20MB+），**只能用于快速功能验证，不能作为发布包**；交付/上架包必须是完整 R8 `assembleRelease`（约 3MB）。
- 长构建用工具托管的后台任务或 `setsid ... > /home/user/weft-dist/<name>.log 2>&1 &` 落盘，轮询日志末尾 `BUILD SUCCESSFUL/FAILED` 与退出码；注意共享盘 + 多容器环境下，被回收的后台进程可能残留 Gradle 锁，清理前先用 `lslocks`/POSIX 锁测试确认持有者，**不要误杀其他会话进程**；锁文件绑定 inode，确认持有者不可达且构建已死后可删除对应 `*.lock` 让 Gradle 重建（不删数据文件）。
- 环境跑不了某道门禁时，写清“未执行 + 原因 + 替代验证”，**不许拿历史 CI 绿灯或旧包结果顶替本次改动**。

### 3.2 真机验收（Windows + adb，出包前必做）

- 真机在 Windows 环境通过 `C:\weft-test\platform-tools\adb.exe`（不存在则 `where adb`）连接；先 `adb devices -l` 与 `dumpsys package dev.waylon.weft.tv` 核对设备与版本，**设备上的 `versionCode` 必须等于本次产物**（仅文档提交不改变版本时，注明“APK 未变”）。
- release 包名 `dev.waylon.weft.tv`（不可调试）；debug 包名 `dev.waylon.weft.tv.debug`。正式签名一致时可 `adb install -r` 覆盖安装。
- 标准流程：

```bash
adb devices -l
adb shell dumpsys package dev.waylon.weft.tv | grep -E "versionCode|versionName"
adb install -r <release.apk>
adb shell monkey -p dev.waylon.weft.tv -c android.intent.category.LAUNCHER 1
# 遥控器路径用真实按键事件（不是点屏幕）
adb shell input keyevent KEYCODE_DPAD_UP/DOWN/LEFT/RIGHT
adb shell input keyevent KEYCODE_DPAD_CENTER      # OK
adb shell input keyevent KEYCODE_BACK
adb exec-out screencap -p > <截图>.png
adb logcat -d -s AndroidRuntime:E Weft:V | tail -200
```

- **通用必验清单**：冷启动不白/黑屏且有确定焦点；方向键/OK/BACK 全路径可达，跨行跨区与首尾边界不卡死、不跳排，返回逐级正确；焦点态清晰、滚动后焦点项可见；连续进出页面无重复页/错位/残留弹层或键盘；连续操作约 5 分钟无 ANR/崩溃/内存持续上涨；`AndroidRuntime:E` 无新异常、无敏感日志；杀进程重启与切后台再回前台状态正确；记录设备型号、系统版本、包类型与构建号。
- 手机真机（如 MI 8 SE，横屏 2244×1080）用于功能与焦点冒烟；**电视大屏（1920×1080 / 85 寸）专属项——真实遥控器手感、leanback 启动器、大屏布局、低端盒子性能、overscan——无法在手机验证时，必须在交付说明逐条标注“未在 TV 真机验证”，不得用手机结果冒充 TV 通过**。
- 触摸与遥控器两条输入路径都要覆盖；用 `uiautomator dump` 取控件 bounds 辅助点击与断言，截图存 `C:\weft-test\shots\`。
- 真机不通过立即停止，不得合并/提交“待修”版本；下“无法验收”结论前必须先 `adb devices -l` 并记录实际结果。验收结果要可复现（命令、设备、通过/失败/未验、截图或日志），不能用“看起来没问题”。

### 3.3 每个源 / 每个列表改动的一致性验收维度

新增、修改任何视频源，或改动分区、搜索、排序、详情、播放、错误态时，必须逐项覆盖下列维度；
规则细节（真实分页参数、能力位、文案口径、视觉令牌）以第 1 节的权威文档为准，本清单只保证不遗漏：

> **接入前置（先验证再写代码）**：接入新源或任何新能力（分区 / 分页 / 排序 / 相关推荐 / 搜索 / 登录等）前，必须先用真实请求验证端点、参数与返回结构确实可用，把实测结论（含端点、分页游标、是否真分页、受限/风控情况与实测时间）回写 `docs/pagination-matrix.md`、`docs/provider-contract.md`；接口不支持的能力**不接、不放假入口、不用本地切片/关键词搜索/假数据伪装成上游支持**，也不得为了"先跑通"写死假逻辑或兼容分支。

1. **分区 / 分类**：有真实内容分区就接上游真实分区接口或实测枚举，**禁止用排序榜或关键词搜索伪装成内容分区**；排序是排序、分类是分类。目录型源要有分区配置；上游没有内容分类的源只给真实排序/榜单，不放假“更多”。
2. **分页 / 滚动加载**：严格按 `docs/pagination-matrix.md` 用真实页码/游标；服务端给令牌才翻页，整页零新增、重复 id、上游明确终止即停；固定榜单/一次性清单第一页给全，**禁止本地切片伪造下一页**；到底统一“已经到底了”，不显示总条数；续页失败在列表底部可重试且不吞掉已加载内容。
3. **搜索**：声明 `Capability.SEARCH` 才有入口；单源搜索，作用域跟随当前选中源（不做跨源融合搜索）；搜索分页与空/错态一致；搜索框 `placeholder` 轻标当前源名，搜索页内不放源切换器。
4. **排序 / 筛选**：只暴露上游真实支持的维度；不支持就不渲染控件，不放假排序。**接入前必须用真实请求验证参数名与每个取值确实生效（排序看返回顺序是否单调、筛选看过滤结果是否正确，不能只看 HTTP 200）；当前环境验证不了（如机房 IP 被风控返回空）时，保持控件不暴露，并在 `docs/pagination-matrix.md` 记为“待国内网络/真机复测”，禁止凭经验猜 `sortType` 之类取值。** 可选项集合由源的能力声明（如 `FilterableSearch.supportedSorts`）决定，UI 不得写死全部枚举；排序/筛选为紧凑工具条、按源独立记忆，切换后内容墙回顶，排序刷新失败保留旧结果并把选中态回退到上次成功项。
5. **详情**：封面、标题、指标、动作按钮、相关推荐在所有源上布局一致（共用组件与 `WallGrid` 尺度）；相关推荐只来自官方推荐接口，或**明确基于真实同分类数据**的兜底（不得用关键词搜索结果冒充“官方相关推荐”）；无推荐能力时整块隐藏，不留空白骨架或死按钮。
6. **连播 / 播放结束**：自动连播只在存在真实队列时发生——多 P/选集、直播频道表、或真实相关推荐队列；无队列的单集播完进入明确结束态（重播/返回/手动找相似），**不得黑屏、不得出现假“下一个”**；直播不触发“播完”。
7. **直播 / 播单频道**：M3U/直播容器提供分组 + 频道选择（分组横滑、频道网格、焦点闭环），播放页上下键可在频道队列换台；频道分组名做规范化，未知分组诚实归并。
8. **错误 / 空态 / 加载（每次 API 加载都要有确定反馈）**：任何会发起网络请求的交互——首屏、切分区/切源、搜索、排序/筛选、分页、详情、评论、相关推荐、播放与缓冲——都必须有明确的 `loading → 成功内容 / 空态 / 失败` 反馈，不能让用户面对无反馈空白或“点了没反应”。加载、错误、空态、分页尾部与缓冲提示统一复用公共组件（`StateHost` / `LoadingPane` / `ErrorPane` / `EmptyPane` / `PagedFooter` / `BufferingIndicator`）与 `ContentFailures` 文案，**禁止各页自造转圈、异常块、重试按钮或私有 footer**。**加载态不得阻断当前页面与顶部 chrome**：无旧内容的首屏/换词/切分区在内容区居中加载；改排序/筛选、分页、后台刷新等“已有内容”场景必须保留旧墙与焦点，只用顶部细进度条或墙尾状态提示，禁止用全屏遮罩或整页替换卸掉用户正在看的内容与焦点（用户原话：“只是统一标记 loading 和异常提示，不阻止当前页面”）。**切换源/分区/查询时必须清掉上一上下文的错误、重试与在途过期响应**（首屏与分页 Job 都要纳入代际/取消，旧源晚到的成功/失败/取消写回一律丢弃），旧源（如持续超时的 Internet Archive）的“重试”不得残留在新上下文；重试只作用于当前源当前分区/查询；首屏失败居中重试，已有内容时的刷新失败不占屏、不得与中央异常重复出现两个重试。
9. **源开关与默认值**：每个源在“源管理”有开关。默认开启“国内实测可达且免登录/匿名可用”的源；需用户自备地址的源（M3U 播单、CMS/TVBox 订阅 JSON）默认关，添加成功后自动启用；持续超时/不可用的源默认关但不删除。**默认值只影响从未显式设置过的新装；不得擅自改写用户显式开关；是否为老用户做一次性迁移由用户拍板，迁移必须幂等、可单测**（参考 `docs/product-principles.md` 与既有 `migrate()` 标记字段）。
10. **命名一致**：用户可见的源名称只取自 `VideoProvider.displayName` 这一个事实源（当前口径：B站、A站、PeerTube、Internet Archive、我的播单、订阅源等）；禁止在 UI、角标、筛选 chip、账号行、搜索 placeholder、文案里硬编码别名/缩写（如“哔哩哔哩”与“B站”混用）。`id` 只用于逻辑与持久化。
11. **焦点与遥控器**：单焦点、焦点框可见、显式焦点链；弹层/面板打开落首个可操作项、关闭回触发项；BACK 层级正确且详情返回恢复原分区/原卡片位置；横向源行/分区行可滚动，焦点移到屏外项时自动 `bringIntoView`；所有功能遥控器可达，不依赖鼠标悬停。播放页键位以 `PlayerKeyRouter` 纯状态机为单一事实源（`PlayerKeyRouterTest` 钉住），验收口径见 `docs/regression-matrix.md` FOCUS-04/05/11/14 与 PLAYER-10/12；改键位必须同时改状态机、单测、回归矩阵与真机脚本预期，禁止只改 Compose 焦点或在 UI 层另写一套按键分支。
12. **能力门控与本地统一层**：入口/按钮/模块按能力声明渲染，用不了就隐藏，不放假入口、不设登录墙、不做假数据/假赞/假登录；收藏、历史、下载、设置（条目带 `providerId`）以本地统一层为唯一事实源，云端能力只是可选适配器，不双向同步、不覆盖本地（详见产品准则第 5 节）。

> 每个源接入或改动后，上述维度要能在“JVM 单测（解析/分页/状态机/迁移/合并）+ 真机冒烟 + 必要的电视专项”中被证明；并把实测分页参数、可用性与已废弃端点回写 `docs/pagination-matrix.md`、`docs/provider-contract.md` 与产品准则变更记录。

### 3.4 回归用例库（每轮改动必做）

每轮改动后按 [`docs/regression-matrix.md`](docs/regression-matrix.md) 第 4 节「改动影响面 → 必跑子集矩阵」选择回归范围，真机 / 电视项按其第 2、3 节执行并在第 7 节登记结果（设备、版本、通过 / 失败 / 未验、截图）。修复用户可见 bug 前，先在用例库补一条可复现用例（能自动化就同步补 JVM 单测），再改代码、同路径回归。用例库只维护操作步骤与预期行为，源能力 / 分页参数 / 风控结论仍以 `pagination-matrix.md`、`provider-contract.md` 为唯一事实源，不复制易变事实。

---

## 4. 架构与代码质量

### 4.1 分层与依赖方向（有可执行测试守门）

依赖方向只能是：`app/android-tv` → `ui/*`、`provider/*`、`ai/*`、`core/*`；`provider/*`、`ai/*` → `core/*`；
`ui/*` → `core:model`/`core:provider-api` 与 `ui:design-tokens`，不得反向依赖 `app` 或 `provider`；`core/*` 保持纯 Kotlin。

- `core:analytics` 是当前**唯一登记的 `android.*` 例外**（需要 `Context` 写私有目录），且不得反向依赖任何 `core` 模块；新增 Android 平台能力（如 Keystore 凭证）应走独立 `platform/*` 模块，而不是再开 `core` 例外。
- 依赖边界由 `app/android-tv/src/test/.../ArchitectureBoundaryTest.kt` 扫描 import 强制；违规让单测变红，不得为过测试删断言或随意加例外，例外必须在本节登记并说明理由。
- 新增源 = 新增 `provider/<name>` 模块 + 在 `app/android-tv/di/AppModule.kt` 注册并加入 `ProviderHub`，**不得改动既有源与播放/UI 主流程，也不许出现某源专属的 `if/when` 渗进 `app`/`ui`**。
- **公共交互内核是全源共享的核心资产，不是某源的适配层**：分区/目录、分页与触底加载、搜索与排序、加载/错误/空态、相关推荐、播放控制与缓冲、遥控器焦点链、详情/评论布局，都由 `app`/`ui`/`core` 的公共实现承载，所有源共用同一套行为与视觉；`provider/*` 只负责把上游数据解析成标准领域模型（`FeedPage` / `MediaItem` / `RelatedPage` 等）、返回标准 `ContentFailure`/异常并声明能力位。**禁止按 `providerId` 或源类型在公共 UI、ViewModel、分页/焦点/播放逻辑里写分支，禁止为单个源加兼容/过渡层**（新项目无历史包袱，按最佳实践一次做干净，不写兼容代码）。源间差异只能通过“能力声明 + Provider 接口实现 + 标准分页游标”表达：不支持的能力不渲染入口、没有真分页游标就诚实单批/到底，而不是在公共逻辑里按源打补丁。接一个源若必须改公共组件，先判断是标准契约缺失（应扩展 `core/*-api` 契约并让所有源受益）还是该源在绕过/造假契约，而不是加源专属分支。

分层职责（模块名以 `settings.gradle.kts` 为准，角色不变）：

| 层 | 负责 | 不负责 |
|---|---|---|
| `core/model` | 领域数据、值对象、纯函数（排序/分组/标题规整） | IO、Android、UI 概念 |
| `core/provider-api` | 源能力契约与能力门控声明 | 任何具体源实现 |
| `core/network` | HTTP 客户端、通用请求/重试/头与脱敏 | 业务语义、界面状态 |
| `core/store` | 本机事实源读写、序列化、迁移 | UI 状态、网络请求 |
| `core/playback-api` | 播放编排决策（候选、降级、续播） | 播放器实例、界面控件 |
| `ui/*` | 设计令牌、无状态组件、焦点链原语 | 取数、持久化、按源分支 |
| `app/android-tv` | ViewModel、导航、DI 装配、屏幕组装、平台能力 | 应下沉到 `core` 的领域规则 |

一句话判定：**能在 JVM 上脱离 Android 单测的逻辑，就必须待在 `core/*`；留在 `app` 的只能是“必须碰框架”的那一点。**

### 4.2 状态与数据流

- 单向数据流：`Store/Provider → Repository（core 契约）→ ViewModel（StateFlow<UiState>）→ Composable（纯渲染）→ 事件回到 ViewModel`。
- **事实源只有一个写者**：本地统一层是唯一事实源；远端/云端是可失败、可缺席的适配器，不反向覆盖本地，失败不回滚本地。
- 能力未声明 = 界面不出现（能力门控），不是“出现了再提示暂不支持”；门开着也要能关，新能力必须有“关掉/未配置”时的确定行为，不留半截状态。
- 状态转换写成显式 `sealed` 状态 + 显式分支，不用魔术布尔组合；`when` 覆盖 sealed 类型时不写 `else`，让编译器在新增分支时报错。
- 时间/随机/调度器一律可注入（便于测试）；不搞全局可变单例、隐式线程切换与隐式默认值。现存有状态 `object`（本机使用记录门面、下载队列、按键总线、诊断家族等）是**登记例外、不算合规**：新增有状态对象一律走 Koin `single`，碰到例外模块优先改 `class` + 注入，但不许再添新的；具体例外清单以代码/ADR 为准，不在本文件写死。

### 4.3 薄、DRY、KISS、YAGNI（可执行版）

- 宿主保持“薄”：业务编排、协议解析、能力判断放在对应层；**禁止在 UI/业务层拼装上游不支持的功能**。
- 同一条规则、常量、状态转换只存在一处；同一段逻辑出现第三次才抽（Rule of Three），抽“行为”而非“长得像的代码”；禁止万能 Base 类、万能扩展与重复的分页/错误/焦点逻辑。测试夹具可复用，但断言不隐藏。
- 不为“以后可能要”留钩子、参数、接口（YAGNI）；不写“抽出下载器却不接线”这类无人调用的抽象；新增抽象先回答“去哪一层、谁调用、删了会坏什么”。
- 扩展靠“新增实现 + 装配点一行”，不靠改 `when/if` 分支列表；高层依赖 `core/*-api` 抽象，调用方不 `import` 具体实现（DI 装配点除外）；用组合/参数化/扩展函数复用，不用继承。
- 改动小而聚焦，不借修 bug 顺手重写无关模块、不重排格式化无关文件；一次提交只做一件事。

### 4.4 Kotlin、协程与写盘

- 官方风格：4 空格、单行 ≤120 字符（新代码遵守，不为此重排存量）、表达式体用于单表达式函数。
- 禁止 `!!`、`PlatformType` 隐式非空、`lateinit`（框架要求且局部化除外）、可变全局状态、`GlobalScope`、生产代码 `runBlocking`、`Thread.sleep`、裸 `Executors`、`launch` 后不管生命周期、裸 `println`（领域/数据层用 Kermit，app 诊断走现成 `Diag` 模块）。
- 空安全用 `?.`/`?:`/`requireNotNull`/早返回；`data class` 只用于值语义；用 `value class` 包装标识符/单位；对外集合返回只读视图；领域结果用 `sealed interface` 表达，**不用异常做流程控制**。
- 协程结构化并发、可取消；`suspend` 函数主线程安全，内部 `withContext(dispatcher)` 切 IO/Default；调度器注入，测试用 `StandardTestDispatcher` 且不 `delay` 真实时间。
- UI 状态用 `StateFlow` + `stateIn(viewModelScope, WhileSubscribed(5_000), initial)`；收集用 `collectAsStateWithLifecycle()`；副作用用 `LaunchedEffect`/`DisposableEffect`（键完整），事件用 `Channel`/共享流，不用 `LiveData`。
- 可变状态只在生产者内部（`MutableStateFlow` 私有，对外 `asStateFlow()`）；**读-改-写用 `update { }` 的 CAS**，不要 `value = value.copy(...)` 裸写；跨源/跨分区异步结果必须有代际或取消机制，过期响应不得写状态。
- 持久化走原子替换（临时文件 + `atomicMove`），写盘失败要可感知、不得静默吞掉；进度类高频更新节流落盘、终态强制落一次。初始化/迁移路径只能有一份：`load()` 与懒加载入口必须走同一个“读盘 + 迁移 + 过滤”实现，避免迁移被跳过；同一文件的读-改-写不得混用“持锁整表覆写”与“无锁 CAS”。

### 4.5 Compose 与 TV 焦点

- `Composable` 只渲染：不取数、不写存储、不读全局单例，参数显式传入（状态提升到 ViewModel）；`remember`/`rememberSaveable` 作用域最小，`derivedStateOf` 只包依赖计算；不在 composition 里启动协程或写盘。
- 列表用稳定 `key` 与 `Lazy*`，不在 item 里创建新对象导致无谓重组；状态对象尽量不可变且稳定。
- 视觉值全部来自 `ui/design-tokens`（`WeftColors`/`WeftType`/`WeftDimen`/`WeftMotion`），新增代码禁止裸 `Color(0xFF...)`、零散 `sp/dp`、裸 tween 时长（存量不追溯，改到哪收到哪）。
- **TV 焦点是硬要求**：每个可交互元素的焦点落点显式声明，进入/返回/跨行/跨区都有确定目标，**不依赖系统几何推导**；任何视图切换不得出现“零焦点”或焦点落到不可见元素，返回必须回到来源位置；焦点态可辨（缩放/描边/环境光至少两项变化），不比可交互性更隐晦；焦点链改动同步补/改焦点恢复类单测。
- 图标按钮必须有 `contentDescription`，纯装饰传 `null`，不靠颜色单一维度传达状态；`@Preview` 只放无副作用、可静态构造的示例。
- 焦点动效只用 `graphicsLayer` 缩放等不引发布局重排的手段；焦点体系沿用自建显式焦点链（见 ADR-0003），**不得为引入官方焦点组件而推倒重来**。

### 4.6 错误处理与日志脱敏

- 分层转换：底层抛/返回结构化失败 → 边界一次转换成领域结果 → UI 只消费领域结果；不越层透传异常类型，不把 `e.message` 直接给用户（`message` 只进日志）。
- 领域失败可分类（网络/空数据/解析/权限/未登录/不支持），每类对应一处“人话 + 下一步可做什么”的文案；降级/重试有明确上限与终止条件，禁止重试风暴；不返回空列表冒充成功、不显示黑屏当加载。
- 日志与诊断缓冲、导出文件、用户可见错误里**不得出现完整 URL query、userinfo（`user:pass@`）、token/cookie/sessdata/key 等凭证**；统一用 `core:network` 的 `Sanitize`（`url()`/`text()`）处理后再输出。诊断 HTTP 端口正式包默认关闭，开启时同样只输出脱敏内容。
- 禁止吞异常（`catch (t: Throwable) {}` 是缺陷）；`catch` 后要么处理、要么包装上抛，不得当成功继续。

### 4.7 设计令牌与 UI 风格

- 视觉总原则：**内容驱动的暗场 + 单一强调色 + 焦点动效**；拒绝拟态浮雕、毛玻璃、多色极光等不符合大屏的流行语汇；不堆按钮、不重复模块、不为填满屏幕加内容，低频操作弱视觉。
- **UI 布局/风格/动效语言的较大改造，必须先给方案与基于真实截图的对比，用户拍板后才改视觉代码**；不得直接照搬 Netflix/Apple TV/Google TV 等可能过时的结构，也不得用静态 HTML 原型替代真实界面验证。

### 4.8 依赖与版本治理

- 所有版本只写在 `gradle/libs.versions.toml`，模块 `build.gradle.kts` 禁止出现版本字符串（存量不一次性搬迁，新增/改到的文件必须合规）；用精确版本，不用 `+`/`latest.release`/区间与 `changing` 依赖；只允许 stable，确需 alpha/beta/rc 须先写 ADR 并经用户确认。
- Platform 依赖用 BOM（Compose 走 `compose-bom`）；`api` 只在类型暴露到公共签名时用，否则 `implementation`；同组依赖版本一致（Kotlin 插件、Compose 插件=Kotlin、Ktor、Media3 各自同版本）。
- 不引入第二套做同一件事的库（已有 Ktor 不引 Retrofit、已有 Koin 不引 Hilt）；新依赖先核对许可证可兼容（Apache-2.0 项目，拒绝 GPL/AGPL/不明许可）、维护活跃、Gradle 缓存可获取、KMP 双端可用（`core/*` 用的库必须支持 common）。
- 升级单独提交、不夹带：查官方兼容矩阵（AGP↔Gradle↔Kotlin↔Compose Compiler↔BOM），只改版本目录（必要时 wrapper），跑全量门禁；**AGP/Kotlin/Compose BOM 等大版本升级必须先经用户确认**，API 变更先说明影响面，不顺手重构调用方。
- 不得提交密钥、keystore、口令或本机绝对路径配置；签名口令只走 `keystore.properties` 或 `-P` 参数。

### 4.9 文案

- 同一句用户可见文案只写一次，新增文案与现有中文风格一致、直白可指导下一步。当前仓库为全量中文字面量、`strings.xml` 仅 `app_name`，**不做一次性本地化迁移**；新功能优先把文案集中在所在模块，是否进 `strings.xml` 遵循该模块现状，避免同一功能两种做法。

---

## 5. 测试与 CI

- 纯逻辑（解析映射、分页/去重/判底、状态机、设置迁移、并发合并、脱敏、筛选排序）必须有 JVM 单测，用离线固定样例，不依赖外网；修 bug 先写能复现的测试或可复现的真机步骤，再修复并同路径回归。
- 以下改动必须补测试：默认值/开关与迁移、存储语义与并发写、分页与过期响应丢弃、新 Provider 的解析与能力映射、排序/筛选参数。
- 测试命名说明行为与场景（`returns empty when quota exhausted`，不要 `test1`）；一个测试一个断言主题；不依赖执行顺序、真实时钟/网络/磁盘绝对路径，时钟/调度器/随机源注入；禁止 `Thread.sleep` 等异步；不删测试止血、不 `@Ignore` 真问题（必须说明并留 TODO 指向 issue/ADR）。
- 架构边界、关键纯函数行为由测试固化；新增跨层依赖同步更新 `ArchitectureBoundaryTest`。
- CI（`.github/workflows/ci.yml`）为门禁：`allTests`、app 单测、`lintDebug`、`assembleDebug`/`assembleRelease` 全绿；失败先拉失败步骤日志正文归因，不凭 jobs 列表状态猜。

---

## 6. 安全、隐私与性能

- 最小权限：`AndroidManifest.xml` 只声明必需权限，新增权限在提交说明给理由；**`allowBackup=false` 与 `fullBackupContent=false` 是有意的隐私决策（凭证与使用记录不随系统备份带走，且项目不做备份/恢复），不得为图方便重新打开**。
- 默认不新增明文 HTTP，不得扩大 `usesCleartextTraffic` 适用范围（现有全局放开是历史问题，新代码不要依赖，自建 http M3U/AI 例外需说明）。
- 凭据、会话、用户数据只存私有目录，不落日志、不发第三方；外部调用只发送完成该次请求所必需的数据；依赖只用 `settings.gradle.kts` 声明的仓库，不新增未知仓库。
- 不为“能跑”禁用证书校验、签名校验、lint 安全规则或备份策略；release 必须来自正式签名构建，**不得把 debug 签名产物当发布产物**（keystore 缺失时会静默回退 debug 签名，此时产物只能用于验收，不能发布，CI 需防呆）。
- 主线程零 IO：磁盘、网络、解析、序列化离开主线程，不在 `init`/Composition 里读文件；启动首帧前只做必需初始化，重活延后。
- 大数据集合分批/惰性处理，避免 O(n²) 与重复排序过滤；图片统一走 Coil 与缓存，不自行 `BitmapFactory` 直读大图；流/连接/播放器/观察者在 `DisposableEffect`/`try-finally`/`use` 中释放；不引“只用一次且很大”的依赖。

---

## 7. 文档、版本与发布

- 代码、`README.md`、`docs/index.html`、`docs/provider-contract.md`、`docs/pagination-matrix.md`、`docs/product-principles.md` 必须一致，只保留最新事实；历史记录留在 CHANGELOG/ADR，不读成现状。
- 文档与代码同一次提交：对外行为/能力/默认值变化更新 `product-principles.md` 与 `CHANGELOG.md`；结构/模块/依赖方向变化更新 `README.md` 结构与铁律段并补 ADR；新增源/改源契约更新 `provider-contract.md`；构建测试发布流程变化更新 `README.md` 与 CI；版本升级更新 `CHANGELOG.md`。
- 重大语义或架构决策先写 `docs/adr/`（沿用编号），再改代码；注释写“为什么”，过时注释随代码删除。
- 出包前递增 `app/android-tv/build.gradle.kts` 的 `versionCode`/`versionName`；release 用正式 keystore 签名（见 `SIGNING.md`），`apksigner verify --print-certs` 与 `zipalign -c` 通过，确认 release 不可调试、包名无 `.debug` 后缀、签名证书与上一版一致（否则无法覆盖安装）。
- APK 归档到 `/home/user/weft-dist/`（文件名含版本号与 versionCode），记录字节数与 `sha256`，上传可下载链接；交付时给出本版本验证清单（已真机验证项 / 仅单测项 / 待电视验收项 / 已知后置项）。
- GitHub Release 是否发布、何时发布由用户决定；不主动对外宣传。

---

## 8. 变更纪律

- 最小 diff：只改与目标有关的文件，不重排、不格式化无关文件、不改注释风格；不静默变更范围/方案/对外行为，要变先说明并确认（尤其契约、模块边界、对外配置）。
- 破坏性变更（公共契约、存储格式、导航结构、默认值语义）必须：写 ADR → 提供兼容/迁移方案（幂等、可测）→ 同步测试与文档；弃用走 `@Deprecated("替代方案")` + 迁移期，不直接删公共 API。
- 一次提交只做一件事：重构与功能不混、格式化与逻辑不混、依赖升级不夹带；提交信息遵循第 2.2 节。

---

## 9. 禁止清单（快速扫描，细节以各权威文档为准）

- ❌ 在 `core/*` 引入 `android.*`（唯一例外 `core/analytics`，不得再扩）；为某源/平台在 `app`/`ui` 写特判分支。
- ❌ `GlobalScope`/生产 `runBlocking`/`Thread.sleep`/裸 `Executors`/`!!`；吞异常、空 `catch` 后当成功。
- ❌ 在 Composable 里取数/写存储、写裸颜色/裸 dp/裸 tween；焦点依赖几何推导、改焦点链不补断言。
- ❌ 依赖写死版本/动态版本/alpha·beta·rc/绕开 `libs.versions.toml`；新增 lint 抑制、把 error 降级、删测试或 `@Ignore` 止血。
- ❌ 用搜索/排序伪装内容分区或“官方相关推荐”；本地切片假分页、重复内容凑加载；做跨源融合搜索、跨源自动换源（手动“在其他源搜索”未上线前不得宣传）。
- ❌ 本地假赞/假收藏/假登录/假数据、点了没反应的死按钮；做每源登录、每源多账号、无配置 AI 入口、备份恢复、弹幕屏蔽词等已砍边缘功能。
- ❌ 擅自做未拍板的 UI 视觉大改；引入第二套同职能依赖；擅自重新打开系统备份或扩大明文 HTTP。
- ❌ 提交密钥/产物/本地 agent 状态；`force push`、擅自覆盖远端或他人未提交改动；任何第三方平台对外推广动作。
- ❌ 未真机验收就宣称完成；把 debug 签名包或 `fastRelease` 包当发布包。

---

## 10. 完成定义（DoD）

一次改动只有同时满足下列条件才算完成：

1. 需求/边界已确认，未静默扩缩范围；代码符合第 4 节边界与规范。
2. 新增/修改逻辑有对应测试；`allTests`、app 单测、`lintDebug` 通过（或明确说明被环境阻断的原因与替代验证）。
3. `assembleRelease` 通过（出包时），正式签名、对齐、包名、版本号、`sha256` 与下载链接齐备。
4. 第 3.3 节与本次改动相关的一致性维度已验证；UI/焦点/播放/源类改动经真机安装验收并截图，手机无法覆盖的 TV 专项已显式标注“未验”。
5. 产品准则、契约、分页矩阵、README/官网/CHANGELOG/ADR 等受影响文档已同步，无第二份互相矛盾的事实源。
6. 已在云端 `main` 提交并推送，Windows 主副本已 `pull`，三端一致；提交信息符合规范、一次一意图，无临时文件/产物/密钥。
7. 汇报写清：改了什么、为什么、怎么验证的（命令/设备/截图）、哪些没验证及原因、哪些按决策后置、已知风险；没跑成的验证不得用“应该没问题”顶替。
