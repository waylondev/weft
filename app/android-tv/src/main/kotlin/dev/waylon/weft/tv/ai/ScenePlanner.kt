package dev.waylon.weft.tv.ai

import dev.waylon.weft.core.ai.SearchIntent
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.ProviderError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** 片单里的一行：一句"为什么这么排"+ 真实搜到的片子。 */
data class PlanRow(
    val intent: SearchIntent,
    val items: List<MediaItem>,
) {
    val title: String get() = intent.reason?.takeIf { it.isNotBlank() } ?: intent.keywords
}

/**
 * 某一组词这次没排出东西。
 *
 * 区分"被风控拦下"和"真的搜不到"很重要：前者过几分钟再点一次就好，
 * 后者该换个说法。两者混成一句"没搜到"，用户只会觉得这个功能不可靠。
 */
data class PlanFailure(
    val intent: SearchIntent,
    val blocked: Boolean,
)

/** 一轮片单的完整结果：排出来的行，加上没排出来的那些词。 */
data class PlanOutcome(
    val rows: List<PlanRow> = emptyList(),
    val failures: List<PlanFailure> = emptyList(),
)

/**
 * 把 [SearchIntent] 序列变成片单。
 *
 * 这个类存在的唯一目的，是把"片单里的每一条都来自真实搜索"变成可测的断言：
 * 它接受一个 `search` 函数（生产里是 [dev.waylon.weft.core.provider.ProviderHub]），
 * 自己不做任何创作。模型给的词搜不到，这一行就不出现——不会用"占位卡片"补上。
 *
 * 四条规则：
 * 1. 某一条搜失败，只丢这一行，不影响其它行；失败原因按 [PlanFailure] 带回去；
 * 2. 同一个视频只出现一次：吃了 5 个词很容易在不同词下撞到同一条热门；
 * 3. 空行不占位：一行里一条都没有就不排进去，否则用户滚到一行"空的"；
 * 4. 一行搜出来就交一行（[onRow]）：五个词串行等完再一起显示，用户盯着
 *    "正在编排"能看半分钟；先给第一行，后面边搜边长。
 */
object ScenePlanner {

    /** 一行最多放几条。电视是横向滚动，超过这个数没人往右按。 */
    const val MAX_PER_ROW: Int = 12

    /** 片单最多几行。 */
    const val MAX_ROWS: Int = 5

    /**
     * 同时在飞几路搜索。
     *
     * 不是"越大越快"：B 站搜索对突发并发很敏感，一拥而上会连片吃 412，
     * 结果是一行都排不出来。原来的 2 路在移动网络下一次要 10 秒以上，
     * 五组词要三波；改成 3 路，两波就能排完，仍在风控阈值内。
     */
    const val WAVE: Int = 3

    /** 只要行、不关心失败明细时的入口（测试与旧调用点用它）。 */
    suspend fun build(
        intents: List<SearchIntent>,
        search: suspend (SearchIntent) -> List<MediaItem>,
    ): List<PlanRow> = planStreaming(intents, search, onRow = {}).rows

    suspend fun planStreaming(
        intents: List<SearchIntent>,
        search: suspend (SearchIntent) -> List<MediaItem>,
        onRow: suspend (PlanRow) -> Unit,
    ): PlanOutcome {
        val seen = HashSet<MediaId>()
        val rows = mutableListOf<PlanRow>()
        val failures = mutableListOf<PlanFailure>()
        val usable = intents.filter { it.isUsable }

        for (wave in usable.chunked(WAVE)) {
            if (rows.size >= MAX_ROWS) break
            // 波内并发、波内按序 await：第一路回来就能先交第一行，
            // 又不会让后面的行插到前面去（顺序变了对用户是噪音）。
            val pending = coroutineScope {
                wave.map { intent ->
                    intent to async {
                        try {
                            Attempt.Found(search(intent))
                        } catch (_: TimeoutCancellationException) {
                            // 超时也是 CancellationException 的子类：先按"这次没搜成"接住。
                            // 否则会被下面的取消分支当成页面被关掉重抛出去，
                            // 整轮片单直接中断、界面永远停在"正在编排"。
                            Attempt.Failed(blocked = false)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: ProviderError.RateLimited) {
                            Attempt.Failed(blocked = true)
                        } catch (_: Throwable) {
                            Attempt.Failed(blocked = false)
                        }
                    }
                }
            }
            for ((intent, deferred) in pending) {
                if (rows.size >= MAX_ROWS) {
                    deferred.cancel()
                    continue
                }
                when (val attempt = deferred.await()) {
                    is Attempt.Failed -> failures += PlanFailure(intent, attempt.blocked)
                    is Attempt.Found -> {
                        val fresh = mutableListOf<MediaItem>()
                        for (item in attempt.items) {
                            if (fresh.size >= MAX_PER_ROW) break
                            // 跨行去重：同一个视频在片单里出现两次，用户会以为片单重复了
                            if (!seen.add(item.id)) continue
                            fresh += item
                        }
                        if (fresh.isEmpty()) continue
                        val row = PlanRow(intent = intent, items = fresh)
                        rows += row
                        onRow(row)
                    }
                }
            }
        }
        return PlanOutcome(rows = rows.toList(), failures = failures.toList())
    }

    private sealed interface Attempt {
        data class Found(val items: List<MediaItem>) : Attempt
        data class Failed(val blocked: Boolean) : Attempt
    }
}
