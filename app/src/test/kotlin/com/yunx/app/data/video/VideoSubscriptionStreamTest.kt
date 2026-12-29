/*
 * 学通导航 - 分批流式订阅解析单测（0.1.103 / 0.1.104）
 *
 * 覆盖：大 JSON 逐条流式解析、截断 JSON 保留已读部分、编码识别（BOM / UTF-8 截断边界 / GBK）、GBK 文件解码、计数流超限，
 * 以及 0.1.104 的分批读取（JSON 数组 / CSV 每批拉取、跨批累计、不再有 2 万条截断）。
 */
package com.yunx.app.data.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

class VideoSubscriptionStreamTest {

    @Test
    fun largeJsonStreamedAndParsed() {
        val sb = StringBuilder()
        sb.append("{\"sites\":[")
        val big = "x".repeat(8000)
        val n = 800
        for (i in 0 until n) {
            if (i > 0) sb.append(',')
            sb.append("{\"key\":\"k").append(i).append("\",\"name\":\"源").append(i)
                .append("\",\"type\":1,\"api\":\"https://a").append(i).append(".com/api\",\"ext\":\"")
                .append(big).append("\"}")
        }
        sb.append("]}")
        val bytes = sb.toString().toByteArray(StandardCharsets.UTF_8)
        assertTrue(bytes.size > 6 * 1024 * 1024)
        val res = SubFileReader.openReader(ByteArrayInputStream(bytes)).use { VideoParsers.parseSubscription(it) }
        assertEquals(n, res.entries.size)
        assertEquals(n, res.total)
        assertEquals(0, res.skipped)
        assertEquals("sites", res.kind)
        assertEquals("https://a0.com/api", res.entries[0].api)
        assertEquals("源799", res.entries[799].name)
        assertNull(res.error)
        assertTrue(res.done)
    }

    @Test
    fun truncatedJsonKeepsParsedPartAndReportsError() {
        val raw = "{\"sites\":[{\"key\":\"a\",\"name\":\"A\",\"api\":\"https://a.com/api\",\"type\":1}," +
            "{\"key\":\"b\",\"name\":\"B\",\"api\":\"https://b.com/ap"
        val res = VideoParsers.parseSubscription(StringReader(raw))
        assertEquals(1, res.entries.size)
        assertNotNull(res.error)
    }

    @Test
    fun detectCharsetCases() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "abc".toByteArray()
        val (c1, b1) = SubFileReader.detectCharset(bom)
        assertEquals(StandardCharsets.UTF_8, c1)
        assertEquals(3, b1)

        val gbk = "名称,接口地址\n量子资源,https://a.com/api\n".toByteArray(Charset.forName("GBK"))
        val (c2, b2) = SubFileReader.detectCharset(gbk)
        assertEquals(Charset.forName("GB18030"), c2)
        assertEquals(0, b2)

        val utf8 = "名称,接口地址\n量子资源,https://a.com/api\n".toByteArray(StandardCharsets.UTF_8)
        val (c3, _) = SubFileReader.detectCharset(utf8)
        assertEquals(StandardCharsets.UTF_8, c3)

        // 采样正好切在多字节字符中间（truncated=true）：退 1~3 字节再判，仍应是 UTF-8
        val cut = "中中文文".toByteArray(StandardCharsets.UTF_8)
        val (c4, _) = SubFileReader.detectCharset(cut.copyOf(cut.size - 1), true)
        assertEquals(StandardCharsets.UTF_8, c4)
    }

    @Test
    fun openReaderDecodesGbkFile() {
        val text = "名称,接口地址\n量子资源,https://cj.lziapi.com/api.php/provide/vod/\n"
        val bytes = text.toByteArray(Charset.forName("GBK"))
        val res = SubFileReader.openReader(ByteArrayInputStream(bytes)).use { VideoParsers.parseSubscription(it) }
        assertEquals(1, res.entries.size)
        assertEquals("量子资源", res.entries[0].name)
        assertEquals("https://cj.lziapi.com/api.php/provide/vod/", res.entries[0].api)
    }

    @Test
    fun countingStreamStopsAtLimit() {
        val data = ByteArray(2048) { 'a'.code.toByte() }
        val cs = SubFileReader.CountingInputStream(ByteArrayInputStream(data), 1024)
        val buf = ByteArray(512)
        val failure = runCatching { while (cs.read(buf) >= 0) { } }.isFailure
        assertTrue(failure)
        assertTrue(cs.exceeded)
    }

    @Test
    fun jsonSessionPagesAcrossBatches() {
        val sb = StringBuilder()
        sb.append("{\"sites\":[")
        val n = 1500
        for (i in 0 until n) {
            if (i > 0) sb.append(',')
            sb.append("{\"key\":\"k").append(i).append("\",\"name\":\"源").append(i)
                .append("\",\"type\":1,\"api\":\"https://a").append(i).append(".com/api\"}")
        }
        sb.append("]}")
        val session = VideoParsers.SubStreamSession(StringReader(sb.toString()))
        val all = ArrayList<SubEntry>()
        var batches = 0
        var lastTotal = 0
        while (true) {
            val b = session.nextBatch(200)
            batches++
            all.addAll(b.entries)
            lastTotal = b.total
            assertEquals("sites", b.kind)
            if (b.done) break
            assertTrue("分批读取不应提前结束", batches < 50)
        }
        assertEquals(1500, all.size)
        assertEquals(1500, lastTotal)
        assertEquals(8, batches)
        assertEquals("https://a0.com/api", all[0].api)
        assertEquals("https://a1499.com/api", all[1499].api)
    }

    @Test
    fun lineSessionPagesAcrossBatches() {
        val sb = StringBuilder()
        sb.append("名称,接口地址\n")
        val n = 1200
        for (i in 0 until n) sb.append("源").append(i).append(",https://s").append(i).append(".com/api\n")
        val session = VideoParsers.SubStreamSession(StringReader(sb.toString()))
        val all = ArrayList<SubEntry>()
        var done = false
        var guard = 0
        while (!done && guard < 20) {
            guard++
            val b = session.nextBatch(300)
            all.addAll(b.entries)
            done = b.done
            assertEquals("sites", b.kind)
        }
        assertTrue(done)
        assertEquals(n, all.size)
        assertEquals("源0", all[0].name)
        assertEquals("源1199", all[1199].name)
        assertEquals("https://s1199.com/api", all[1199].api)
    }

    @Test
    fun objectSessionReadsFirstCandidateArrayOnly() {
        val raw = "{\"spider\":\"x\",\"sites\":[" +
            "{\"key\":\"a\",\"name\":\"A\",\"api\":\"https://a.com/api\",\"type\":1}," +
            "{\"key\":\"b\",\"name\":\"B\",\"api\":\"https://b.com/api\",\"type\":0}" +
            "],\"lives\":[{\"api\":\"https://live.com/a\",\"name\":\"直播\"}]}"
        val session = VideoParsers.SubStreamSession(StringReader(raw))
        val b = session.nextBatch(50)
        assertTrue(b.done)
        assertEquals(2, b.entries.size)
        assertEquals("sites", b.kind)
        assertEquals("https://a.com/api", b.entries[0].api)
        assertFalse(b.entries.any { it.api.contains("live.com") })
    }

    @Test
    fun warehouseKindForUrlOnlyLines() {
        val raw = "https://a.com/tv.json\nhttps://b.com/tv.json\n"
        val session = VideoParsers.SubStreamSession(StringReader(raw))
        val b = session.nextBatch(10)
        assertEquals("warehouse", b.kind)
        assertEquals(2, b.entries.size)
        assertTrue(b.done)
    }
}
