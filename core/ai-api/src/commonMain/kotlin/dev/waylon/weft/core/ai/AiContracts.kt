package dev.waylon.weft.core.ai

/**
 * AI 入口层的契约。
 *
 * 这里刻意只有"能落地的三件事"，不做对话：
 * 电视端没有键盘、用户在三米外看屏、遥控器输入一次要按十几下方向键，
 * 聊天式交互在这个形态下是反的。AI 只做三件"人话 → 结构化动作"的翻译：
 *
 * 1. [IntentParser]：一句话 → 检索词 + 时长/分区约束（失败就退回关键词搜索）；
 * 2. [ContentQa]：暂停时问一句 → 两行以内的答案（附可跳转的时间点）；
 * 3. [Curator]：一个场景描述 → 一串片单。
 *
 * 三条共同的硬约束，写在接口签名里而不是文档里：
 * - 全部 `suspend` 且**允许返回 null**：拿不到就是拿不到，绝不假装有结果；
 * - 全部由调用方给超时：入口不能有等待感，超时即降级；
 * - 不持有用户长期数据：观看历史与收藏只留在本地，云端只收当次输入。
 */

/** 一次自然语言检索被翻译成的结构化查询。 */
data class SearchIntent(
    /** 改写后的检索词。AI 的价值主要在这里：把"给四岁孩子看的短动画"压成能搜的词。 */
    val keywords: String,
    val maxDurationSec: Int? = null,
    val minDurationSec: Int? = null,
    /** 分区提示（如「动画」「纪录片」「游戏」）。没有强约束，只用于展示与排序偏好。 */
    val section: String? = null,
    /** 一句给用户看的理由，最多一行。说清"我为什么这么搜"，用户才敢信。 */
    val reason: String? = null,
) {
    val isUsable: Boolean get() = keywords.isNotBlank()
}

/** 播放中的问答上下文。只带公开元数据与当前进度，不带历史。 */
data class QaContext(
    val title: String,
    val positionMs: Long,
    val chapterHint: String? = null,
)

/** 一条回答。`seekToMs` 非空表示"跳到那一刻看"。 */
data class QaAnswer(
    val text: String,
    val seekToMs: Long? = null,
)

/** 自然语言 → 结构化检索。实现方必须自己保证超时，失败返回 null。 */
interface IntentParser {
    /** 是否具备工作条件（已配置密钥等）。false 时入口不显示，不是"点了才失败"。 */
    val available: Boolean

    suspend fun parse(text: String): SearchIntent?
}

/** 播放中问答。第一阶段不实现，接口先立着，避免以后改 UI 层契约。 */
interface ContentQa {
    val available: Boolean

    suspend fun ask(context: QaContext, question: String): QaAnswer?
}

/** 场景 → 片单。同上，第一阶段只立接口。 */
interface Curator {
    val available: Boolean

    suspend fun plan(request: String): List<SearchIntent>?
}
