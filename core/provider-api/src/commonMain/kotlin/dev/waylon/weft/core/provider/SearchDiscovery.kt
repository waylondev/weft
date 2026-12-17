package dev.waylon.weft.core.provider

/**
 * 可选能力：给搜索页提供「不用打字」的候选词。
 *
 * 电视端输入成本远高于手机：遥控器逐字选择，输入一个三字片名要按十几次方向键。
 * 因此热搜/趋势词不是锦上添花，而是搜索页的主入口之一。
 *
 * 未实现本接口的 provider 直接缺席该区，不做兜底假装。
 */
interface SearchDiscovery {

    /** 返回该源当前的搜索热词，按源的推荐顺序；实现方负责去重。 */
    suspend fun hotKeywords(limit: Int = 12): List<String>
}
