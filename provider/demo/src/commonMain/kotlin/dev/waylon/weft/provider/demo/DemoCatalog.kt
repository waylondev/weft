package dev.waylon.weft.provider.demo

import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.PlaybackCandidate

/**
 * 内置演示内容：全部是公开可访问的测试流，用于验证 HLS / DASH / 渐进式三种容器，
 * 以及多码率候选降级。不含任何需要授权的内容。
 */
internal data class DemoItem(
    val id: String,
    val title: String,
    val tagline: String,
    val summary: String,
    val year: Int? = null,
    val genres: List<String> = emptyList(),
    val candidates: List<PlaybackCandidate>,
    val section: String,
)

private fun hls(url: String, height: Int? = null, bandwidth: Int? = null) =
    PlaybackCandidate(url = url, container = Container.HLS, videoCodec = "avc1", height = height, bandwidth = bandwidth)

internal object DemoCatalog {

    const val SECTION_FEATURED = "featured"
    const val SECTION_FORMATS = "formats"

    val items: List<DemoItem> = listOf(
        DemoItem(
            id = "bbb",
            title = "Big Buck Bunny",
            tagline = "多码率 HLS · 1080p/720p/480p",
            summary = "Blender 基金会出品的开源短片。这里挂的是公共测试流，用来验证多码率自适应、" +
                "首帧速度与倍速播放。播放页按菜单键可以切清晰度与倍速。",
            year = 2008,
            genres = listOf("动画", "开源短片"),
            candidates = listOf(
                hls("https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8", height = 1080, bandwidth = 5_000_000),
            ),
            section = SECTION_FEATURED,
        ),
        DemoItem(
            id = "tos",
            title = "Tears of Steel",
            tagline = "HLS · 高码率长片",
            summary = "Blender 的实拍+CG 混合短片，画质高、时长足够，适合压测解码与拖动响应。",
            year = 2012,
            genres = listOf("科幻", "开源短片"),
            candidates = listOf(
                hls(
                    "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8",
                    height = 1080,
                    bandwidth = 6_000_000,
                ),
            ),
            section = SECTION_FEATURED,
        ),
        DemoItem(
            id = "bipbop",
            title = "BipBop · fMP4",
            tagline = "HLS fMP4 · 多音轨",
            summary = "Apple 官方示例流，分片是 fMP4 封装，用来验证 Media3 对 fMP4 分片与音轨切换的处理。",
            genres = listOf("测试流"),
            candidates = listOf(
                hls(
                    "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8",
                    height = 720,
                ),
            ),
            section = SECTION_FEATURED,
        ),
        DemoItem(
            id = "angel-one",
            title = "Angel One · DASH",
            tagline = "MPEG-DASH · 仅 DASH 容器",
            summary = "Shaka 项目的 DASH 测试流。这条只有 DASH 候选，用来确认播放链路不是 HLS 专用，" +
                "也用来验证容器不支持时的降级提示。",
            genres = listOf("测试流", "DASH"),
            candidates = listOf(
                PlaybackCandidate(
                    url = "https://storage.googleapis.com/shaka-demo-assets/angel-one/dash.mpd",
                    container = Container.DASH,
                    videoCodec = "avc1",
                ),
            ),
            section = SECTION_FORMATS,
        ),
        DemoItem(
            id = "tos-ismc",
            title = "Tears of Steel · 短切片",
            tagline = "HLS · 2s 切片，拖动更跟手",
            summary = "同样是 ToS，但切片更短。用来对比拖动 seek 的响应速度，也是降级链的备用候选。",
            genres = listOf("测试流"),
            candidates = listOf(
                hls("https://test-streams.mux.dev/tos_ismc/main.m3u8", height = 720),
            ),
            section = SECTION_FORMATS,
        ),
        DemoItem(
            id = "bbb-alt",
            title = "Big Buck Bunny · 备用入口",
            tagline = "多候选 · 验证降级顺序",
            summary = "同一个内容挂两条不同码率的候选，用来观察 Planner 的排序与失败后自动换源行为。",
            genres = listOf("测试流", "降级验证"),
            candidates = listOf(
                hls("https://test-streams.mux.dev/tos_ismc/main.m3u8", height = 720, bandwidth = 2_500_000),
                hls("https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8", height = 1080, bandwidth = 5_000_000),
            ),
            section = SECTION_FORMATS,
        ),
    )

    fun byId(id: String): DemoItem? = items.firstOrNull { it.id == id }
}
