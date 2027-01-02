package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.provider.ProviderHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * 合集页 [CollectionViewModel] 的纯接线契约：
 * - 从公共层不透明的合集 id 反解作者 mid（UGC `<mid>_<seasonId>`、系列 `series_<mid>_<seriesId>`），
 *   供「TA 的合集」兜底入口使用；坏 id 必须为 null，不能拼出错误深链；
 * - 「TA 的合集」入口只在源声明 AUTHOR_COLLECTION 能力时出现（空 hub 视为不支持）。
 *
 * 构造会触发首屏加载，空 hub 抛错被分页状态机 runCatching 吞成错误态，这里只断言同步属性。
 */
class CollectionViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun vm(collectionId: String, providerId: String = "bili"): CollectionViewModel =
        CollectionViewModel(
            ProviderHub(emptyList(), enabledIds = { emptySet() }),
            providerId,
            collectionId,
            "标题",
        )

    @Test
    fun `ugc season id resolves mid before first underscore`() = runTest(dispatcher) {
        val vm = vm("335692980_457642")
        advanceUntilIdle()
        assertEquals("335692980", vm.authorId)
    }

    @Test
    fun `video series id strips series prefix then resolves mid`() = runTest(dispatcher) {
        val vm = vm("series_335692980_1890134")
        advanceUntilIdle()
        assertEquals("335692980", vm.authorId)
    }

    @Test
    fun `multi segment plain id only takes leading mid`() = runTest(dispatcher) {
        val vm = vm("123_456_789")
        advanceUntilIdle()
        assertEquals("123", vm.authorId)
    }

    @Test
    fun `bare numeric id is accepted as mid`() = runTest(dispatcher) {
        val vm = vm("335692980")
        advanceUntilIdle()
        assertEquals("335692980", vm.authorId)
    }

    @Test
    fun `non numeric id without underscore yields null`() = runTest(dispatcher) {
        val vm = vm("abc")
        advanceUntilIdle()
        assertNull(vm.authorId)
    }

    @Test
    fun `series prefix with non numeric mid yields null`() = runTest(dispatcher) {
        val vm = vm("series_abc_1")
        advanceUntilIdle()
        assertNull(vm.authorId)
    }

    @Test
    fun `empty mid after prefix yields null`() = runTest(dispatcher) {
        val vm = vm("series__1")
        advanceUntilIdle()
        assertNull(vm.authorId)
    }

    @Test
    fun `unknown provider does not expose author collection entry`() = runTest(dispatcher) {
        val vm = vm("335692980_457642", providerId = "ghost")
        advanceUntilIdle()
        assertFalse(vm.authorCollectionSupported, "无能力声明的源不能显示「TA 的合集」入口")
    }
}
