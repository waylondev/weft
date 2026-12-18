package dev.waylon.weft.tv.nav

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.tv.di.PlayerRequest

sealed interface Destination {

    val railKey: String?

    data object Home : Destination {
        override val railKey: String = "home"
    }

    data object Search : Destination {
        override val railKey: String = "search"
    }

    data object Mine : Destination {
        override val railKey: String = "mine"
    }

    data object Sources : Destination {
        override val railKey: String = "sources"
    }

    data object Settings : Destination {
        override val railKey: String = "settings"
    }

    /** 扫码登录：挂在设置的子页，返回后回到设置。 */
    data object Account : Destination {
        override val railKey: String = "settings"
    }

    /** AI 助手配置：挂在设置的子页，返回后回到设置。 */
    data object Ai : Destination {
        override val railKey: String = "settings"
    }

    /** 真机自检：挂在设置的子页，返回后回到设置。 */
    data object Diagnostics : Destination {
        override val railKey: String = "settings"
    }

    data class Detail(val mediaId: MediaId) : Destination {
        override val railKey: String? = null
    }

    /** 评论区：从详情页进入，返回后回到详情。 */
    data class Comments(val mediaId: MediaId, val title: String) : Destination {
        override val railKey: String? = null
    }

    data class Player(val request: PlayerRequest) : Destination {
        override val railKey: String? = null
    }
}
