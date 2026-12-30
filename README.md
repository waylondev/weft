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
- **数据在本机：** 收藏、历史、离线缓存只存本地统一库；B站云端能力只是可选适配器，不双向同步、不覆盖本地。

装包：Releases 里下 `weft-*-release.apk`，或 `adb install -r weft-<版本>-release.apk`。同一个 APK 手机也能装。

[![ci](https://github.com/waylondev/weft/actions/workflows/ci.yml/badge.svg)](https://github.com/waylondev/weft/actions/workflows/ci.yml)
[![license](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![latest release](https://img.shields.io/github/v/release/waylondev/weft?label=release)](https://github.com/waylondev/weft/releases/latest)

## 不一样在哪

| | 常见做法 | Weft |
|---|---|---|
| 多源 | 每个源一套界面 | 源是插件：一个模块 + 一行注册，首页/搜索/详情/播放全自动共享 |
| 遥控器 | 靠几何推导焦点 | 焦点链路显式写死（导航、行间、行内、入口落点），可单测 |
| 首页 | 九行分区各推一遍 | 只两级：**推荐**（真推荐流）/ **热门**（选分区）——首屏只发一个请求 |
| AI | 聊天框直接给片名 | 只做「人话 → 检索词」，内容一律来自真实搜索，编的标题进不了界面 |
| 数据 | 历史收藏上云 | 本地统一库是唯一事实源；B站云端仅作可选适配器，不双向同步、不覆盖本地；AI 只收当次那句话 |

## 能做什么

- **首页**：推荐 / 热门两级；热门按动画·影视·游戏·知识·音乐·生活·全站·直播选分区；看过的回到列表后自动隐藏；续播与「继续观看」在「我的」
- **搜索**：单源搜索（当前源在首页左上角品牌切换器选择）、排序与搜索框同行、滑到底真实分页且不重复凑数；空态给热搜与最近搜索；不支持的筛选 / 排序 / AI 能力自动隐藏
- **播放**：Media3 + 候选地址降级（换码率 / 重试 / DRM 明确拒绝）、断点续播、倍速、清晰度、字幕轨
- **弹幕**：自绘防叠字、字号/透明度/区域可调；长视频分段拉取
- **高能时刻**：端侧按弹幕密度算最热几段，控制条一键跳（纯本地，不依赖 AI）
- **详情 / 直播 / 多 P / 评论 / 收藏 / 离线缓存 / 源管理**：直播未开播、无码流、网络失败分开说明
- **AI（可选）**：一句话片单、长句拆检索词；未配置或未启用时，界面不出现任何 AI 入口

## 结构

```
app/android-tv     TV 应用（Compose for TV、Media3）
ui/*               设计令牌与焦点 / 卡片 / 行等通用组件
core/*             model / provider 契约 / 网络 / 存储 / 播放编排 / AI 契约
ai/openai          OpenAI 兼容实现（自填地址与密钥，默认关）
provider/*         每个源一个模块
```

三条铁律：`core/*` 不出现 `android.*`；`provider/*` 不依赖 UI 与播放实现；新增源 = 一个模块 + `di/AppModule.kt` 一行。

## 内置源

| 源 | 默认 | 说明 |
|---|---|---|
| 哔哩哔哩 | 开 | 首页推荐/热门分区 + 直播 + 相关推荐、分段弹幕、评论、多 P；扫码登录后可在「我的库」浏览该账号的稍后再看、收藏夹、点赞与观看历史；点收藏 / 取消收藏会同时写入 B站默认收藏夹（登录才生效，失败不影响本地，只写不读、不双向同步）；点赞为登录后的源专属动作；未登录播放最高 720P |
| A站 | 开 | 12 个排行分区（每区 10 条，上游不分页）+ 搜索；5 档 HLS 直链；弹幕（分页拉全量、高级弹幕不渲染）；多 P 分集（第 n 个 P 走 `/v/ac{稿件号}_{n}` 各自取地址） |
| 我的播单 | 关 | 自己贴 M3U；不内置任何播单，不对播单内容授权负责 |

装配里只有这三个。演示源、PeerTube、Internet Archive 的模块都还在（`provider/` 下），
实测不稳定或画质不足，需要时在 `di/AppModule.kt` 里加回一行即可。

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
- [产品与交互准则](docs/product-principles.md) — 方向、体验一致性与发布回归清单（改动前先读）
- `docs/adr/` — 关键取舍记录

## AI 怎么配

设置 → AI 助手 → 填「接口地址 / 模型 / API Key」→ 打开 → 「测试一次」。任何 OpenAI 兼容网关都行
（OpenAI、DeepSeek、通义、本地 Ollama）。只发送你当次输入的那句话（≤200 字），历史、收藏、登录态都不外发。

## 关于名字

**weft 是织布机上横穿的那根纬线**：它自己不产生内容，只把一根根线连成一块布。

## 免责声明

- 本项目**不附带任何内容、播单或播放地址**。Provider 只调用所接入平台的公开接口，Weft 是客户端，不是内容服务。
- M3U 播单由用户自行提供，本项目不托管、不授权、不审核任何播单内容。
- 各平台名称、标识与内容归各自权利人所有，请按平台条款与所在地法律使用。

Apache-2.0。
