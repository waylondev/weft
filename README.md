# Weft

**把多个视频源织进一块屏幕。** Android TV 上的多源播放器：一个薄壳 + 可插拔 Provider，业务逻辑全在纯 Kotlin 层——**换一个源只加一个模块，不动 UI 一行代码**。

[![ci](https://github.com/waylondev/weft/actions/workflows/ci.yml/badge.svg)](https://github.com/waylondev/weft/actions/workflows/ci.yml)
[![license](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
![minSdk](https://img.shields.io/badge/minSdk-26-green.svg)
![compileSdk](https://img.shields.io/badge/compileSdk-37-green.svg)

电视是主目标；同一个 APK 也能装到手机上直接点着用（触屏可用，界面按 TV 尺度设计）。
名字的由来放在文末「关于名字」，与代码无关。

## 现在能做什么

- **多源聚合首页**：并行请求所有已启用源，单源失败或超时不影响整页
- **跨源搜索**：一次输入，合并去重各源结果；空态直接给热搜词与最近搜索，遥控器零按键出内容；结果可按源筛选（每个源标命中数）、按时长/排序筛选（交给服务端，B 站生效），支持分页加载更多
- **详情页**：简介、年份、类型、多集/多频道列表；底部「接着看」相关推荐（B 站，免登录）
- **播放页**：Media3 + 候选地址降级（解码失败→换码率、网络抖动→重试、DRM→明确拒绝）、断点续播、倍速、清晰度切换、字幕轨挂载
- **弹幕**：B 站弹幕（模式 1/4/5），按帧自绘不占 UI 线程、车道防叠字；字号 / 不透明度 / 显示区域可调并持久化；长视频走分段接口（6 分钟一段、最多两小时）
- **直播**：B 站直播分区进首页，HLS 拉流；未开播 / 无码流 / 网络失败三种情况分开说明
- **高能时刻**：端侧按弹幕密度算出三段最热的时刻，控制条上一键跳过去（纯本地，不依赖任何 AI 配置）
- **AI 入口（可选）**：一句话 → 检索词 + 时长约束。要自己填 OpenAI 兼容地址与密钥，默认关闭；未配置或解析超时都退回关键词搜索
- **字幕**：B 站 AI 字幕（需登录）自绘，大字 + 半透明底；内嵌字幕轨仍走播放器
- **连播与手势**：播完自动下一集（可在设置里关），单集播完给明确结束面板；同一 APK 装手机时支持单击显隐控制条、双击播放/暂停、横向拖动进度
- **我的**：收藏与观看记录（本地 JSON，不上云）
- **源管理**：源开关、M3U 播单导入；每个源标注能力（首页 / 搜索 / 直播 / 字幕 / 弹幕）和一句话定位

## 内置源

| 源 | 类型 | 默认 | 说明 |
|---|---|---|---|
| 哔哩哔哩 | 网络 | 开 | 热门 / 全站 / 动画 / 游戏 / 知识五个分区 + 直播 + 相关推荐、分段弹幕、评论、多 P、扫码登录解锁 1080P |
| Weft 演示源 | 内置 | 开 | 公开测试流，覆盖 HLS / DASH / fMP4，装完即可播 |
| Internet Archive | 网络 | 关 | 公共领域影片，免 key；需要能访问 archive.org |
| PeerTube | 网络 | 关 | 联邦式开源视频平台；首页取 tilvids 实例，搜索走 sepiasearch 全局索引，免 key 免登录 |
| 我的播单 | M3U | 关 | 用户自贴 M3U 地址；**Weft 不内置任何播单，不对播单内容授权负责** |

## 快速开始

```bash
# 需要 JDK 21、Android SDK Platform 37
./gradlew :app:android-tv:assembleDebug
# 输出：app/android-tv/build/outputs/apk/debug/android-tv-debug.apk

# 装到电视/盒子
adb connect <电视IP>:5555
adb install -r app/android-tv/build/outputs/apk/release/android-tv-release.apk
```

签名：**仓库里不放 keystore**（私钥入库等于把升级签名的控制权公开）。本地自己生成一份即可：

```bash
keytool -genkeypair -v -keystore keystore/weft-release.jks -alias weft \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -storepass weftweft -keypass weftweft -dname "CN=weft"
```

`keystore/*.jks` 已在 `.gitignore` 中。口令可用 `-PweftStorePassword=... -PweftKeyAlias=... -PweftKeyPassword=...` 覆盖。
没有 keystore 时 release 自动退回 debug 签名，保证任何人 clone 下来都能构建，但这包不能覆盖升级已发布的版本。

### 构建环境

需要 JDK 21 + Android SDK Platform 37。若你的机器走 TLS 中间人代理，请把信任库写进
**你自己**的 `~/.gradle/gradle.properties`，不要写进仓库的 `gradle.properties`：

```properties
systemProp.javax.net.ssl.trustStore=/path/to/truststore.jks
systemProp.javax.net.ssl.trustStorePassword=changeit
```


## 模块

```
app/android-tv        TV 应用（Compose for TV 风格、Media3 播放）
ui/design-tokens      颜色/字号/间距/主题
ui/tv-components      焦点容器、卡片、行、状态页、导航栏
core/model            MediaId / MediaItem / PlaybackSpec / 错误类型
core/provider-api     VideoProvider 契约 + ProviderHub 聚合
core/network          Ktor 出网点（重试、超时、错误映射）
core/store            收藏/历史/设置（文件型 JSON）
core/playback-api     候选编排与失败恢复策略（纯函数）+ 弹幕热点
core/ai-api           AI 契约：意图解析 / 播放问答 / 片单（提示词与解析可离线测）
ai/openai             OpenAI 兼容实现（用户自填地址与密钥，默认关闭）
provider/demo         内置演示源
provider/archive      Internet Archive
provider/playlist     M3U 播单
provider/bilibili     哔哩哔哩（分区、搜索、直播、相关推荐、多 P、弹幕、评论、扫码登录）
provider/peertube     PeerTube（联邦首页、跨实例搜索、HLS 取流）
```

依赖铁律：
1. `core/*` 不允许出现 `android.*`
2. `provider/*` 不允许依赖 UI 与播放实现
3. `feature/ui` 层不直接访问网络与存储
4. 新增一个源 = 新增一个 provider 模块 + 在 `di/AppModule.kt` 注册一行

## 测试与 CI

```bash
./gradlew allTests                                    # 所有 KMP 模块的 JVM 单测
./gradlew :app:android-tv:assembleDebug               # 出包
./gradlew :app:android-tv:lintRelease                 # Android Lint
```

单测 277 条，分三层：

- **能力层**（`core/*`、`provider/*`，纯 Kotlin）：聚合的"部分失败照常、全部失败报错"、
  候选排序与降级分类、M3U 解析、archive.org JSON 映射、WBI 签名、存储往返、
  弹幕分段解析（真实 53KB 夹具）、bvid→aid 解码、直播选流与"未开播"语义、
  相关推荐与热门/搜索/分集/取流的真实夹具、弹幕热点分窗、AI 意图解析容错。
- **界面层**（`app` 的 ViewModel，JVM 上跑，不需要设备）：搜索（AI 只改写输入、
  一次点按一次请求、改档位必重搜、分页去重）、播放（续播不被降级冲掉、
  播完落 0、直播不写进度、精调清晰度真的传下去）、详情（相关推荐失败不拖垮主体）、
  扫码登录四态、评论去重、首页三种空态、源管理与播单。

- **播放页纯逻辑**（`app` 的 `player` 包，JVM 上跑）：遥控器九键状态机 `PlayerKeyRouter`、
  控制条自动收起 `ControlsAutoHide`、控制条按钮表 `PlayerOsd`、字幕面板与选中态 `SubtitlePanel`。
  这一层是从 Compose 里逐块搬出来的——它原本只能"装到盒子上一个个按过去"才能发现问题，
  而电视机不会借给你用，于是没人测。搬出来的版本已经修掉了三处真问题（多轨字幕全打勾、
  返回键两套规则、面板看不见的空档）。

不需要设备就能证明的，一律在 CI 里证明。播放页的玩法判定现在全部是纯函数；需要设备的只剩
"画面本身与解码性能"。

CI（`.github/workflows/ci.yml`）在每次 push / PR 上跑：JDK 21 + SDK 37 → `allTests` → debug 与 release 双包 → 上传 APK 与测试报告。
同一 ref 的旧运行会被自动取消。徽章见页首。

## AI 入口怎么配

设置 → AI 助手 → 填「接口地址 / 模型名 / API Key」→ 打开开关 → 「测试一次」。

- 地址填到 `/v1` 即可，也接受带 `/chat/completions` 的写法；
- 任何 OpenAI 兼容网关都行（OpenAI、DeepSeek、通义、本地 Ollama）；
- 只发送你输入的那一句话（截断 200 字），观看历史 / 收藏 / 登录态都不外发；
- 解析超时 1.5 秒即放弃并回退成按原话搜索，AI 不在链路上时搜索完全不受影响；
- 不配置就等于没有这个功能：相关入口不会出现。

## 文档

- `docs/provider-contract.md` — Provider 契约（接新源只看这份）
- `docs/bilibili-api-reference.md` — 哔哩哔哩接口速查：指纹、WBI、40 条路径、取流参数
- `docs/adr/` — 关键取舍记录

## 关于名字

**weft 是织布机上横穿的那根纬线**：它自己不产生内容，只是把一根根线连成一块布——对应「多个源织进一块屏幕」。

它与作者另一个项目 [loom](https://github.com/waylondev/loom) 只是同源的命名隐喻，**技术上毫无关系**：
loom 是 Go 写的协议 CLI，weft 是 Kotlin 写的 Android TV 应用，两者不共享代码、不共享依赖、不互相引用。

## 分发与签名

正式包用仓库外的 keystore 签名，`keystore/` 已在 `.gitignore` 中排除：

```
keystore/weft-release.jks        # 私钥，务必备份，丢了就不能再覆盖升级
keystore/keystore.properties     # 口令，格式见下
```

```properties
weftStorePassword=...
weftKeyAlias=weft
weftKeyPassword=...
```

构建时 `app/android-tv/build.gradle.kts` 自动读取；也可以用 `-PweftStorePassword=...` 覆盖。
仓库里没有 keystore 时退回 debug 签名——保证任何人都能 `./gradlew assembleRelease` 出一个能装的包，但那个包**不能**用作正式分发（换签名后无法覆盖安装）。

### 分发检查单

1. `./gradlew allTests :app:android-tv:testDebugUnitTest :app:android-tv:lintDebug :app:android-tv:assembleRelease`
2. `apksigner verify --print-certs app/android-tv/build/outputs/apk/release/android-tv-release.apk`
   证书 DN 应为 `CN=Weft`，不是 `CN=Android Debug`。
3. `aapt2 dump badging ... | grep -E "versionName|leanback"`：确认版本号、`leanback-launchable-activity` 存在。
4. 真机：冷启动 → 首页出内容 → 播放 → 弹幕/字幕开关 → 播完连播 → 退出后历史位置正确。
