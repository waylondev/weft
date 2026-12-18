package dev.waylon.weft.tv.player

import dev.waylon.weft.core.model.SubtitleTrack

/**
 * 字幕面板该列哪些行、哪一行打勾。
 *
 * 原来这两件事写在 Compose 的 `buildList` 里，内置字幕轨那一支是这么判选中态的：
 *
 * ```kotlin
 * state.subtitles.forEach { track -> add(PanelEntry(label, subtitleEnabled) { ... }) }
 * ```
 *
 * `subtitleEnabled` 是一个全局开关，于是**当片子有两条以上内置字幕轨时，每一行都会显示选中**，
 * 用户看到两三个勾，不知道当前到底放的是哪条；点第二行也不会真的切到第二行。
 * 这种片子（多语言轨的番剧、内嵌中日的片子）普通影片里没有，真机上要专门找才撞得到。
 *
 * 抽出来之后：选中态必须唯一，而且"选中的是哪个语言"要真的落到播放器的语言偏好上。
 */
enum class SubtitleKind { Off, Custom, Embedded }

data class SubtitleEntry(
    val label: String,
    val selected: Boolean,
    val kind: SubtitleKind,
    /** Custom 是文档下标；Embedded 是轨下标；Off 恒为 -1。 */
    val index: Int,
    /** Embedded 才有：交给播放器做语言偏好。 */
    val language: String? = null,
)

object SubtitlePanel {

    /**
     * @param documents 自绘字幕文档（label 已含"· N 句"）
     * @param embedded 播放器内置文本轨
     * @param enabled 内置字幕总开关
     * @param customIndex 当前选中的自绘文档下标，-1 表示没选自绘
     * @param embeddedLanguage 当前锁定的内置轨语言，null 表示没锁
     */
    fun entries(
        documents: List<SubtitleDocument>,
        embedded: List<SubtitleTrack>,
        enabled: Boolean,
        customIndex: Int,
        embeddedLanguage: String?,
    ): List<SubtitleEntry> = buildList {
        // 关闭永远在最上面：错选了想马上关掉，别让人先往下翻
        add(
            SubtitleEntry(
                label = "关闭",
                selected = !enabled && customIndex < 0,
                kind = SubtitleKind.Off,
                index = -1,
            ),
        )
        documents.forEachIndexed { index, doc ->
            add(
                SubtitleEntry(
                    label = doc.label,
                    selected = customIndex == index,
                    kind = SubtitleKind.Custom,
                    index = index,
                ),
            )
        }
        embedded.forEachIndexed { index, track ->
            add(
                SubtitleEntry(
                    label = trackLabel(track),
                    // 只有语言对得上的那一条才是选中，绝不允许同时多个勾
                    selected = enabled && customIndex < 0 &&
                        !embeddedLanguage.isNullOrBlank() && track.language == embeddedLanguage,
                    kind = SubtitleKind.Embedded,
                    index = index,
                    language = track.language,
                ),
            )
        }
    }

    /**
     * 没锁语言但有且只有一条内置轨时，就等于选中那一条。
     *
     * 否则"字幕开着、只有一条中文轨、面板里一个勾都没有"，用户会以为按钮坏了。
     */
    fun effectiveEmbeddedLanguage(
        embedded: List<SubtitleTrack>,
        enabled: Boolean,
        customIndex: Int,
        locked: String?,
    ): String? = when {
        // 片子根本没有内置字幕轨，锁过的语言是上一集留下的，不能算数
        embedded.isEmpty() -> null
        !enabled || customIndex >= 0 -> null
        !locked.isNullOrBlank() -> locked
        embedded.size == 1 -> embedded.first().language
        else -> null
    }

    fun trackLabel(track: SubtitleTrack): String =
        track.label.ifBlank { track.language }.ifBlank { "默认字幕" }
}

/** 面板里一行自绘字幕：文案已拼好，避免界面层再算句数。 */
data class SubtitleDocument(val label: String)
