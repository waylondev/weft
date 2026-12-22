# Weft

**把多个视频源织进一块屏幕。** 一个电视优先的 Android 播放器：薄壳 + 可插拔 Provider，
业务逻辑全在纯 Kotlin 层——**接一个新源只加一个模块，UI 一行不改**。

同一个 APK 也能装到手机上直接用（触屏可用，界面按 TV 尺度设计）。

[![ci](https://github.com/waylondev/weft/actions/workflows/ci.yml/badge.svg)](https://github.com/waylondev/weft/actions/workflows/ci.yml)
[![license](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
![minSdk](https://img.shields.io/badge/minSdk-26-green.svg)

**产品主页：<https://waylondev.github.io/weft/>**

## 它和别的电视播放器不一样在哪

| | 常见做法 | Weft |
|---|---|---|
| 多源 | 每个源一套界面，或者干脆只做一个源 | 源是插件：一个模块 + 一行注册，首页 / 搜索 / 详情 / 播放全部自动共享 |
| 遥控器 | 靠系统焦点推导，按几下就"跳项" | 焦点链路全部显式写死（导航项、行间、行内、入口落点），靠真机日志验证 |
| AI | 聊天框，模型直接给片名 | AI 只做"人话 → 结构化动作"，**内容一律来自真实搜索**，模型编的标题进不了界面 |
| 数据 | 历史 / 收藏上传云端 | 观看记录与收藏只在本机，AI 只收你当次输入的那一句话 |

## 现在能做什么

- **多源聚合首页**：并行请求所有已启用源，单源失败或超时不影响整页；看完的视频不再回到列表
- **跨源搜索**：一次输入合并去重；空态直接给热搜与最近搜索；可按源 / 时长 / 排序筛选，滑到底自动续页
- **一句话片单**（AI，可选）：说个场景 → 拆成几组检索词 → **每组都走真实搜索**，只为搜到东西的那几组出行
- **AI 理解这句话**（AI，可选）：把「给四岁孩子看二十分钟以内的动画」翻成检索词 + 时长上限，失败自动退回原句搜索
- **详情页**：简介、多集 / 多频道、相关推荐，收藏 / 点赞 / 缓存 / 评论四个动作一屏可达
- **播放页**：Media3 + 候选地址降级（解码失败换码率 / 网络抖动重试 / DRM 明确拒绝）、断点续播、倍速、清晰度、字幕轨
- **弹幕**：B 站弹幕自绘（车道防叠字、按帧调度），字号 / 不透明度 / 显示区域可调；长视频分段拉取
- **高能时刻**：端侧按弹幕密度算出最热的几段，控制条一键跳（纯本地，不需要任何 AI 配置）
- **直播**：B 站直播分区进首页，HLS 拉流；未开播 / 无码流 / 网络失败分开说明
- **源管理**：开关、能力标注（首页 / 搜索 / 直播 / 字幕 / 弹幕）、M3U 播单导入

## 装一个试试

到 [Releases](https://github.com/waylondev/weft/releases) 下 `weft-*-release.apk`：

```bash
adb connect <电视IP>:5555
adb install -r weft-0.56.0-release.apk
```

手机直接安装同一个包即可（横屏使用）。

## 内置源

| 源 | 默认 | 说明 |
|---|---|---|
| 哔哩哔哩 | 开 | 五个分区 + 直播 + 相关推荐、分段弹幕、评论、多 P、扫码登录解锁 1080P |
| 我的播单 | 关 | 自己贴 M3U；**不内置任何播单，不对播单内容授权负责** |
| Internet Archive | 关 | 公共领域影片，免 key |
| PeerTube | 关 | 联邦首页 + 跨实例搜索，免 key |

## 结构

```
app/android-tv     TV 应用（Compose for TV 风格、Media3）
ui/*               设计令牌与焦点 / 卡片 / 行等通用组件
core/*             model / provider 契约 / 网络 / 存储 / 播放编排 / AI 契约
ai/openai          OpenAI 兼容实现（用户自填地址与密钥，默认关闭）
provider/*         每个源一个模块
```

三条铁律：`core/*` 不出现 `android.*`；`provider/*` 不依赖 UI 与播放实现；新增源 = 一个模块 + `di/AppModule.kt` 一行。

## 测试

```bash
./gradlew allTests                       # 全部 KMP 模块单测
./gradlew :app:android-tv:testDebugUnitTest
./gradlew :app:android-tv:assembleRelease
```

不需要设备就能证明的一律进 CI：聚合的部分失败语义、候选降级分类、弹幕分段解析、
AI 意图 / 片单解析容错、遥控器九键状态机、控制条自动收起、搜索与播放的 ViewModel 行为。
需要设备的只剩"画面与解码性能"。

## 文档

- [产品主页](https://waylondev.github.io/weft/) — 一页看完全部能力与设计取舍
- `docs/provider-contract.md` — 接新源只看这份
- `docs/bilibili-api-reference.md` — 哔哩哔哩接口速查
- `docs/adr/` — 关键取舍记录

## AI 怎么配

设置 → AI 助手 → 填「接口地址 / 模型 / API Key」→ 打开 → 「测试一次」。
任何 OpenAI 兼容网关都行（OpenAI、DeepSeek、通义、本地 Ollama）。
只发送你当次输入的那一句话（≤200 字），历史、收藏、登录态都不外发；不配置就等于没有这个功能。

## 关于名字

**weft 是织布机上横穿的那根纬线**：它自己不产生内容，只把一根根线连成一块布。

Apache-2.0。
