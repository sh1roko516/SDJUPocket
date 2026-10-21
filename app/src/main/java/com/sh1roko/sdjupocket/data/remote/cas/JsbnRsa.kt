package com.sh1roko.sdjupocket.data.remote.cas

import java.math.BigInteger
import java.util.Locale

/**
 * SDJU 统一认证（lyuapServer）使用的**非标 jsbn RSA**加密。
 *
 * 与 Web 端 jsbn 完全一致（**不是** PKCS#1，textbook RSA）：
 * 1. 明文按 UTF-16 码元数组处理，每 [CHUNK_SIZE] 个码元一块，尾部补 0；
 * 2. 每块内 16bit 小端拼成大整数：val = Σ (u[2r] | u[2r+1] << 8) << 16r；
 * 3. c = val^e mod n（e = 65537）；
 * 4. 输出小写 hex，每个 16bit digit 固定 4 位；多块用空格连接。
 *
 * 参考：tools/recon/cas/rsa_jsbn.py、docs/API-NOTES.md 1.3。
 * 单元测试见 [com.sh1roko.sdjupocket.data.remote.cas.JsbnRsaTest]。
 */
object JsbnRsa {

    /** 1024-bit 模数（Web 端硬编码在 app.js 中） */
    private const val MODULUS_HEX =
        "00b5eeb166e069920e80bebd1fea4829d3d1f3216f2aabe79b6c47a3c18dcee5" +
            "fd22c2e7ac519cab59198ece036dcf289ea8201e2a0b9ded307f8fb704136eaeb" +
            "670286f5ad44e691005ba9ea5af04ada5367cd724b5a26fdb5120cc95b643160" +
            "4bd219c6b7d83a6f8f24b43918ea988a76f93c333aa5a20991493d4eb1117e7b1"

    private const val PUBLIC_EXPONENT = 65537L

    /** = 2 * h(m)，m 为上面的模数（jsbn digit 数 64，最高位 index 63） */
    const val CHUNK_SIZE = 126

    private val modulus: BigInteger = BigInteger(MODULUS_HEX, 16)
    private val exponent: BigInteger = BigInteger.valueOf(PUBLIC_EXPONENT)

    /** 与 jsbn 的 RSAKey.encrypt 等价 */
    fun encrypt(plain: String): String {
        val units = plain.map { it.code }
        val blockCount = (units.size + CHUNK_SIZE - 1) / CHUNK_SIZE
        val padded = IntArray(blockCount * CHUNK_SIZE)
        units.forEachIndexed { index, value -> padded[index] = value }

        val blocks = ArrayList<String>(blockCount)
        var start = 0
        while (start < padded.size) {
            var value = BigInteger.ZERO
            for (r in 0 until CHUNK_SIZE / 2) {
                val digit = padded[start + 2 * r] + (padded[start + 2 * r + 1] shl 8)
                if (digit != 0) {
                    value = value.or(BigInteger.valueOf(digit.toLong()).shiftLeft(16 * r))
                }
            }
            blocks.add(toJsbnHex(value.modPow(exponent, modulus)))
            start += CHUNK_SIZE
        }
        return blocks.joinToString(" ")
    }

    /** jsbn 的 u(m)：从高到低输出 16bit digit，每个固定 4 位小写 hex */
    private fun toJsbnHex(value: BigInteger): String {
        val digits = ArrayList<Int>(64)
        var rest = value
        while (rest.signum() > 0) {
            digits.add(rest.and(BigInteger.valueOf(0xFFFF)).toInt())
            rest = rest.shiftRight(16)
        }
        if (digits.isEmpty()) digits.add(0)
        var high = digits.size - 1
        while (high > 0 && digits[high] == 0) high--
        val sb = StringBuilder((high + 1) * 4)
        for (i in high downTo 0) {
            sb.append(String.format(Locale.ROOT, "%04x", digits[i]))
        }
        return sb.toString()
    }
}
