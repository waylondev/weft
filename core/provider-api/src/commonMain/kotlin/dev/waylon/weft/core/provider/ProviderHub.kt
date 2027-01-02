package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.CommentPage
import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.FeedKeys
import dev.waylon.weft.core.model.FeedSectionRef
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.model.RelatedPage
import dev.waylon.weft.core.model.SubtitleDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 多源聚合。
 *
 * 规则：
 * 1. 任一 provider 失败或超时都不得拖垮整页，失败源直接缺席（错误由上层按源单独提示）。
 * 2. 分区 key 追加 providerId 前缀，避免不同源撞车导致滚动位置串位。
 * 3. 所有并发都有硬超时，超时视为该源不可用，不做无限等待。
 */
class ProviderHub(
    providers: List<VideoProvider>,
    private val enabledIds: () -> Set<String>,
    // 首页是首屏，等不起：单个源超过这个时间就这轮不出现，
    // 上层还有渐进式重试（拿到的分区已经渲染，缺的下一轮补）。
    private val homeTimeoutMs: Long = 12_000,
    // 搜索在移动网络下真要时间：B 站一次搜索回 25–30 KB，
    // 加上取 wbi 密钥，实测 6–10 秒是常态。原来的 10 秒会把"慢"判成"没结果"，
    // 片单页的五组词于是整轮全空、还错说成"这几个词太偏了"。
    private val searchTimeoutMs: Long = 20_000,
    private val resolveTimeoutMs: Long = 8_000,
    private val danmakuTimeoutMs: Long = 8_000,
    private val subtitleTimeoutMs: Long = 10_000,
    // 相关推荐是详情页/连播队列的异步增强，不阻塞详情主体与起播；PeerTube 等国外实例在国内
    // 移动网络下「详情分类 + 同分类列表」两跳偶发超过 7s，放宽到 10s 减少整列超时为空。
    // 真失败/超时仍诚实返回空，不造假推荐。
    private val relatedTimeoutMs: Long = 10_000,
) {

    private val all: List<VideoProvider> = providers

    fun descriptors(): List<ProviderDescriptor> = all.map {
        ProviderDescriptor(it.id, it.displayName, it.capabilities)
    }

    fun active(): List<VideoProvider> {
        val enabled = enabledIds()
        return all.filter { it.id in enabled }
    }

    fun provider(id: String): VideoProvider? = all.firstOrNull { it.id == id }

    /**
     * 支持登录的源。**不看启用开关**：登录态是账号，不是内容源——
     * 用户临时关掉某个源，不该连"我登录过谁"都查不到。
     */
    fun accounts(): List<Pair<String, AccountProvider>> =
        all.mapNotNull { provider -> (provider as? AccountProvider)?.let { provider.id to it } }

    /** 支持「我的库」的源。不做 provider 特判，谁实现了接口谁就有入口。 */
    fun libraries(): List<Pair<VideoProvider, LibraryProvider>> =
        active().mapNotNull { p -> (p as? LibraryProvider)?.let { p to it } }

    fun library(id: String): LibraryProvider? = provider(id) as? LibraryProvider

    /**
     * 分区目录：所有启用源声明自己能给的类别，顺序即展示顺序。
     *
     * 不发网络请求，所以首页可以在"还没有任何内容"时先把类别列出来。
     */
    fun catalog(): List<Triple<VideoProvider, String, FeedSectionRef>> =
        active().flatMap { provider -> provider.catalog().map { Triple(provider, provider.id, it) } }

    /**
     * 分区首屏 / 续页的统一结果。刻意区分三种情况，避免上层把「网络失败」误当成「真空分区」：
     * - [Page]：请求成功，[FeedPage.items] 可能为空（这才是真空分区，可显示空态）；
     * - [Failure]：超时 / 网络 / 上游变更等，[error] 是领域错误，可重试；
     * - [Unsupported]：源不存在 / 被禁用，或不认识这个分区 key（不是网络问题，不该提示"重试网络"）。
     */
    sealed interface SectionResult {
        data class Page(val page: FeedPage) : SectionResult
        data class Failure(val error: Throwable) : SectionResult
        data object Unsupported : SectionResult
    }

    /**
     * 取分区的一页。[open] 由调用方选是"现取"（[VideoProvider.section]）还是"续页"
     * （[VideoProvider.sectionPage]）——两者除了这一步没有别的差别，超时与错误转换只有一份。
     *
     * 取消（[CancellationException]）必须继续上抛，不能被当成一次失败写进状态。
     */
    private suspend fun sectionOutcome(
        providerId: String,
        sectionKey: String,
        page: Int,
        open: suspend (VideoProvider, String, Int) -> FeedPage?,
    ): SectionResult {
        val target = provider(providerId) ?: return SectionResult.Unsupported
        // 界面上的 key 带源前缀（`bili/popular`），回到源里要还原成它自己的分区名。
        val key = FeedKeys.local(sectionKey)
        return try {
            val feed = withProviderTimeout(target, homeTimeoutMs) { open(target, key, page) }
            // section 首屏返回 null 表示源不认识该 key；sectionPage 默认返回空页（非 null）。
            if (feed == null) SectionResult.Unsupported else SectionResult.Page(feed)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            SectionResult.Failure(error)
        }
    }

    /** 现取某个分区的一页（page 从 1 开始），三态结果见 [SectionResult]。 */
    suspend fun section(providerId: String, sectionKey: String, page: Int = 1): SectionResult =
        sectionOutcome(providerId, sectionKey, page) { target, key, at -> target.section(key, at) }

    /** 首页分区续页：失败 / 超时收敛为 [SectionResult.Failure]，由分页尾条决定是否可重试。 */
    suspend fun sectionPage(providerId: String, sectionKey: String, page: Int): SectionResult =
        sectionOutcome(providerId, sectionKey, page) { target, key, at -> target.sectionPage(key, at) }

    /** 界面按能力位决定入口显不显示，不写 provider 特判。 */
    fun supports(providerId: String, capability: Capability): Boolean =
        provider(providerId)?.capabilities?.contains(capability) == true

    /**
     * 首页的「谁先回来先给谁」。
     *
     * 以前是 `awaitAll`：一个源卡到超时（12s），整页就空等 12s，首页等于打不开。
     * 现在每源独立发车、独立超时，谁回来就把当时能给的整页快照发出去。
     *
     * 顺序**固定按 [active] 的声明顺序**，不按到达顺序：
     * 慢源回来后插进它自己的槽位，不会因为"谁先到"把整页重排。
     * 但上层仍要按 key 保持已渲染行的位置（见 HomeViewModel.stableMerge），
     * 否则慢源插在可视区上方时，用户眼睁睁看着内容往下跳。
     *
     * [HomeProgress.failed] 只是本轮的临时状态，不参与缓存，也不当成"这个源坏了"。
     */
    data class HomeProgress(
        val sections: List<FeedSection>,
        /** 本轮没给出内容（超时/抛错）的源 id，用于行级提示。 */
        val failed: List<String>,
        /** 还没回来的源 id。界面据此决定"还要不要等"。 */
        val pending: List<String>,
        val done: Boolean,
    )

    fun homeUpdates(timeoutMs: Long = homeTimeoutMs): Flow<HomeProgress> = channelFlow {
        val providers = active()
        if (providers.isEmpty()) {
            send(HomeProgress(emptyList(), emptyList(), emptyList(), true))
            return@channelFlow
        }
        val events = Channel<Pair<String, List<FeedSection>?>>(Channel.BUFFERED)
        coroutineScope {
            providers.forEach { provider ->
                launch {
                    val sections = try {
                        withTimeoutOrNull(timeoutMs) { provider.home() }
                    } catch (cancel: CancellationException) {
                        // 页面切走要立刻停手，不要把取消翻译成"这个源失败"
                        throw cancel
                    } catch (error: Throwable) {
                        null
                    }
                    // 下游可能已经取消（用户切页），send 会抛关闭异常，这里允许丢弃
                    events.trySend(
                        provider.id to sections?.map { it.copy(key = FeedKeys.scoped(provider.id, it.key)) },
                    )
                }
            }
            launch {
                val arrived = LinkedHashMap<String, List<FeedSection>>()
                val failed = ArrayList<String>()
                val pending = providers.map { it.id }.toMutableSet()
                repeat(providers.size) {
                    val (id, sections) = events.receive()
                    pending -= id
                    if (sections == null) failed += id else arrived[id] = sections
                    send(
                        HomeProgress(
                            sections = providers
                                .flatMap { arrived[it.id].orEmpty() }
                                .filter { it.items.isNotEmpty() },
                            failed = failed.toList(),
                            pending = pending.toList(),
                            done = pending.isEmpty(),
                        ),
                    )
                }
            }
        }
    }

    /** 一次拿全（首屏不需要逐源渲染的场景，比如预热、测试）。 */
    suspend fun home(): List<FeedSection> = homeUpdates().last().sections

    /**
     * 跨源搜索的一页。
     *
     * [hasMore] 为「任一源还有下一页」：源之间条数不同步，取或而不是取与，
     * 否则只要有一个源先到底，整体就提前断掉。
     */
    data class SearchPage(val items: List<MediaItem>, val hasMore: Boolean)

    suspend fun search(query: String, page: Int = 1): List<MediaItem> = searchPaged(query, page).items

    /**
     * 带约束的跨源搜索。
     *
     * 约束只交给**声明支持**的源（[FilterableSearch]）；不支持的源照常参与，只是不认这些条件。
     * 这是刻意的：多源聚合里"某个源不认筛选"不该导致它整个消失——
     * 用户要的是结果，不是一致性。返回结果里谁能筛，看 `FilterableSearch` 实现即可。
     */
    suspend fun searchPaged(query: String, page: Int = 1, filter: SearchFilter = SearchFilter.Default): SearchPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return SearchPage(emptyList(), hasMore = false)
        val targets = active().filter { Capability.SEARCH in it.capabilities }
        if (targets.isEmpty()) return SearchPage(emptyList(), hasMore = false)
        val outcomes = coroutineScope {
            targets
                .map { provider ->
                    async {
                        try {
                            // 必须走 withProviderTimeout：裸 withTimeout 抛的是
                            // TimeoutCancellationException，它是 CancellationException，
                            // 会被下面的 catch 当成"用户取消"往上抛，于是一个源慢 20 秒
                            // 就把整次搜索静默取消，界面只剩"没有找到"（真机复现）。
                            Result.success(
                                withProviderTimeout(provider, searchTimeoutMs) {
                                    if (filter.isDefault) {
                                        provider.search(keyword, page)
                                    } else if (provider is FilterableSearch) {
                                        provider.search(keyword, page, filter)
                                    } else {
                                        provider.search(keyword, page)
                                    }
                                },
                            )
                        } catch (cancel: CancellationException) {
                            // 取消必须继续往上抛：吞掉它会让调用方的取消失效，
                            // 页面切走之后还在后台拼结果
                            throw cancel
                        } catch (error: Throwable) {
                            Result.failure(error)
                        }
                    }
                }
                .awaitAll()
        }
        val pages = outcomes.mapNotNull { it.getOrNull() }
        // 部分源失败：照常返回活着的那些（多源聚合的意义就在这）。
        // 但**全部**都失败时必须抛出去——否则界面会显示"没有结果"，
        // 用户以为是片库里没有，实际是网络断了，这个谎不能撒。
        if (pages.isEmpty()) {
            outcomes.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
        }
        val items = pages
            .flatMap { it.items }
            .distinctBy { it.id.toString() }
        return SearchPage(
            items = items,
            hasMore = pages.any { it.nextPage != null },
        )
    }

    /**
     * 只在指定源内搜索（搜索页选定单个源时走这里）。
     *
     * 与 [searchPaged] 的关键差别：分页游标只属于这一个源，结果条数、翻页和服务端筛选
     * 都与该源一致，不会出现「选了 B站却只看到跨源聚合页里的几条、也翻不到底」。
     * 源未启用、不存在或不支持搜索时返回空页（UI 只列可搜索源，这里是兜底，不抛错）。
     */
    suspend fun searchIn(
        providerId: String,
        query: String,
        page: Int = 1,
        filter: SearchFilter = SearchFilter.Default,
    ): SearchPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return SearchPage(emptyList(), false)
        val provider = active().firstOrNull { it.id == providerId }
            ?.takeIf { Capability.SEARCH in it.capabilities }
            ?: return SearchPage(emptyList(), false)
        val result = withProviderTimeout(provider, searchTimeoutMs) {
            if (filter.isDefault || provider !is FilterableSearch) {
                provider.search(keyword, page)
            } else {
                provider.search(keyword, page, filter)
            }
        }
        return SearchPage(result.items, result.nextPage != null)
    }

    /**
     * 取某个内容的弹幕。不支持弹幕的源返回空，失败也返回空——
     * 弹幕是叠加层，拿不到不能影响播放。
     */
    /**
     * 字幕正文。和弹幕一样是"有就有、没有就算"的附加能力：
     * 源不支持、未登录、解析失败都返回空，绝不影响起播。
     */
    suspend fun subtitles(id: MediaId): List<SubtitleDocument> {
        val provider = provider(id.providerId) as? SubtitleProvider ?: return emptyList()
        return try {
            withTimeout(subtitleTimeoutMs) { provider.subtitles(id) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            emptyList()
        }
    }

    suspend fun danmaku(id: MediaId): List<DanmakuComment> {
        val provider = provider(id.providerId) as? DanmakuProvider ?: return emptyList()
        // 内容级能力门控：源实现了弹幕，但这一条（如直播）不支持时直接空结果，不发请求。
        if (!provider.supports(id)) return emptyList()
        return try {
            withTimeout(danmakuTimeoutMs) { provider.danmaku(id) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            emptyList()
        }
    }

    suspend fun detail(id: MediaId): MediaDetail {
        val provider = provider(id.providerId) ?: throw ProviderError.NotFound("未知源 ${id.providerId}")
        return withProviderTimeout(provider, homeTimeoutMs) { provider.detail(id) }
    }

    suspend fun comments(
        id: MediaId,
        cursor: String? = null,
        sort: CommentSort = CommentSort.Hot,
    ): CommentPage {
        val provider = provider(id.providerId) ?: throw ProviderError.NotFound("未知源 ${id.providerId}")
        return withProviderTimeout(provider, homeTimeoutMs) { provider.comments(id, cursor, sort) }
    }

    /**
     * 相关推荐分页。源**不支持**该能力时返回空页（[RelatedPage.nextPage]=null），这是能力缺失；
     * 网络 / 超时 / 上游异常原样抛出（超时由 [withProviderTimeout] 转成 ProviderError.Timeout），
     * 由调用方区分：首屏失败隐藏整块推荐，翻页失败保留已加载横条并在尾部给重试，
     * 不能把异常吞成空页冒充"已经到底"。
     *
     * 有意不做跨源聚合：相关度只在同一源内部有意义（拿 B 站的相关推荐去混 PeerTube 没有道理）。
     */
    suspend fun relatedPage(id: MediaId, page: Int = 1, limit: Int = 12): RelatedPage {
        val videoProvider = provider(id.providerId) ?: return RelatedPage(emptyList(), null)
        val related = videoProvider as? RelatedProvider ?: return RelatedPage(emptyList(), null)
        return withProviderTimeout(videoProvider, relatedTimeoutMs) {
            related.relatedPage(id, page, limit)
        }
    }

    /**
     * 合集分页。源不支持 [CollectionProvider] 时返回空页（能力缺失；详情页本就不会出现入口）；
     * 网络 / 超时 / 上游异常原样抛出（超时由 [withProviderTimeout] 转成 ProviderError.Timeout），
     * 由调用方区分首屏失败与翻页尾部重试，不吞成空页冒充到底。
     *
     * 合集 id 由详情页携带、providerId 显式传入：合集页是独立路由，不依赖某个 MediaId。
     * 超时复用内容页的 [homeTimeoutMs]（与首页分区 / 评论分页同量级）。
     */
    suspend fun collectionPage(
        providerId: String,
        collectionId: String,
        page: Int = 1,
        limit: Int = 20,
    ): FeedPage {
        val target = provider(providerId) ?: return FeedPage(emptyList(), null)
        val collection = target as? CollectionProvider ?: return FeedPage(emptyList(), null)
        return withProviderTimeout(target, homeTimeoutMs) {
            collection.collectionPage(collectionId, page, limit)
        }
    }

    /**
     * 作者合集 / 系列聚合分页。源不支持 [AuthorCollectionProvider] 时返回空页（能力缺失，
     * 详情页本就不显示作者入口）；网络 / 超时 / 上游异常原样抛出，由调用方区分首屏错误与续页重试，
     * 不吞成空页冒充到底。超时复用内容页的 [homeTimeoutMs]。
     */
    suspend fun authorCollections(
        providerId: String,
        authorId: String,
        page: Int = 1,
        limit: Int = 20,
    ): FeedPage {
        val target = provider(providerId) ?: return FeedPage(emptyList(), null)
        val author = target as? AuthorCollectionProvider ?: return FeedPage(emptyList(), null)
        return withProviderTimeout(target, homeTimeoutMs) {
            author.authorCollections(authorId, page, limit)
        }
    }

    suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec {
        val provider = provider(id.providerId) ?: throw ProviderError.NotFound("未知源 ${id.providerId}")
        return withProviderTimeout(provider, resolveTimeoutMs) { provider.resolve(id, quality) }
    }

    /**
     * 超时必须转换成本模块的错误类型：
     * TimeoutCancellationException 是 CancellationException，直接透出去会被上层当成「协程取消」静默吞掉。
     *
     * 超时文案优先用源声明的 [VideoProvider.timeoutHint]（如订阅地址失效的排查指引）；
     * 公共层不识别具体源、只做透传，缺省为 null 时由 UI 回退通用文案。
     */
    private suspend fun <T> withProviderTimeout(
        provider: VideoProvider,
        timeoutMs: Long,
        block: suspend () -> T,
    ): T =
        try {
            withTimeout(timeoutMs) { block() }
        } catch (e: TimeoutCancellationException) {
            throw ProviderError.Timeout(
                "源 ${provider.id} 响应超过 ${timeoutMs}ms",
                userMessage = provider.timeoutHint,
            )
        }
}
