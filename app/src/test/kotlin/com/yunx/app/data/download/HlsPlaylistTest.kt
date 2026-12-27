/*
 * 学通导航 - HLS 播放列表解析与 AES-128 解密的 JVM 单测（0.1.91）
 */

package com.yunx.app.data.download

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class HlsPlaylistTest {

    private val base = "https://v.example.com/hls/master.m3u8".toHttpUrl()

    @Test
    fun `解析 master playlist 的清晰度变体`() {
        val text = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            360p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1280x720
            720p/index.m3u8
        """.trimIndent()
        val list = HlsDownloader.parseVariants(base, text)
        assertEquals(2, list.size)
        assertEquals(800000L, list[0].bandwidth)
        assertEquals("640x360", list[0].resolution)
        assertEquals("https://v.example.com/hls/360p/index.m3u8", list[0].url)
        assertEquals(2800000L, list[1].bandwidth)
        assertEquals("1280x720", list[1].resolution)
        assertEquals("https://v.example.com/hls/720p/index.m3u8", list[1].url)
    }

    @Test
    fun `媒体列表不是 master 时没有变体`() {
        val text = "#EXTM3U\n#EXTINF:4.0,\nseg0.ts\n"
        assertTrue(HlsDownloader.parseVariants(base, text).isEmpty())
    }

    @Test
    fun `解析 AES-128 加密分片与媒体序号`() {
        val text = """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:7
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x0000000000000000000000000000000A
            #EXTINF:4.0,
            seg7.ts
            #EXTINF:4.0,
            seg8.ts
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:4.0,
            seg9.ts
        """.trimIndent()
        val segs = HlsDownloader.parseSegments(base, text)
        assertEquals(3, segs.size)
        assertEquals("https://v.example.com/hls/seg7.ts", segs[0].url)
        assertEquals(7L, segs[0].seq)
        assertEquals("AES-128", segs[0].key?.method)
        assertEquals("https://v.example.com/hls/key.bin", segs[0].key?.uri)
        assertEquals(10, segs[0].key?.iv?.last()?.toInt())
        assertEquals(8L, segs[1].seq)
        assertNull(segs[2].key)
    }

    @Test
    fun `解析 BYTERANGE 分片`() {
        val text = """
            #EXTM3U
            #EXTINF:4.0,
            #EXT-X-BYTERANGE:1000@0
            all.ts
            #EXTINF:4.0,
            #EXT-X-BYTERANGE:2000
            all.ts
        """.trimIndent()
        val segs = HlsDownloader.parseSegments(base, text)
        assertEquals(2, segs.size)
        assertEquals(0L until 1000L, segs[0].range)
        assertEquals(1000L until 3000L, segs[1].range)
    }

    @Test
    fun `SAMPLE-AES 不支持直接抛错`() {
        val text = "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"k\"\nseg.ts\n"
        var threw = false
        try {
            HlsDownloader.parseSegments(base, text)
        } catch (e: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun `序号生成默认 IV`() {
        assertArrayEquals(ByteArray(16) { if (it == 15) 1 else 0 }, HlsDownloader.ivForSequence(1))
        assertArrayEquals(ByteArray(16) { if (it == 14) 1 else 0 }, HlsDownloader.ivForSequence(256))
    }

    @Test
    fun `AES-128 解密往返`() {
        val key = ByteArray(16) { (it + 1).toByte() }
        val iv = HlsDownloader.ivForSequence(3)
        val plain = "hello hls segment payload".toByteArray()
        val enc = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }.doFinal(plain)
        val dec = HlsDownloader.decryptAes128(enc, key, iv)
        assertArrayEquals(plain, dec)
    }
}
