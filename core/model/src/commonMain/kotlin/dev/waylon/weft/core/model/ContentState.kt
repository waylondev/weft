package dev.waylon.weft.core.model

/**
 * 全源、全列表共用的内容区状态机。
 *
 * 为什么是密封接口而不是 `loading/error/empty` 一堆布尔：
 * 布尔组合允许出现「loading 与 error 同时为真」「既没数据也没错误也没加载」这类非法状态，
 * 各屏只能靠页面里的纯函数反复裁决（首页的 `wallFeedback` 就是这么来的），
 * 接一个新源、新列表就要再写一遍，且很容易把「失败」误判成「空」（真机复现：断网切 B 站
 * 分区却显示「内容没取到」空盒）。状态互斥后，编译器保证分支穷尽，[ContentStates.resolve]
 * 是唯一的优先级裁决，UI 只负责渲染。
 *
 * 边界约定（AGENTS.md §3.3-8、§4.2、§4.6）：
 * - 状态只描述**内容区**，不承载全屏遮罩；顶栏源切换 / 搜索 / 设置 / 返回与已加载内容始终可用。
 * - 失败必须是 [Error] 且带分类 [ContentFailure]，禁止把异常 / 超时吞成 `null` 或空列表冒充成功。
 * - 有旧数据时的后台刷新走 [Refreshing]，不卸载内容墙；整页失败才用 [Error]。
 */
sealed interface ContentState<out T> {

    /** 首屏 / 整区加载，且没有可保留的旧数据：内容区居中 loading（不遮挡 chrome）。 */
    data object Loading : ContentState<Nothing>

    /** 已有旧数据，后台刷新或切换分区：保留旧内容，由 UI 在顶部给细进度条，不拆墙。 */
    data class Refreshing<T>(val data: T) : ContentState<T>

    /** 成功且有数据。 */
    data class Success<T>(val data: T) : ContentState<T>

    /** 上游成功返回、但确实没有内容；[reason] 决定默认空态文案与可选动作。 */
    data class Empty(val reason: EmptyReason = EmptyReason.NoData) : ContentState<Nothing>

    /** 失败且没有可展示的数据；UI 只按 [failure].kind 给图标、文案与动作，不解析技术异常。 */
    data class Error(val failure: ContentFailure) : ContentState<Nothing>
}

/** 空态的语义分类：区分「这儿本来就没有」和「用户还没配置」，两者下一步不同。 */
enum class EmptyReason {
    /** 上游成功但一条都没有：空分区、无搜索结果、空收藏夹等。 */
    NoData,

    /** 用户尚未添加 / 配置该内容（如未导入 M3U 播单、未订阅 JSON）：应引导去配置，而不是反复重试。 */
    Unconfigured,
}

/**
 * 领域失败分类。与 [ProviderError] 一一对应，并补齐「被边界吞成 null」「未知异常」两类兜底，
 * 让 UI 永远能拿到一个可展示、可决定动作的分类结果。新增 [ProviderError] 子类时，
 * [ContentFailures.mapProvider] 的穷尽 `when` 会在编译期提醒这里补映射。
 */
enum class FailureKind {
    Network,
    Timeout,
    AuthRequired,
    RegionBlocked,
    RateLimited,
    NotFound,
    UpstreamChanged,
    Unsupported,

    /** 没有具体异常的不可用（如旧链路把失败吞成 null、源未启用）：可重试。 */
    Unavailable,
    Unknown,
}

/**
 * 错误上的可执行动作。组件只渲染数据里声明的按钮，不认识任何具体源；
 * 页面把 [key] 接到自己的导航（返回 / 登录 / 配置），新源若需要新动作，新增一个 key 即可，
 * 公共组件无需改动。
 */
