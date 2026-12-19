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

/** 一行可引用的字幕原文，[startMs] 是它在片子里的真实时间。 */
data class TranscriptLine(val startMs: Long, val text: String)

/** 播放中的问答上下文。只带公开元数据、当前进度，以及**当前这段的真实字幕**。 */
data class QaContext(
    val title: String,
    val positionMs: Long,
    val chapterHint: String? = null,
    /**
     * 问题前后若干秒的字幕原文。
     *
     * 这是"AI 不瞎编"的全部依据：模型只能读这些行，答案必须指出依据第几行，
     * "跳到那一刻"的时间点由此处 [TranscriptLine.startMs] 换算，而不是模型自己写毫秒。
     * 空列表表示这条片子没有可用字幕，此时 [ContentQa] 必须直接返回 null。
     */
    val transcript: List<TranscriptLine> = emptyList(),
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

/**
 * 播放中问答。
 *
 * 产品口径：不是聊天，是"暂停时按一下"。所以问题来自三个预置按钮（见 [QaPrompt.PRESETS]），
 * 电视端不需要键盘；答案两行以内，能跳就跳。
 */
interface ContentQa {
    val available: Boolean

    suspend fun ask(context: QaContext, question: String): QaAnswer?
}

/**
 * 场景 → 片单。
 *
 * 返回的是**检索词序列**而不是视频列表：模型负责"把场景拆成几个能搜的词"，
 * 内容一律由真实搜索产出。这样片单里不会出现模型编的标题、封面或 bvid。
 */
interface Curator {
    val available: Boolean

    suspend fun plan(request: String): List<SearchIntent>?
}
