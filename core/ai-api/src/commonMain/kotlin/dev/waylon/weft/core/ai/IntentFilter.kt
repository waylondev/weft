package dev.waylon.weft.core.ai

import dev.waylon.weft.core.model.MediaItem

/**
 * 把 AI 抽出的约束（主要是时长）落到真实结果上。
 *
 * 三条规则，都是为了"不空屏"：
 * 1. 时长未知的条目**保留**——不知道不等于不符合，删掉会让用户以为这片子不存在；
 * 2. 过滤后为空则退回全集——AI 判断错一次不该让用户看到"没有结果"；
 * 3. 只做减法，不重排：跨源结果里各源顺序本来就有意义，AI 没有能力判断哪个更好。
 */
object IntentFilter {

    fun apply(items: List<MediaItem>, intent: SearchIntent?): List<MediaItem> {
        if (intent == null) return items
        val hasDurationRule = intent.maxDurationSec != null || intent.minDurationSec != null
        if (!hasDurationRule) return items
        val filtered = items.filter { item ->
            val ms = item.durationMs ?: return@filter true
            if (ms <= 0) return@filter true
            val sec = ms / 1000
            val under = intent.maxDurationSec?.let { sec <= it } ?: true
            val above = intent.minDurationSec?.let { sec >= it } ?: true
            under && above
        }
        return filtered.ifEmpty { items }
    }

    /** 给界面的一句话摘要，例如「20 分钟以内 · 动画」。没有约束时返回 null。 */
    fun describe(intent: SearchIntent?): String? {
        if (intent == null) return null
        val parts = mutableListOf<String>()
        intent.maxDurationSec?.let { parts += "${minutesLabel(it)}以内" }
        intent.minDurationSec?.let { parts += "${minutesLabel(it)}以上" }
        intent.section?.let { parts += it }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun minutesLabel(sec: Int): String =
        if (sec % 60 == 0) "${sec / 60} 分钟" else "${sec / 60} 分 ${sec % 60} 秒"
}
