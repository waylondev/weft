package dev.waylon.weft.core.store

/**
 * [WeftStore] 中敏感设置文件（`settings.json`，含登录会话 / AI API Key）的落盘加密。
 *
 * 只负责「明文 JSON 字符串 ↔ 密文文本」，不关心密钥来源：
 * Android 实现用 Android Keystore（密钥不可导出），单测用可逆的内存实现。
 *
 * 加密只改变本机存储格式：应用运行时解密后业务拿到的仍是原内容，服务端无感知，
 * 因此正常升级不会导致退出登录；只有密钥本身丢失（卸载 / 清除应用数据 / 换机）才需重新登录，
 * 而那时本地数据本就已清空。
 */
interface SettingsCipher {

    /** 明文 -> 密文载荷（不含版本前缀）。每次加密应使用随机 IV，使相同明文的密文不同。 */
    fun encrypt(plain: String): String

    /** 密文载荷 -> 明文；密钥丢失或数据损坏时抛异常，由调用方降级（保留原文件、不崩溃）。 */
    fun decrypt(encoded: String): String
}
