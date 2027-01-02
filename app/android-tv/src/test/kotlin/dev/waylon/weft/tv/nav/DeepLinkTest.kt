package dev.waylon.weft.tv.nav

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * 外部深链 [DeepLink.stack] 的解析契约：真机回归用 `adb shell am start --es dest ...`
 * 直达各页，collection / author 两个新分支的 id 编码（尤其 `series_` 前缀）与
 * 省略标题的默认值必须稳定，否则真机验收会直接落到空页。
 */
class DeepLinkTest {

    @Test
    fun `ugc collection deep link keeps underscore id and chinese title`() {
        val stack = DeepLink.stack("collection:bili:335692980_457642:历史年度混剪")

        assertEquals(2, stack.size)
        assertIs<Destination.Home>(stack[0])
        val c = assertIs<Destination.Collection>(stack[1])
        assertEquals("bili", c.providerId)
        assertEquals("335692980_457642", c.collectionId)
        assertEquals("历史年度混剪", c.title)
    }

    @Test
    fun `series collection id with prefix is preserved verbatim`() {
        val stack = DeepLink.stack("collection:bili:series_335692980_1890134:公益广告")

        val c = assertIs<Destination.Collection>(stack[1])
        assertEquals("series_335692980_1890134", c.collectionId)
        assertEquals("公益广告", c.title)
    }

    @Test
    fun `collection without title defaults to 合集`() {
        val c = assertIs<Destination.Collection>(
            DeepLink.stack("collection:bili:335692980_457642")[1],
        )
        assertEquals("合集", c.title)
    }

    @Test
    fun `author deep link carries mid and name`() {
        val stack = DeepLink.stack("author:bili:335692980:百万剪辑狮")

        assertEquals(2, stack.size)
        val a = assertIs<Destination.AuthorCollections>(stack[1])
        assertEquals("bili", a.providerId)
        assertEquals("335692980", a.authorId)
        assertEquals("百万剪辑狮", a.title)
    }

    @Test
    fun `author without name uses blank subtitle`() {
        val a = assertIs<Destination.AuthorCollections>(
            DeepLink.stack("author:bili:335692980")[1],
        )
        assertEquals("335692980", a.authorId)
        assertEquals("", a.title)
    }

    @Test
    fun `author-collections alias resolves to same destination`() {
        val a = assertIs<Destination.AuthorCollections>(
            DeepLink.stack("author-collections:bili:335692980")[1],
        )
        assertEquals("335692980", a.authorId)
    }

    @Test
    fun `blank or unknown deep link falls back to home only`() {
        assertEquals(1, DeepLink.stack("").size)
        assertIs<Destination.Home>(DeepLink.stack("")[0])

        val unknown = DeepLink.stack("nonsense:whatever")
        assertEquals(1, unknown.size)
        assertIs<Destination.Home>(unknown[0])
    }
}
