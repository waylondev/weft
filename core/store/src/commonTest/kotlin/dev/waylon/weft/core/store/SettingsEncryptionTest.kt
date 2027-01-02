package dev.waylon.weft.core.store

import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun encTempRoot(): Path = "/tmp/weft-store-enc-${Random.nextLong()}".toPath()

/** 仅测试用的可逆「加密」：XOR 后转 hex，保证磁盘上看不到明文且可还原。 */
private class XorSettingsCipher(private val mask: Int = 0x5A) : SettingsCipher {
    override fun encrypt(plain: String): String =
        plain.encodeToByteArray().joinToString("") {
            ((it.toInt() and 0xFF) xor mask).toString(16).padStart(2, '0')
        }

    override fun decrypt(encoded: String): String {
        val bytes = ByteArray(encoded.length / 2) { i ->
            (encoded.substring(i * 2, i * 2 + 2).toInt(16) xor mask).toByte()
        }
        return bytes.decodeToString()
    }
}

/** 模拟 Keystore 密钥丢失 / 解密必失败，但加密仍可用（写新设置时不被阻塞）。 */
private class FailingDecryptCipher(private val delegate: SettingsCipher) : SettingsCipher {
    override fun encrypt(plain: String): String = delegate.encrypt(plain)
    override fun decrypt(encoded: String): String = error("keystore unavailable")
}

class SettingsEncryptionTest {

    private fun readRaw(root: Path): String =
        FileSystem.SYSTEM.read(root / "settings.json") { readUtf8() }

    @Test
    fun session_isEncryptedAtRest_andReadBackAcrossInstances() = runTest {
        val root = encTempRoot()
        val store = WeftStore(root, nowMs = { 1L }, cipher = XorSettingsCipher())
        store.load()
        store.setProviderSession("bilibili", "SESSDATA-secret-value-123")

        val onDisk = readRaw(root)
        assertTrue(onDisk.startsWith(WeftStore.ENC_PREFIX), "落盘应带密文版本前缀")
        assertFalse(onDisk.contains("SESSDATA-secret-value-123"), "磁盘不得出现明文会话")

        val reopened = WeftStore(root, nowMs = { 2L }, cipher = XorSettingsCipher())
        reopened.load()
        assertEquals(
            "SESSDATA-secret-value-123",
            reopened.settings.value.providerSessions["bilibili"],
        )
    }

    @Test
    fun legacyPlaintextSettings_areReadThenReEncryptedOnLoad() = runTest {
        val root = encTempRoot()
        // 旧版本（未注入 cipher）写明文 JSON。
        val legacy = WeftStore(root, nowMs = { 1L })
        legacy.load()
        legacy.setProviderSession("bilibili", "legacy-session-abc")
        assertTrue(readRaw(root).startsWith("{"))

        // 新版本带 cipher 打开：明文照常读出、立即加密回写，登录态不丢。
        val upgraded = WeftStore(root, nowMs = { 2L }, cipher = XorSettingsCipher())
        upgraded.load()
        assertEquals("legacy-session-abc", upgraded.settings.value.providerSessions["bilibili"])

        val onDisk = readRaw(root)
        assertTrue(onDisk.startsWith(WeftStore.ENC_PREFIX))
        assertFalse(onDisk.contains("legacy-session-abc"))
    }

    @Test
    fun withoutCipher_settingsStayPlaintext() = runTest {
        val root = encTempRoot()
        val store = WeftStore(root, nowMs = { 1L })
        store.load()
        store.setProviderSession("bilibili", "plain-session")

        val onDisk = readRaw(root)
        assertTrue(onDisk.startsWith("{"))
        assertTrue(onDisk.contains("plain-session"))
    }

    @Test
    fun corruptCiphertext_isBackedUpAndStoreStillWorks() = runTest {
        val root = encTempRoot()
        val cipher = XorSettingsCipher()
        val store = WeftStore(root, nowMs = { 1L }, cipher = cipher)
        store.load()
        store.setProviderSession("bilibili", "secret")

        // 前缀正确但解密必失败（模拟密钥丢失 / 密文损坏）：加载不得崩溃。
        val broken = WeftStore(root, nowMs = { 99L }, cipher = FailingDecryptCipher(cipher))
        broken.load()
        assertEquals(null, broken.settings.value.providerSessions["bilibili"])

        val files = FileSystem.SYSTEM.list(root).map { it.name }
        assertTrue(
            files.any { it.startsWith("settings.json.unreadable-") },
            "无法解密的原文件应被备份保留现场: $files",
        )

        // 备份后写入新设置正常，不被旧密文阻塞。
        broken.setProviderSession("bilibili", "fresh-session")
        val reopened = WeftStore(root, nowMs = { 100L }, cipher = cipher)
        reopened.load()
        assertEquals("fresh-session", reopened.settings.value.providerSessions["bilibili"])
    }

    @Test
    fun encryptFailure_fallsBackToPlaintextWithoutLosingWrite() = runTest {
        val root = encTempRoot()
        val failing = object : SettingsCipher {
            override fun encrypt(plain: String): String = error("keystore down")
            override fun decrypt(encoded: String): String = error("plaintext is not decryptable")
        }
        val store = WeftStore(root, nowMs = { 1L }, cipher = failing)
        store.load()
        store.setProviderSession("bilibili", "still-saved") // 加密失败也不应抛异常

        val onDisk = readRaw(root)
        assertTrue(onDisk.startsWith("{"), "加密失败应降级为明文 JSON 落盘")
        assertTrue(onDisk.contains("still-saved"))
    }
}
