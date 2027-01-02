package dev.waylon.weft.core.model

/** provider 能提供的能力位。UI 只按能力位决定是否显示入口，不做 provider 特判。 */
enum class Capability {
    FEED,
    SEARCH,
    LIVE,
    SUBTITLE,
    DANMAKU,
    COMMENT,
    PGC,
    DOWNLOAD,
    /** 作者（UP 主 / 频道）名下的合集、系列聚合页；入口由源能力驱动，不支持的源隐藏。 */
    AUTHOR_COLLECTION,
}

/** 用户可选的清晰度上限。AUTO 表示不限制，交由候选列表与硬解能力决定。 */
enum class Quality(val label: String, val maxHeight: Int) {
    AUTO("自动", Int.MAX_VALUE),
    FHD("1080p", 1080),
    HD("720p", 720),
    SD("480p", 480),
}

/** 列表卡片。字段刻意保持扁平，便于跨源聚合与缓存。 */
data class MediaItem(
    val id: MediaId,
    val title: String,
    val subtitle: String? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val year: Int? = null,
    /** 作者 / UP 主 / 频道名（结构化，卡片优先用它，不再和播放量拼在一个字符串里）。 */
    val author: String? = null,
    /** 播放量（原始计数，展示时用 [Counts.short] 折叠）；上游不给就是 null，不编数字。 */
    val views: Long? = null,
    /** 完整发布日期，统一 `yyyy-MM-dd`；只有年份的源留空，由 [year] 兜底。 */
    val publishedAt: String? = null,
    val badge: String? = null,
    val live: Boolean = false,
    val durationMs: Long? = null,
    /**
     * 分 P 数（合集/多 P 作品）。大于 1 时卡片角标显示「63P」而不是总时长——
     * 上游对这类作品给的是所有 P 的总时长，21 小时这种数字放在卡片上没有意义。
     */
    val parts: Int? = null,
    val progress: Float? = null,
    /** 从观看记录进入时带上具体的集，保证续播落在正确的那一集。 */
    val episodeId: String? = null,
)

/**
 * 分区目录项：只说"有哪些类别"，不含内容、不发请求。
 *
 * 首页要先把类别列出来（用户得先看见"有动画/影视/游戏"），再按需去拿某一类的内容。
 * 没有它就只能靠 `home()` 把每一类的内容都抓一遍，才拼得出类别列表——
 * 那正好是"首屏等九个请求"的来源。
 */
data class FeedSectionRef(
    val key: String,
    val title: String,
)

/**
 * 分区 key 的两种写法，只在这里拼/拆。
 *
 * 跨源聚合时必须带源自自己的前缀（`bili/popular`），否则不同源同名分区会撞车、
 * 滚动位置跟着串；回到源内部又必须还原成它自己的名字（`popular`）。
 * 这个格式一旦散在各层各写一遍，改一处就有一处漏——所以只留一个地方。
 */
/**
 * 大数字按中文习惯折叠：12800 → "1.2 万"，5274000 → "527.4 万"，2.4 亿 → "2.4 亿"。
 *
 * 播放量/弹幕数在三个地方要显示（列表副标题、直播卡片、评论计数），
 * 折叠规则写三遍就会三处不一致——所以只留这一处。
 *
 * 两位约定：
 * - **截断不进位**：平台习惯是 12800 写 1.2 万，不四舍五入成 1.3 万把数字说大；
 * - **整数不带 .0**：正好 1 万显示「1 万」，不显示「1.0 万」——原来的浮点除法定点后
 *   在 10000、100000000 这类整齐的数上会多出一个小数位。
 */
object Counts {
    fun short(value: Long): String = when {
        value >= 100_000_000 -> tenths(value, 10_000_000) + " 亿"
        value >= 10_000 -> tenths(value, 1_000) + " 万"
        else -> value.toString()
    }

