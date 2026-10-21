package com.sh1roko.sdjupocket.data.remote.cas

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 用参考实现（tools/recon/cas/rsa_jsbn.py，Python 计算）的已知明文->密文对做回归测试。
 * 服务端已确认接受该算法产出的密文。
 */
class JsbnRsaTest {

    @Test
    fun chunkSizeMatchesJsbnKey() {
        assertEquals(126, JsbnRsa.CHUNK_SIZE)
    }

    @Test
    fun encryptShortPassword() {
        // python: jsbn_encrypt("test1234")
        assertEquals(
            "35525dcd81df724b87753756e68a3c48dc6a7b92402afc1053f3a5fb7b2ebcaf" +
                "d6381d5178e2d999738407e03f4c3eb197a26704607f35af0f1e3179feff7a3b" +
                "dc0357911a8d8a32454561d30556229cef1429125f6ca5c084bdd4567b1ba675" +
                "cdc2b4a5c32e064ca21f4192396ae81e6a7c997c7a4c02aa5e61b501f856436e",
            JsbnRsa.encrypt("test1234"),
        )
    }

    @Test
    fun encryptReplayToken() {
        // python: jsbn_encrypt("lyasp1700000000000")
        assertEquals(
            "26ec86dc6283c51c99566b413b132259139a15010d72353aa489f6df6429cd54" +
                "a077cc3983726a631c3eaa8c1e5bd0533205c45545cee9deb85fbbcdd5db2461" +
                "9b20173f370fad100ddcbe40e8b9fb4b5ec10b52610a361e642d83fb17978948" +
                "5fa562ad5c6aa535b3ed5b6d44b8c7b556219d3c6d8353524941bc6065693d40",
            JsbnRsa.encrypt("lyasp1700000000000"),
        )
    }

    @Test
    fun longTextIsSplitIntoBlocks() {
        // 127 个码元 > CHUNK(126)，应切成 2 块并用空格连接
        val output = JsbnRsa.encrypt("a".repeat(127))
        val blocks = output.split(" ")
        assertEquals(2, blocks.size)
        assertEquals(
            "6f5c4eeb120f60be0a3c4d972f4393192dab8605934e41dc3ce5b631e49f4fe6" +
                "f115d03b39d6d0c6e9978cba8b444e294dd167f45ad246af1d05a34f8a4ed25c" +
                "b0ba88a4abb4ab7c01d994a58af0bd5866f61384b4cb1e28a896460fbfc36471" +
                "13692e76c314291a2eff1c30f3e6f3fd294c87e8846e324c8c83a63b2f18cbb5",
            blocks[0],
        )
        assertEquals(
            "32744114c528a3d597be661a845db79d382fd417944b555faf4f90eaf50d2390" +
                "4572ea7942ce12ed509fed0b39f459a0532625d25b8e1e216036e60f94a51e49" +
                "37ed1e17e068abf88506319c543b2dfd15bd6e96f1a38ac95be62cb8afd125bf" +
                "ef30042bfccb6fb76e4ad6758a14210462404550c1cde390fe3a76ab4456d6b2",
            blocks[1],
        )
    }

    @Test
    fun cipherTextLengthIs256HexPerBlock() {
        val output = JsbnRsa.encrypt("TestPwd000")
        assertEquals(256, output.length)
        assertEquals(true, output.all { it in "0123456789abcdef" })
    }
}