data class StateAction(
    val key: String,
    val label: String,
    val primary: Boolean = false,
) {
    companion object {
        const val RETRY = "retry"
        const val BACK = "back"
        const val LOGIN = "login"
        const val CONFIGURE = "configure"

        fun retry(label: String = "重试") = StateAction(RETRY, label, primary = true)
        fun back(label: String = "返回") = StateAction(BACK, label)
        fun login(label: String = "去登录") = StateAction(LOGIN, label, primary = true)
        fun configure(label: String = "去配置") = StateAction(CONFIGURE, label, primary = true)
    }
}

/**
 * 面向 UI 的失败结果。[message] 是按 [kind] 统一生成的中文「人话 + 下一步」，
 * 不含上游原文、URL query、token 等技术细节（AGENTS.md §4.6）；技术异常只进日志。
 */
data class ContentFailure(
    val kind: FailureKind,
    val message: String,
    val retryable: Boolean = true,
    /** 主「重试」之外的动作（登录 / 返回 / 配置）；不可重试的错误至少给一个出口动作。 */
    val actions: List<StateAction> = emptyList(),
    /** 限流建议等待毫秒（仅记录，当前不做倒计时）。 */
    val retryAfterMs: Long? = null,
)

/** 全 App 唯一的失败文案来源：同一种失败在首页、搜索、详情、播放页必须是同一句话。 */
object ContentMessages {

    fun of(kind: FailureKind): String = when (kind) {
        FailureKind.Network -> "网络连接失败，检查网络后重试。"
        FailureKind.Timeout -> "内容源响应超时，稍后再试。"
        FailureKind.AuthRequired -> "需要登录后才能查看。"
        FailureKind.RegionBlocked -> "当前地区暂时无法访问该内容。"
        FailureKind.RateLimited -> "请求过于频繁，请稍后再试。"
        FailureKind.NotFound -> "内容不存在或已下架。"
        FailureKind.UpstreamChanged -> "暂时访问不到，请稍后重试。"
        FailureKind.Unsupported -> "当前内容源不支持这个功能。"
        FailureKind.Unavailable -> "内容源暂时没有响应，检查网络后重试。"
        FailureKind.Unknown -> "出了点问题，请稍后重试。"
    }

    fun emptyTitle(reason: EmptyReason): String = when (reason) {
        EmptyReason.NoData -> "这里暂时没有内容"
        EmptyReason.Unconfigured -> "还没有配置内容"
    }

    fun emptyHint(reason: EmptyReason): String = when (reason) {
        EmptyReason.NoData -> "换个分区或关键词看看，或稍后再来。"
        EmptyReason.Unconfigured -> "在「我的 · 源管理」里添加播单或订阅地址后即可观看。"
    }
}

/**
 * 异常 / 空结果 → [ContentFailure] 的唯一映射器（边界一次转换，UI 只消费领域结果）。
 *
 * 平台网络异常（IOException / UnknownHostException / SocketTimeoutException 等）在
 * `core:provider-api` 的超时与容错边界通常已转成 [ProviderError]；这里再按类名兜一层，
 * 保证任何漏网的技术异常都不会把堆栈或英文 message 直接抛给用户，也不会被当成「空」。
 * 类名判断是 KMP common 可用的兜底手段，不引入 `java.io`。
 */
object ContentFailures {

    fun from(error: Throwable?): ContentFailure = when (error) {
        null -> unavailable()
        is ProviderError -> mapProvider(error)
        else -> mapThrowable(error)
    }

    fun unavailable(message: String? = null): ContentFailure = ContentFailure(
        kind = FailureKind.Unavailable,
        message = message ?: ContentMessages.of(FailureKind.Unavailable),
    )