    /** 十分位，整数运算：[unit] 是「0.1 个单位」的大小。 */
    private fun tenths(value: Long, unit: Long): String {
        val tenth = value / unit
        return if (tenth % 10 == 0L) "${tenth / 10}" else "${tenth / 10}.${tenth % 10}"
    }
}

object FeedKeys {
    fun scoped(providerId: String, key: String): String = "$providerId/$key"
    fun local(key: String): String = key.substringAfterLast('/')
}

/** 首页一行。key 需在单个 provider 内稳定，用于滚动位置记忆。 */
data class FeedSection(
    val key: String,
    val title: String,
    val items: List<MediaItem>,
    /** 出自哪个源：续页要带着它回去问同一个源。空串表示这一行不参与分页。 */
    val providerId: String = "",
)

data class FeedPage(
    val items: List<MediaItem>,
    val nextPage: Int? = null,
)

/**
 * 相关推荐的一页。
 *
 * [nextPage] 为 null 表示该源的相关推荐没有分页游标（多数官方相关接口只给一批，
 * 如 B站 archive/related），UI 据此不做触底加载、诚实展示单批；
 * 只有官方接口真实支持偏移 / 游标分页的源（如 PeerTube 同分类热门流的 start）才返回非 null。
 * 绝不允许在没有真实分页时用「再请求第一页」伪造下一页。
 */
data class RelatedPage(
    val items: List<MediaItem>,
    val nextPage: Int? = null,
)

data class Episode(
    val id: String,
    val title: String,
    val index: Int,
    val durationMs: Long? = null,
    val subtitle: String? = null,
)

/**
 * 视频所属「合集 / 播单」的入口摘要（可选能力）。
 *
 * [id] 是源内不透明标识（B 站为 `<mid>_<seasonId>`），由详情页原样带回
 * `CollectionProvider.collectionPage` 翻页；[total] 是上游给的总集数（可能为空），
 * 仅用于入口文案，不参与分页判断（分页以列表接口的 total / 满页为准）。
 */
data class CollectionInfo(
    val id: String,
    val title: String,
    val total: Int? = null,
)

data class MediaDetail(
    val id: MediaId,
    val title: String,
    val summary: String? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val year: Int? = null,
    val rating: Double? = null,
    val genres: List<String> = emptyList(),
    /** 信息条：播放量、弹幕、时长、发布日期这一类"数字事实"，由源自己组织顺序。 */
    val metrics: List<String> = emptyList(),
    val author: String? = null,
    val episodes: List<Episode> = emptyList(),
    val isLive: Boolean = false,
    val providerLabel: String? = null,
    /**
     * 作者字段在 UI 上的称谓：B 站是「UP 主」，订阅 / 播单这类来源是「来源」。
     * null 时 UI 回退默认称谓；由各 provider 按源语义声明，界面不认识具体源。
     */
    val authorLabel: String? = null,
    /**
     * 封面本身的宽高比（宽 ÷ 高），null 表示源没给。
     *
     * 竖版框里塞横版封面，`Crop` 会把标题字切掉半张脸；知道真实比例，
     * 详情页就能把框改成横版高度，整张图完整呈现。
     */
    val coverAspect: Float? = null,
    /**
     * 该视频所属合集的入口信息；null 表示源没给或该视频不属于合集（入口不显示）。
     * 只描述「当前视频所在的这一个合集」，不承载 UP 全部投稿 / UP 合集聚合页。
     */
    val collection: CollectionInfo? = null,
    /**
     * 作者在源内的稳定 id（B 站为 UP 主 mid）。非空且源声明 [Capability.AUTHOR_COLLECTION]
     * 时，详情页作者名可点进「作者的合集 / 系列」聚合页；null 时作者名仅作展示。
     */
    val authorId: String? = null,
) {
    /** 无分集信息时，详情页直接播放自身。 */
    val playableId: String get() = episodes.firstOrNull()?.id ?: id.value
}
