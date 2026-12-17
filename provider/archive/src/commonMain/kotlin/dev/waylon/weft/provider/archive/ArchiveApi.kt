package dev.waylon.weft.provider.archive

import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** archive.org 检索结果的最小映射，只保留 UI 用得到的字段。 */
internal data class ArchiveDoc(
    val identifier: String,
    val title: String,
    val summary: String?,
    val creator: String?,
    val year: Int?,
    val downloads: Long?,
    val subjects: List<String>,
)

/**
 * Internet Archive 公开接口封装。
 *
 * 只用两个端点：
 * - advancedsearch.php：检索，无需 key；
 * - metadata/{id}：取文件清单，播放地址由文件清单拼出来。
 */
internal class ArchiveApi(private val http: WeftHttp) {

    suspend fun search(query: String, rows: Int, page: Int): List<ArchiveDoc> {
        val url = buildString {
            append("https://archive.org/advancedsearch.php?q=")
            append(percentEncode(query))
            append("&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=description&fl%5B%5D=creator")
            append("&fl%5B%5D=year&fl%5B%5D=downloads&fl%5B%5D=subject&fl%5B%5D=mediatype")
            append("&sort%5B%5D=downloads+desc")
            append("&rows=$rows&page=$page&output=json")
        }
        val body = http.getText(url)
        return parseSearch(body)
    }

    suspend fun files(identifier: String): List<PlaybackCandidate> {
        val body = http.getText("https://archive.org/metadata/${percentEncode(identifier)}")
        return parseFiles(body)
    }

    companion object {

        fun parseSearch(body: String): List<ArchiveDoc> {
            val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
                ?: throw ProviderError.UpstreamChanged("advancedsearch 返回非 JSON")
            val docs = root["response"]?.jsonObject?.get("docs") as? JsonArray
                ?: throw ProviderError.UpstreamChanged("advancedsearch 缺少 response.docs")
            return docs.mapNotNull { element ->
                val obj = element.jsonObject
                val identifier = obj.text("identifier") ?: return@mapNotNull null
                ArchiveDoc(
                    identifier = identifier,
                    title = obj.text("title") ?: identifier,
                    summary = obj.text("description")?.let(::stripHtml)?.take(600),
                    creator = obj.text("creator"),
                    year = obj.text("year")?.take(4)?.toIntOrNull(),
                    downloads = obj.text("downloads")?.toLongOrNull(),
                    subjects = (obj["subject"] as? JsonArray)?.mapNotNull { it.asText() }
                        ?: obj.text("subject")?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }
                        ?: emptyList(),
                )
            }
        }

        /**
         * 文件清单 → 候选地址。只保留 MP4：archive 的 Ogg/Matroska 变体在电视硬解上不可靠。
         * 文件名里带 512kb/256kb 的是低码率衍生版本，按体积排序即可自然沉底。
         */
        fun parseFiles(body: String): List<PlaybackCandidate> {
            val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
                ?: throw ProviderError.UpstreamChanged("metadata 返回非 JSON")
            val files = root["files"] as? JsonArray ?: return emptyList()
            val identifier = root["metadata"]?.jsonObject?.text("identifier")
            return files.mapNotNull { element ->
                val file = element.jsonObject
                val name = file.text("name") ?: return@mapNotNull null
                if (!name.endsWith(".mp4", ignoreCase = true)) return@mapNotNull null
                val format = file.text("format")?.lowercase()
                if (format != null && "mpeg4" !in format && "h.264" !in format && "mp4" !in format) {
                    return@mapNotNull null
                }
                val height = file.text("height")?.toIntOrNull()
                val bandwidth = file.text("size")?.toLongOrNull()?.let { (it / 8).toInt() }
                val base = identifier ?: return@mapNotNull null
                PlaybackCandidate(
                    url = "https://archive.org/download/${percentEncode(base)}/${segmentEncode(name)}",
                    container = Container.PROGRESSIVE,
                    videoCodec = "avc1",
                    height = height,
                    bandwidth = bandwidth,
                )
            }.sortedWith(
                compareByDescending<PlaybackCandidate> { it.height ?: 0 }
                    .thenByDescending { it.bandwidth ?: 0 },
            ).take(4)
        }

        fun posterUrl(identifier: String): String =
            "https://archive.org/services/img/${percentEncode(identifier)}"

        fun stripHtml(raw: String): String =
            raw.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()

        /** 只编码 RFC3986 保留字符，避免把 URL 整体转义坏掉。 */
        fun percentEncode(value: String): String = buildString {
            value.forEach { ch ->
                when {
                    ch.isLetterOrDigit() || ch in "-._~" -> append(ch)
                    ch == ' ' -> append("%20")
                    else -> append('%').append(hex(ch.code shr 4)).append(hex(ch.code and 0xF))
                }
            }
        }

        /** 路径段需要额外转义 "/"，但保留 "."。 */
        private fun segmentEncode(value: String): String =
            percentEncode(value).replace("/", "%2F").replace("+", "%2B")

        private fun hex(v: Int): Char = "0123456789ABCDEF"[v and 0xF]

        private fun JsonObject.text(key: String): String? = this[key]?.asText()

        private fun JsonElement.asText(): String? = runCatching {
            when (this) {
                is JsonArray -> firstOrNull()?.jsonPrimitive?.content
                else -> jsonPrimitive.takeIf { it.isString || it.content.isNotEmpty() }?.content
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }

        fun JsonObject.raw(key: String): JsonElement? = this[key]
    }
}
