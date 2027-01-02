package dev.waylon.weft.core.store

import dev.waylon.weft.core.model.Quality
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import kotlin.random.Random

/**
 * 本地状态仓库：收藏、观看进度、设置。
 *
 * 用 JSON 文件而不是数据库：当前数据量在千条以内，读写都是全量，
 * 换取零迁移成本与可直接排查的落盘格式。切 SQLDelight 的触发条件是
 * 「历史超过 5000 条」或「需要按字段查询」，届时只需替换本类实现。
 */
class WeftStore(
    private val root: Path,
    private val nowMs: () -> Long,
    private val fs: FileSystem = FileSystem.SYSTEM,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    },
    /**
     * 仅用于 [FILE_SETTINGS] 的落盘加密（登录会话 / API Key）。为 null 时保持明文，
     * 供纯 JVM 单测与未接入 Keystore 的环境使用；Android 端由 Koin 注入 [dev.waylon.weft.tv.security.AndroidSettingsCipher]。
     */
    private val cipher: SettingsCipher? = null,
) {

    private val mutex = Mutex()
    private val loaded = MutableStateFlow(false)

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    private val _favorites = MutableStateFlow<List<FavoriteEntry>>(emptyList())
    val favorites: StateFlow<List<FavoriteEntry>> = _favorites.asStateFlow()

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val isLoaded: StateFlow<Boolean> = loaded.asStateFlow()

    fun favoriteKeys(): Set<String> = _favorites.value.map { it.key }.toSet()

    /** 登录态写入：value 为空即清除。 */
    suspend fun setProviderSession(providerId: String, value: String?) = updateSettings { settings ->
        val next = if (value.isNullOrBlank()) {
            settings.providerSessions - providerId
        } else {
            settings.providerSessions + (providerId to value)
        }
        settings.copy(providerSessions = next)
    }

    suspend fun load() = mutex.withLock { loadLocked() }

    /**
     * 读盘 + 迁移 + 过滤的唯一实现，调用方必须已持有 [mutex]。
     *
     * [load] 与写操作的懒加载入口 [ensureLoaded] 都走这里：启动 [load] 尚未完成时若先发生写，
     * 旧实现的 ensureLoaded 只读盘不迁移、不过滤，会让一次性迁移与脏历史过滤被永久跳过。
     */
    private suspend fun loadLocked() {
        if (loaded.value) return
        fs.createDirectories(root)
        _history.value = readList<HistoryEntry>(FILE_HISTORY).filter { it.isDisplayable }
        _favorites.value = readList<FavoriteEntry>(FILE_FAVORITES)

        val settingsFile = root / FILE_SETTINGS
        val rawSettings = if (fs.exists(settingsFile)) {
            runCatching { fs.read(settingsFile) { readUtf8() } }.getOrNull()
        } else {
            null
        }

        // 旧版本是明文 JSON；新版本密文带 [ENC_PREFIX]。明文在首次加载后立即加密回写（一次性迁移）。
        var plaintextOnDisk = false
        val loadedSettings = when {
            rawSettings == null -> null
            rawSettings.startsWith(ENC_PREFIX) ->
                decryptSettings(rawSettings.removePrefix(ENC_PREFIX), settingsFile)
            else -> {
                plaintextOnDisk = true
                runCatching { json.decodeFromString<AppSettings>(rawSettings) }.getOrNull()
            }
        }

        val migrated = migrate(loadedSettings ?: AppSettings())
        _settings.value = migrated
        if (migrated != loadedSettings || (plaintextOnDisk && cipher != null)) {
            write(FILE_SETTINGS, migrated)
        }
        loaded.value = true
    }

    /**
     * 解密设置文件。密钥丢失 / 密文损坏时不能让整个仓库崩溃，也不能让随后的写入静默覆盖
     * 唯一一份密文：先把原文件移到带时间戳的备份保留现场，再按「无设置」启动（随后写入新文件）。
     */
    private fun decryptSettings(encoded: String, file: Path): AppSettings? {
        val activeCipher = cipher ?: return backupUnreadable(file)
        return try {
            json.decodeFromString<AppSettings>(activeCipher.decrypt(encoded))
        } catch (t: Throwable) {
            println("WeftStore: settings.json 解密失败，保留原文件后按默认设置启动: ${t::class.simpleName}: ${t.message}")
            backupUnreadable(file)
        }
    }

    private fun backupUnreadable(file: Path): AppSettings? {
        try {
            fs.atomicMove(file, root / "$FILE_SETTINGS.unreadable-${nowMs()}-${Random.nextLong().toString(36)}")
        } catch (t: Throwable) {
            println("WeftStore: 备份无法解密的 settings.json 失败: ${t::class.simpleName}: ${t.message}")
        }
        return null
    }

    /**
     * 设置迁移。只在「语义变了」的时候动手，版本号不单独记——用 AppSettings 里的
     * 一次性标记字段代替，省掉一套 schema 版本表。
     *
     * 0.50：老版本把 demo 演示源写在默认启用集里，所以老用户的设置文件里存着
     * providerEnabled["demo"]=true。改了默认值不会覆盖已存值，演示片会继续赖在首页。
     * 这里一次性把它关掉；用户若真要用（断网查播放链路），在源管理里一键再开。
     */
    private fun migrate(settings: AppSettings): AppSettings {
        var next = settings
        // 弹幕区默认从 62% 屏高收到 45%：旧默认值会把字幕和正文压掉半屏，
        // 老用户存的是 0.62，不迁移的话装上新版看到的还是老样子。
        if (!next.danmakuAreaTuned) {
            next = next.copy(danmakuAreaRatio = 0.45f, danmakuAreaTuned = true)
        }
        if (!next.demoSourcePurged) {
            next = next.copy(
                providerEnabled = next.providerEnabled + ("demo" to false),
                demoSourcePurged = true,
            )
        }
        return next
    }

    /** 记录进度；同一内容的旧记录会被覆盖并顶到最前。 */
    suspend fun recordProgress(entry: HistoryEntry) = mutate {
        // 与 [stashProgress] 一样走 StateFlow.update 的 CAS：本协程在锁内读到的快照可能早于
        // 一次无锁 stash，若用整表赋值会把刚 stash 的进度覆盖回去（快速换台时旧进度回滚）。
        _history.update { foldHistory(it, entry.copy(updatedAt = nowMs())) }
        write(FILE_HISTORY, _history.value)
    }

    /**
     * 仅同步更新内存历史（不写盘、不挂起）。
     *
     * 播放页换台的同一调用栈里就要用最新进度构造新请求（UP 切回上一个视频时从断点起播），
     * 不能等 [recordProgress] 的 IO 协程调度；磁盘持久化仍由随后的 [recordProgress] 完成，
     * 两者经 [foldHistory] 幂等合并。[MutableStateFlow.update] 为 CAS，与并发写盘不会互相覆盖。
     */
    fun stashProgress(entry: HistoryEntry) {
        _history.update { foldHistory(it, entry.copy(updatedAt = nowMs())) }
    }

    private fun foldHistory(current: List<HistoryEntry>, stamped: HistoryEntry): List<HistoryEntry> =
        (listOf(stamped) + current.filterNot { it.key == stamped.key })
            .filter { it.isDisplayable }
            .take(MAX_HISTORY)

    suspend fun progressOf(key: String): HistoryEntry? = _history.value.firstOrNull { it.key == key }

    suspend fun removeHistory(key: String) = mutate {
        val next = _history.value.filterNot { it.key == key }
        _history.value = next
        write(FILE_HISTORY, next)
    }

    /**
     * 记一条搜索词：去重（忽略大小写）后置顶，超出上限的旧词丢弃。
     * 空串与纯空白不记账，避免用户按了空格就污染列表。
     */
    suspend fun pushRecentSearch(query: String) = updateSettings { settings ->
        val keyword = query.trim()
        if (keyword.isEmpty()) {
            settings
        } else {
            val rest = settings.recentSearches.filterNot { it.equals(keyword, ignoreCase = true) }
            settings.copy(
                recentSearches = (listOf(keyword) + rest).take(AppSettings.RECENT_SEARCH_LIMIT),
            )
        }
    }

    suspend fun removeRecentSearch(query: String) = updateSettings { settings ->
        settings.copy(recentSearches = settings.recentSearches.filterNot { it == query })
    }

    suspend fun clearRecentSearches() = updateSettings { it.copy(recentSearches = emptyList()) }

    suspend fun setDanmakuEnabled(enabled: Boolean) = updateSettings { it.copy(danmakuEnabled = enabled) }

    suspend fun setDanmakuFontScale(scale: Float) = updateSettings { it.copy(danmakuFontScale = scale) }

    suspend fun setDanmakuOpacity(opacity: Float) = updateSettings { it.copy(danmakuOpacity = opacity) }

    suspend fun setDanmakuAreaRatio(ratio: Float) = updateSettings { it.copy(danmakuAreaRatio = ratio) }

    suspend fun setPlaybackSpeed(speed: Float) = updateSettings { it.copy(playbackSpeed = speed) }

    /** 记住搜索范围（全部源或某个源）；传 null 回到全部。 */
    suspend fun setSearchScope(providerId: String?) =
        updateSettings { it.copy(searchScopeProvider = providerId) }

    suspend fun clearHistory() = mutate {
        _history.value = emptyList()
        write(FILE_HISTORY, emptyList<HistoryEntry>())
    }

    suspend fun toggleFavorite(entry: FavoriteEntry): Boolean = mutateReturning {
        val exists = _favorites.value.any { it.key == entry.key }
        val next = if (exists) {
            _favorites.value.filterNot { it.key == entry.key }
        } else {
            listOf(entry.copy(addedAt = nowMs())) + _favorites.value
        }
        _favorites.value = next
        write(FILE_FAVORITES, next)
        !exists
    }

    /**
     * 幂等删除收藏（「我的」管理页单条删除专用）：仅当条目存在时移除并返回 true；
     * 不存在（重复点击 / 状态滞后 / 并发二次触发）时返回 false，**绝不重新添加**。
     *
     * 不能用 [toggleFavorite] 做删除：它对不存在的 key 会执行新增并返回 true，
     * 重复触发会把刚删掉的收藏加回来，还会让云端同步误发一次「收藏」。
     */
    suspend fun removeFavorite(entry: FavoriteEntry): Boolean = mutateReturning {
        val exists = _favorites.value.any { it.key == entry.key }
        if (!exists) return@mutateReturning false
        val next = _favorites.value.filterNot { it.key == entry.key }
        _favorites.value = next
        write(FILE_FAVORITES, next)
        true
    }

    /** 清空本机收藏。收藏只是几百字节的标记，不做定时清理，只由用户手动清空。 */
    suspend fun clearFavorites() = mutate {
        _favorites.value = emptyList()
        write(FILE_FAVORITES, emptyList<FavoriteEntry>())
    }

    /** AI 配置变更。单独一个入口，避免每个字段的 setter 长成一排。 */
    suspend fun setAi(transform: (AiSettings) -> AiSettings) = updateSettings { settings ->
        settings.copy(ai = transform(settings.ai))
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) = mutate {
        val next = transform(_settings.value)
        _settings.value = next
        write(FILE_SETTINGS, next)
    }

    suspend fun setProviderEnabled(providerId: String, enabled: Boolean) = updateSettings {
        it.copy(providerEnabled = it.providerEnabled + (providerId to enabled))
    }

    suspend fun addPlaylist(name: String, url: String): PlaylistConfig = mutateReturning {
        val config = PlaylistConfig(
            id = "pl-" + Random.nextLong(1_000_000).toString(36),
            name = name.ifBlank { displayNameFor(url) },
            url = url.trim(),
        )
        val next = _settings.value.copy(playlists = _settings.value.playlists + config)
        _settings.value = next
        write(FILE_SETTINGS, next)
        config
    }

    /** 播单默认名取主机名（可带一级路径），比裸 URL 更适合当标题。 */
    private fun displayNameFor(url: String): String {
        val withoutScheme = url.substringAfter("://", url)
        val host = withoutScheme.substringBefore('/')
        val tail = withoutScheme.substringAfter('/', "").trim('/').substringBefore('/')
        val base = if (tail.isBlank()) host else "$host/$tail"
        return base.take(32).ifBlank { url.take(24) }
    }

    suspend fun removePlaylist(id: String) = updateSettings {
        it.copy(playlists = it.playlists.filterNot { config -> config.id == id })
    }

    /**
     * 加一条订阅源。[kind] 由界面按地址后缀判断（`.json` 视为 TVBox 订阅，其余按 CMS 接口），
     * 名字不填就取主机名，和播单一致。
     */
    suspend fun addSubscription(url: String, kind: String = "CMS"): SubscriptionConfig = mutateReturning {
        val config = SubscriptionConfig(
            id = "sub-" + Random.nextLong(1_000_000).toString(36),
            name = displayNameFor(url),
            url = url.trim(),
            kind = kind,
        )
        val next = _settings.value.copy(subscriptions = _settings.value.subscriptions + config)
        _settings.value = next
        write(FILE_SETTINGS, next)
        config
    }

    suspend fun removeSubscription(id: String) = updateSettings {
        it.copy(subscriptions = it.subscriptions.filterNot { config -> config.id == id })
    }

    /**
     * 运行时嗅探校正订阅类型：添加时只能按 URL 后缀猜测（无 `.json` 记为 `CMS`），
     * 首次加载发现响应其实是 TVBox 配置后，把持久化类型改成 `TVBOX`，使冷启动直接走聚合分支。
     * 只改类型，不动 URL / 名称 / 启用状态；条目不存在时静默无操作。
     */
    suspend fun updateSubscriptionKind(id: String, kind: String) = updateSettings { settings ->
        settings.copy(
            subscriptions = settings.subscriptions.map { config ->
                if (config.id == id) config.copy(kind = kind) else config
            },
        )
    }

    /**
     * 写操作一律跑在 [NonCancellable] 里。
     *
     * 起因是一个真机问题：播放页把弹幕开关的落盘放在 PlayerViewModel 的 viewModelScope 里，
     * 用户点完开关紧接着按返回，VM 一清空协程就被取消，写了一半——
     * 表现成"当场开着，下一次进视频又自己关了"。设置这类副作用不能随调用方生命周期陪葬。
     */
    private suspend fun mutate(block: suspend () -> Unit) {
        withContext(NonCancellable) { mutex.withLock { ensureLoaded(); block() } }
    }

    private suspend fun <T> mutateReturning(block: suspend () -> T): T =
        withContext(NonCancellable) { mutex.withLock { ensureLoaded(); block() } }

    private suspend fun ensureLoaded() = loadLocked()

    private inline fun <reified T> readList(name: String): List<T> = read<List<T>>(name) ?: emptyList()

    private inline fun <reified T> read(name: String): T? {
        val path = root / name
        if (!fs.exists(path)) return null
        return runCatching { json.decodeFromString<T>(fs.read(path) { readUtf8() }) }.getOrNull()
    }

    private inline fun <reified T> write(name: String, value: T) {
        val target = root / name
        val tmp = root / "$name.tmp"
        try {
            val jsonText = json.encodeToString(value)
            // 仅设置文件含登录会话 / API Key，做落盘加密；历史、收藏是普通本地数据，保持明文与高频读写简单。
            val activeCipher = cipher
            val payload = if (name == FILE_SETTINGS && activeCipher != null) {
                runCatching { ENC_PREFIX + activeCipher.encrypt(jsonText) }
                    .onFailure {
                        // Keystore 暂时不可用等：本次降级明文写盘，保证设置不丢；下次启动检测到明文会重新加密。
                        println("WeftStore: settings.json 加密失败，本次降级明文落盘: ${it::class.simpleName}: ${it.message}")
                    }
                    .getOrDefault(jsonText)
            } else {
                jsonText
            }
            fs.write(tmp) { writeUtf8(payload) }
            fs.atomicMove(tmp, target)
        } catch (t: Throwable) {
            println("WeftStore: 写入 $name 失败 ${t::class.simpleName}: ${t.message}")
            throw t
        }
    }

    internal companion object {
        const val FILE_HISTORY = "history.json"
        const val FILE_FAVORITES = "favorites.json"
        const val FILE_SETTINGS = "settings.json"

        /** 密文设置文件的版本魔数前缀；明文 JSON 以 '{' 开头，二者可无歧义区分。 */
        const val ENC_PREFIX = "WEFTENC1:"

        const val MAX_HISTORY = 300
    }
}

/** 设置页需要的默认质量展示顺序。 */
val QualityOptions: List<Quality> = listOf(Quality.AUTO, Quality.FHD, Quality.HD, Quality.SD)
