package dev.waylon.weft.tv.download

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 离线缓存下载前空间预检（[OfflineDownloads.hasEnoughSpace]）。
 * 只测纯判定，不碰 Android Context / 文件系统 / 网络。
 */
class OfflineDownloadsSpaceTest {

    private val total = 100L * 1024 * 1024 // 100 MB
    private val reserve = 50L * 1024 * 1024 // 50 MB

    @Test
    fun `unknown total does not block download`() {
        // HEAD 取不到大小（total=0 或负值）时不能误杀，交给实际写入与系统报错。
        assertTrue(OfflineDownloads.hasEnoughSpace(0L, 0L, reserve))
        assertTrue(OfflineDownloads.hasEnoughSpace(100L, -1L, reserve))
    }

    @Test
    fun `enough when usable covers total plus reserve`() {
        assertTrue(OfflineDownloads.hasEnoughSpace(total + reserve, total, reserve))
        assertTrue(OfflineDownloads.hasEnoughSpace(total + reserve + 1, total, reserve))
    }

    @Test
    fun `insufficient when usable below total plus reserve`() {
        assertFalse(OfflineDownloads.hasEnoughSpace(total + reserve - 1, total, reserve))
        assertFalse(OfflineDownloads.hasEnoughSpace(total, total, reserve))
    }

    @Test
    fun `zero usable with known total blocks`() {
        assertFalse(OfflineDownloads.hasEnoughSpace(0L, 1L, 1L))
    }
}
