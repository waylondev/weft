# AGENTS.md — Weft 协作与交付门禁

> 给所有 AI agent 与协作者的入口。本文件只写**约束、流程与验收维度**，不写版本号、模块清单、
> 目录树、当前缺陷这类会随一次提交就过期的“快照”；事实一律从仓库对应文件推导（见第 1 节）。
> 同一条规则只在一处维护，本文件通过指针引用既有权威文档，不复制其内容。

---

## 0. 效力顺序

当指令冲突时，按以下顺序执行，且不得用“通用最佳实践”覆盖更高优先级：

1. 用户当次明确指令（含口头拍板的产品决策）。
2. [`docs/product-principles.md`](docs/product-principles.md) —— 产品与交互红线、发布回归清单。
3. 本文件 `AGENTS.md` —— 工程协作、验证、提交与交付门禁。
4. [`docs/adr/`](docs/adr/) 中的架构决策记录。
5. [`README.md`](README.md) / [`README.en.md`](README.en.md) / [`docs/index.html`](docs/index.html) 与其他 `docs/*`。

用户最新决策与旧文档冲突时，以用户最新决策为准，并在同一次改动里回写对应文档（文档不得停留在旧口径）。

---

## 1. 事实从哪读（不要凭记忆写死）

| 想确认的事实 | 权威来源 |
|---|---|
| 模块/依赖坐标、插件、仓库 | `settings.gradle.kts`、`gradle/libs.versions.toml`、各模块 `build.gradle.kts` |
| 编译 SDK、版本号、签名、混淆、包名后缀 | `app/android-tv/build.gradle.kts`、`app/android-tv/src/main/AndroidManifest.xml`、[`SIGNING.md`](SIGNING.md) |
| CI 实际跑哪些任务、JDK/SDK 版本 | `.github/workflows/ci.yml`（命令以它为准，本文件不另立一套） |
| 产品边界、信息架构、搜索/视觉/数据口径、发布清单 | [`docs/product-principles.md`](docs/product-principles.md) |
| 一个源必须实现的接口、错误类型、能力位 | [`docs/provider-contract.md`](docs/provider-contract.md) |
| 每个源的真实分页参数、固定榜单、已废弃端点、实测结论 | [`docs/pagination-matrix.md`](docs/pagination-matrix.md) |
| 架构重大取舍（存储、焦点、候选降级、订阅、B站等） | [`docs/adr/`](docs/adr/) |
| 源接入调研与可用性结论 | `docs/source-expansion-research.md` 等 `docs/` 调研文档 |
| 对外介绍与功能清单 | `README.md`、`docs/index.html`（必须与代码一致，只留最新事实） |

引用其他文档只到“文件名 + 角色”这一层，不引用易变的章节号；被引用文件改名时，同一次提交修复指针。

---

## 2. 协作、分支与三端同步（硬流程）

### 2.1 三端以远端为准

代码有三份副本，**GitHub 远端 `main` 是唯一权威**：

- **云主机 vm**：`/home/user/weft-repo` —— 构建、跑测试、出 APK、`git commit`/`push` 的主工作区。
- **GitHub**：`https://github.com/waylondev/weft.git` 的 `main`。
- **Windows 本地**：`D:\Users\Administrator\workspace\weft` —— 主要用于 `adb` 真机安装与截图；不在这里做绕过云端的提交。

另有 `D:\Users\Administrator\workspace\weft-hardening` 是**独立的只读评审 clone**（可能含未提交的他人/旧 agent 改动），**不是同步副本，禁止在其中提交、构建或覆盖**。

每次在云端 `push` 成功后，到 Windows 主副本执行 `git fetch origin && git pull --ff-only`，保持三端一致。
多副本出现分叉或未提交改动时：先 `git status`/`git fetch` 核对，以远端为准，**不得擅自 `reset --hard`、`merge`、`force push` 或覆盖用户本地改动**；确需清理先说明并留可回退指针（如 `git bundle` 归档）。

### 2.2 分支与提交

- 默认**只在 `main` 上工作**，不主动创建、切换、合并分支；用户明确要求分支时才开。
- 非 `main` 分支合并后及时清理；删除含未合并提交的分支前，先把引用 `git bundle` 归档到
  `/home/user/weft-dist/branch-backups/`，远端只保留 `main`。
