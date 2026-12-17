package dev.waylon.weft.provider.playlist

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class M3uParserTest {

    @Test
    fun parsesAttributesAndNames() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="cctv1" tvg-logo="http://logo/1.png" group-title="央视",CCTV-1 综合
            http://example.com/cctv1.m3u8
            #EXTINF:-1 group-title="News, World",BBC World
            http://example.com/bbc.m3u8
        """.trimIndent()

        val channels = M3uParser.parse(m3u)
        assertEquals(2, channels.size)
        assertEquals("CCTV-1 综合", channels[0].name)
        assertEquals("央视", channels[0].group)
        assertEquals("cctv1", channels[0].tvgId)
        assertEquals("http://example.com/cctv1.m3u8", channels[0].url)
        // 引号内的逗号不能被当成标题分界
        assertEquals("News, World", channels[1].group)
        assertEquals("BBC World", channels[1].name)
    }

    @Test
    fun fallsBackToExtgrpAndIndexedNames() {
        val m3u = """
            #EXTM3U
            #EXTGRP:体育
            #EXTINF:-1,ESPN
            http://e/espn.m3u8
            http://e/bare.m3u8
        """.trimIndent()

        val channels = M3uParser.parse(m3u)
        assertEquals("体育", channels[0].group)
        assertEquals("频道 2", channels[1].name)
        assertNull(channels[1].group)
    }

    @Test
    fun ignoresCommentsAndBlankLines() {
        val m3u = "\n#EXTM3U\n\n# 注释\nhttp://a/1.m3u8\n"
        assertEquals(1, M3uParser.parse(m3u).size)
    }

    @Test
    fun emptyPlaylistYieldsNothing() {
        assertEquals(0, M3uParser.parse("").size)
    }
}
