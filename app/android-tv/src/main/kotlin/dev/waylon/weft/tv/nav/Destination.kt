package dev.waylon.weft.tv.nav

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.tv.di.PlayerRequest

sealed interface Destination {

    val railKey: String?

    /**
     * 二级页是否让导航栏整体失去选中态。
     *
     * 账号/AI/诊断都是从「设置」进来的独立页，内容跟导航段没有对应关系；
     * 把它们算到设置段上，左边就永远有一块高亮在「设置」，看起来像没跳页。
     */
    val dimsRail: Boolean get() = false

    data object Home : Destination {
        override val railKey: String = "home"
    }

    data object Search : Destination {
        override val railKey: String = "search"
    }

    data object Mine : Destination {
        override val railKey: String = "mine"
    }

    /** 我的库：稍后再看 / 收藏夹。挂在「我的」的子页，返回回到我的。 */
    data object Library : Destination {
        override val railKey: String = "mine"
    }

    data object Sources : Destination {
        override val railKey: String = "sources"
    }

    data object Settings : Destination {
        override val railKey: String = "settings"
    }

    /**
     * 扫码登录：挂在设置的子页，返回后回到设置。
     * [providerId] 指定登录哪个源；null 时由宿主取第一个支持登录的源（兼容旧入口）。
     */
    data class Account(val providerId: String? = null) : Destination {
        override val railKey: String = "settings"
        override val dimsRail: Boolean = true
    }

    /** 一句话片单：挂在搜索的子页，返回后回到搜索。 */
    data object Plan : Destination {
        override val railKey: String = "search"
        override val dimsRail: Boolean = true
    }

    /** AI 助手配置：挂在设置的子页，返回后回到设置。 */
    data object Ai : Destination {
        override val railKey: String = "settings"
        override val dimsRail: Boolean = true
    }

    /** 真机自检：挂在设置的子页，返回后回到设置。 */
    data object Diagnostics : Destination {
        override val railKey: String = "settings"
        override val dimsRail: Boolean = true
    }

    data class Detail(val mediaId: MediaId) : Destination {
        override val railKey: String? = null
    }

    /** 评论区：从详情页进入，返回后回到详情。 */
    data class Comments(val mediaId: MediaId, val title: String) : Destination {
        override val railKey: String? = null
    }

    /** 合集：从详情页进入，浏览当前视频所属合集的全部视频（真分页），返回回到详情。 */
    data class Collection(
        val providerId: String,
        val collectionId: String,
        val title: String,
    ) : Destination {
        override val railKey: String? = null
    }

    /** 作者的合集 / 系列聚合页：从详情页 UP 名或合集页兜底入口进入，返回回到来源页。 */
    data class AuthorCollections(
        val providerId: String,
        val authorId: String,
        val title: String,
    ) : Destination {
        override val railKey: String? = null
    }

    data class Player(val request: PlayerRequest) : Destination {
        override val railKey: String? = null
    }
}
