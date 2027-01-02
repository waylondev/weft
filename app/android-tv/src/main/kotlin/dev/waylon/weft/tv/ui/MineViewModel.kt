package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.CloudFavoriteProvider
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.HistoryEntry
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.tv.download.DownloadEntry
import dev.waylon.weft.tv.download.OfflineDownloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MineViewModel(
    private val store: WeftStore,
    private val hub: ProviderHub,
) : ViewModel() {

    /** 收藏按来源聚合的筛选项；顺序按最近收藏出现的先后（store 已按 addedAt 倒序）。 */
    data class SourceOption(val id: String, val label: String, val count: Int)

    data class UiState(
        val favorites: List<MediaItem> = emptyList(),
        val history: List<MediaItem> = emptyList(),
        val sourceOptions: List<SourceOption> = emptyList(),
        /** 按 `providerId:mediaId` 索引的观看进度，供缓存卡关联续播位置与「剩余」时间。 */
        val historyByKey: Map<String, HistoryEntry> = emptyMap(),
    )

    /**
     * 顶部账号头像行：没有任何源支持登录时为 null（整块隐藏，不放假入口）。
     * 登录态只看本机凭证是否存在；昵称 / 头像异步用 [AccountProvider.me] 补全，
     * 登录、退出都会让 settings 发射，头像行随之刷新，无需手动通知。
     */
    data class AccountHeader(
        val providerId: String,
        val providerName: String,
        val loggedIn: Boolean,
        val name: String?,
        val avatarUrl: String?,
    )

    val state: StateFlow<UiState> = combine(store.favorites, store.history) { favorites, history ->
        val options = favorites
            .groupBy { it.providerId }
            .map { (providerId, entries) -> SourceOption(providerId, sourceLabel(providerId), entries.size) }
        UiState(
            // 角标显示来源短名：收藏是全源本地数据，卡片上必须看得出出自哪个源。
            favorites = favorites.map { entry ->
                entry.toMediaItem().copy(badge = sourceLabel(entry.providerId))
            },
            history = history.map { it.toMediaItem() },
            sourceOptions = options,
            historyByKey = history.associateBy { it.key },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    /** 离线缓存清单：独立于数据库，直接订阅仓库。 */
    val downloads: StateFlow<List<DownloadEntry>> get() = OfflineDownloads.items

    /**
     * 顶部账号行：只列「当前已启用且支持登录」的源，每个源一行（当前仅哔哩哔哩）。
     * 没有任何可登录源时为空，整块不出现，不放假入口。
     */
    private val _accounts = MutableStateFlow<List<AccountHeader>>(emptyList())
    val accounts: StateFlow<List<AccountHeader>> = _accounts.asStateFlow()

    /** 已拉取过昵称头像的凭证：同一登录态不随设置其它字段变化重复请求。 */
    private val fetchedSessions = HashMap<String, String>()

    /** 离线目录实际占用；仅在清单条目/状态变化时重新统计，不跟随下载进度高频刷盘。 */
    private val _downloadBytes = MutableStateFlow(0L)
    val downloadBytes: StateFlow<Long> = _downloadBytes

    private var lastDownloadSig: String? = null

    /** 收藏单删同步云端失败等就地提示；与详情页 notice 是同一套弱提示。 */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    fun clearNotice() {
        _notice.value = null
    }

    /**
     * 收藏区关于「本地 / 云端」边界的一句说明：仅当存在「已登录且支持云端收藏」的源时非空。
     * 走 [CloudFavoriteProvider] 能力接口 + 登录态动态生成，不写 providerId 分支；
     * 未登录或没有云收藏源时为 null，不展示这层与用户无关的说明。
     */
    private val _cloudFavoriteHint = MutableStateFlow<String?>(null)
    val cloudFavoriteHint: StateFlow<String?> = _cloudFavoriteHint.asStateFlow()

    fun removeDownload(entry: DownloadEntry) = OfflineDownloads.remove(entry.key)

    /** 失败 / 取消的缓存卡片点击重试；不支持离线的分片流由仓库侧直接忽略。 */
    fun retryDownload(entry: DownloadEntry) = OfflineDownloads.retry(entry.key)

    fun clearAllDownloads() {
        OfflineDownloads.clearAll()
        viewModelScope.launch {
            _downloadBytes.value = withContext(Dispatchers.IO) { OfflineDownloads.usedBytes() }
        }
    }

    /** 只清失败 / 不支持 / 已取消条目（含残留分片目录），保留已完成与下载中。 */
    fun clearFailedDownloads() {
        OfflineDownloads.clearFailed()
        viewModelScope.launch {
            _downloadBytes.value = withContext(Dispatchers.IO) { OfflineDownloads.usedBytes() }
        }
    }

    init {
        viewModelScope.launch { store.load() }
        viewModelScope.launch {
            store.settings.collect { settings ->
                val enabled = settings.enabledProviderIds
                // 云端收藏边界说明：只看「已登录 + 实现 CloudFavoriteProvider」，不看源开关。
                // 收藏是全源本地数据，源被关闭后其收藏仍在「我的」里可删，云端取消仍应生效，
                // 因此说明条件必须与 FavoriteCloudSync.sync 的触发条件严格一致。
                // 放在 accounts 提前 return 之前，避免该源不是 AccountProvider 时说明停在旧值。
                val cloudNames = hub.descriptors().mapNotNull { descriptor ->
                    val ready = hub.provider(descriptor.id) is CloudFavoriteProvider &&
                        !settings.providerSessions[descriptor.id].isNullOrBlank()
                    if (ready) descriptor.displayName else null
                }
                _cloudFavoriteHint.value = when {
                    cloudNames.isEmpty() -> null
                    cloudNames.size == 1 ->
                        "删除${cloudNames.first()}收藏会同步取消其云端收藏夹；「清空收藏」仅清本机，不影响云端。"
                    else ->
                        "删除对应源的收藏会同步取消其云端收藏夹；「清空收藏」仅清本机，不影响云端。"
                }
                val pairs = hub.accounts().filter { (providerId, _) -> providerId in enabled }
                if (pairs.isEmpty()) {
                    fetchedSessions.clear()
                    _accounts.value = emptyList()
                    return@collect
                }
                // 先用本机凭证同步占位；昵称头像网络回来再补，避免界面空等，也不抹掉已拿到的资料。
                val previous = _accounts.value.associateBy { it.providerId }
                _accounts.value = pairs.map { (providerId, _) ->
                    val providerName = hub.provider(providerId)?.displayName ?: providerId
                    val session = settings.providerSessions[providerId]
                    val loggedIn = !session.isNullOrBlank()
                    val old = previous[providerId]
                    AccountHeader(
                        providerId = providerId,
                        providerName = providerName,
                        loggedIn = loggedIn,
                        name = if (loggedIn) old?.name else null,
                        avatarUrl = if (loggedIn) old?.avatarUrl else null,
                    )
                }
                pairs.forEach { (providerId, account) ->
                    val session = settings.providerSessions[providerId]
                    if (session.isNullOrBlank()) {
                        fetchedSessions.remove(providerId)
                        return@forEach
                    }
                    if (fetchedSessions[providerId] == session) return@forEach
                    fetchedSessions[providerId] = session
                    val me = runCatching {
                        account.restoreSession(session)
                        account.me()
                    }.getOrNull() ?: return@forEach
                    _accounts.update { list ->
                        list.map { header ->
                            if (header.providerId == providerId && header.loggedIn) {
                                header.copy(
                                    name = me.name.takeIf { it.isNotBlank() },
                                    avatarUrl = me.avatarUrl,
                                )
                            } else {
                                header
                            }
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            OfflineDownloads.items.collect { list ->
                // 进度字节在下载中每 400ms 变一次，但状态始终是 DOWNLOADING；
                // 用 key:state 做签名，只在入队/开始/完成/失败/删除这类结构变化时 walk 目录。
                val sig = list.joinToString("|") { "${it.key}:${it.state}" }
                if (sig != lastDownloadSig) {
                    lastDownloadSig = sig
                    _downloadBytes.value = withContext(Dispatchers.IO) { OfflineDownloads.usedBytes() }
                }
            }
        }
    }

    fun clearHistory() = viewModelScope.launch { store.clearHistory() }

    /**
     * 批量清空只清本机收藏库（收藏是全源混合的本地标记，无法界定各源云端收藏夹的删除范围；
     * B站云端还可能有用户在 B站 App 单独收藏、从未进入 Weft 的条目），因此刻意不同步云端。
     * 单条删除走 [removeFavorite]，会把「取消收藏」同步到对应云端收藏夹。
     */
    fun clearFavorites() = viewModelScope.launch { store.clearFavorites() }

    fun removeHistory(item: MediaItem) =
        viewModelScope.launch { store.removeHistory(item.id.toString()) }

    fun removeFavorite(item: MediaItem) = viewModelScope.launch {
        // 管理页单条删除的语义就是「取消收藏」：用幂等 removeFavorite，重复触发不会把条目加回来；
        // 仅在确实删除时，与详情页心形走同一套云端取消；云端失败不回滚本地，只给弱提示。
        val entry = dev.waylon.weft.core.store.FavoriteEntry(
            providerId = item.id.providerId,
            mediaId = item.id.value,
            title = item.title,
            posterUrl = item.posterUrl,
        )
        if (!store.removeFavorite(entry)) return@launch
        val hint = FavoriteCloudSync.sync(hub, store, item.id, false)
        if (hint != null) _notice.value = hint
    }

    /**
     * 来源名一律取 Provider.displayName，与首页切换器、源管理、搜索框、账号行是同一个名字，
     * 不再维护第二张「短名」表——否则同一个源会在不同页面被叫成两个名字。
     * 未知源（未来新插件）回退 Hub 描述名，再不行用 id，绝不留空。
     */
    private fun sourceLabel(providerId: String): String =
        hub.descriptors().firstOrNull { it.id == providerId }?.displayName
            ?: providerId.uppercase()
}
