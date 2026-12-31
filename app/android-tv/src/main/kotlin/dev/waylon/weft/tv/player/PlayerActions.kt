// 控制条动作 + 面板条目。从 PlayerScreen 里搬出来的两块"配置类"逻辑：
// 它们只决定"有什么、什么顺序、点下去调哪个回调"，不该和播放状态机挤在一个文件里。
@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package dev.waylon.weft.tv.player

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer

/**
 * 底栏按钮表：哪些按钮出现、按什么顺序、写什么字，全在 [PlayerOsd]（纯函数、有测试）；
 * 这里只把 slot 翻成图标和回调。
 *
 * @param onSlot 按下某个按钮。屏幕侧只写一个 when，避免"图标在 A 处、行为在 B 处"漂移。
 */
internal fun osdActions(
    flags: OsdFlags,
    playing: Boolean,
    qualityText: String,
    speedText: String,
    aspectText: String,
    onSlot: (OsdSlot) -> Unit,
): List<OsdAction> = PlayerOsd.slots(flags).map { slot ->
    val icon: ImageVector = when (slot) {
        OsdSlot.PlayPause -> if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow
        OsdSlot.Prev -> Icons.Rounded.SkipPrevious
        OsdSlot.Next -> Icons.Rounded.SkipNext
        OsdSlot.Quality -> Icons.Rounded.HighQuality
        OsdSlot.Speed -> Icons.Rounded.Speed
        OsdSlot.DanmakuToggle -> Icons.AutoMirrored.Rounded.Comment
        OsdSlot.More -> Icons.Rounded.Tune
        OsdSlot.Exit -> Icons.AutoMirrored.Rounded.ArrowBack
    }
    OsdAction(
        icon = icon,
        label = PlayerOsd.label(slot, flags, qualityText, speedText, aspectText),
        primary = slot == OsdSlot.PlayPause,
        trailing = slot != OsdSlot.PlayPause,
    ) { onSlot(slot) }
}

/**
 * 清晰度条目直接来自解码器的真实轨道，避免"面板里有档但切不过去"。
 *
 * @param onPicked 选完之后收面板（条目被点中时调用一次）。
 */
internal fun qualityEntries(exo: ExoPlayer?, onPicked: () -> Unit): List<PanelEntry> {
    if (exo == null) return emptyList()
    val overrides = exo.trackSelectionParameters.overrides
    val entries = mutableListOf<PanelEntry>()
    entries += PanelEntry("自动（自适应码率）", overrides.isEmpty()) {
        exo.trackSelectionParameters = exo.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .build()
        onPicked()
    }
    val rows = mutableListOf<Pair<Int?, PanelEntry>>()
    exo.currentTracks.groups
        .filter { it.type == C.TRACK_TYPE_VIDEO }
        .forEach { group ->
            for (index in 0 until group.length) {
                if (!group.isTrackSupported(index)) continue
                val format = group.getTrackFormat(index)
                // 0 表示解码器没报高度（部分软解/直播轨），当成"未知"处理——
                // 否则面板里会出现一条「0p」，用户点下去还以为画质掉了。
                val height = format.height.takeIf { it > 0 }
                val label = height?.let { "${it}p" }
                    ?: format.id
                    ?: "轨道 ${index + 1}"
                val bitrate = format.bitrate.takeIf { it > 0 }?.let { "· ${it / 1000} kbps" } ?: ""
                val picked = overrides[group.mediaTrackGroup]?.trackIndices?.contains(index) == true
                rows += height to PanelEntry("$label $bitrate".trim(), picked) {
                    exo.trackSelectionParameters = exo.trackSelectionParameters
                        .buildUpon()
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
                        .build()
                    onPicked()
                }
            }
        }
    rows.sortedByDescending { it.first ?: -1 }
        .distinctBy { it.second.label }
        .forEach { entries += it.second }
    return entries
}

/**
 * 「更多」之外的面板内容。
 *
 * 屏幕侧把"改本地状态"和"改播放器状态"合成一个回调传进来（例如 [onSpeed] 既改面板勾选
 * 也改 setPlaybackSpeed），这里不碰任何 Compose 状态，只产出条目。
 */
