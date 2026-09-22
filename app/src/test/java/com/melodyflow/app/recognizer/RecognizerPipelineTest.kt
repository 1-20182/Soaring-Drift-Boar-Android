package com.melodyflow.app.recognizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * ACRCloud 纯函数自检（TC-05 端到端改为真实 ACRCloud 网络识别后，
 * 单元级改为校验易错的本地辅助逻辑）：
 *   1) hmacSha1Base64 签名符合标准测试向量 Base64 形式（防签名类型回归：hex 曾导致 3006）
 *   2) pcmToWav 包出标准 WAV 容器（防裸 PCM 回归：裸 PCM 曾导致 2004 无法生成指纹）
 *   3) downsampleTo8k 降采样正确（16k -> 8k，每 2 取 1）
 *   4) shortToLittleEndianBytes PCM 字节序正确
 */
class RecognizerPipelineTest {

    @Test
    fun `hmac-sha1 returns base64 of correct digest`() {
        // RFC 标准向量：HMAC-SHA1(key, "The quick brown fox...") 摘要(hex)
        val expectedHex = "de7c9b85b8b78aa6bc8a7a36f70a90701c9db4d9"
        val expectedBytes = expectedHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        val sig = hmacSha1Base64(
            "key",
            "The quick brown fox jumps over the lazy dog"
        )
        // 必须是 Base64（非 hex 小写），ACRCloud 签名校验按 Base64 解码
        assertFalse("签名必须是 Base64 而非 hex", sig.all { it in 'a'..'f' || it in '0'..'9' })
        val decoded = java.util.Base64.getDecoder().decode(sig)
        assertArrayEquals("HMAC-SHA1 摘要应与标准向量一致", expectedBytes, decoded)
    }

    @Test
    fun `pcm to wav produces valid 44-byte header`() {
        val pcm = byteArrayOf(0x01, 0x02, 0x03, 0x04) // 4 bytes data
        val wav = pcmToWav(pcm, sampleRate = 8000)

        assertEquals("总长 = 44 头 + 数据", 44 + pcm.size, wav.size)
        // RIFF/WAVE 魔数
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        // fmt chunk 标记 + PCM(audioFormat=1) 小端
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("PCM 编码", 1.toByte(), wav[20])
        // data chunk 标记 + dataSize 小端
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        val dataSize = ((wav[43].toInt() and 0xFF) shl 24) or
                ((wav[42].toInt() and 0xFF) shl 16) or
                ((wav[41].toInt() and 0xFF) shl 8) or
                (wav[40].toInt() and 0xFF)
        assertEquals("data chunk 长度 = PCM 大小", pcm.size, dataSize)
    }

    @Test
    fun `downsample to 8k takes every other sample`() {
        val input = shortArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val out = downsampleTo8k(input)
        assertArrayEquals("16k->8k 每 2 取 1", shortArrayOf(1, 3, 5, 7), out)
    }

    @Test
    fun `pcm short array converts to little endian bytes`() {
        val pcm = shortArrayOf(0x0102.toShort(), 0x0103.toShort())
        val bytes = shortToLittleEndianBytes(pcm)
        assertArrayEquals("小端字节序", byteArrayOf(0x02, 0x01, 0x03, 0x01), bytes)
        assertEquals("字节数 = 采样数 * 2", 4, bytes.size)
    }
}