- 提交信息用中文 [Conventional Commits](https://www.conventionalcommits.org/)：`feat` / `fix` / `refactor` / `test` / `docs` / `chore` / `perf` / `build`，标题简短，正文说明“为什么改 + 验证了什么”。
- **一次提交只做一件事**，最小 diff；不要把功能、重构、格式化、文档混在一个提交。
- `push` 前先 `git fetch` 确认远端无新提交，禁止 `--force` 推 `main`；推送输出中的 token 必须脱敏。
- 不得提交：构建产物（`build/`、`*.apk`、`*.aab`）、本地密钥（`keystore.properties`、`*.jks`、`*.keystore`）、
  本地 agent 状态目录（如 `.workbuddy/`）、`local.properties`。这些必须在 `.gitignore` 中。

### 2.3 对外动作边界

只改自家可控渠道：仓库内文档、`README`、GitHub Pages（`docs/index.html`）、Releases、仓库 `topics/description`。
**禁止**替用户向第三方做推广：不发 Awesome list 收录申请、不在他人仓库 Discussions/Issue/PR 自荐或贴链接。

---

## 3. 验证与出包门禁

### 3.1 云端自动化（vm，提交前必过）

以 `.github/workflows/ci.yml` 为准，至少本地跑通：

- `./gradlew allTests`（KMP `core/*`、`provider/*`、`ai/*` 的 JVM 测试）
- `./gradlew :app:android-tv:testDebugUnitTest`
- `./gradlew :app:android-tv:lintDebug`（lint error 必须为 0；warning 能修就修，新增 warning 不允许）
- 出正式包：`./gradlew :app:android-tv:assembleRelease`（使用现有正式 keystore，见 `SIGNING.md`）

长构建用脱离会话的方式运行并把日志落盘（如 `setsid nohup ... > /home/user/weft-dist/<name>.log 2>&1 &`），
轮询日志末尾的 `BUILD SUCCESSFUL/FAILED` 与退出码；切换执行环境不会杀掉 `setsid` 进程，但后台 task 句柄可能失效，以日志文件为准。

### 3.2 真机验收（Windows + adb，出包前必做）

- 真机在 Windows 环境通过 `C:\weft-test\platform-tools\adb.exe`（若不存在用 `where adb`）连接；先 `adb devices -l` 与
  `dumpsys package dev.waylon.weft.tv` 核对设备与版本，**设备上的包版本必须等于本次产物**。
- release 包名 `dev.waylon.weft.tv`（不可调试）；debug 包名 `dev.waylon.weft.tv.debug`。正式签名一致时可 `adb install -r` 覆盖安装。
- 手机真机（如 MI 8 SE，横屏 1080×2244）用于功能与焦点冒烟；**电视大屏（1920×1080 / 85 寸）专属项无法在手机验证时，
  必须在交付说明里逐条标注“未在 TV 真机验证”，不得声称已过电视验收**。
- 遥控器/焦点用 `adb shell input keyevent DPAD_*`、`BACK`、`ENTER` 驱动并截图取证（`adb exec-out screencap -p > xxx.png`）；
  触摸与遥控器两条输入路径都要覆盖。
- 环境跑不了某道门禁时，写清“未执行 + 原因 + 替代验证”，**不许拿历史 CI 绿灯或旧包结果顶替本次改动**。

### 3.3 每个源 / 每个列表改动的一致性验收维度

新增、修改任何视频源，或改动分区、搜索、排序、详情、播放、错误态时，必须逐项覆盖下列维度；
规则细节（真实分页参数、能力位、文案口径、视觉令牌）以第 1 节的权威文档为准，本清单只保证不遗漏：

1. **分区 / 分类**：有真实内容分区就接上游真实分区接口或实测枚举，**禁止用排序榜或关键词搜索伪装成内容分区**；
   排序是排序、分类是分类。目录型源要有分区配置；上游没有内容分类的源只给真实排序/榜单，不放假“更多”。
2. **分页 / 滚动加载**：严格按 `docs/pagination-matrix.md` 用真实页码/游标；服务端给令牌才翻页，
   整页零新增、重复 id、上游明确终止即停；固定榜单/一次性清单第一页给全，**禁止本地切片伪造下一页**；
   到底统一“已经到底了”，不显示总条数；续页失败在列表底部可重试且不吞掉已加载内容。
3. **搜索**：声明 `Capability.SEARCH` 才有入口；单源搜索，作用域跟随当前选中源（不做跨源融合搜索）；
   搜索分页与空/错态一致；搜索框 `placeholder` 轻标当前源名，搜索页内不放源切换器。
4. **排序 / 筛选**：只暴露上游真实支持的维度；不支持就不渲染控件，不放假排序。**接入前必须用真实请求验证
   参数名与每个取值确实生效（排序看返回顺序是否单调、筛选看过滤结果是否正确，不能只看 HTTP 200）；
   当前环境验证不了（如机房 IP 被风控返回空）时，保持控件不暴露，并在 `docs/pagination-matrix.md`
   记为“待国内网络/真机复测”，禁止凭经验猜 `sortType` 之类的取值。** 排序/筛选为紧凑工具条、
   按源独立记忆；切换后内容墙回顶；排序刷新失败保留旧结果并把选中态回退到上次成功项（见产品准则）。
   可选项集合由源的能力声明（如 `FilterableSearch.supportedSorts`）决定，UI 不得写死全部枚举。
5. **详情**：封面、标题、指标、动作按钮、相关推荐在所有源上布局一致（共用组件与 `WallGrid` 尺度）；
   相关推荐只来自官方推荐接口，或**明确基于真实同分类数据**的兜底（不得用关键词搜索结果冒充“官方相关推荐”）；
   无推荐能力时整块隐藏，不留空白骨架或死按钮。
6. **连播 / 播放结束**：自动连播只在存在真实队列时发生——多 P/选集、直播频道表、或真实相关推荐队列；
   无队列的单集播完进入明确结束态（重播 / 返回 / 手动找相似），**不得黑屏、不得出现假“下一个”**；直播不触发“播完”。
7. **直播 / 播单频道**：M3U/直播容器提供分组 + 频道选择（分组横滑、频道网格、焦点闭环），
   播放页上下键可在频道队列换台；频道分组名做规范化，未知分组诚实归并。
8. **错误 / 空态 / 加载**：全站统一 `ErrorPane`、空态与底部重试；**切换源时必须清掉上一源的错误、重试与在途过期响应**
   （用请求代际/取消机制丢弃旧源晚到的失败回调），旧源（如持续超时的 Internet Archive）的“重试”不得残留在新源；
   重试只作用于当前源当前分区；首屏失败居中重试，已有内容时的刷新失败不占屏。
9. **源开关与默认值**：每个源在“源管理”有开关。默认开启“国内实测可达且免登录/匿名可用”的源；
   需用户自备地址的源（M3U 播单、CMS/TVBox 订阅 JSON）默认关，添加成功后自动启用；持续超时/不可用的源默认关但不删除。
   默认值只影响从未显式设置过的新装；**不得擅自改写用户显式开关**；是否为老用户做一次性迁移由用户拍板，
   迁移必须幂等、可单测（参考 `docs/product-principles.md` 与既有 `migrate()` 标记字段）。
10. **命名一致**：用户可见的源名称只取自 `VideoProvider.displayName` 这一个事实源
    （当前口径：B站、A站、PeerTube、Internet Archive、我的播单、订阅源等）；禁止在 UI、角标、筛选 chip、
    账号行、搜索 placeholder、文案里硬编码别名/缩写（如“哔哩哔哩”与“B站”混用）。`id` 只用于逻辑与持久化。
11. **焦点与遥控器**：单焦点、焦点框可见、显式焦点链；弹层/面板打开落首个可操作项、关闭回触发项；
    BACK 层级正确且详情返回恢复原分区/原卡片位置；横向源行/分区行可滚动，焦点移到屏外项时自动 `bringIntoView`；
    所有功能遥控器可达，不依赖鼠标悬停。
12. **能力门控与本地统一层**：入口/按钮/模块按能力声明渲染，用不了就隐藏，不放假入口、不设登录墙、不做假数据/假赞/假登录；
    收藏、历史、下载、设置（条目带 `providerId`）以本地统一层为唯一事实源，云端能力只是可选适配器，
    不双向同步、不覆盖本地（详见产品准则第 5 节）。

> 每个源接入或改动后，上述维度要能在“JVM 单测（解析/分页/状态机/迁移/合并）+ 真机冒烟 + 必要的电视专项”中被证明；
> 并把实测分页参数、可用性与已废弃端点回写 `docs/pagination-matrix.md`、`docs/provider-contract.md` 与产品准则变更记录。

---

## 4. 架构与代码质量

### 4.1 分层与依赖方向（有可执行测试守门）

依赖方向只能是：`app/android-tv` → `ui/*`、`provider/*`、`ai/*`、`core/*`；
`provider/*`、`ai/*` → `core/*`（`core:provider-api`、`core:model`、`core:network` 等）；
`ui/*` → `core:model`/`core:provider-api` 与 `ui:design-tokens`，不得反向依赖 `app` 或 `provider`；
`core/*` 保持纯 Kotlin（不依赖 `android.*`/`androidx.*`）。

- `core:analytics` 是当前**唯一登记的 `android.*` 例外**（需要 `Context` 写私有目录），且不得反向依赖任何 `core` 模块；
  新增 Android 平台能力（如 Keystore 凭证）应走独立的 `platform/*` 模块，而不是再开 `core` 例外。
- 依赖边界由 `app/android-tv/src/test/.../ArchitectureBoundaryTest.kt` 扫描 import 强制；违规会让单测变红，不得为了过测试删除断言或随意加例外，例外必须在本节登记并说明理由。
- 新增源 = 新增 `provider/<name>` 模块 + 在 `app/android-tv/di/AppModule.kt` 注册并加入 `ProviderHub`，**不得改动既有源与播放/UI 主流程**。

### 4.2 薄、DRY、KISS、YAGNI

- 宿主保持“薄”：业务编排、协议解析、能力判断放在对应层；**禁止在 UI/业务层拼装上游不支持的功能**。
- 同一条规则、同一个常量、同一套状态转换只存在一处；先找现成实现，再决定是否抽象（Rule of Three），
  禁止万能 Base 类、重复的分页/错误/焦点逻辑。
- 不写“为以后准备”却无人调用的抽象（例如抽出下载器却不接线、预留多套路由）；需要时再重构。
- 改动尽量小且聚焦；不要借修 bug 顺手重写无关模块。

### 4.3 Kotlin、协程与写盘

- 禁止 `!!`（存量例外需在该处注释说明）、`GlobalScope`、裸 `println`（领域/数据层用 Kermit，app 诊断走现成 `Diag` 模块）、
  在主线程做网络/磁盘/大 JSON 序列化。
- 协程作用域受控、可取消；跨源/跨分区的异步结果必须有代际或取消机制，过期响应不得写状态。
- 读-改-写共享状态用锁或 `StateFlow.update { }` 的 CAS；不得在锁内用可能过期的快照整表覆盖
  （历史进度等高频写路径尤其注意 `recordProgress` 与 `stashProgress` 的合并语义）。
- 持久化写入走原子替换（临时文件 + `atomicMove`），写盘失败要可感知、不得静默吞掉；
  进度类高频更新要节流落盘，终态强制落一次。
- 初始化/迁移路径只能有一份：`load()` 与懒加载入口必须走同一个“读盘 + 迁移 + 过滤”实现，避免迁移被跳过。

### 4.4 错误处理与日志脱敏

- Provider 只抛 `ProviderError` 子类型；UI 按错误类型给文案，不解析 `message`，`message` 只进日志。
- 日志、诊断缓冲、导出文件、用户可见错误里**不得出现完整 URL query、userinfo（`user:pass@`）、
  token/cookie/sessdata/key 等凭证**；统一使用 `core:network` 的 `Sanitize`（`url()`/`text()`）处理后再输出。
- 诊断 HTTP 端口正式包默认关闭；开启时同样只输出脱敏内容，且不得暴露可被同网段直接读取的敏感信息。

### 4.5 设计令牌与 UI 风格

- 颜色、字号、间距、圆角、动效时长只使用 `ui/design-tokens`（`WeftColors`/`WeftType`/`WeftDimen`/`WeftMotion`），
  新增代码禁止硬编码 `Color(0x...)`、零散 `sp/dp`（存量不追溯，改到哪收到哪）。
- 视觉总原则：内容驱动的暗场 + 单一强调色 + 焦点动效；拒绝拟态浮雕、毛玻璃、多色极光等不符合大屏的流行语汇；
  不堆按钮、不重复模块、不为填满屏幕加内容，低频操作弱视觉。
- **UI 布局/风格/动效语言的较大改造，必须先给方案与基于真实截图的对比，用户拍板后才改视觉代码**；
  不得直接照搬 Netflix/Apple TV/Google TV 等可能过时的结构，也不得用静态 HTML 原型替代真实界面验证。
- 焦点动效只用 `graphicsLayer` 缩放等不引发布局重排的手段；焦点体系沿用自建显式焦点链（见 ADR-0003），
  不得为引入官方焦点组件而推倒重来。

### 4.6 文案与依赖

- 同一句用户可见文案只写一次；新增文案与现有中文风格一致、直白可指导下一步。
  当前仓库为全量中文字面量、`strings.xml` 仅 `app_name`，**不做一次性本地化迁移**；新模块/新功能优先把文案集中管理，
  是否进 `strings.xml` 遵循所在模块现状，避免同一功能两种做法。
- 依赖版本只写 `gradle/libs.versions.toml`，禁止模块内硬编码版本、动态版本（`+`/`latest.release`）；
  优先官方稳定版，不引入第二套同职能库（沿用 Koin、Ktor、kotlinx.serialization、Coil、Media3 等）。

---

## 5. 测试与 CI

- 纯逻辑（解析映射、分页/去重/判底、状态机、设置迁移、并发合并、脱敏、筛选排序）必须有 JVM 单测，
  用离线固定样例，不依赖外网；修 bug 先写能复现的测试或可复现的真机步骤，再修复并同路径回归。
- 以下改动必须补测试：默认值/开关与迁移、存储语义与并发写、分页与过期响应丢弃、新 Provider 的解析。
- 架构边界、关键纯函数的行为由测试固化；新增跨层依赖要同步更新 `ArchitectureBoundaryTest`。
- CI（`.github/workflows/ci.yml`）为门禁：`allTests`、app 单测、`lintDebug`、`assembleDebug`/`assembleRelease` 全绿；
  失败先拉失败步骤日志正文归因，不凭 jobs 列表状态猜。

---

## 6. 文档、版本与发布

- 代码、`README.md`、`docs/index.html`、`docs/provider-contract.md`、`docs/pagination-matrix.md`、
  `docs/product-principles.md` 必须一致；只保留最新事实，删除过时口径与历史遗留（历史记录可留在变更记录/ADR）。
- 重大语义或架构决策先写 `docs/adr/`（沿用编号），再改代码。
- 出包前递增 `app/android-tv/build.gradle.kts` 的 `versionCode`/`versionName`；
  release 用正式 keystore 签名（见 `SIGNING.md`），`apksigner verify --print-certs` 与 `zipalign -c` 通过，
  确认 release 不可调试、包名无 `.debug` 后缀。
- APK 归档到 `/home/user/weft-dist/`（文件名含版本号与 versionCode），记录字节数与 `sha256`，上传可下载链接；
  交付时给出本版本验证清单（已真机验证项 / 仅单测项 / 待电视验收项 / 已知后置项）。
- GitHub Release 是否发布、何时发布由用户决定；不主动对外宣传。

---

## 7. 禁止清单（汇总，细节以各权威文档为准）

- 不做跨源融合搜索、不做跨源自动匹配换源（手动“在其他源搜索”入口未上线前不得宣传）。
- 不做备份/恢复、弹幕屏蔽词等边缘功能；不做每源登录、每源多账号；不做无配置的 AI 入口。
- 不用搜索/排序伪装内容分区或“官方相关推荐”；不做本地切片假分页、不重复内容凑加载。
- 不做本地假赞、假收藏、假登录、假数据；不提供点了没反应的死按钮。
- 不擅自做未拍板的 UI 视觉大改；不引入第二套同职能依赖、不硬编码版本与设计令牌。
- 不提交密钥/产物/本地 agent 状态；不 `force push`、不擅自覆盖远端或他人未提交改动。
- 不做任何第三方平台的对外推广动作。

---

## 8. 完成定义（DoD）

一次改动只有同时满足以下条件才算完成：

1. 相关单测、`allTests`、`lintDebug`、`assembleRelease`（或明确说明为何跳过）通过；新增逻辑有测试。
2. 第 3.3 节与本次改动相关的一致性维度已验证；UI/焦点/播放/源类改动经真机安装验收并截图，
   无法在手机覆盖的 TV 专项已显式标注。
3. 产品准则、契约、分页矩阵、README/官网等受影响文档已同步，无第二份互相矛盾的事实源。
4. 已在云端 `main` 提交并推送，Windows 主副本已 `pull`，三端一致；提交信息符合规范、一次一意图。
5. 若出包：版本号递增、正式签名、APK + `sha256` + 下载链接与验证清单已交付。
6. 汇报中写清：改了什么、验证了什么（含命令/设备/截图）、哪些没验证及原因、哪些按决策后置。