@Suppress("LongParameterList")
internal fun buildPanelEntries(
    panel: Panel,
    player: ExoPlayer?,
    state: PlayerViewModel.UiState,
    speed: Float,
    aspectIndex: Int,
    subtitleEnabled: Boolean,
    customSubtitleIndex: Int,
    embeddedSubtitleLanguage: String?,
    flags: OsdFlags,
    onCandidate: (Int) -> Unit,
    onSpeed: (Float) -> Unit,
    onSubtitleOff: () -> Unit,
    onSubtitleCustom: (Int) -> Unit,
    onSubtitleEmbedded: (String?) -> Unit,
    onDanmakuFont: (Float) -> Unit,
    onDanmakuOpacity: (Float) -> Unit,
    onDanmakuArea: (Float) -> Unit,
    onAspect: (Int) -> Unit,
    onOpenPanel: (Panel) -> Unit,
    onClosePanel: () -> Unit,
): List<PanelEntry> = when (panel) {
    Panel.Quality -> qualityEntries(player, onPicked = onClosePanel).ifEmpty {
        // 解码器还没报轨道（刚起播/直播）时退回 resolve 给的候选列表，
        // 至少让"降一档"这条路走得通。
        state.candidates.mapIndexed { index, candidate ->
            val label = candidate.height?.let { "${it}p" } ?: candidate.container.name
            val suffix = candidate.bandwidth?.let { "· ${it / 1000} kbps" } ?: ""
            PanelEntry("$label $suffix".trim(), index == state.index) {
                onCandidate(index)
                onClosePanel()
            }
        }
    }

    Panel.Speed -> SPEED_OPTIONS.map { value ->
        PanelEntry(formatSpeed(value), value == speed) {
            onSpeed(value)
            onClosePanel()
        }
    }

    Panel.Subtitle -> {
        val locked = SubtitlePanel.effectiveEmbeddedLanguage(
            embedded = state.subtitles,
            enabled = subtitleEnabled,
            customIndex = customSubtitleIndex,
            locked = embeddedSubtitleLanguage,
        )
        SubtitlePanel.entries(
            documents = state.subtitleDocuments.map { document ->
                val label = document.label.ifBlank { document.language }
                SubtitleDocument("$label · ${document.cues.size} 句")
            },
            embedded = state.subtitles,
            enabled = subtitleEnabled,
            customIndex = customSubtitleIndex,
            embeddedLanguage = locked,
        ).map { entry ->
            PanelEntry(entry.label, entry.selected) {
                when (entry.kind) {
                    SubtitleKind.Off -> onSubtitleOff()
                    SubtitleKind.Custom -> onSubtitleCustom(entry.index)
                    SubtitleKind.Embedded -> onSubtitleEmbedded(entry.language)
                }
                onClosePanel()
            }
        }
    }

    Panel.Danmaku -> buildList {
        DANMAKU_FONT_OPTIONS.forEach { (label, value) ->
            add(
                PanelEntry("字号 $label", kotlin.math.abs(state.danmakuFontScale - value) < 0.01f) {
                    onDanmakuFont(value)
                    onClosePanel()
                },
            )
        }
        DANMAKU_OPACITY_OPTIONS.forEach { (label, value) ->
            add(
                PanelEntry("不透明度 $label", kotlin.math.abs(state.danmakuOpacity - value) < 0.01f) {
                    onDanmakuOpacity(value)
                    onClosePanel()
                },
            )
        }
        DANMAKU_AREA_OPTIONS.forEach { (label, value) ->
            add(
                PanelEntry("显示区域 $label", kotlin.math.abs(state.danmakuAreaRatio - value) < 0.01f) {
                    onDanmakuArea(value)
                    onClosePanel()
                },
            )
        }
    }

    // 「更多」是个入口面板：进去之后再跳到对应的次级面板，
    // 这样底栏不用为低频项留位置，返回键一次退干净。
    Panel.More -> buildList {
        add(PanelEntry("画面比例 · ${ASPECT_LABELS[aspectIndex]}", false) { onOpenPanel(Panel.Aspect) })
        if (flags.hasSubtitles) {
            add(
                PanelEntry("字幕 · ${if (flags.subtitleOn) "开" else "关"}", flags.subtitleOn) {
                    onOpenPanel(Panel.Subtitle)
                },
            )
        }
        // 弹幕样式只在源有弹幕能力、且弹幕开关打开时出现：无能力源不放假面板，关着时
        // 调样式也看不到效果，收掉避免无效入口。
        if (flags.danmakuSupported && flags.danmakuEnabled) {
            add(PanelEntry("弹幕样式", false) { onOpenPanel(Panel.Danmaku) })
        }
    }

    Panel.Aspect -> ASPECT_LABELS.mapIndexed { index, label ->
        PanelEntry(label, index == aspectIndex) {
            onAspect(index)
            onClosePanel()
        }
    }
}
