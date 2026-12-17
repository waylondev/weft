package dev.waylon.weft.core.model

/** 播放容器。UI 与 Planner 只依赖这个枚举，不感知 Media3 类型。 */
enum class Container { PROGRESSIVE, HLS, DASH }

/**
 * 一条可播放地址。同一个内容允许多条候选，按 [height] 与 [bandwidth] 降级。
 * headers 与 url 必须成对使用，缺一个就是 bug。
 */
data class PlaybackCandidate(
    val url: String,
    val container: Container,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val height: Int? = null,
    val bandwidth: Int? = null,
    val headers: Map<String, String> = emptyMap(),
    /**
     * 同一条候选被切成多段顺序播放的情形（B 站 durl 分片、部分直播<｜｜begin▁of▁sentence｜｜>先说）。
     * 非空时播放器按顺序<｜｜begin▁of▁sentence｜｜>5播放，[url] 仍指向第一段，便于 UI 与日志展示。
     */
    val segments: List<String> = emptyList(),
)

data class SubtitleTrack(
    val url: String,
    val language: String,
    val label: String,
    val mimeType: String = "text/vtt",
)

/** 一条字幕。时间轴用毫秒，和播放器一致，省掉一层换算。 */
data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

/**
 * 一整份字幕（一个语言一个文档）。
 *
 * 自己渲染而不是交给播放器，是因为电视端的字幕字号/描边/位置都得另外调；
 * 交给 Media3 就只有它默认那套小字。
 */
data class SubtitleDocument(
    val language: String,
    val label: String,
    val cues: List<SubtitleCue>,
) {
    /** 当前时刻该显示的那条。cue 之间可能有空隙，此时返回 null。 */
    fun cueAt(positionMs: Long): SubtitleCue? {
        if (cues.isEmpty()) return null
        var low = 0
        var high = cues.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val cue = cues[mid]
            when {
                positionMs < cue.startMs -> high = mid - 1
                positionMs > cue.endMs -> low = mid + 1
                else -> return cue
            }
        }
        return null
    }
}

data class AudioTrack(
    val id: String,
    val label: String,
    val language: String? = null,
    val channels: Int? = null,
)

/**
 * provider.resolve() 的唯一产物。
 * 播放侧只认这个结构，所以新增 provider 不需要改动播放链路。
 */
data class PlaybackSpec(
    val candidates: List<PlaybackCandidate>,
    val subtitles: List<SubtitleTrack> = emptyList(),
    val audioTracks: List<AudioTrack> = emptyList(),
    val durationMs: Long? = null,
    val isLive: Boolean = false,
    val title: String? = null,
    /** 直链过期时间；为空表示不感知。过期后必须重新 resolve。 */
    val expiresAtEpochMs: Long? = null,
) {
    init {
        require(candidates.isNotEmpty()) { "PlaybackSpec 至少需要一条候选地址" }
    }
}

data class PlaybackPrefs(
    val maxQuality: Quality = Quality.AUTO,
    val preferHls: Boolean = true,
    val allowAv1: Boolean = false,
)