    private fun mapProvider(error: ProviderError): ContentFailure = when (error) {
        is ProviderError.Network -> ContentFailure(
            FailureKind.Network,
            error.userMessage?.takeIf { it.isNotBlank() } ?: ContentMessages.of(FailureKind.Network),
        )
        is ProviderError.Timeout -> ContentFailure(
            FailureKind.Timeout,
            error.userMessage?.takeIf { it.isNotBlank() } ?: ContentMessages.of(FailureKind.Timeout),
        )
        is ProviderError.AuthRequired -> ContentFailure(
            FailureKind.AuthRequired,
            ContentMessages.of(FailureKind.AuthRequired),
            retryable = false,
            actions = listOf(StateAction.login(), StateAction.back()),
        )
        is ProviderError.RegionBlocked -> ContentFailure(
            FailureKind.RegionBlocked,
            ContentMessages.of(FailureKind.RegionBlocked),
            retryable = false,
            actions = listOf(StateAction.back()),
        )
        is ProviderError.RateLimited -> ContentFailure(
            FailureKind.RateLimited,
            ContentMessages.of(FailureKind.RateLimited),
            retryAfterMs = error.retryAfterMs,
        )
        is ProviderError.NotFound -> ContentFailure(
            FailureKind.NotFound,
            ContentMessages.of(FailureKind.NotFound),
            retryable = false,
            actions = listOf(StateAction.back()),
        )
        is ProviderError.UpstreamChanged -> ContentFailure(
            FailureKind.UpstreamChanged,
            // provider 显式给出的业务/中文报错可上 UI（如 B 站 -400 的短 message + 错误码）；
            // 只有可能含 URL 的日志 message 时回退统一文案，不把技术异常原文透给用户。
            error.userMessage?.takeIf { it.isNotBlank() }
                ?: ContentMessages.of(FailureKind.UpstreamChanged),
        )
        is ProviderError.Unsupported -> ContentFailure(
            FailureKind.Unsupported,
            error.userMessage?.takeIf { it.isNotBlank() } ?: ContentMessages.of(FailureKind.Unsupported),
            retryable = false,
            actions = listOf(StateAction.back()),
        )
    }

    private fun mapThrowable(error: Throwable): ContentFailure {
        val name = error::class.simpleName.orEmpty()
        val kind = when {
            name.contains("Timeout") -> FailureKind.Timeout
            name.contains("UnknownHost") ||
                name.contains("ConnectException") ||
                name.contains("SocketTimeout") ||
                name.contains("IOException") -> FailureKind.Network
            else -> FailureKind.Unknown
        }
        return ContentFailure(kind, ContentMessages.of(kind))
    }
}

/**
 * 把各 ViewModel 现有的「是否有数据 / 首屏加载 / 后台刷新 / 失败 / 真空」归约成互斥 [ContentState]。
 *
 * 优先级（与首页历史上真机验证过的 `wallFeedback` 一致，并补上后台刷新保留旧墙）：
 * 1. 有数据：后台刷新=[ContentState.Refreshing]，否则 [ContentState.Success]；此时整页错误不盖墙，
 *    源级弱提示与墙尾分页错误由内容内部承接（非阻断）。
 * 2. 无数据且首屏加载中：[ContentState.Loading]（即使残留旧错误也先显示加载）。
 * 3. 无数据且失败：[ContentState.Error]。
 * 4. 无数据且上游确认空：[ContentState.Empty]。
 * 5. 都不满足的兜底：[ContentState.Loading]，绝不留一块无法操作的空白。
 */
object ContentStates {

    fun <T> resolve(
        data: T?,
        initialLoading: Boolean,
        refreshing: Boolean = false,
        failure: ContentFailure? = null,
        emptyReason: EmptyReason? = null,
    ): ContentState<T> = when {
        data != null ->
            if (refreshing) ContentState.Refreshing(data) else ContentState.Success(data)
        initialLoading -> ContentState.Loading
        failure != null -> ContentState.Error(failure)
        emptyReason != null -> ContentState.Empty(emptyReason)
        else -> ContentState.Loading
    }
}

/**
 * 列表「加载更多」的尾部状态，与首屏 [ContentState] 正交：
 * 首屏错误是整区 [ContentState.Error]，分页失败只在墙尾给可聚焦重试，不吞掉已加载内容。
 */
sealed interface PagedState {
    data object Idle : PagedState
    data object Loading : PagedState
    data class Error(val failure: ContentFailure) : PagedState
    data object End : PagedState
}
