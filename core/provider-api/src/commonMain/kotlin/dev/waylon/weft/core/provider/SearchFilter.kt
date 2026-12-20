package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.FeedPage

/** 结果排序偏好。名称保持"用户视角"，各源自己翻译成自己的参数。 */
enum class SearchSort(val label: String) {
    Relevance("综合"),
    Views("最多播放"),
    Latest("最新发布"),
    Danmaku("弹幕最多"),
}

/**
 * 检索约束。
 *
 * 这些条件**尽量交给服务端**：B 站搜索就支持时长档位与排序，交给它筛，
 * 拿回来的一页就全是相关的，翻页也不会越翻越少。
 * 但服务端只有粗档位（10 分钟内 / 10-30 / 30-60 / 60 以上），所以调用方
 * 还应该在本地做一次精确过滤——粗筛 + 精修，两层都便宜。
 */
data class SearchFilter(
    val maxDurationSec: Int? = null,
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
        get() = maxDurationSec == null && sort == SearchSort.Relevance && categoryId == null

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
}
