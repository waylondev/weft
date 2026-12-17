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
