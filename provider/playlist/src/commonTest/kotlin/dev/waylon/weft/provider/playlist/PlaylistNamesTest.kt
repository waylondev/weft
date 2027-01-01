package dev.waylon.weft.provider.playlist

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaylistNamesTest {

    @Test
    fun infersKnownPlaylistFileNames() {
        assertEquals(
            "中国频道",
            PlaylistNames.displayName("", "https://iptv-org.github.io/iptv/countries/cn.m3u"),
        )
        assertEquals(
            "全球频道",
            PlaylistNames.displayName("", "https://iptv-org.github.io/iptv/index.m3u"),
        )
        assertEquals(
            "Free-TV",
            PlaylistNames.displayName("", "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8"),
        )
    }

    @Test
    fun customNameWinsAndIsNotOverridden() {
        assertEquals(
            "我的家庭播单",
            PlaylistNames.displayName("我的家庭播单", "https://iptv-org.github.io/iptv/countries/cn.m3u"),
        )
    }

    @Test
    fun urlAsNameStillGetsFriendlyName() {
        assertEquals(
            "中国频道",
            PlaylistNames.displayName(
                "https://iptv-org.github.io/iptv/countries/cn.m3u",
                "https://iptv-org.github.io/iptv/countries/cn.m3u",
            ),
        )
    }

    @Test
    fun unknownFileNameFallsBackToHost() {
        assertEquals(
            "raw.githubusercontent.com",
            PlaylistNames.displayName(
                "",
                "https://raw.githubusercontent.com/some/repo/main/playlist.m3u",
            ),
        )
    }

    @Test
    fun noUsableUrlFallsBackToGeneric() {
        assertEquals("播单", PlaylistNames.displayName("", ""))
        assertEquals("播单", PlaylistNames.displayName("   ", "not-a-url"))
    }

    @Test
    fun hostOfStripsWwwQueryAndFragment() {
        assertEquals(
            "iptv-org.github.io",
            PlaylistNames.hostOf("https://www.iptv-org.github.io/iptv/cn.m3u?token=1#frag"),
        )
    }
}
