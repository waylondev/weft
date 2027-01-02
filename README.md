<img src="docs/img/weft-icon-512.png" width="72" height="72" alt="Weft logo" />

# Weft

**把多个视频源织进一块屏幕。** 电视优先的 Android 播放器：薄宿主 + 可插拔 Provider，
业务逻辑全在纯 Kotlin 层——**接一个新源只加一个模块，UI 一行不改**。同一个 APK 手机也能装。

[English](README.en.md) · 中文

[![Weft 演示](docs/img/demo-preview.gif)](docs/media/weft-demo.mp4)

[![下载最新 APK](https://img.shields.io/badge/%E4%B8%8B%E8%BD%BD%E6%9C%80%E6%96%B0_APK-2ea44f?style=for-the-badge&logo=android&logoColor=white)](https://github.com/waylondev/weft/releases/latest)

[产品主页](https://waylondev.github.io/weft/) ｜ [44 秒实机演示](docs/media/weft-demo.mp4) ｜ Apache-2.0 · minSdk 26

电视上真正不一样的三件事：

- **遥控器：** 每一次按键都有确定落点。焦点链路显式写死（导航 / 行间 / 行内 / 入口落点），可单测，不靠系统几何推导猜。
- **源是插件：** 接一个新源只加一个模块 + `di/AppModule.kt` 一行注册，首页 / 搜索 / 详情 / 播放全站共享，UI 一行不改。
- **数据在本机：** 收藏、历史、离线缓存、本机使用记录都落在本地统一库（私有目录，不上报服务器）；B站云端能力只是可选适配器——登录后收藏会另写一份到 B站默认收藏夹，但不是事实源，不双向同步、不覆盖本地。

装包：Releases 里下 `weft-*-release.apk`，或 `adb install -r weft-<版本>-release.apk`。同一个 APK 手机也能装。

[![ci](https://github.com/waylondev/weft/actions/workflows/ci.yml/badge.svg)](https://github.com/waylondev/weft/actions/workflows/ci.yml)
[![license](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![latest release](https://img.shields.io/github/v/release/waylondev/weft?label=release)](https://github.com/waylondev/weft/releases/latest)

## 不一样在哪

| | 常见做法 | Weft |
|---|---|---|
| 多源 | 每个源一套界面 | 源是插件：一个模块 + 一行注册，首页/搜索/详情/播放全自动共享 |
| 遥控器 | 靠几何推导焦点 | 焦点链路显式写死（导航、行间、行内、入口落点），可单测 |
| 首页 | 九行分区各推一遍 | **源行 + 分区行 + 内容墙**，默认 B站、直接选分区；主动切换回顶，详情返回恢复位置，各分区状态独立 |
| AI | 聊天框直接给片名 | 只做「人话 → 检索词」，内容一律来自真实搜索，编的标题进不了界面 |
| 数据 | 历史收藏上云 | 本地统一库是唯一事实源；B站云端仅作可选适配器，不双向同步、不覆盖本地；AI 只收当次那句话 |

## 能做什么

- **首页**：顶部切换视频源，分区行选推荐 / 热门 / 全站 / 动画 / 影视 / 游戏 / 知识等；能翻页的分区持续加载，固定榜单一次给全并诚实提示到底；看过的回到列表后自动隐藏；续播与「继续观看」在「我的」
- **搜索**：单源搜索（当前源在首页顶部横向源行选择，搜索页内不再放源切换器）；排序 / 筛选在结果区上方紧凑排列，可选项随当前源实测能力变化，切换后回到顶部；滑到底真实分页、去重、不重复凑数；空态只给热搜与最近搜索；不支持的筛选 / 排序自动隐藏
- **播放**：Media3 + 候选地址降级（换码率 / 重试 / DRM 明确拒绝）、断点续播、倍速、清晰度、字幕轨
- **弹幕**：自绘防叠字、字号/透明度/区域可调；长视频分段拉取
- **高能时刻**：端侧按弹幕密度算最热几段，控制条一键跳（纯本地，不依赖 AI）
- **详情 / 直播 / 多 P / UP 合集·系列（详情页点 UP 名进入，仅支持的源显示入口）/ 评论（只读热门·最新）/ 收藏（登录后 B站云端双写）/ 离线缓存 / 源管理**：直播未开播、无码流、网络失败分开说明
- **AI（可选实验）**：一句话片单、长句拆检索词；未配置并启用 AI 时不展示入口，配置页与界面代码保留
- **本机使用记录**（`core/analytics`）：只读订阅本地统一层，记录看过的内容、收藏、搜索词与设置变化，存在私有目录、**不上报任何服务器**；设置页可关、可看最近事件、可导出 JSON、可一键清空。业务代码零埋点（唯一入口是根导航监听 + 旁路订阅）

## 结构

```
app/android-tv     TV 应用（Compose for TV、Media3）
ui/*               设计令牌与焦点 / 卡片 / 行等通用组件
core/*             model / provider 契约 / 网络 / 存储 / 播放编排 / AI 契约 / 本机使用记录
ai/openai          OpenAI 兼容实现（自填地址与密钥，默认关）
provider/*         每个源一个模块
```

三条铁律：`core/*` 不依赖业务与 UI（唯一例外是 `core/analytics`：它是纯 Android 的本机采集模块，
需要 `Context` 才能拿到私有目录与开关，它也不反向依赖任何 core 模块）；`provider/*` 不依赖 UI 与播放实现；
新增源 = 一个模块 + `di/AppModule.kt` 一行。

## 内置源

源是可插拔模块，在 `di/AppModule.kt` 注册；每个源在「源管理」有开关。默认值只影响从未显式设置过的新装，
用户手动开过 / 关过的选择升级后保留，不做擅自迁移。

| 源 | 默认 | 说明 |
|---|---|---|
| B站 | 开 | 首页推荐/热门/全站等分区 + 直播 + 相关推荐、分段弹幕、只读评论、多 P、UP 合集 / 视频系列（匿名 wbi 只读，详情页点 UP 名进作者合集网格，合集与系列共用分页墙并复用分集连播；不做完整作者主页与全部投稿流）；搜索支持综合 / 最多播放 / 最新发布 / 最多弹幕排序；登录后收藏在本地标记与 B站默认收藏夹云端双写（云端失败不回滚本地、不双向同步、不覆盖本地），可点赞，并可选读稍后再看/历史；点赞为登录后的源专属动作；兼容通道未登录最高 720P |
| A站 | 开 | 10 个视频频道（`query/match` 页码真分页，每页 28/29/30 波动）+ 搜索（`pCursor` 真分页，综合排序）+ 固定日/周热榜；HLS 直链；弹幕分页拉全量（高级弹幕不渲染）；多 P 分集（第 n 个 P 走 `/v/ac{稿件号}_{n}` 各自取地址）。匿名搜索的其他排序取值未在国内网络复测前不暴露排序条，不放假选项 |
| PeerTube | 开 | 默认实例 tilvids.com（国内可达、免登录）：热门 + 16 个实测非空内容分类（`categoryOneOf` 真过滤、真分页），sepiasearch 全局搜索与综合 / 最多播放 / 最新发布排序（联邦搜索无弹幕排序），相关推荐用同分类热门兜底并明确标注；无弹幕 |
| 我的播单 | 关 | 自备 M3U 地址（可添加多个），按 `group-title` 分组、频道网格选择、播放页上下换台；添加成功自动启用；不内置任何播单，不对播单内容授权负责 |
| 订阅源 | 关 | 自备标准 CMS / TVBox 订阅 JSON 地址（支持多个地址），添加成功自动启用；社区多仓递归、jar/JS 爬虫站等扩展类型在验证可用后再支持 |
| Internet Archive | 关 | 公开电影 / 档案视频，匿名可搜；国内网络持续超时，默认关闭但不删除，在「源管理」打开后才接通 |

> 演示源（`provider/demo`）仅用于开发与测试，不注册进正式装配。
> 各源真实分页参数、分类 id、排序取值与已废弃端点见 [`docs/pagination-matrix.md`](docs/pagination-matrix.md)；
> 新源必须满足 `AGENTS.md` §3.3 的全源一致性验收（分区 / 翻页 / 搜索 / 排序 / 错误态 / 命名 / 焦点）。

## 构建与测试

```bash
./gradlew allTests                        # 全部 KMP 模块单测
./gradlew :app:android-tv:testDebugUnitTest
./gradlew :app:android-tv:assembleRelease # 需自备 keystore
```

不需要设备就能证明的都在 CI：聚合的部分失败语义、候选降级分类、弹幕分段解析、
AI 意图/片单解析容错、遥控器九键状态机、控制条自动收起、首页与搜索的 ViewModel 行为。
需要设备的只剩"画面与解码性能"。

界面本身也能在没有设备的地方看：`WEFT_SCREENSHOT=1 ./gradlew :app:android-tv:testDebugUnitTest --tests "*ScreenshotTest*"`
会把真实 Compose 组件渲染成 1920×1080 PNG 落到 `build/screenshots/`（Robolectric + Compose UI Test，CI 默认跳过）。

## 文档

- [产品主页](https://waylondev.github.io/weft/) — 一页看完全部能力与取舍（首屏嵌了一条 44 秒的实机界面演示）
- `docs/media/weft-demo.mp4` — 主页那条演示视频；换同名文件即更新，`docs/index.html` 不用改
- `docs/provider-contract.md` — 接新源只看这份
- `docs/bilibili-api-reference.md` — 哔哩哔哩接口速查
- `docs/api-bili-author.md` — UP 合集 / 视频系列接口、分页参数与「全部投稿被风控」的验证结论
- [产品与交互准则](docs/product-principles.md) — 方向、体验一致性与发布回归清单（改动前先读）
- `docs/adr/` — 关键取舍记录

## AI（可选实验能力）

0.64.1 默认不展示 AI 入口，避免给电视用户增加用不上的配置项；AI 检索的配置页与界面代码仍保留在
`ai/openai` 与 `AiScreen`，后续版本会以手机端 / 扫码等更便捷的方式开放。任何 OpenAI 兼容网关都可接入
（OpenAI、DeepSeek、通义、本地 Ollama），且只发送当次输入的那句话（≤200 字），历史、收藏、登录态不外发。

## 关于名字

**weft 是织布机上横穿的那根纬线**：它自己不产生内容，只把一根根线连成一块布。

## 免责声明

- 本项目**不附带任何内容、播单或播放地址**。Provider 只调用所接入平台的公开接口，Weft 是客户端，不是内容服务。
- M3U 播单由用户自行提供，本项目不托管、不授权、不审核任何播单内容。
- 各平台名称、标识与内容归各自权利人所有，请按平台条款与所在地法律使用。

Apache-2.0。
