package dev.waylon.weft.provider.subscription

/**
 * 一条用户自填的订阅源。
 *
 * 刻意不复用 core:store 的持久化模型，避免 provider 反向依赖存储层
 * （和 PlaylistRef 的处理一致）。
 */
data class SubscriptionRef(
    val id: String,
    val name: String,
    val url: String,
    val kind: SubscriptionKind = SubscriptionKind.CMS,
    val enabled: Boolean = true,
)

/**
 * 订阅格式。
 *
 * 生态里就这两类：一类是直接吃 CMS 采集接口（苹果CMS/海洋CMS v10 的
 * `?ac=videolist` ），一类是 TVBox / LibreTV 那种「一个 JSON 里列一堆 sites.api」
 * 的订阅配置。两者最终都收敛成 CMS 接口清单，所以下面只有一个 `CmsSource`。
 */
enum class SubscriptionKind {
    /** 直接是一个 CMS 采集接口地址。 */
    CMS,

    /** 一个 JSON 订阅配置，里面 `sites[].api` 才是真正的采集接口。 */
    TVBOX_JSON,
}

/** 归一化后的单个采集接口。provider 内部只认这个。 */
internal data class CmsSource(
    val key: String,
    val name: String,
    val api: String,
    /**
     * 是否参与聚合搜索（TVBox `sites[].searchable`，缺省视为可搜）。
     * 仅影响搜索；`searchable=0` 的站仍可在分类 / 首页浏览（与 TVBox 语义一致）。
     */
    val searchable: Boolean = true,
)
