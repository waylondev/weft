package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.core.model.MediaId

/**
 * 可选能力：为某个视频提供弹幕。
 *
 * 与 [SearchDiscovery] 同理——不实现就缺席，不做假兜底。
 * 返回空列表表示「这个内容确实没有弹幕」，抛异常表示「拿不到」，
 * 上层对两者的处理不同：前者不提示，后者可以说一句。
 */
interface DanmakuProvider {

    suspend fun danmaku(id: MediaId): List<DanmakuComment>

    /**
     * 这一条具体内容是否有弹幕。默认整源支持；个别内容形态（如 B 站直播间走另一套 wss 协议、
     * 当前未接入）虽属于该源，却没有弹幕锚点，可按 [id] 细粒度关闭。
     *
     * 播放页只认这个布尔能力：返回 false 时不渲染弹幕开关、不发弹幕请求，
     * 公共层不需要知道任何源的 id 前缀约定。
     */
    fun supports(id: MediaId): Boolean = true
}
