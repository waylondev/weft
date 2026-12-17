package dev.waylon.weft.core.model

import kotlinx.serialization.Serializable

/**
 * 全app唯一的内容标识：`providerId:localId`。
 * 任一 provider 的 id 必须稳定，不得随版本变化，否则收藏与历史会失联。
 */
@Serializable
data class MediaId(val providerId: String, val value: String) {

    override fun toString(): String = "$providerId:$value"

    companion object {
        private const val SEPARATOR = ':'

        fun parse(raw: String): MediaId {
            val idx = raw.indexOf(SEPARATOR)
            require(idx > 0 && idx < raw.lastIndex) { "非法 MediaId: $raw" }
            return MediaId(raw.substring(0, idx), raw.substring(idx + 1))
        }
    }
}
