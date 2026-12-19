package dev.waylon.weft.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 标题拼装规则：只允许有信息量的分集名进标题，`正片` 一律不拼。 */
class TitlesTest {

    @Test
    fun `generic episode titles are not appended`() {
        assertEquals("某舞蹈合集", composeTitle("某舞蹈合集", "正片"))
        assertEquals("某舞蹈合集", composeTitle("某舞蹈合集", "  "))
        assertEquals("某舞蹈合集", composeTitle("某舞蹈合集", null))
        assertEquals("某舞蹈合集", composeTitle("某舞蹈合集", "1"))
    }

    @Test
    fun `real episode titles are appended once`() {
        assertEquals("三体 · 第 2 集", composeTitle("三体", "第 2 集"))
        assertEquals("三体", composeTitle("三体", "三体"))
        assertEquals("第 2 集", composeTitle(null, "第 2 集"))
        assertEquals("第 2 集", composeTitle("   ", " 第 2 集 "))
    }

    @Test
    fun `legacy titles with generic suffix are cleaned`() {
        assertEquals("某舞蹈合集", stripGenericEpisodeSuffix("某舞蹈合集 · 正片"))
        assertEquals("某舞蹈合集", stripGenericEpisodeSuffix("某舞蹈合集"))
        // 真正的分集名要保留
        assertEquals("三体 · 第 2 集", stripGenericEpisodeSuffix("三体 · 第 2 集"))
        // 标题内部本来就带「·」时不影响
        assertEquals("A · B", stripGenericEpisodeSuffix("A · B"))
    }

    @Test
    fun `generic detection`() {
        assertTrue(isGenericEpisodeTitle("正片"))
        assertTrue(isGenericEpisodeTitle("  "))
        assertTrue(isGenericEpisodeTitle(null))
        assertFalse(isGenericEpisodeTitle("第 2 集"))
    }
}
