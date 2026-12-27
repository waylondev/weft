package dev.waylon.weft.ui.tv

/**
 * 「补落点」的时序与放弃条件。
 *
 * 这块以前散在三个地方，全是 `delay + repeat` 的裸循环：
 * `WeftRoot` 换页 90 + 240 + 10×150、同页重选 60 + 200 + 6×150、
 * `EntryFocusEffect` 160 + 5×160。同一个意图（进页面先给一块高亮）有三套节奏、
 * 三套次数，而且都没有"什么时候该放弃"的显式表达——改任何一屏都要重新对齐，
 * 回归了只能靠真机手感发现。
 *
 * 这里只做一件事：把它们收成一份**参数 + 一个纯判断**。
 * 副作用（清焦点、发落点信号、等）由调用方注入，于是这套时序可以在单测里被固定住。
 *
 * 为什么不能干脆删掉、只依赖系统焦点：真机上 `FocusRequester.requestFocus()`
 * 对"刚进页面的节点"会正常返回却不真的给焦点（16 次重试、间隔 90ms，
 * `onFocusChanged` 一次都没触发），于是页面进来永远没有高亮、确认键谁也不属于。
 * 所以"落点确认 + 有预算的重试"必须留在策略里，不能当成脏东西一起扔掉。
 */
class FocusRecovery(
    /** 等旧页面从树上摘掉（`AnimatedContent` 换页动画起步）。 */
    val animationMs: Long = 90,
    /** 清掉焦点后等 Compose 稳住，再开始问。 */
    val settleMs: Long = 240,
    /** 每次问之间隔多久。 */
    val stepMs: Long = 150,
    /** 最多问几次。 */
    val maxAsks: Int = 10,
) {

    /** 总预算：超过这个时间还没拿到落点就收手，把选择权还给用户。 */
    val budgetMs: Long get() = animationMs + settleMs + stepMs * (maxAsks - 1)

    /**
     * 还要不要再发一次落点信号。**纯函数**，唯一判据在这里。
     *
     * @param asksDone 已经发过几次
     * @param hasContentFocus 内容区此刻有没有落点
     * @param elapsedMs 从开始补落点算起已经过去多久
     */
    fun shouldAsk(asksDone: Int, hasContentFocus: Boolean, elapsedMs: Long): Boolean =
        !hasContentFocus && asksDone < maxAsks && elapsedMs <= budgetMs

    enum class Stop {
        /** 内容区接住了落点，收手。 */
        Landed,
        /** 名额用满。 */
        Exhausted,
        /** 超预算，别再把焦点从用户手里拽回来。 */
        Budget,
        /**
         * 这一页还没登记入口动作（异步页面的数据还没到）。
         *
         * 没有入口就没有"要落到哪"这一说，继续 clearFocus 只会把焦点从用户手里抢走、
         * 再还回去——详情页那种要等接口的页面，以前每次进来都白跑满 11 轮才 Exhausted。
         * 节点晚到会自己认领入口，不需要这里盲等。
         */
        NoEntry,
    }

    data class Result(val stop: Stop, val asks: Int, val elapsedMs: Long)

    /**
     * 按本策略补一次落点。
     *
     * [demand] 负责"清焦点 + 发一次入口落点信号"，[hasContentFocus] 是唯一成功判据，
     * [pause] 是等待（生产里是 `delay`，测试里换成虚拟时间）。
     * 第一次与第二次之间等 `settleMs`（清完焦点先让 Compose 稳住），之后按 `stepMs` 追问。
     */
    suspend fun recover(
        pause: suspend (Long) -> Unit,
        demand: suspend () -> Unit,
        hasContentFocus: () -> Boolean,
        /** 这一页此刻有没有登记入口动作；没有就不必发落点（默认当作有）。 */
        hasEntry: () -> Boolean = { true },
    ): Result {
        var elapsed = 0L
        pause(animationMs)
        elapsed += animationMs
        var asks = 0
        while (true) {
            if (!hasEntry()) return Result(Stop.NoEntry, asks, elapsed)
            if (asks > 0 && hasContentFocus()) return Result(Stop.Landed, asks, elapsed)
            if (asks > 0 && elapsed > budgetMs) return Result(Stop.Budget, asks, elapsed)
            if (asks >= maxAsks) return Result(Stop.Exhausted, asks, elapsed)
            demand()
            asks++
            val wait = if (asks == 1) settleMs else stepMs
            pause(wait)
            elapsed += wait
        }
    }

    companion object {
        /**
         * 换页：1.83s 内把新页面点亮（与 0.55.x 真机调出来的手感一致，只是现在写成了参数）。
         * 11 次 = 清焦点那一次 + 之后每 150ms 一次的 10 次追问。
         */
        val PageChange = FocusRecovery(animationMs = 90, settleMs = 240, stepMs = 150, maxAsks = 11)

        /** 同页再按一次导航项（= 回顶）：动画更短，不需要那么长的耐心。 */
        val NavReselect = FocusRecovery(animationMs = 60, settleMs = 200, stepMs = 150, maxAsks = 7)

        /** 页内入口动作（按钮为主的一级页）：首屏数据可能还没到，给 0.96s。 */
        val PageEntry = FocusRecovery(animationMs = 0, settleMs = 160, stepMs = 160, maxAsks = 5)

        /**
         * 返回还焦点：把焦点还给"离开时那张卡"。
         *
         * 比换页短：卡片本来就在原来的滚动位置上（网格滚动位置挂在 ViewModel 上），
         * 通常第一两次就落到；1.08s 还没落上说明那张卡已经不在（被看过过滤隐藏/换源），
         * 这时收手，让页面按自己的入口逻辑给落点。
         */
        val Restore = FocusRecovery(animationMs = 40, settleMs = 120, stepMs = 120, maxAsks = 8)
    }
}
