package dev.waylon.weft.provider.bilibili

/**
 * B 站图片地址归一化。
 *
 * 搜索结果里的 `pic` 常常是协议相对的 `//i0.hdslb.com/...`，热门/历史接口给的是
 * `http://...`。以前只做 http→https 替换，协议相对的地址就原样落进 Coil，
 * 加载必然失败，卡片只剩渐变占位。这里统一补全 scheme。
 */
internal fun String?.normalizeImageUrl(): String {
    val raw = this?.trim().orEmpty()
    if (raw.isEmpty()) return ""
    return when {
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("http://") -> "https://" + raw.removePrefix("http://")
        else -> raw
    }
}
