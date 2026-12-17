package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.SubtitleDocument

/**
 * 能给出字幕正文的源。
 *
 * 与 [dev.waylon.weft.core.model.SubtitleTrack] 的区别：那个只给了字幕文件的 URL，
 * 由播放器自己去解；这里给的是已经解析好的 cue，播放器自己画。
 * B 站的 AI 字幕是 JSON 数组，播放器解不了，只能走这条路。
 */
interface SubtitleProvider {
    suspend fun subtitles(id: MediaId): List<SubtitleDocument>
}
