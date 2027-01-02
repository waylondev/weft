package dev.waylon.weft.tv.nav

import android.net.Uri
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.tv.di.PlayerRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 官方 Navigation Compose 的路由表。
 *
 * 路由只携带稳定的身份参数（mediaId / providerId / title）；播放页那一整包瞬态的
 * [PlayerRequest]（标题、封面、进度、分集列表）走 [PlayerRequestBus]，不塞进路由、
 * 也不要求 core 模型实现 Parcelable。
 */
object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val PLAN = "plan"
    const val MINE = "mine"
    const val LIBRARY = "library"
    const val SOURCES = "sources"
    const val SETTINGS = "settings"
    const val ANALYTICS = "analytics"
    const val ACCOUNT = "account?providerId={providerId}"
    const val AI = "ai"
    const val DIAGNOSTICS = "diagnostics"
    const val DETAIL = "detail/{mediaId}"
    const val COMMENTS = "comments/{mediaId}?title={title}"
    const val COLLECTION = "collection/{providerId}/{collectionId}?title={title}"
    const val AUTHOR_COLLECTIONS = "author-collections/{providerId}/{authorId}?title={title}"
    const val PLAYER = "player/{mediaId}"

    const val DETAIL_PREFIX = "detail/"
    const val PLAYER_PREFIX = "player/"

    fun account(providerId: String?): String =
        if (providerId.isNullOrBlank()) "account"
        else "account?providerId=${Uri.encode(providerId)}"

    fun detail(mediaId: MediaId): String =
        "detail/${Uri.encode(mediaId.toString())}"

    fun comments(mediaId: MediaId, title: String): String =
        "comments/${Uri.encode(mediaId.toString())}?title=${Uri.encode(title)}"

    fun collection(providerId: String, collectionId: String, title: String): String =
        "collection/${Uri.encode(providerId)}/${Uri.encode(collectionId)}?title=${Uri.encode(title)}"

    fun authorCollections(providerId: String, authorId: String, title: String): String =
        "author-collections/${Uri.encode(providerId)}/${Uri.encode(authorId)}?title=${Uri.encode(title)}"

    fun player(mediaId: MediaId): String =
        "player/${Uri.encode(mediaId.toString())}"

    /** Navigation 已对 path/query 参数做过一次 decode，这里只补「无冒号默认 B 站」的容错。 */
    fun parseMediaId(raw: String?): MediaId {
        val value = raw.orEmpty()
        if (value.isBlank()) return MediaId("bili", "")
        return if (value.contains(':')) MediaId.parse(value) else MediaId("bili", value)
    }

    /** 旧的 [Destination] 密封类到路由字符串的唯一映射，深链与旧调用点共用。 */
    fun routeOf(dest: Destination): String = when (dest) {
        Destination.Home -> HOME
        Destination.Search -> SEARCH
        Destination.Plan -> PLAN
        Destination.Mine -> MINE
        Destination.Library -> LIBRARY
        Destination.Sources -> SOURCES
        Destination.Settings -> SETTINGS
        is Destination.Account -> account(dest.providerId)
        Destination.Ai -> AI
        Destination.Diagnostics -> DIAGNOSTICS
        is Destination.Detail -> detail(dest.mediaId)
        is Destination.Comments -> comments(dest.mediaId, dest.title)
        is Destination.Collection -> collection(dest.providerId, dest.collectionId, dest.title)
        is Destination.AuthorCollections ->
            authorCollections(dest.providerId, dest.authorId, dest.title)
        is Destination.Player -> player(dest.request.mediaId)
    }
}

/**
 * 播放参数的进程内暂存：从详情/继续观看进入播放前 [set]，Player 目的地收集读取。
 * 同作品换分集只 [update] 这一份状态，播放页不重建；换视频时由导航层同步替换栈下详情。
 */
class PlayerRequestBus {
    private val _request = MutableStateFlow<PlayerRequest?>(null)
    val request: StateFlow<PlayerRequest?> = _request.asStateFlow()

    fun set(request: PlayerRequest) {
        _request.value = request
    }

    fun update(request: PlayerRequest) {
        _request.value = request
    }
}
