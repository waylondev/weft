package dev.waylon.weft.tv.nav

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.tv.di.PlayerRequest

/**
 * 外部直达：`adb shell am start -n dev.waylon.weft.tv/.MainActivity --es dest detail:BV1xx`。
 *
 * 存在的理由很实际：MIUI/EMUI 会拦 `adb shell input`（需要 INJECT_EVENTS 权限），
 * 真机验收时点不了屏幕。有了这套路由，任何一屏都能用一条命令直接打开并截图，
 * 不必依赖手工点击；电视上远程排障也能用同一条命令把用户带到指定页面。
 *
 * 语法：`<route>[:<arg>]`，多级页面自动把上级压进返回栈（返回键行为与手动进入一致）。
 */
object DeepLink {

    private const val DEFAULT_PROVIDER = "bili"

    fun stack(raw: String?): List<Destination> {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return listOf(Destination.Home)
        val key = value.substringBefore(':').lowercase()
        val arg = value.substringAfter(':', "").trim()
        return when (key) {
            "home" -> listOf(Destination.Home)
            "search" -> listOf(Destination.Search)
            "mine" -> listOf(Destination.Mine)
            "library" -> listOf(Destination.Mine, Destination.Library)
            "sources" -> listOf(Destination.Sources)
            "settings" -> listOf(Destination.Settings)
            "account", "login" -> listOf(Destination.Settings, Destination.Account())
            "ai" -> listOf(Destination.Settings, Destination.Ai)
            "diagnostics", "diag" -> listOf(Destination.Settings, Destination.Diagnostics)
            "detail" -> listOf(Destination.Home, Destination.Detail(mediaId(arg)))
            "comments" -> listOf(
                Destination.Home,
                Destination.Detail(mediaId(arg)),
                Destination.Comments(mediaId(arg), "评论"),
            )
            // 合集直达：collection:<providerId>:<collectionId>[:标题]，标题可省略。
            // 例：collection:bili:335692980_457642:历史年度混剪
            "collection" -> {
                val parts = arg.split(":", limit = 3)
                val providerId = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: DEFAULT_PROVIDER
                val collectionId = parts.getOrNull(1).orEmpty()
                val title = parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: "合集"
                listOf(Destination.Home, Destination.Collection(providerId, collectionId, title))
            }
            // 作者合集/系列直达：author:<providerId>:<authorId>[:作者名]，作者名可省略。
            // 例：author:bili:335692980:百万剪辑狮
            "author", "author-collections" -> {
                val parts = arg.split(":", limit = 3)
                val providerId = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: DEFAULT_PROVIDER
                val authorId = parts.getOrNull(1).orEmpty()
                val title = parts.getOrNull(2).orEmpty()
                listOf(Destination.Home, Destination.AuthorCollections(providerId, authorId, title))
            }
            // 播放页直达：不经过详情页拿分集，直接按 mediaId 解析主视频。
            // 只用于验收/排障，标题先占位，播放页拿到 spec 后会以请求里的片名为准。
            "play" -> listOf(
                Destination.Home,
                Destination.Detail(mediaId(arg)),
                Destination.Player(
                    PlayerRequest(mediaId = mediaId(arg), episodeId = null, title = ""),
                ),
            )
            else -> listOf(Destination.Home)
        }
    }

    /** 支持 `detail:bili:BV1xx`（带 provider）与 `detail:BV1xx`（默认 B 站）两种写法。 */
    private fun mediaId(raw: String): MediaId {
        if (raw.isBlank()) return MediaId(DEFAULT_PROVIDER, "")
        return if (raw.contains(':')) MediaId.parse(raw) else MediaId(DEFAULT_PROVIDER, raw)
    }
}
