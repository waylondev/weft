package dev.waylon.weft.provider.bilibili

/**
 * 纯 Kotlin MD5（RFC 1321）。
 *
 * 为什么不用 java.security.MessageDigest：provider 在 commonMain 共享给所有端，
 * 直接引 JVM 类会让这套代码没法复用到非 JVM 端。整段是教科书实现，单测里对过
 * RFC 测试向量与空串摘要。
 */
internal object Md5 {

    fun hex(input: String): String = hex(input.encodeToByteArray())

    fun hex(input: ByteArray): String {
        val digest = digest(input)
        val out = StringBuilder(32)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            out.append(HEX[v ushr 4])
            out.append(HEX[v and 0x0F])
        }
        return out.toString()
    }

    fun digest(input: ByteArray): ByteArray {
        val bitLen = input.size.toLong() * 8
        val padLen = ((56 - (input.size + 1) % 64) + 64) % 64
        val msg = ByteArray(input.size + 1 + padLen + 8)
        input.copyInto(msg)
        msg[input.size] = 0x80.toByte()
        for (i in 0 until 8) {
            msg[msg.size - 8 + i] = ((bitLen ushr (8 * i)) and 0xFF).toByte()
        }

        var a0 = 0x67452301
        var b0 = 0xEFCDAB89.toInt()
        var c0 = 0x98BADCFE.toInt()
        var d0 = 0x10325476

        val m = IntArray(16)
        var offset = 0
        while (offset < msg.size) {
            for (i in 0 until 16) {
                val base = offset + i * 4
                m[i] = (msg[base].toInt() and 0xFF) or
                    ((msg[base + 1].toInt() and 0xFF) shl 8) or
                    ((msg[base + 2].toInt() and 0xFF) shl 16) or
                    ((msg[base + 3].toInt() and 0xFF) shl 24)
            }
            var a = a0
            var b = b0
            var c = c0
            var d = d0
            for (i in 0 until 64) {
                var f: Int
                var g: Int
                when (i shr 4) {
                    0 -> {
                        f = (b and c) or (b.inv() and d)
                        g = i
                    }

                    1 -> {
                        f = (d and b) or (c and d.inv())
                        g = (5 * i + 1) % 16
                    }

                    2 -> {
                        f = b xor c xor d
                        g = (3 * i + 5) % 16
                    }

                    else -> {
                        f = c xor (b or d.inv())
                        g = (7 * i) % 16
                    }
                }
                val tmp = d
                d = c
                c = b
                val sum = a + f + K[i] + m[g]
                b += rotl(sum, S[i])
                a = tmp
            }
            a0 += a
            b0 += b
            c0 += c
            d0 += d
            offset += 64
        }

        val out = ByteArray(16)
        val words = intArrayOf(a0, b0, c0, d0)
        for (i in 0 until 4) {
            out[i * 4] = (words[i] and 0xFF).toByte()
            out[i * 4 + 1] = ((words[i] ushr 8) and 0xFF).toByte()
            out[i * 4 + 2] = ((words[i] ushr 16) and 0xFF).toByte()
            out[i * 4 + 3] = ((words[i] ushr 24) and 0xFF).toByte()
        }
        return out
    }

    private fun rotl(x: Int, c: Int): Int = (x shl c) or (x ushr (32 - c))

    private val HEX = "0123456789abcdef".toCharArray()

    private val S = intArrayOf(
        7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
        5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
        4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
        6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
    )

    private val K = IntArray(64).also { table ->
        for (i in 0 until 64) {
            table[i] = kotlin.math.floor(kotlin.math.abs(kotlin.math.sin(i + 1.0)) * 4294967296.0).toLong().toInt()
        }
    }
}
