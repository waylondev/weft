package dev.waylon.weft.tv.download

import org.junit.Assert.assertEquals
import org.junit.Test

class StorageFormatTest {

    @Test
    fun zeroAndBytes() {
        assertEquals("0 B", formatBytes(0L))
        assertEquals("512 B", formatBytes(512L))
        assertEquals("1023 B", formatBytes(1023L))
    }

    @Test
    fun kilobyteBoundaryAndOneDecimal() {
        assertEquals("1 KB", formatBytes(1024L))
        assertEquals("1.5 KB", formatBytes(1536L))
        // 超过 100 不再保留小数。
        assertEquals("850 KB", formatBytes(870_400L))
    }

    @Test
    fun megabyteAndGigabyte() {
        assertEquals("1 MB", formatBytes(1024L * 1024))
        assertEquals("128 MB", formatBytes(128L * 1024 * 1024))
        assertEquals("1.2 GB", formatBytes((1.2 * 1024.0 * 1024 * 1024).toLong()))
        assertEquals("2 GB", formatBytes(2L * 1024 * 1024 * 1024))
    }
}
