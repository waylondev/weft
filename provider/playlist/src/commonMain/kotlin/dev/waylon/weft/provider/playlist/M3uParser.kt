package dev.waylon.weft.provider.playlist

/** 播单里的一个频道/节目。 */
data class PlaylistChannel(
    val index: Int,
    val name: String,
    val url: String,
    val group: String? = null,
    val logo: String? = null,
    val tvgId: String? = null,
)

/**
 * M3U/M3U8 播单解析。
 *
 * 兼容点：
 * - 属性值里可能带逗号（`group-title="News, World"`），所以按引号切分，不做裸 split。
 * - `#EXTGRP:` 与 `group-title` 同时存在时以 group-title 为准。
 * - 没有 #EXTINF 的裸地址按序号当名字，不能丢，很多自建播单就是这样。
 */
object M3uParser {

    fun parse(content: String): List<PlaylistChannel> {
        val lines = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val result = mutableListOf<PlaylistChannel>()
        var pendingName: String? = null
        var pendingGroup: String? = null
        var pendingLogo: String? = null
        var pendingTvgId: String? = null
        // #EXTGRP 是「下面若干条」的默认分组，会一直生效到被改写
        var extGrp: String? = null

        for (line in lines) {
            when {
                line.startsWith("#EXTM3U") -> Unit

                line.startsWith("#EXTINF") -> {
                    val commaIndex = lastUnquotedComma(line)
                    val attrs = if (commaIndex > 0) line.substring(0, commaIndex) else line
                    val name = if (commaIndex > 0) line.substring(commaIndex + 1).trim() else ""
                    pendingName = name.ifBlank { null }
                    pendingGroup = attribute(attrs, "group-title") ?: extGrp
                    pendingLogo = attribute(attrs, "tvg-logo")
                    pendingTvgId = attribute(attrs, "tvg-id")
                }

                line.startsWith("#EXTGRP:") -> {
                    extGrp = line.removePrefix("#EXTGRP:").trim().takeIf { it.isNotEmpty() }
                }

                line.startsWith("#") -> Unit

                else -> {
                    result += PlaylistChannel(
                        index = result.size,
                        name = pendingName ?: "频道 ${result.size + 1}",
                        url = line,
                        group = pendingGroup?.takeIf { it.isNotBlank() },
                        logo = pendingLogo?.takeIf { it.isNotBlank() },
                        tvgId = pendingTvgId?.takeIf { it.isNotBlank() },
                    )
                    pendingName = null
                    pendingGroup = null
                    pendingLogo = null
                    pendingTvgId = null
                }
            }
        }
        return result
    }

    /** 找最后一个不在引号里的逗号，即 #EXTINF 属性与标题的分界。 */
    private fun lastUnquotedComma(line: String): Int {
        var inQuote = false
        var index = -1
        line.forEachIndexed { i, ch ->
            when {
                ch == '"' -> inQuote = !inQuote
                ch == ',' && !inQuote -> index = i
            }
        }
        return index
    }

    private fun attribute(attrs: String, key: String): String? {
        val marker = "$key=\""
        val start = attrs.indexOf(marker)
        if (start < 0) return null
        val valueStart = start + marker.length
        val end = attrs.indexOf('"', valueStart)
        if (end < 0) return null
        return attrs.substring(valueStart, end)
    }
}
