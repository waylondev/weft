# Provider 契约

一个视频源 = 一个 `VideoProvider` 实现。播放链路只认 `PlaybackSpec`，所以新增源不需要改动 UI 或播放器。

## 1. 接口

```kotlin
interface VideoProvider {
    val id: String                  // 稳定标识，参与 MediaId，发布后不可改
    val displayName: String
    val capabilities: Set<Capability>
    suspend fun home(): List<FeedSection>
    suspend fun search(query: String, page: Int): FeedPage
    suspend fun detail(id: MediaId): MediaDetail
    suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec
    suspend fun auth(): AuthFlow = AuthFlow.None
}
```

## 2. 硬性约定

| 项 | 约定 |
|---|---|
| 标识 | `id` 只允许小写字母与连字符；`MediaId.value` 在同一 `id` 下必须稳定 |
| 首页 | 允许返回空列表，但不要抛异常表达「没内容」；超时由 `ProviderHub` 兜底（8s） |
| 搜索 | `query` 已 trim；不支持搜索的源不要声明 `Capability.SEARCH` |
| 详情 | 必须返回可用 `MediaDetail`；无分集时 `episodes` 留空，播放时用 `id.value` |
| 解析 | `resolve` 至少给 1 条候选，质量降级由播放器做，provider 不做 UI 决策 |
| 超时 | `resolve` 6s 内必须返回，慢源请把重活放缓存 |
| 依赖 | 只允许依赖 `core:model`、`core:provider-api`、`core:network` |
| 日志 | 不打印 token、cookie、完整直链 |

## 3. 数据模型要点

```kotlin
data class PlaybackCandidate(
    val url: String,
    val container: Container,       // PROGRESSIVE / HLS / DASH
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val height: Int? = null,
    val bandwidth: Int? = null,
    val headers: Map<String, String> = emptyMap(),
)
```

- `height` 用于降级排序，能填就填
- `headers` 与 `url` 成对生效（Referer / UA 类防盗链）
- `expiresAtEpochMs` 填了就必须能被重新 `resolve` 覆盖

## 4. 错误

只允许抛 `ProviderError` 的子类型：`AuthRequired` / `RegionBlocked` / `RateLimited` / `NotFound` / `UpstreamChanged` / `Network` / `Timeout` / `Unsupported`。
UI 按类型给文案，**不解析 message**，message 只进日志。

## 5. 接一个新源要做的三件事

1. 新建模块 `provider/<name>`，实现 `VideoProvider`
2. 在 `app/android-tv/di/AppModule.kt` 里 `single { XxxProvider(get()) }`，并加进 `ProviderHub` 的列表
3. 写单测：JSON/HTML 映射用固定样例离线测，不要依赖外网

## 6. 播放侧如何消费

`ProviderHub.resolve()` → `PlaybackPlanner.plan()` → 播放器按顺序尝试：

- 解码失败 / 编码不支持 / 容器不支持 → 换下一条候选
- 网络错误 → 同一条重试一次，再换候选
- DRM → 直接给用户明确提示，不做无效降级
