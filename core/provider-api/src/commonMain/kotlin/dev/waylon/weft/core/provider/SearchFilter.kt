package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.FeedPage

/** 结果排序偏好。名称保持"用户视角"，各源自己翻译成自己的参数。 */
enum class SearchSort(val label: String) {
    Relevance("综合"),
    Views("最多播放"),
    Latest("最新发布"),
    Danmaku("最多弹幕"),
}

/**
 * 检索约束。
 *
 * 这些条件**尽量交给服务端**：B 站搜索支持排序，交给它排，拿回来的一页就是对应顺序，
 * 翻页也不会越翻越乱。
 *
 * 不提供「时长区间」筛选：它不是核心诉求，还会在搜索框下方多出一整行占屏。
 * AI 抽出的「20 分钟以内」这类秒级约束属于本地精确过滤，走 `IntentFilter`，
 * 不放进这个服务端模型。
 */
data class SearchFilter(
    val sort: SearchSort = SearchSort.Relevance,
    /**
     * 分区（B 站的 tids）。null = 全站。
     *
     * 用裸 id 而不是自带枚举：分区表是平台自己的，写死一份枚举只会随上游调整而腐坏；
     * 界面拿 [CategoryChoices] 这类常量喂它，源自己决定认不认。
     */
    val categoryId: Int? = null,
) {
    val isDefault: Boolean
        get() = sort == SearchSort.Relevance && categoryId == null

    companion object {
        val Default = SearchFilter()
    }
}

/**
 * 支持检索约束的源。
 *
 * 单独接口而不是给 [VideoProvider.search] 加参数：跨源聚合里"支持筛选的源"和
 * "不支持的源"要能区分开（后者照常返回结果，只是不认这些条件），
 * 加默认参数会让"到底有没有生效"变得无从判断。
 */
interface FilterableSearch {

    suspend fun search(query: String, page: Int, filter: SearchFilter): FeedPage

    /**
     * 该源服务端**实测支持**的排序维度；UI 只渲染这里的项，不写死全部枚举。
     *
     * 默认全量（已验证的源，如 B站）。只支持部分排序的源必须显式收窄
     * （如 PeerTube 联邦搜索实测无弹幕排序，就不能露出「最多弹幕」）；
     * 未用真实请求验证过的维度不得放入，更不能用静默降级冒充对应排序。
     */
    val supportedSorts: Set<SearchSort>
        get() = SearchSort.entries.toSet()
}
